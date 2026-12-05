package cz.mts.phone.recorder

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import cz.mts.phone.recorder.scrcpy.*
import cz.mts.phone.recorder.nativeaudio.NativeAudioEncoder
import kotlinx.coroutines.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "CallRecordingManager"

/**
 * Singleton řídící celý životní cyklus nahrávání hovoru přes scrcpy-server/Shizuku.
 *
 * Natvrdo: zdroj VOICE_CALL, kodek OPUS, 16000 bps (viz konstanty níže) - nic
 * jiného appka nenabízí, ale ScrcpyAudioSource/ScrcpyAudioCodec enumy mají
 * i ostatní hodnoty pro budoucí použití.
 *
 * Shizuku lifecycle podle zadání: server se startuje AŽ při stisku nahrávacího
 * tlačítka (přes uložený auth klíč) a KOMPLETNĚ se vypne po skončení nahrávání
 * (unbind + stop broadcast) - neběží trvale na pozadí.
 *
 * Veškeré hlášení jde do [RecorderLog] (ne do systémového logcatu).
 */
object CallRecordingManager {

    private val HARDCODED_SOURCE = ScrcpyAudioSource.VOICE_CALL
    // Zmena formatu: OPUS = .ogg, AAC = .m4a. Plati pro oba rezimy.
    private val HARDCODED_CODEC = ScrcpyAudioCodec.OPUS
    // Cilovy bitrate v bps pro oba rezimy (Opus muze pouzivat VBR).
    private const val HARDCODED_BITRATE = 16000

    private var appContext: Context? = null
    private var connectionManager: ShizukuConnectionManager? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Poslední chyba, pro debug výpis v CallActivity (iSaveDebugMode). */
    var lastError: String? = null
        private set

    @Volatile private var recordingActive = false

    /** true od přijetí startRecording po první audio paket (nebo selhání). */
    @Volatile private var starting = false

    /** true od stopRecording po dokončení úklidu (shell proces, Shizuku server). */
    @Volatile private var stopping = false

    private val stateLock = Any()

    private var shellService: IShellService? = null
    private var scrcpyClient: ScrcpyClient? = null
    private var scrcpyMuxer: ScrcpyAudioMuxer? = null
    private var outputPfd: ParcelFileDescriptor? = null
    private var recordingJob: Job? = null
    @Volatile private var nativeInputPfd: ParcelFileDescriptor? = null
    @Volatile private var nativeMode = false
    @Volatile private var nativeStopRequested = false
    private var currentFile: File? = null
    private var authKeyInUse: String = ""

    /** Zavolat jednou, ideálně z CallService.onCreate(). Bezpečné volat opakovaně. */
    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        // Jednorázový přesun starých nahrávek z externí složky (dál už jen levná kontrola).
        scope.launch { RecordingPaths.migrateLegacyIfNeeded(context.applicationContext) }
    }

    fun isRecording(): Boolean = recordingActive

    /**
     * Probíhá start (do prvního audio paketu) nebo úklid po zastavení?
     * V tomto stavu nelze zahájit další nahrávání ani ho zastavit; UI má
     * tlačítko nahrávání dočasně zakázat.
     */
    fun isBusy(): Boolean = starting || stopping

    /**
     * Spustí celý flow: Shizuku server (pokud neběží) -> bind ShellService ->
     * scrcpy-server -> muxer do souboru. onResult(true) přijde, jakmile
     * skutečně začneme dostávat audio pakety (ne jen po odeslání requestu).
     *
     * Vrací soubor, kam se bude nahrávat (existuje hned, i než start doběhne).
     */
    fun startRecording(callLabel: String, onResult: (started: Boolean) -> Unit): File? =
        startRecording(callLabel, appContext?.let { ShizukuAuthKeyStore.getUseScrcpy(it) }
            ?: ShizukuAuthKeyStore.DEFAULT_USE_SCRCPY, onResult)

    /** Explicitni volba z existujiciho baseConfig, pokud ji aplikace preferuje. */
    fun startRecording(callLabel: String, useScrcpy: Boolean, onResult: (started: Boolean) -> Unit): File? {
        val context = appContext ?: run {
            lastError = "appContext is null - init() was not called"
            RecorderLog.e(TAG, lastError!!)
            onResult(false)
            return null
        }
        if (recordingActive) {
            RecorderLog.d(TAG, "startRecording(): already recording, ignoring")
            onResult(true)
            return currentFile
        }
        lastError = null

        val authKey = ShizukuAuthKeyStore.getAuthKey(context)
        if (authKey.isBlank()) {
            lastError = "Shizuku auth key is not set in Settings"
            RecorderLog.e(TAG, lastError!!)
            onResult(false)
            return null
        }

        // Atomicky: nový start jen když neběží ani start, ani úklid předchozího nahrávání.
        synchronized(stateLock) {
            if (starting || stopping) {
                RecorderLog.w(TAG, "startRecording(): busy (starting=$starting, stopping=$stopping), ignoring")
                mainHandler.post { onResult(false) }
                return null
            }
            starting = true
            nativeMode = !useScrcpy
            nativeStopRequested = false
        }
        authKeyInUse = authKey

        val safeLabel = callLabel.ifBlank { "call" }.filter { it.isLetterOrDigit() }
        val dir = RecordingPaths.dir(context)
        val stamp = SimpleDateFormat("yyyy_MM_dd_HH_mm_ss", Locale.US).format(Date())
        val file = File(dir, "${safeLabel}_${stamp}${HARDCODED_CODEC.containerExtension}")

        currentFile = file
        RecorderLog.i(TAG, "startRecording(): target file ${file.name}, useScrcpy=$useScrcpy")

        val connMgr = connectionManager ?: ShizukuConnectionManager(context) { onBinderDied() }.also { connectionManager = it }

        val startJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (!ShizukuConnectionManager.isAvailable()) {
                    RecorderLog.i(TAG, "Shizuku server is not running, starting it")
                    ShizukuConnectionManager.startServer(context, authKey)
                    if (!ShizukuConnectionManager.waitForServer()) {
                        fail(context, connMgr, "Shizuku server did not start within 10s - check the auth key in Settings", onResult)
                        return@launch
                    }
                }

                val service = try {
                    connMgr.getShellService()
                } catch (e: Exception) {
                    fail(context, connMgr, "Failed to connect to ShellService: ${e.javaClass.simpleName}: ${e.message}", onResult)
                    return@launch
                }

                shellService = service
                if (!useScrcpy && nativeStopRequested) {
                    fail(context, connMgr, "Native recording cancelled during startup", onResult)
                    return@launch
                }

                // Unikátní název pro tento běh (scrcpy si svůj jar po skončení smaže).
                // Vytvořit JEDNOU a použít pro ensureServerFile i pro spuštění serveru.
                val serverPath = if (useScrcpy) {
                    val path = ScrcpyConfig.getServerPath(context)
                    if (path == null) {
                        fail(context, connMgr, "scrcpy-server.jar path is null", onResult)
                        return@launch
                    }
                    if (!withContext(Dispatchers.IO) { ServerExtractor.ensureServerFile(context, path) }) {
                        fail(context, connMgr, "scrcpy-server.jar is missing or its SHA-256 does not match", onResult)
                        return@launch
                    }
                    path
                } else {
                    // Prazdna cesta je dohodnuty signal pro nativni PCM pipe (AIDL beze zmeny).
                    ""
                }

                val pipeReadEnd = try {
                    service.startRecording(
                        HARDCODED_SOURCE.cliKey,
                        HARDCODED_CODEC.cliKey,
                        HARDCODED_BITRATE,
                        serverPath
                    )
                } catch (e: Exception) {
                    fail(context, connMgr, "startRecording on ShellService failed: ${e.javaClass.simpleName}: ${e.message}", onResult)
                    return@launch
                }

                if (pipeReadEnd == null) {
                    fail(context, connMgr, "ShellService returned a null pipe (see shell log: ShellAudioPipeline / NativePcmPipeline)", onResult)
                    return@launch
                }

                if (!useScrcpy) {
                    nativeInputPfd = pipeReadEnd
                    if (nativeStopRequested) {
                        fail(context, connMgr, "Native recording cancelled during startup", onResult)
                        return@launch
                    }
                    var firstSample = false
                    try {
                        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_CREATE or
                            ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_READ_WRITE).use { nativeOutput ->
                            NativeAudioEncoder.record(pipeReadEnd, nativeOutput.fileDescriptor,
                                HARDCODED_CODEC, HARDCODED_BITRATE) {
                                if (!firstSample) {
                                    firstSample = true
                                    synchronized(stateLock) {
                                        recordingActive = true
                                        starting = false
                                    }
                                    RecorderLog.i(TAG, "Native recording started - first encoded sample written")
                                    mainHandler.post { onResult(true) }
                                    // CallService may have reported call end while capture was starting.
                                    if (nativeStopRequested) stopRecording()
                                }
                            }
                        }
                    } finally {
                        runCatching { pipeReadEnd.close() }
                        nativeInputPfd = null
                    }
                    if (!firstSample) {
                        fail(context, connMgr, "Native audio ended before the first encoded sample", onResult)
                    } else if (recordingActive) {
                        stopRecording()
                    }
                    return@launch
                }

                val pfd = ParcelFileDescriptor.open(
                    file,
                    ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_READ_WRITE
                )
                outputPfd = pfd

                val muxer = ScrcpyAudioMuxer(pfd.fileDescriptor, file.name)
                muxer.initialize(HARDCODED_CODEC)
                scrcpyMuxer = muxer

                // Potvrzeni uspechu az po prvnim skutecnem audio paketu.
                // Callbacky ScrcpyClient bezi synchronne na vlakne client.start().
                var firstAudioPacketReceived = false
                var streamError: String? = null

                val client = ScrcpyClient(
                    inputPfd = pipeReadEnd,
                    expectedCodec = HARDCODED_CODEC,
                    listener = object : ScrcpyClient.AudioPacketListener {
                        override fun onMetadataReceived(codec: ScrcpyAudioCodec) {
                            muxer.initialize(codec) // no-op pokud už inicializováno
                        }
                        override fun onAudioPacket(packet: ScrcpyClient.AudioPacket) {
                            muxer.writePacket(packet, HARDCODED_CODEC)
                            // CONFIG paket jeste neobsahuje zaznamenany zvuk.
                            // writePacket musi probehnout bez vyjimky pred potvrzenim.
                            if (!packet.isConfigPacket && !firstAudioPacketReceived) {
                                firstAudioPacketReceived = true
                                recordingActive = true
                                starting = false
                                RecorderLog.i(TAG, "Recording started - first audio packet written")
                                mainHandler.post { onResult(true) }
                            }
                        }
                        override fun onStreamEnd(error: String?) {
                            streamError = error
                            if (error != null) RecorderLog.w(TAG, "Audio stream ended with error: $error")
                        }
                    }
                )
                scrcpyClient = client

                // Blokujici cteci smycka. Po EOF/chybe se vrati.
                client.start()

                if (!firstAudioPacketReceived) {
                    fail(context, connMgr,
                        "Audio stream ended before the first audio packet" +
                            (streamError?.let { ": $it" } ?: " (EOF)"), onResult)
                } else if (recordingActive) {
                    // Neocekavany konec po zahajeni: uklid a finalizace souboru.
                    if (streamError != null) lastError = streamError
                    stopRecording()
                }

            } catch (e: Throwable) {
                if (!useScrcpy && stopping) {
                    RecorderLog.e(TAG, "Native recording finalization failed: ${e.message}", e)
                    lastError = "Native recording finalization failed: ${e.message}"
                } else if (recordingActive) {
                    lastError = "Recording interrupted: ${e.javaClass.simpleName}: ${e.message}"
                    RecorderLog.e(TAG, lastError!!)
                    stopRecording()
                } else {
                    fail(context, connMgr, "Unexpected error during start: ${e.javaClass.simpleName}: ${e.message}", onResult)
                }
            }
        }

        recordingJob = startJob
        startJob.start()
        return file
    }

    /**
     * Zastaví nahrávání: pošle stop shell procesu, počká na doflushnutí (timeout
     * 3s), stáhne logy ze shell procesu, zavře muxer/soubor, odpojí ShellService
     * a KOMPLETNĚ vypne Shizuku server (broadcast stop) - podle zadání se nemá
     * nechávat běžet mezi hovory.
     */
    fun stopRecording() {
        synchronized(stateLock) {
            if (!recordingActive) {
                // UI remains disabled during startup; CallService can still request a stop.
                if (starting && nativeMode) nativeStopRequested = true
                return
            }
            recordingActive = false
            stopping = true
        }
        RecorderLog.i(TAG, "stopRecording(): stop requested")

        val nativeSession = nativeMode
        val nativeInput = nativeInputPfd
        val client = scrcpyClient
        val service = shellService
        val job = recordingJob
        val muxer = scrcpyMuxer
        val pfd = outputPfd
        val connMgr = connectionManager
        val context = appContext
        val authKey = authKeyInUse

        scope.launch {
            try {
                runCatching { service?.stopRecording() } // spustí teardown na shell straně
                val finished = withTimeoutOrNull(3_000L) { job?.join(); true } ?: false
                if (!finished && nativeInput != null) {
                    RecorderLog.w(TAG, "Native pipe did not finish in time; closing read end")
                    runCatching { nativeInput.close() }
                    withTimeoutOrNull(3_000L) { job?.join() }
                }
                runCatching { client?.close() } // fallback, kdyby EOF nepřišel včas

                // Shell proces ještě žije - stáhni jeho log dřív, než ho vypneme.
                ShizukuConnectionManager.pullShellLogs(service)

                runCatching { muxer?.close() }
                runCatching { pfd?.close() }
                runCatching { connMgr?.unbind() }
                if (context != null) {
                    ShizukuConnectionManager.stopServer(context, authKey)
                }

                // After stopping Shizuku, a native reader must see EOF. Do not start a
                // second session before the previous encoder has closed its container.
                if (nativeSession) {
                    val nativeFinished = withTimeoutOrNull(3_000L) { job?.join(); true } ?: false
                    if (!nativeFinished) {
                        lastError = "Native encoder is still finalizing after Shizuku stopped"
                        RecorderLog.e(TAG, lastError!!)
                        job?.join() // do not allow overlapping encoders writing the same file
                    }
                }
                shellService = null
                nativeInputPfd = null
                nativeMode = false
                nativeStopRequested = false
                scrcpyClient = null
                scrcpyMuxer = null
                outputPfd = null
                recordingJob = null
                RecorderLog.i(TAG, "stopRecording(): cleanup finished")
            } finally {
                // Teprve teď je možné zahájit další nahrávání.
                stopping = false
            }
        }
    }

    /** Best-effort cleanup + hlášení chyby, voláno kdykoliv start flow selže (vždy na IO threadu). */
    private fun fail(context: Context, connMgr: ShizukuConnectionManager, message: String, onResult: (Boolean) -> Unit) {
        RecorderLog.e(TAG, message)
        lastError = message
        recordingActive = false
        try {
            // Stop the native producer before closing its reader; allow it to log the error.
            if (nativeMode) {
                runCatching { nativeInputPfd?.close() }
                runCatching { shellService?.stopRecording() }
            }
            // Shell strana často říká, PROČ to selhalo - stáhni její log, dokud proces žije.
            ShizukuConnectionManager.pullShellLogs(shellService)
            runCatching { connMgr.unbind() }
            ShizukuConnectionManager.stopServer(context, authKeyInUse)
            shellService = null
            runCatching { nativeInputPfd?.close() }
            nativeInputPfd = null
            runCatching { scrcpyClient?.close() }
            scrcpyClient = null
            runCatching { scrcpyMuxer?.close() }
            scrcpyMuxer = null
            runCatching { outputPfd?.close() }
            outputPfd = null
        } finally {
            // Další start je možný až po úklidu; příznak se uvolní i při výjimce.
            nativeMode = false
            nativeStopRequested = false
            starting = false
            mainHandler.post { onResult(false) }
        }
    }

    /** Voláno, když se ShellService/Shizuku spojení nečekaně ztratí uprostřed nahrávání. */
    private fun onBinderDied() {
        if (stopping) return
        RecorderLog.w(TAG, "Shizuku binder died in the middle of recording (shell process log entries are lost)")
        lastError = "Shizuku connection died unexpectedly (binder died)"
        // Native encoder owns its muxer/FD. Let it finalize on EOF, or request stop
        // if the binding was lost but the shell process is still alive.
        if (nativeMode) {
            if (recordingActive) stopRecording()
            else if (starting) {
                nativeStopRequested = true
                runCatching { nativeInputPfd?.close() }
            }
            return
        }
        recordingActive = false
        runCatching { scrcpyMuxer?.close() }
        runCatching { outputPfd?.close() }
        shellService = null
        scrcpyClient = null
        scrcpyMuxer = null
        outputPfd = null
        recordingJob = null
    }
}
