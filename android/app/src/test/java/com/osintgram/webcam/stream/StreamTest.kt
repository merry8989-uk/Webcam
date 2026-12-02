package com.osintgram.webcam.stream

import com.osintgram.webcam.cam.Broadcaster
import com.osintgram.webcam.profile.CameraProfile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BroadcasterTest {

    @Test
    fun `every subscriber receives each item`() {
        val bus = Broadcaster<Int>(capacity = 4)
        val first = bus.subscribe()
        val second = bus.subscribe()

        bus.publish(1)
        assertEquals(1, first.take())
        assertEquals(1, second.take())
        assertEquals(2, bus.clientCount)
    }

    @Test
    fun `a slow client keeps only the newest item`() {
        val bus = Broadcaster<Int>(capacity = 1)
        val slow = bus.subscribe()

        bus.publish(1)
        bus.publish(2)
        bus.publish(3)

        // Capacity one: the middle frames are dropped, never queued forever.
        assertEquals(3, slow.take())
    }

    @Test
    fun `unsubscribing stops delivery`() {
        val bus = Broadcaster<Int>(capacity = 1)
        val queue = bus.subscribe()
        bus.unsubscribe(queue)

        bus.publish(7)
        assertEquals(0, bus.clientCount)
        assertTrue(queue.isEmpty())
    }
}

class StreamMetricsTest {

    @Test
    fun `frames and dropped counters accumulate`() {
        val metrics = StreamMetrics()
        metrics.onFrame(2_000_000L, 40_000, nowMs = 0)
        metrics.onFrame(4_000_000L, 40_000, nowMs = 10)
        metrics.onDropped()

        val snapshot = metrics.snapshot(29.5f)
        assertEquals(2L, snapshot.framesSent)
        assertEquals(1L, snapshot.droppedFrames)
        assertEquals(29.5f, snapshot.fps, 0.01f)
        assertTrue("median encode time should be positive", snapshot.encodeMsMedian > 0f)
    }

    @Test
    fun `bitrate is measured over a second`() {
        val metrics = StreamMetrics()
        repeat(10) { index ->
            metrics.onFrame(1_000_000L, 10_000, nowMs = index * 100L)
        }
        metrics.onFrame(1_000_000L, 10_000, nowMs = 1_100L)

        val snapshot = metrics.snapshot(10f)
        assertTrue("expected a measured bitrate", snapshot.kbps > 0)
    }

    @Test
    fun `reset clears everything`() {
        val metrics = StreamMetrics()
        metrics.onFrame(1_000_000L, 1_000, nowMs = 0)
        metrics.onDropped()
        metrics.reset()

        val snapshot = metrics.snapshot(0f)
        assertEquals(0L, snapshot.framesSent)
        assertEquals(0L, snapshot.droppedFrames)
        assertEquals(0f, snapshot.encodeMsMedian, 0.001f)
    }
}

class CameraProfileTest {

    @Test
    fun `profiles round-trip through json`() {
        val profile = CameraProfile("Meeting", mapOf("resolution" to "720p", "mirror" to "1"))
        val restored = CameraProfile.fromJson(profile.toJson())

        assertEquals(profile, restored)
    }

    @Test
    fun `broken json is ignored`() {
        assertNull(CameraProfile.fromJson(JSONObject("{}")))
        assertNull(CameraProfile.fromJson(JSONObject("""{"name":"x"}""")))
    }

    @Test
    fun `values survive a name with spaces`() {
        val profile = CameraProfile("Low light setup", mapOf("iso" to "1600"))
        assertEquals("Low light setup", CameraProfile.fromJson(profile.toJson())?.name)
    }
}
