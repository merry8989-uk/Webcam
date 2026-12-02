package com.osintgram.webcam.cam

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Fans one stream of items (JPEG frames, PCM chunks) out to N clients.
 *
 * Each client gets its own tiny queue: a slow client drops frames instead of
 * holding the camera thread hostage, which is what keeps latency low when a
 * laptop is on weak Wi-Fi.
 */
class Broadcaster<T>(private val capacity: Int = 1) {

    private val clients = CopyOnWriteArrayList<ArrayBlockingQueue<T>>()

    val clientCount: Int get() = clients.size

    fun subscribe(): ArrayBlockingQueue<T> =
        ArrayBlockingQueue<T>(capacity).also { clients.add(it) }

    fun unsubscribe(queue: ArrayBlockingQueue<T>) {
        clients.remove(queue)
    }

    fun publish(item: T) {
        for (queue in clients) {
            if (!queue.offer(item)) {
                queue.poll()
                queue.offer(item)
            }
        }
    }

    fun clear() = clients.clear()
}
