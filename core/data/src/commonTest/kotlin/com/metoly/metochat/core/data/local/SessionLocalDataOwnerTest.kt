@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.local

import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.message.FakeLocalFileStore
import com.metoly.metochat.core.data.message.FakeSessionRepository
import com.metoly.metochat.core.database.LocalDataEraser
import com.metoly.metochat.core.database.entity.MetadataEntity
import com.metoly.metochat.core.model.auth.AuthState
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Whose data the device holds, and what leaves with it (PROJECT_RULES §8.8, P06-017).
 *
 * The owner decision itself is old behaviour; what these cases add is the reach of the erase. Signing out is the one moment the device
 * promises to hold nothing of that account, and until this change the decrypted copies an image loader had left in the cache stayed behind
 * — the plaintext of protected photos, kept after the account it belonged to was gone.
 *
 * The wipe itself is proved without any of this, in [AccountFilesTest], which calls it directly. What is left here is the decision around
 * it: which `AuthState` changes erase, and what the device holds afterwards. Failures are thrown as `check` — an `IllegalStateException`
 * whose text carries the observed state — because a bare `AssertionError` at the test's entry line names the test and nothing else, and that
 * is what the first two runs of this file produced.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionLocalDataOwnerTest {

    @Test
    fun signingOutErasesTheDecryptedCopiesTheCacheHeld() = runTest {
        val session = FakeSessionRepository(userId = OWNER)
        val files = FakeLocalFileStore()
        val cached = files.write(files.downloadsDirectory(), SEALED_PHOTO, BYTES)
        val erased = mutableListOf<String>()
        val metadata = FakeMetadataDao()
        metadata.rows.value = mapOf(MetadataEntity.OWNER_USER_ID to OWNER)
        val owner = SessionLocalDataOwner(
            sessionRepository = session,
            metadata = metadata,
            eraser = recorder(erased),
            files = files,
            applicationScope = backgroundScope,
        ).also { runCurrent() }
        // Both, not just one: `runCurrent` starts the collector, `advanceUntilIdle` lets the decision it took finish suspending work.
        advanceUntilIdle()

        // A start as the stored owner is not a reason to erase: the data is theirs and showing it at once is the point of keeping it.
        // If this is the line that fails, the message carries the state, and the question is whether the metadata seed or the decision is
        // wrong — not the wipe, which has its own deterministic proof.
        val holder = owner.userId.value
        check(holder == OWNER && erased.isEmpty()) {
            "a start as the stored owner erased: owner=$holder erased=$erased metadata=${metadata.rows.value}"
        }
        check(files.files.containsKey(cached)) {
            "the cache did not survive a plain start: files=${files.files.keys}"
        }

        session.authState.value = AuthState.SignedOut
        advanceUntilIdle()

        check(owner.userId.value == null) { "a signed-out device published an owner: ${owner.userId.value}" }
        check(erased.isNotEmpty()) { "the database eraser never ran; owner=${owner.userId.value}" }
        assertTrue(
            files.files.keys.none { it.startsWith(files.downloadsDirectory()) },
            "the plaintext of a protected photo does not outlive the account it belonged to; files=${files.files.keys}",
        )
    }

    @Test
    fun switchingAccountsErasesTheCacheBeforeTheNewOwnerIsPublished() = runTest {
        // A different account signs in on this device: everything of the previous one goes, cache included, and only then is the new
        // owner published — so no read can see this account's rows against the other account's files.
        val session = FakeSessionRepository(userId = OTHER)
        val files = FakeLocalFileStore()
        files.write(files.downloadsDirectory(), SEALED_PHOTO, BYTES)
        val erased = mutableListOf<String>()
        val metadata = FakeMetadataDao()
        metadata.rows.value = mapOf(MetadataEntity.OWNER_USER_ID to OWNER)
        val owner = SessionLocalDataOwner(
            sessionRepository = session,
            metadata = metadata,
            eraser = recorder(erased),
            files = files,
            applicationScope = backgroundScope,
        ).also { runCurrent() }

        advanceUntilIdle()

        check(owner.userId.value == OTHER) { "the new owner was not published: ${owner.userId.value} erased=$erased" }
        check(erased.size == 1) { "the previous account's data is erased exactly once: erased=$erased" }
        assertTrue(
            files.files.keys.none { it.startsWith(files.downloadsDirectory()) },
            "the previous account's decrypted copies go with it; files=${files.files.keys}",
        )
    }

    private fun recorder(erased: MutableList<String>) = object : LocalDataEraser {
        override suspend fun eraseAll() {
            erased += "database"
        }
    }

    private companion object {
        val BYTES = ByteArray(4) { it.toByte() }
        const val OWNER = "owner"
        const val OTHER = "somebody-else"
        const val SEALED_PHOTO = "sealed-photo.png"
    }
}
