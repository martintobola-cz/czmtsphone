package cz.mts.phone.recorder.scrcpy

import android.content.Context
import cz.mts.phone.BuildConfig
import java.io.File
import java.security.SecureRandom

/**
 * Centralizuje konstanty a helpery pro práci se scrcpy-server.
 * Adaptováno ze ShizuCallRecorder (com.kitsumed.shizucallrecorder.integrations.scrcpy.ScrcpyConfig).
 *
 * scrcpy-server běží přes `app_process` pod shell UID (2000) a poskytuje přístup
 * k audio zdrojům, které normální appka nemá (VOICE_CALL apod.).
 *
 * Reference:
 *  • https://github.com/Genymobile/scrcpy/blob/master/doc/develop.md
 *  • https://github.com/Genymobile/scrcpy/blob/master/doc/audio.md
 */
object ScrcpyConfig {

    /** Verze scrcpy-server bundlovaná v APK (viz BuildConfigField v build.gradle.kts). */
    const val SCRCPY_VERSION: String = BuildConfig.SCRCPY_VERSION

    /** Očekávaný SHA-256 hash scrcpy-server.jar, pro ověření integrity před spuštěním. */
    const val EXPECTED_SERVER_SHA256: String = BuildConfig.SCRCPY_SERVER_SHA256

    /** URL, odkud se scrcpy-server stahuje při buildu (a ručně v external variantě). */
    const val SERVER_DOWNLOAD_URL: String = BuildConfig.SCRCPY_SERVER_URL


    private fun serverDir(context: Context): File? =
        context.getExternalFilesDir(null) ?: context.externalCacheDir

    /**
     * Cesta k pracovní kopii serveru s unikátním názvem pro JEDNO spuštění.
     *
     * scrcpy si po skončení smaže vlastní jar (cleanup je zapnutý). Kdyby měly
     * všechna spuštění stejný název, mohl by cleanup předchozího běhu smazat
     * soubor těsně po jeho ověření pro další běh. S unikátním názvem si běhy
     * nemohou překážet.
     *
     * Volejte JEDNOU na začátku nahrávání a výslednou cestu použijte pro
     * [ServerExtractor.ensureServerFile] i pro CLASSPATH při spuštění. Dvě volání
     * vrátí dvě různé cesty.
     */
    fun getServerPath(context: Context): String? {
        val folder = serverDir(context) ?: return null
        // 8 náhodných hex znaků, stejný generátor jako u názvu socketu.
        val runId = getRandomSocketName()
        return File(folder, "scrcpy-$SCRCPY_VERSION-server-$runId.jar").absolutePath
    }

    // scrcpy-<verze>-server.jar | scrcpy-<verze>-server-<8 hex>.jar | totéž + .tmp
    private val SERVER_COPY_NAME = Regex("""^scrcpy-.+-server(-[0-9a-f]{8})?\.jar(\.tmp)?$""")

    /**
     * Smaže zbylé pracovní kopie serveru (po pádu, násilném ukončení nebo ze
     * starších verzí aplikace) kromě [keepPath]. Maže jen soubory přesně tohoto
     * tvaru názvu, jiné soubory v adresáři nechává.
     *
     * Volat jen když neběží nahrávání, které by používalo jinou kopii.
     */
    fun pruneStaleServerCopies(context: Context, keepPath: String? = null) {
        val folder = serverDir(context) ?: return
        folder.listFiles()?.forEach { f ->
            if (f.isFile && SERVER_COPY_NAME.matches(f.name) && f.absolutePath != keepPath) {
                f.delete()
            }
        }
    }

    /** Plně kvalifikovaný název hlavní třídy uvnitř scrcpy-server.jar. */
    const val SERVER_MAIN_CLASS = "com.genymobile.scrcpy.Server"

    /** Viz DesktopConnection.java v scrcpy-server. */
    const val SERVER_SOCKET_NAME_PREFIX = "scrcpy_"

    /** Sample rate používaný scrcpy-server pro Opus i AAC (48 kHz). */
    const val AUDIO_SAMPLE_RATE = 48000

    /** scrcpy-server vždy vrací stereo. */
    const val AUDIO_CHANNELS = 2

    /**
     * Sestaví argumenty pro spuštění scrcpy-server (za verzí, viz buildServerArgs).
     *
     * @param socketName   8 hex znaků, scrcpy je parsuje jako Integer.parseInt(…, 16).
     * @param audioSource  natvrdo VOICE_CALL v naší appce, ale parametr necháváme obecný.
     * @param audioCodec   natvrdo OPUS v naší appce.
     * @param audioBitRate natvrdo 16000 v naší appce.
     */
    fun buildServerArgs(
        socketName: String,
        audioSource: ScrcpyAudioSource,
        audioCodec: ScrcpyAudioCodec,
        audioBitRate: Int
    ): List<String> {
        val args = mutableListOf(
            SCRCPY_VERSION,
            "log_level=info",
            "video=false",
            "audio=true",
            "control=false",
            // tunnel_forward=false: scrcpy-server dial NÁŠ LocalServerSocket (ne obráceně).
            // V tomto módu server nepíše dummy byte před codec daty.
            "tunnel_forward=false",
            "send_dummy_byte=false",
            "scid=$socketName",
            "audio_source=${audioSource.cliKey}",
            "audio_codec=${audioCodec.cliKey}",
            "send_device_meta=false",
            "send_frame_meta=true",
            "send_stream_meta=true"
        )
        if (audioBitRate > 0) {
            args.add("audio_bit_rate=$audioBitRate")
        }
        return args
    }

    /** Náhodný 8-hex-znakový název socketu (BEZ prefixu SERVER_SOCKET_NAME_PREFIX). */
    fun getRandomSocketName(): String {
        return SecureRandom().nextInt(Int.MAX_VALUE).toString(16).padStart(8, '0')
    }
}
