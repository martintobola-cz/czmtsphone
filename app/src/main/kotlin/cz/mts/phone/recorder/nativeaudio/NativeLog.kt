package cz.mts.phone.recorder.nativeaudio

import cz.mts.phone.recorder.RecorderLog

internal object NativeLog {
    fun d(message: String, e: Throwable? = null) = RecorderLog.d("NativeAudio", message, e)
    fun i(message: String, e: Throwable? = null) = RecorderLog.i("NativeAudio", message, e)
    fun w(message: String, e: Throwable? = null) = RecorderLog.w("NativeAudio", message, e)
    fun e(message: String, e: Throwable? = null) = RecorderLog.e("NativeAudio", message, e)
}
