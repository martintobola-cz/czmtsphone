package cz.mts.phone.recorder.nativeaudio

import android.media.AudioFormat

/** Native path follows ShizuCallRecorder: 16 kHz, mono, signed PCM16. */
internal object AudioConfig {
    const val SAMPLE_RATE = 16_000
    const val CAPTURE_CHANNEL_COUNT = 1
    const val CAPTURE_CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
    const val PCM_ENCODING = AudioFormat.ENCODING_PCM_16BIT
    const val FRAME_BYTES = 2
    const val BLOCK_SIZE_BYTES = SAMPLE_RATE * FRAME_BYTES / 50 // 20 ms
}
