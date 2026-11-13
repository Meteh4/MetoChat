@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.local

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.e2ee.VaultEraser
import com.metoly.metochat.core.data.e2ee.VaultEraseOutcome
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.database.LocalDataEraser
import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.entity.MetadataEntity
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.model.auth.AuthState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Decides whose data the device database holds (PROJECT_RULES §8.8). The database belongs to one
 * account at a time:
 *
 * - **Signed in** as the stored owner: the data stays (offline start shows it at once).
 * - **Signed in** as somebody else (account switch): everything of the previous account is erased
 *   — database, outbox files, sticker-library files, and downloaded media — before the new owner
 *   is published.
 * - **Signed out**: everything is erased.
 * - **Loading** (session restore at start) and password recovery: nothing is published and
 *   nothing is erased; the stored data waits for the session's answer.
 *
 * Repositories read and write only for [userId], so no query ever runs against data of another
 * account.
 */
internal interface LocalDataOwner {

    /** ID of the signed-in user once the database belongs to them; `null` otherwise. */
    val userId: StateFlow<String?>

    /**
     * The owner transition as a state rather than a `null` (P01-026), so a reader can tell *loading* from *erasing* from *the erase failed*.
     *
     * Repositories keep reading [userId]; this state exists for the surfaces that must not treat every `null` alike — an erase that failed has to block rather than
     * look like a device that simply has no account yet (P01-029). The default answers [LocalOwnerState.Inactive] for fakes and for readers that publish no state.
     */
    val state: StateFlow<LocalOwnerState>
        get() = NO_OWNER_STATE

    /**
     * Advances every time the device's local data is erased (P01-027), so queued work can tell "the same account" from "the same account after its data was
     * thrown away and rebuilt".
     *
     * A user-id comparison cannot make that distinction: A → sign out → A again publishes the same id while the vault, the database and the file tree are new,
     * so work captured before the erase would be accepted against a store it never wrote to. The default answers a constant `0` for fakes.
     */
    val generation: StateFlow<Long>
        get() = NO_OWNER_GENERATION

    /**
     * Where owner-scoped work registers so an erase can cancel it and wait for it to stop (P01-028).
     *
     * The default tracks nothing, which is the honest description of a repository that has not been wired yet: the erase then cancels nothing and says so by
     * completing, rather than pretending to have stopped work it never knew about.
     */
    val work: OwnerWork
        get() = OwnerWork.None

    /**
     * Re-attempts an erase that failed (P01-037's blocked state offers this). Answers `true` only when the device is now safe to hand over.
     *
     * The default answers `false`: an implementation that cannot retry must not claim it did, or a blocked screen would clear itself while nothing moved.
     */
    suspend fun retryErase(): Boolean = false
}

/** What the device's local data is doing, as one value (P01-026). */
internal sealed interface LocalOwnerState {

    /** Nothing is published and nothing is being erased: a first start, or a device with no account. */
    data object Inactive : LocalOwnerState

    /** The database belongs to [userId]; reads and writes for them are allowed. */
    data class Active(val userId: String) : LocalOwnerState

    /** An account change is under way: the previous owner's data is being erased and nothing is published yet. */
    data class Switching(val from: String?, val to: String) : LocalOwnerState

    /** An erase is running. `null` means signing out; otherwise the owner it will hand the device to. */
    data class Erasing(val to: String?) : LocalOwnerState

    /**
     * The erase threw. **Nothing is published and nothing is handed over** — the device stays on this state until an erase succeeds, which is what stops the next
     * account from reading the previous one's rows (P01-029).
     */
    data class EraseFailed(val to: String?) : LocalOwnerState
}

/** Shared stand-in for implementations that publish no generation; one instance, never mutated. */
private val NO_OWNER_GENERATION: StateFlow<Long> = MutableStateFlow(0L).asStateFlow()

/** Shared stand-in for implementations that publish no state; one instance, never mutated. */
private val NO_OWNER_STATE: StateFlow<LocalOwnerState> = MutableStateFlow<LocalOwnerState>(LocalOwnerState.Inactive).asStateFlow()

/** [LocalDataOwner] following the [SessionRepository]. */
internal class SessionLocalDataOwner(
    private val sessionRepository: SessionRepository,
    private val metadata: MetadataDao,
    private val eraser: LocalDataEraser,
    private val vault: VaultEraser,
    private val files: LocalFileStore,
    applicationScope: CoroutineScope,
    private val ownerWork: OwnerWorkRegistry = OwnerWorkRegistry(),
) : LocalDataOwner {

    private val log = Logger.withTag("LocalDataOwner")
    private val owner = MutableStateFlow<String?>(null)
    private val ownerState = MutableStateFlow<LocalOwnerState>(LocalOwnerState.Inactive)
    private val ownerGeneration = MutableStateFlow(0L)

    /** The erase that failed, kept so [retryErase] can attempt the same handover again (P01-037). */
    private var failedHandover: FailedHandover? = null

    override val userId: StateFlow<String?> = owner.asStateFlow()

    override val state: StateFlow<LocalOwnerState> = ownerState.asStateFlow()

    override val generation: StateFlow<Long> = ownerGeneration.asStateFlow()

    override val work: OwnerWork = ownerWork

    init {
        applicationScope.launch {
            sessionRepository.authState
                .map { state -> state.toDecision() }
                .distinctUntilChanged()
                .collectLatest { decision ->
                    owner.value = null
                    when (decision) {
                        Decision.Wait -> Unit
                        Decision.Erase -> erase(newOwner = null)
                        is Decision.Own -> {
                            val previous = storedOwner()
                            if (previous != decision.userId) {
                                ownerState.value = LocalOwnerState.Switching(from = previous, to = decision.userId)
                                // A failed erase leaves the device blocked: publishing the new owner here is exactly what would let one account read another's rows.
                                if (!erase(newOwner = decision.userId)) return@collectLatest
                            }
                            owner.value = decision.userId
                            ownerState.value = LocalOwnerState.Active(decision.userId)
                            // P01-028: what the erase cancelled comes back for this owner — and only now, after the store belongs to them again.
                            ownerWork.restartAll()
                        }
                    }
                }
        }
    }

    private sealed interface Decision {
        data object Wait : Decision

        data object Erase : Decision

        data class Own(val userId: String) : Decision
    }

    private fun AuthState.toDecision(): Decision = when (this) {
        is AuthState.SignedIn -> Decision.Own(user.id)
        AuthState.SignedOut -> Decision.Erase
        else -> Decision.Wait
    }

    private data class FailedHandover(val target: String?)

    /** Publishes a failed erase and remembers what it was trying to do, so the blocked state is retryable rather than terminal. */
    private fun failErase(newOwner: String?) {
        failedHandover = FailedHandover(target = newOwner)
        ownerState.value = LocalOwnerState.EraseFailed(to = newOwner)
    }

    override suspend fun retryErase(): Boolean {
        val pending = failedHandover ?: return false
        owner.value = null
        if (!erase(pending.target)) return false
        owner.value = pending.target
        return true
    }

    private suspend fun storedOwner(): String? =
        suspendRunCatching { metadata.get(MetadataEntity.OWNER_USER_ID) }
            .onFailure { log.e(it) { "Reading the database owner failed" } }
            .getOrNull()

    /**
     * Erases everything and records [newOwner] (none after a sign-out). **Answers whether the device is now safe to hand over** (P01-029).
     *
     * A failure is not logged and forgotten: the state becomes [LocalOwnerState.EraseFailed] and the caller does not publish an owner. The account files are wiped
     * either way — a failed database erase must not also leave the plaintext media of the departing account behind.
     */
    private suspend fun erase(newOwner: String?): Boolean {
        ownerState.value = LocalOwnerState.Erasing(to = newOwner)
        // P01-030 / ADR 0082: the departing account's protected secrets go first, because the manifest that makes the erase exhaustive lives in the table the next
        // step clears. A name that does not read back as absent blocks the handover exactly like a failed table or file erase.
        // P01-028: work this owner started stops before anything of theirs is touched, and the wait is bounded — an erase that gives up waiting is a failed erase,
        // because a job that is still running may still write.
        if (!ownerWork.cancelAndAwait()) {
            log.e { "Owner-scoped work did not stop; the erase is blocked" }
            failErase(newOwner)
            return false
        }
        val departing = storedOwner()
        val vaultOutcome = vault.erase(departing)
        if (vaultOutcome !is VaultEraseOutcome.Complete) {
            log.e { "Erasing the vault did not complete: $vaultOutcome" }
            failErase(newOwner)
            return false
        }
        // P01-027: the generation advances the moment this erase starts destroying the store, so anything queued against it is stale whether or not the rest of the
        // erase goes on to succeed — a half-erased store is not one an older operation may write to. It deliberately stays put when only the vault erased nothing.
        ownerGeneration.value += 1
        val databaseGone = suspendRunCatching { eraser.eraseAll() }
            .onFailure { log.e(it) { "Erasing the local data failed" } }
            .isSuccess
        // P01-033: the files are part of the erase, not a best-effort afterwards. Every directory is still attempted, and the answer counts.
        val filesGone = wipeAccountFiles(files)
        if (!databaseGone || !filesGone) {
            failErase(newOwner)
            return false
        }
        // The owner row is written **after** the wipe, so a failed erase leaves the next decision with no recorded owner and it erases again rather than
        // trusting a handover that did not finish.
        val recorded = suspendRunCatching {
            if (newOwner != null) metadata.put(MetadataEntity(MetadataEntity.OWNER_USER_ID, newOwner))
        }.onFailure { log.e(it) { "Recording the new owner failed" } }.isSuccess
        if (!recorded) {
            failErase(newOwner)
            return false
        }
        failedHandover = null
        ownerState.value = if (newOwner == null) LocalOwnerState.Inactive else LocalOwnerState.Active(newOwner)
        return true
    }
}
