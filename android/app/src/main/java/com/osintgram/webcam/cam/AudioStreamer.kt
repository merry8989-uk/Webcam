package com.osintgram.webcam.cam

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.osintgram.webcam.core.DiagnosticsLogger

/**
 * Captures mono 16-bit PCM at 48 kHz and hands 20 ms chunks to the server.
 *
 * 48 kHz mono PCM16 is what every receiver understands (VLC, ffmpeg, browsers,
 * and the Windows receiver), so no decoding work is needed on the PC side.
 */
class AudioStreamer {

    companion object {
        const val SAMPLE_RATE = 48_000
        const val CHANNELS = 1
        const val BITS = 16
        private const val CHUNK_SAMPLES = 960   // 20 ms
    }

    @Volatile
    var onChunk: ((ByteArray) -> Unit)? = null

    @Volatile
    var gain: Float = 1f

    /** Peak level of the last chunk, 0..1, for the UI meter. */
    @Volatile
    var level: Float = 0f
        private set

    @Volatile
    private var running = false

    private var thread: Thread? = null
    private var record: AudioRecord? = null

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running) return true
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) {
            DiagnosticsLogger.log("audio", "unsupported buffer size: $minBuffer")
            return false
        }

        val recorder = createRecorder(maxOf(minBuffer, CHUNK_SAMPLES * 2 * 4))
        if (recorder == null) {
            DiagnosticsLogger.log("audio", "AudioRecord could not be initialised")
            return false
        }

        record = recorder
        running = true
        recorder.startRecording()
        thread = Thread({ loop(recorder) }, "audio-streamer").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
        DiagnosticsLogger.log("audio", "started ${SAMPLE_RATE}Hz mono pcm16")
        return true
    }

    @SuppressLint("MissingPermission")
    private fun createRecorder(bufferSize: Int): AudioRecord? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.CAMCORDER,
            MediaRecorder.AudioSource.MIC,
        )
        for (source in sources) {
            var recorder: AudioRecord? = null
            try {
                recorder = AudioRecord(
                    source,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize,
                )
                if (recorder.state == AudioRecord.STATE_INITIALIZED) return recorder
            } catch (e: Exception) {
                DiagnosticsLogger.log("audio", "source $source failed: ${e.message}")
            }
            recorder?.release()
        }
        return null
    }

    private fun loop(recorder: AudioRecord) {
        val samples = ShortArray(CHUNK_SAMPLES)
        val bytes = ByteArray(CHUNK_SAMPLES * 2)
        while (running) {
            val read = try {
                recorder.read(samples, 0, samples.size)
            } catch (e: Exception) {
                DiagnosticsLogger.log("audio", "read failed: ${e.message}")
                -1
            }
            if (read <= 0) {
                if (!running) break
                Thread.sleep(10)
                continue
            }
            val g = gain
            var peak = 0
            for (i in 0 until read) {
                var value = (samples[i] * g).toInt()
                if (value > Short.MAX_VALUE) value = Short.MAX_VALUE.toInt()
                if (value < Short.MIN_VALUE) value = Short.MIN_VALUE.toInt()
                val magnitude = if (value < 0) -value else value
                if (magnitude > peak) peak = magnitude
                bytes[i * 2] = (value and 0xFF).toByte()
                bytes[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
            }
            level = peak / 32768f
            val chunk = bytes.copyOf(read * 2)
            onChunk?.invoke(chunk)
        }
    }

    fun stop() {
        running = false
        thread?.let { runCatching { it.join(500) } }
        thread = null
        record?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        record = null
    }
}
