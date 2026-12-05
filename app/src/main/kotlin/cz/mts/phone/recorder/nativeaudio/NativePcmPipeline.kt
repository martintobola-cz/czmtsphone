package cz.mts.phone.recorder.nativeaudio

import android.media.MediaRecorder
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import cz.mts.phone.recorder.RecorderLog
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Direct AudioRecord in Shizuku's shell process. No scrcpy JAR, socket or child process. */
internal class NativePcmPipeline {
    private val running = AtomicBoolean(false)
    private var worker: Thread? = null
    private var writeEnd: ParcelFileDescriptor? = null
    private var initialized = false

    @Synchronized
    fun startCapture(source: String): ParcelFileDescriptor? {
        if (running.get() || worker?.isAlive == true) return null
        if (Build.VERSION.SDK_INT < 30 || source != "voice-call") {
            RecorderLog.e(TAG, "Native mode requires Android 11+ and VOICE_CALL")
            return null
        }
        val pipe = ParcelFileDescriptor.createReliablePipe()
        writeEnd = pipe[1]
        running.set(true)
        try {
            worker = thread(name = "NativeCallCapture", isDaemon = true) {
                // A fresh worker has shell identity, not the incoming Binder caller identity.
                capture(pipe[1])
            }
            return pipe[0]
        } catch (e: Throwable) {
            running.set(false)
            runCatching { pipe[0].close() }
            runCatching { pipe[1].close() }
            writeEnd = null
            throw e
        }
    }

    private fun capture(pfd: ParcelFileDescriptor) {
        val capture = AudioRecordCapture(MediaRecorder.AudioSource.VOICE_CALL)
        var failure: String? = null
        try {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
            if (!initialized) {
                ShellWorkarounds.apply()
                initialized = true
            }
            if (!running.get()) return
            capture.start()
            RecorderLog.i(TAG, "Native VOICE_CALL capture started: PCM16, 16000 Hz, mono")
            val buffer = ByteBuffer.allocateDirect(AudioConfig.BLOCK_SIZE_BYTES).order(ByteOrder.nativeOrder())
            val bytes = ByteArray(AudioConfig.BLOCK_SIZE_BYTES)
            val out = FileOutputStream(pfd.fileDescriptor)
            var lastDataAt = SystemClock.elapsedRealtime()
            var silentFrames = 0
            var silenceWarned = false
            while (running.get()) {
                buffer.clear()
                val size = capture.read(buffer, buffer.capacity())
                if (!running.get()) break
                check(size >= 0) { "AudioRecord.read failed: $size" }
                if (size == 0) {
                    check(SystemClock.elapsedRealtime() - lastDataAt < 5_000) { "No PCM data for 5 seconds" }
                    SystemClock.sleep(5)
                    continue
                }
                check(size % AudioConfig.FRAME_BYTES == 0) { "Incomplete PCM frame: $size" }
                lastDataAt = SystemClock.elapsedRealtime()
                buffer.position(0)
                buffer.get(bytes, 0, size)
                if ((0 until size).all { bytes[it] == 0.toByte() }) {
                    silentFrames += size / AudioConfig.FRAME_BYTES
                    if (!silenceWarned && silentFrames >= AudioConfig.SAMPLE_RATE * 5) {
                        silenceWarned = true
                        val silenced = runCatching { capture.isCaptureSilenced() }.getOrNull()
                        RecorderLog.w(TAG, "AudioRecord returned 5 seconds of silent PCM; isClientSilenced=$silenced")
                    }
                } else {
                    silentFrames = 0
                    silenceWarned = false
                }
                out.write(bytes, 0, size)
            }
        } catch (e: Throwable) {
            if (running.get()) {
                failure = "Native capture failed: ${e.javaClass.simpleName}: ${e.message}"
                RecorderLog.e(TAG, failure, e)
            }
        } finally {
            runCatching { capture.stop() }.onFailure { RecorderLog.w(TAG, "AudioRecord cleanup failed", it) }
            if (failure != null) runCatching { pfd.closeWithError(checkNotNull(failure)) }
            else runCatching { pfd.close() }
            running.set(false)
            RecorderLog.i(TAG, "Native capture finished")
        }
    }

    @Synchronized
    fun stopCapture() {
        running.set(false)
        val activeWorker = worker
        activeWorker?.join(1_500)
        if (activeWorker?.isAlive == true) {
            RecorderLog.w(TAG, "Native worker stop timeout; closing PCM pipe")
            runCatching { writeEnd?.closeWithError("Native capture stop timeout") }
            activeWorker.interrupt()
        }
        writeEnd = null
        // Keep a live worker reference so that a new session cannot overlap it.
        if (activeWorker?.isAlive != true) worker = null
    }

    private companion object { const val TAG = "NativePcmPipeline" }
}
