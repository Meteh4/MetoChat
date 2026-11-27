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

/**
 * Same-instance quarantine while a group-commit request may have been accepted. Caller holds the
 * lifecycle lock. This is not a durable journal, an idempotency mechanism, or a cross-instance fence.
 * A process death loses both this barrier and the native candidate; no automatic reconciliation exists.
 */
internal class MlsUncertainCommitBarrier(private val capacity: Int = 256) {
    private val keys = mutableSetOf<Triple<String, String, String>>()
    private var overflow = false

    init { require(capacity > 0) }

    fun begin(accountId: String, deviceId: String, conversationId: String): Boolean {
        val key = Triple(accountId, deviceId, conversationId)
        if (overflow || key in keys) return false
        if (keys.size >= capacity) {
            overflow = true
            return false
        }
        keys.add(key)
        return true
    }

    /** Only an exact receipt plus successful native flush, or a retained exact receipt, authorizes release. */
    fun finishKnownReceipt(accountId: String, deviceId: String, conversationId: String) {
        keys.remove(Triple(accountId, deviceId, conversationId))
    }

    fun blocks(accountId: String, deviceId: String, conversationId: String): Boolean =
        overflow || Triple(accountId, deviceId, conversationId) in keys
}
