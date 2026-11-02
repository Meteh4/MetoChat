@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.network.e2ee.MlsRoutingRemoteDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** An unknown answer is NOT permission to use the old send RPCs, uploads or URL unfurl. */
internal enum class MlsRoutingMode { Legacy, MlsOnly, Unavailable }

/**
 * Checks MLS-from-birth BEFORE handing anything to the legacy message sender. A true answer is
 * sticky for the signed-in account; false is never cached. Even if another device activates a
 * pending conversation while this one is offline, the old sender cannot silently take over.
 * This is not a native MLS engine: MlsOnly only selects the separately protected native path
 * when an authenticated platform provider is present; otherwise it stops the legacy sender.
 */
internal class MlsRoutingGate(
    private val remote: MlsRoutingRemoteDataSource,
    private val owner: LocalDataOwner,
) {
    private val mutex = Mutex()
    private val mlsOnly = mutableSetOf<Pair<String, String>>()

    private companion object {
        const val MAX_BATCH_SIZE: Int = 200
    }

    /** One bounded, account-scoped routing snapshot for a widget/list pass. A partial, extra or
     * failed server answer marks the whole pass unavailable; neither absent IDs nor a session
     * switch may be interpreted as legacy. MLS-only stays sticky even after a stale false reply. */
    suspend fun modes(conversationIds: List<String>): Map<String, MlsRoutingMode> {
        val ids = conversationIds.distinct()
        if (ids.isEmpty()) return emptyMap()
        fun unavailable(): Map<String, MlsRoutingMode> = ids.associateWith { MlsRoutingMode.Unavailable }
        val userId = owner.userId.value ?: return unavailable()
        if (ids.size > MAX_BATCH_SIZE || ids.any { it.isBlank() }) return unavailable()
        val known = mutex.withLock { ids.filter { (userId to it) in mlsOnly }.toSet() }
        val pending = ids.filterNot { it in known }
        val answers = try {
            if (pending.isEmpty()) emptyMap() else remote.requiresMlsFor(pending)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return unavailable()
        }
        if (owner.userId.value != userId || answers.keys != pending.toSet()) return unavailable()
        return mutex.withLock {
            if (owner.userId.value != userId) return@withLock unavailable()
            ids.associateWith { id ->
                val key = userId to id
                if (answers[id] == true) mlsOnly += key
                if (key in mlsOnly) MlsRoutingMode.MlsOnly else MlsRoutingMode.Legacy
            }
        }
    }

    suspend fun mode(conversationId: String): MlsRoutingMode {
        val userId = owner.userId.value ?: return MlsRoutingMode.Unavailable
        if (conversationId.isBlank()) return MlsRoutingMode.Unavailable
        val key = userId to conversationId
        if (mutex.withLock { key in mlsOnly }) return MlsRoutingMode.MlsOnly
        val requiresMls = try {
            remote.requiresMls(conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsRoutingMode.Unavailable
        }
        if (owner.userId.value != userId) return MlsRoutingMode.Unavailable
        return mutex.withLock {
            if (requiresMls) mlsOnly += key
            if (key in mlsOnly) MlsRoutingMode.MlsOnly else MlsRoutingMode.Legacy
        }
    }
}
