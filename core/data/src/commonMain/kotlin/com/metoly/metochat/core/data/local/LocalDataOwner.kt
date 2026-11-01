@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.local

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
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
}

/** Owner-independent native-vault cleanup, including orphaned/incomplete installations.
 * Must finish successfully BEFORE a new account can be published. A failed wipe blocks both
 * the old and new owner; never leave a live SQLCipher handle across an account switch. */
internal interface NativeSessionEraser {
    suspend fun eraseAll()
}

/** [LocalDataOwner] following the [SessionRepository]. */
internal class SessionLocalDataOwner(
    private val sessionRepository: SessionRepository,
    private val metadata: MetadataDao,
    private val eraser: LocalDataEraser,
    private val files: LocalFileStore,
    applicationScope: CoroutineScope,
    private val nativeEraser: NativeSessionEraser? = null,
) : LocalDataOwner {

    private val log = Logger.withTag("LocalDataOwner")
    private val owner = MutableStateFlow<String?>(null)
    // A failed or interrupted wipe must not be bypassed by signing back in as the stored owner.
    private var eraseRequired = false

    override val userId: StateFlow<String?> = owner.asStateFlow()

    init {
        applicationScope.launch {
            sessionRepository.authState
                .map { state -> state.toDecision() }
                .distinctUntilChanged()
                .collectLatest { decision ->
                    owner.value = null
                    when (decision) {
                        Decision.Wait -> Unit
                        Decision.Erase -> {
                            erase(newOwner = null)
                        }
                        is Decision.Own -> {
                            if (eraseRequired || storedOwner() != decision.userId) {
                                if (!erase(newOwner = decision.userId)) return@collectLatest
                            }
                            owner.value = decision.userId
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

    private suspend fun storedOwner(): String? =
        suspendRunCatching { metadata.get(MetadataEntity.OWNER_USER_ID) }
            .onFailure { log.e(it) { "Reading the database owner failed" } }
            .getOrNull()

    /** Publish a new owner only after the database AND all old owner's files were erased. */
    private suspend fun erase(newOwner: String?): Boolean {
        eraseRequired = true
        // Invalidate the durable owner marker FIRST. If the process dies during a wipe, a later
        // sign-in (even to the same account) must retry it instead of reopening old MLS secrets.
        suspendRunCatching { metadata.delete(MetadataEntity.OWNER_USER_ID) }
            .onFailure { log.e(it) { "Invalidating the local data owner failed" } }
        val nativeCleared = suspendRunCatching { nativeEraser?.eraseAll() }
            .onFailure { log.e(it) { "Erasing the native MLS vault failed" } }.isSuccess
        val databaseCleared = suspendRunCatching { eraser.eraseAll() }
            .onFailure { log.e(it) { "Erasing the local data failed" } }.isSuccess
        val paths = listOf(
            files.outboxRoot(), files.stickerLibraryDirectory(),
            files.mediaDirectory(), files.exportsDirectory(),
            // MLS preparation and decrypted attachments are cache-only. A signed-out owner
            // cannot leave plaintext scratch/downloads for the next account or an app backup.
            files.downloadsDirectory(), files.recordingsDirectory(),
        )
        var filesCleared = true
        for (path in paths) {
            val deleted = suspendRunCatching { files.delete(path) }
                .onFailure { log.w(it) { "Deleting the previous owner's files failed" } }.isSuccess
            if (!deleted) filesCleared = false
        }
        if (!nativeCleared || !databaseCleared || !filesCleared) return false
        // Writing the ownership marker last also forces a fresh wipe after a restart if file
        // cleanup stopped partway through. A failed write leaves userId unpublished.
        if (newOwner != null && suspendRunCatching {
                metadata.put(MetadataEntity(MetadataEntity.OWNER_USER_ID, newOwner))
            }.onFailure { log.e(it) { "Recording the local data owner failed" } }.isFailure
        ) return false
        eraseRequired = false
        return true
    }
}
