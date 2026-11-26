@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/**
 * Fail-closed process-local fallback for a fork observed by one lifecycle coordinator.
 * All calls must hold that coordinator's lifecycle lock. This is not durable and is not shared
 * across coordinator instances or processes. Recovery must not rely on clearing this barrier.
 */
internal class MlsObservedForkBarrier(private val capacity: Int = 256) {
    private val keys = mutableSetOf<Triple<String, String, String>>()
    private var overflow = false

    init {
        require(capacity > 0)
    }

    fun remember(accountId: String, deviceId: String, conversationId: String) {
        val key = Triple(accountId, deviceId, conversationId)
        if (key in keys) return
        // Do not evict a known fork to make room: if the bound is reached, fail closed for all
        // routes owned by this coordinator until it is recreated.
        if (keys.size >= capacity) overflow = true else keys.add(key)
    }

    fun blocks(accountId: String, deviceId: String, conversationId: String): Boolean =
        overflow || Triple(accountId, deviceId, conversationId) in keys
}
