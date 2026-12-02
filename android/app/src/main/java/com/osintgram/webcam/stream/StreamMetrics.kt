package com.osintgram.webcam.stream

/**
 * Rolling numbers for the stream health row and the diagnostics screen:
 * measured frames per second, encode cost, dropped frames and an approximate
 * bitrate. Measured, never guessed.
 */
class StreamMetrics(private val window: Int = 60) {

    data class Snapshot(
        val fps: Float,
        val encodeMsMedian: Float,
        val encodeMsP95: Float,
        val droppedFrames: Long,
        val framesSent: Long,
        val kbps: Int,
    )

    private val encodeSamples = ArrayDeque<Long>()
    private var framesSent = 0L
    private var dropped = 0L
    private var bytesInWindow = 0L
    private var windowStartMs = 0L
    private var lastKbps = 0

    @Synchronized
    fun onFrame(encodeNanos: Long, byteCount: Int, nowMs: Long) {
        framesSent++
        if (encodeSamples.size >= window) encodeSamples.removeFirst()
        encodeSamples.addLast(encodeNanos)
        bytesInWindow += byteCount

        if (windowStartMs == 0L) windowStartMs = nowMs
        val elapsed = nowMs - windowStartMs
        if (elapsed >= 1000L) {
            lastKbps = ((bytesInWindow * 8) / elapsed).toInt()
            bytesInWindow = 0
            windowStartMs = nowMs
        }
    }

    @Synchronized
    fun onDropped() {
        dropped++
    }

    @Synchronized
    fun snapshot(measuredFps: Float): Snapshot {
        val samples = encodeSamples.sorted()
        val median = if (samples.isEmpty()) 0f else samples[samples.size / 2] / 1_000_000f
        val p95Index = if (samples.isEmpty()) 0 else ((samples.size - 1) * 0.95f).toInt()
        val p95 = if (samples.isEmpty()) 0f else samples[p95Index] / 1_000_000f
        return Snapshot(
            fps = measuredFps,
            encodeMsMedian = median,
            encodeMsP95 = p95,
            droppedFrames = dropped,
            framesSent = framesSent,
            kbps = lastKbps,
        )
    }

    @Synchronized
    fun reset() {
        encodeSamples.clear()
        framesSent = 0
        dropped = 0
        bytesInWindow = 0
        windowStartMs = 0
        lastKbps = 0
    }
}
