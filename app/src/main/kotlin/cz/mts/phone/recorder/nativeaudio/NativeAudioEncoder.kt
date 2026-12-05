package cz.mts.phone.recorder.nativeaudio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import cz.mts.phone.recorder.RecorderLog
import cz.mts.phone.recorder.scrcpy.ScrcpyAudioCodec
import java.io.FileDescriptor

/** Encodes native PCM in the application process, using the encoder's actual output format. */
internal object NativeAudioEncoder {
    private const val TAG = "NativeAudioEncoder"
    private const val WAIT_US = 10_000L
    private const val TIMEOUT_MS = 2_000L

    fun record(input: ParcelFileDescriptor, output: FileDescriptor, codec: ScrcpyAudioCodec,
               bitrate: Int, onSampleWritten: () -> Unit) {
        ParcelFileDescriptor.AutoCloseInputStream(input).use { stream ->
            val encoder = MediaCodec.createEncoderByType(codec.mimeType)
            var muxer: MediaMuxer? = null
            var codecStarted = false
            var muxerStarted = false
            var track = -1
            var frames = 0L
            var lastPts = -1L
            var written = false
            val info = MediaCodec.BufferInfo()
            fun pts() = frames * 1_000_000L / AudioConfig.SAMPLE_RATE
            fun drain(eos: Boolean = false): Boolean {
                val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
                while (true) {
                    when (val index = encoder.dequeueOutputBuffer(info, if (eos) WAIT_US else 0L)) {
                        MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!eos) return false
                            check(SystemClock.elapsedRealtime() < deadline) { "Encoder EOS timeout" }
                        }
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            check(!muxerStarted) { "Encoder output format changed twice" }
                            track = checkNotNull(muxer).addTrack(encoder.outputFormat)
                            checkNotNull(muxer).start()
                            muxerStarted = true
                            RecorderLog.i(TAG, "Native muxer started: ${encoder.outputFormat}")
                        }
                        else -> if (index >= 0) {
                            val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            try {
                                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                    check(muxerStarted) { "Encoder has not supplied its output format" }
                                    val data = checkNotNull(encoder.getOutputBuffer(index))
                                    data.position(info.offset)
                                    data.limit(info.offset + info.size)
                                    info.presentationTimeUs = maxOf(0L, lastPts + 1, info.presentationTimeUs)
                                    lastPts = info.presentationTimeUs
                                    checkNotNull(muxer).writeSampleData(track, data, info)
                                    if (!written) {
                                        written = true
                                        onSampleWritten()
                                    }
                                }
                            } finally {
                                encoder.releaseOutputBuffer(index, false)
                            }
                            if (end) return true
                        }
                    }
                    if (eos) check(SystemClock.elapsedRealtime() < deadline) { "Encoder EOS timeout" }
                }
            }
            fun inputIndex(): Int {
                val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
                while (true) {
                    drain()
                    val index = encoder.dequeueInputBuffer(WAIT_US)
                    if (index >= 0) return index
                    check(SystemClock.elapsedRealtime() < deadline) { "Encoder input timeout" }
                }
            }
            try {
                val format = MediaFormat.createAudioFormat(codec.mimeType, AudioConfig.SAMPLE_RATE, AudioConfig.CAPTURE_CHANNEL_COUNT)
                format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, AudioConfig.BLOCK_SIZE_BYTES * 2)
                if (codec == ScrcpyAudioCodec.AAC) {
                    format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                }
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                encoder.start()
                codecStarted = true
                muxer = MediaMuxer(output, codec.outputFormat)
                val bytes = ByteArray(AudioConfig.BLOCK_SIZE_BYTES)
                var pending = 0
                var captureError: Throwable? = null
                while (true) {
                    val count = try { stream.read(bytes, pending, bytes.size - pending) }
                    catch (e: java.io.IOException) { captureError = e; -1 }
                    if (count < 0) break
                    if (count == 0) continue
                    val available = pending + count
                    val complete = available - available % AudioConfig.FRAME_BYTES
                    var offset = 0
                    while (offset < complete) {
                        val index = inputIndex()
                        val buffer = checkNotNull(encoder.getInputBuffer(index))
                        buffer.clear()
                        val limit = minOf(buffer.remaining(), complete - offset)
                        val length = limit - limit % AudioConfig.FRAME_BYTES
                        check(length > 0) { "Encoder input buffer too small" }
                        buffer.put(bytes, offset, length)
                        encoder.queueInputBuffer(index, 0, length, pts(), 0)
                        frames += length / AudioConfig.FRAME_BYTES
                        offset += length
                        drain()
                    }
                    pending = available - complete
                    if (pending > 0) bytes[0] = bytes[complete]
                }
                // A reliable pipe reports capture-side errors at EOF. Flush audio already received.
                if (captureError == null) runCatching { input.checkError() }.onFailure { captureError = it }
                if (frames > 0) {
                    encoder.queueInputBuffer(inputIndex(), 0, 0, pts(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    drain(eos = true)
                }
                if (pending != 0) RecorderLog.w(TAG, "Discarded incomplete final PCM frame")
                captureError?.let { throw it }
            } finally {
                if (codecStarted) runCatching { encoder.stop() }
                runCatching { encoder.release() }
                try {
                    if (muxerStarted) muxer?.stop()
                } finally {
                    muxer?.release()
                }
                RecorderLog.i(TAG, "Native encoder finished: $frames PCM frames, written=$written")
            }
        }
    }
}
