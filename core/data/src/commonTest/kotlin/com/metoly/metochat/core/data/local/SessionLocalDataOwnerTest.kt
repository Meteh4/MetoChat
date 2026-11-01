@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.local

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.data.sticker.FakeLocalFileStore
import com.metoly.metochat.core.database.LocalDataEraser
import com.metoly.metochat.core.database.entity.MetadataEntity
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.auth.AuthUser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
internal class SessionLocalDataOwnerTest {
    private val sessions = TestSession()
    private val metadata = FakeMetadataDao().also {
        it.rows.value = mapOf(
            MetadataEntity.OWNER_USER_ID to "old-account",
            "crypto:identity" to "old-private-key",
        )
    }
    private val eraser = TestEraser(metadata)
    private val files = TestFiles()

    @Test
    fun aFailedDatabaseWipeCannotPublishANewAccountOrItsOldIdentity() = runTest {
        eraser.fail = true
        val owner = SessionLocalDataOwner(sessions, metadata, eraser, files, backgroundScope)
        sessions.authState.value = AuthState.SignedIn(AuthUser("new-account"))
        runCurrent()
        assertNull(owner.userId.value)
        assertNull(metadata.get(MetadataEntity.OWNER_USER_ID))
        assertEquals("old-private-key", metadata.get("crypto:identity"))
        eraser.fail = false
        // A later auth transition retries the wipe rather than trusting the stale owner marker.
        sessions.authState.value = AuthState.SignedOut
        runCurrent()
        sessions.authState.value = AuthState.SignedIn(AuthUser("new-account"))
        runCurrent()
        assertEquals("new-account", owner.userId.value)
        assertNull(metadata.get("crypto:identity"))
    }

    @Test
    fun interruptedSignOutCannotRestoreTheStoredOwnerWithoutAnotherWipe() = runTest {
        eraser.fail = true
        val owner = SessionLocalDataOwner(sessions, metadata, eraser, files, backgroundScope)
        sessions.authState.value = AuthState.SignedOut
        runCurrent()
        sessions.authState.value = AuthState.SignedIn(AuthUser("old-account"))
        runCurrent()
        assertNull(owner.userId.value)
        assertNull(metadata.get(MetadataEntity.OWNER_USER_ID))
        assertEquals("old-private-key", metadata.get("crypto:identity"))
        eraser.fail = false
        sessions.authState.value = AuthState.Loading
        runCurrent()
        sessions.authState.value = AuthState.SignedIn(AuthUser("old-account"))
        runCurrent()
        assertEquals("old-account", owner.userId.value)
        assertNull(metadata.get("crypto:identity"))
    }

    @Test
    fun aFailedFileWipeCannotPublishOwnerAndIsRetriedBeforeAnyAccountOpens() = runTest {
        val previousMedia = files.delegate.seed("${files.mediaDirectory()}/old-message.jpg", byteArrayOf(1))
        files.failPath = files.mediaDirectory()
        val owner = SessionLocalDataOwner(sessions, metadata, eraser, files, backgroundScope)
        sessions.authState.value = AuthState.SignedIn(AuthUser("new-account"))
        runCurrent()
        assertNull(owner.userId.value)
        assertNull(metadata.get(MetadataEntity.OWNER_USER_ID))
        assertFalse(eraser.fail)
        files.failPath = null
        sessions.authState.value = AuthState.SignedOut
        runCurrent()
        sessions.authState.value = AuthState.SignedIn(AuthUser("new-account"))
        runCurrent()
        assertEquals("new-account", owner.userId.value)
        assertFalse(files.delegate.contains(previousMedia))
    }

    @Test
    fun anUnwipedMlsMediaCacheKeepsTheNewOwnerLockedOut() = runTest {
        val privateCopy = files.delegate.seed("${files.downloadsDirectory()}/mls-cache/private.jpg", byteArrayOf(1))
        files.failPath = files.downloadsDirectory()
        val owner = SessionLocalDataOwner(sessions, metadata, eraser, files, backgroundScope)
        sessions.authState.value = AuthState.SignedIn(AuthUser("new-account"))
        runCurrent()
        assertNull(owner.userId.value)
        assertTrue(files.delegate.contains(privateCopy), "Failed erasure must leave the file detectable")
        files.failPath = null
        sessions.authState.value = AuthState.SignedOut
        runCurrent()
        sessions.authState.value = AuthState.SignedIn(AuthUser("new-account"))
        runCurrent()
        assertEquals("new-account", owner.userId.value)
        assertFalse(files.delegate.contains(privateCopy))
    }

    @Test
    fun aFailedNativeVaultWipeBlocksNewOwnerEvenWhenRoomWasCleared() = runTest {
        val native = TestNativeEraser().also { it.fail = true }
        val owner = SessionLocalDataOwner(sessions, metadata, eraser, files, backgroundScope, native)
        sessions.authState.value = AuthState.SignedIn(AuthUser("new-account"))
        runCurrent()
        assertNull(owner.userId.value)
        assertNull(metadata.get(MetadataEntity.OWNER_USER_ID))
        assertEquals(1, native.attempts)
        native.fail = false
        sessions.authState.value = AuthState.SignedOut
        runCurrent()
        sessions.authState.value = AuthState.SignedIn(AuthUser("new-account"))
        runCurrent()
        assertEquals("new-account", owner.userId.value)
        assertEquals(3, native.attempts)
    }

    private class TestNativeEraser : NativeSessionEraser {
        var fail = false
        var attempts = 0
        override suspend fun eraseAll() {
            attempts++
            if (fail) error("Native vault unavailable")
        }
    }

    private class TestSession : SessionRepository {
        override val authState = MutableStateFlow<AuthState>(AuthState.Loading)
        override suspend fun signOut(): EmptyResult<AuthError> = AppResult.Success(Unit)
        override suspend fun sendReauthenticationCode(): EmptyResult<AuthError> = AppResult.Success(Unit)
    }

    private class TestEraser(private val metadata: FakeMetadataDao) : LocalDataEraser {
        var fail = false
        override suspend fun eraseAll() {
            if (fail) error("Database unavailable")
            metadata.rows.value = emptyMap()
        }
    }

    private class TestFiles(val delegate: FakeLocalFileStore = FakeLocalFileStore()) : LocalFileStore by delegate {
        var failPath: String? = null
        override suspend fun delete(path: String) {
            if (path == failPath) error("File cleanup unavailable")
            delegate.delete(path)
        }
    }
}
