@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.common.getOrNull
import com.metoly.metochat.core.data.fake.FakeConversationDao
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.network.notification.NotificationRemoteDataSource
import com.metoly.metochat.core.network.notification.dto.NotificationPreferencesDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/**
 * The preference a push uses to decide whether it may reveal a locally decrypted preview must be
 * the server's current answer, not the in-memory default of a freshly started process (ADR 0050,
 * R-PUSH-3).
 */
class OfflineFirstNotificationRepositoryTest {

    @Test
    fun confirmedPreferencesReadTheServerAgainAndRefreshTheMirror() = runTest {
        val remote = FakeNotificationRemoteDataSource(
            NotificationPreferencesDto(previewEnabled = false),
        )
        val repository = repository(remote, backgroundScope)

        val confirmed = repository.confirmedPreferences()

        assertEquals(false, confirmed?.previewEnabled)
        assertTrue(remote.fetchCalls >= 1)
        val mirrored = repository.observePreferences().first()
        assertEquals(false, mirrored.getOrNull()?.previewEnabled)
    }

    @Test
    fun aChangeMadeOnAnotherDeviceIsSeenByTheNextPush() = runTest {
        val remote = FakeNotificationRemoteDataSource(NotificationPreferencesDto(previewEnabled = true))
        val repository = repository(remote, backgroundScope)

        assertEquals(true, repository.confirmedPreferences()?.previewEnabled)
        remote.preferences = NotificationPreferencesDto(previewEnabled = false)

        // The cached mirror still says "on"; the fresh answer must win.
        assertEquals(false, repository.confirmedPreferences()?.previewEnabled)
    }

    @Test
    fun anOfflineDeviceNeverGuessesThatPreviewsAreAllowed() = runTest {
        val remote = FakeNotificationRemoteDataSource(NotificationPreferencesDto())
        val repository = repository(remote, backgroundScope, isOnline = false)

        assertNull(repository.confirmedPreferences())
        assertEquals(0, remote.fetchCalls)
    }

    @Test
    fun aFailedPreferenceRequestNeverGuessesThatPreviewsAreAllowed() = runTest {
        val remote = FakeNotificationRemoteDataSource(fail = true)
        val repository = repository(remote, backgroundScope)

        assertNull(repository.confirmedPreferences())
    }

    @Test
    fun aSignedOutDeviceNeverGuessesThatPreviewsAreAllowed() = runTest {
        val remote = FakeNotificationRemoteDataSource(NotificationPreferencesDto())
        val repository = repository(remote, backgroundScope, userId = null)

        assertNull(repository.confirmedPreferences())
        assertEquals(0, remote.fetchCalls)
    }

    private fun repository(
        remote: FakeNotificationRemoteDataSource,
        scope: CoroutineScope,
        isOnline: Boolean = true,
        userId: String? = USER_ID,
    ) = OfflineFirstNotificationRepository(
        remote = remote,
        conversations = FakeConversationDao(),
        owner = FakeLocalDataOwner(userId),
        network = FakeNetworkMonitor(isOnline),
        applicationScope = scope,
    )

    private class FakeNotificationRemoteDataSource(
        initial: NotificationPreferencesDto = NotificationPreferencesDto(),
        private val fail: Boolean = false,
    ) : NotificationRemoteDataSource {

        var preferences: NotificationPreferencesDto = initial

        var fetchCalls: Int = 0
            private set

        override suspend fun fetchPreferences(): NotificationPreferencesDto {
            fetchCalls++
            if (fail) error("The preference request failed")
            return preferences
        }

        override suspend fun updatePreferences(
            preferences: NotificationPreferencesDto,
        ): NotificationPreferencesDto = preferences

        override suspend fun setConversationMuted(conversationId: String, mutedUntil: Instant?) = Unit

        override suspend fun registerDevice(platform: String, token: String) = Unit

        override suspend fun unregisterDevice(token: String) = Unit
    }

    private companion object {
        const val USER_ID = "user-me"
    }
}
