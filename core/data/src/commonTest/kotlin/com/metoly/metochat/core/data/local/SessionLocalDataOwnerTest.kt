@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.local

import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.message.FakeLocalFileStore
import com.metoly.metochat.core.data.message.FakeSessionRepository
import com.metoly.metochat.core.database.LocalDataEraser
import com.metoly.metochat.core.database.entity.MetadataEntity
import com.metoly.metochat.core.model.auth.AuthState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Whose data the device holds, and what leaves with it (PROJECT_RULES §8.8, P06-017).
 *
 * The owner decision itself is old behaviour; what these cases add is the reach of the erase. Signing out is the one moment the device
 * promises to hold nothing of that account, and until this change the decrypted copies an image loader had left in the cache stayed behind
 * — the plaintext of protected photos, kept after the account it belonged to was gone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionLocalDataOwnerTest {

    @Test
    fun signingOutErasesTheDecryptedCopiesTheCacheHeld() = runTest {
        val session = FakeSessionRepository(userId = OWNER)
        val files = FakeLocalFileStore()
        val cached = files.write(files.downloadsDirectory(), "sealed-photo.png", ByteArray(4) { it.toByte() })
        val erased = mutableListOf<String>()
        val owner = owner(session = session, files = files, erased = erased)

        // Signed in as the stored owner: the data stays, which is what makes an offline start show it at once.
        advanceUntilIdle()
        assertEquals(OWNER, owner.userId.value, "the stored owner is published after the first decision; erased=$erased")
        assertTrue(erased.isEmpty(), "a sign-in of the stored owner erases nothing; erased=$erased")
        assertTrue(files.files.containsKey(cached), "the cache survives a plain sign-in; files=${files.files.keys}")

        session.authState.value = AuthState.SignedOut
        advanceUntilIdle()

        assertEquals(listOf("database"), erased, "signing out erases once; owner=${owner.userId.value} files=${files.files.keys}")
        assertTrue(
            files.files.keys.none { it.startsWith(files.downloadsDirectory()) },
            "the plaintext of a protected photo does not outlive the account it belonged to; files=${files.files.keys}",
        )
        assertEquals(null, owner.userId.value, "a signed-out device holds no owner; erased=$erased")
    }

    @Test
    fun switchingAccountsErasesTheCacheBeforeTheNewOwnerIsPublished() = runTest {
        // A different account signs in on this device: everything of the previous one goes, cache included, and only then is the new
        // owner published — so no read can see this account's rows against the other account's files.
        val session = FakeSessionRepository(userId = OTHER)
        val files = FakeLocalFileStore()
        files.write(files.downloadsDirectory(), "sealed-photo.png", ByteArray(4) { it.toByte() })
        val erased = mutableListOf<String>()
        val owner = owner(session = session, files = files, erased = erased)

        advanceUntilIdle()

        assertEquals(OTHER, owner.userId.value, "the new owner is published; erased=$erased")
        assertEquals(listOf("database"), erased, "the previous account's data is erased exactly once; files=${files.files.keys}")
        assertTrue(
            files.files.keys.none { it.startsWith(files.downloadsDirectory()) },
            "the previous account's decrypted copies go with it; files=${files.files.keys}",
        )
    }

    private fun TestScope.owner(
        session: FakeSessionRepository,
        files: FakeLocalFileStore,
        erased: MutableList<String>,
    ): SessionLocalDataOwner {
        val metadata = FakeMetadataDao()
        metadata.rows.value = mapOf(MetadataEntity.OWNER_USER_ID to OWNER)
        return SessionLocalDataOwner(
            sessionRepository = session,
            metadata = metadata,
            eraser = object : LocalDataEraser {
                override suspend fun eraseAll() {
                    erased += "database"
                }
            },
            files = files,
            applicationScope = backgroundScope,
        ).also { runCurrent() }
    }

    private companion object {
        const val OWNER = "owner"
        const val OTHER = "somebody-else"
    }
}
