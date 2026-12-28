package com.kdeonline.protocol.crypto

import com.kdeonline.protocol.config.ProtocolConstants
import kotlin.math.abs

class ReplayGuard(
    private val maxSkewMs: Long = ProtocolConstants.REPLAY_WINDOW_MS,
    private val capacity: Int = ProtocolConstants.REPLAY_CACHE_CAPACITY
) {
    private val lock = Any()
    private val seenOrder = ArrayDeque<String>()
    private val seenSet = HashSet<String>()

    fun validateAndRecord(
        messageId: String,
        timestampMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean = synchronized(lock) {
        if (abs(nowMs - timestampMs) > maxSkewMs) return false
        if (!seenSet.add(messageId)) return false
        seenOrder.addLast(messageId)
        while (seenOrder.size > capacity) {
            seenSet.remove(seenOrder.removeFirst())
        }
        true
    }

    fun isTimestampFresh(
        timestampMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean = abs(nowMs - timestampMs) <= maxSkewMs

    fun reset() = synchronized(lock) {
        seenOrder.clear()
        seenSet.clear()
    }
}

