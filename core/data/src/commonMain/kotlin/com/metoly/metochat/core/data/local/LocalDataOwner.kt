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

/** [LocalDataOwner] following the [SessionRepository]. */
internal class SessionLocalDataOwner(
    private val sessionRepository: SessionRepository,
    private val metadata: MetadataDao,
    private val eraser: LocalDataEraser,
    private val files: LocalFileStore,
    applicationScope: CoroutineScope,
) : LocalDataOwner {

    private val log = Logger.withTag("LocalDataOwner")
    private val owner = MutableStateFlow<String?>(null)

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
                        Decision.Erase -> erase(newOwner = null)
                        is Decision.Own -> {
                            if (storedOwner() != decision.userId) erase(newOwner = decision.userId)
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

    /** Erases everything and records [newOwner] (none after a sign-out). Failures are logged. */
    private suspend fun erase(newOwner: String?) {
        suspendRunCatching {
            eraser.eraseAll()
            if (newOwner != null) metadata.put(MetadataEntity(MetadataEntity.OWNER_USER_ID, newOwner))
        }.onFailure { log.e(it) { "Erasing the local data failed" } }
        suspendRunCatching { files.delete(files.outboxRoot()) }
            .onFailure { log.w(it) { "Deleting the outbox files failed" } }
        suspendRunCatching { files.delete(files.stickerLibraryDirectory()) }
            .onFailure { log.w(it) { "Deleting the local sticker library files failed" } }
        // Media another account downloaded is that account's, not this device's to keep.
        suspendRunCatching { files.delete(files.mediaDirectory()) }
            .onFailure { log.w(it) { "Deleting the downloaded media files failed" } }
        // P06-017: the same account's **decrypted** copies — what an image loader needed to draw a sealed photo or a poster
        // frame — live in the cache, not in the media directory, and no record names them. Signing out is the one moment the
        // device promises to hold nothing of that account, so the cache goes with everything else; leaving it would keep the
        // plaintext of protected photos after the account it belonged to is gone.
        suspendRunCatching { files.delete(files.downloadsDirectory()) }
            .onFailure { log.w(it) { "Deleting the decrypted media cache failed" } }
        suspendRunCatching { files.delete(files.exportsDirectory()) }
            .onFailure { log.w(it) { "Deleting the exported data archives failed" } }
    }
}
