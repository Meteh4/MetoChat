@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.database.entity.MessageEntity
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.domain.settings.repository.ThemePreferencesRepository
import com.metoly.metochat.core.domain.widget.WidgetReloader
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.auth.AuthUser
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.notification.NotificationError
import com.metoly.metochat.core.model.notification.NotificationPreferences
import com.metoly.metochat.core.model.settings.ThemePreference
import com.metoly.metochat.core.model.widget.WidgetSnapshot
import kotlinx.coroutines.CompletableDeferred
import com.metoly.metochat.core.data.local.OwnerWork
import com.metoly.metochat.core.data.local.RestartableWork
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The widget publisher's state machine (ADR 0049 §2): sign-out, cold start, account switch, a
 * preference repository that is not ready yet, write failures and the theme preference. K1/K2/Y1/Y5
 * without Room — the two queries and the avatar cache are narrow ports with trivial fakes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WidgetSnapshotPublisherTest {

    @Test
    fun signedOutWritesAnExplicitSignedOutSnapshotInsteadOfDeletingTheFile() = runTest {
        val sink = FakeSink()
        val reloader = FakeReloader()
        val avatars = FakeAvatars()
        harness(authState = AuthState.SignedOut, ownerId = null, sink = sink, reloader = reloader, avatars = avatars)

        assertEquals(1, sink.signedOut.size)
        assertTrue(sink.publishes.isEmpty())
        val decoded = WidgetSnapshotJson.decodeFromString(WidgetSnapshot.serializer(), sink.signedOut.single())
        assertFalse(decoded.signedIn)
        assertTrue(decoded.chats.isEmpty())
        assertEquals(1, reloader.count)
        assertTrue(avatars.cleared)
    }

    @Test
    fun loadingDoesNotPublishButAccountMismatchClearsThePreviousSnapshot() = runTest {
        val sink = FakeSink()
        val reloader = FakeReloader()
        val avatars = FakeAvatars()
        harness(authState = AuthState.Loading, ownerId = null, sink = sink, reloader = reloader)
        assertTrue(sink.publishes.isEmpty())
        assertTrue(sink.signedOut.isEmpty())
        harness(
            authState = AuthState.SignedIn(AuthUser("other")), ownerId = "me",
            sink = sink, reloader = reloader, avatars = avatars,
        )

        assertTrue(sink.publishes.isEmpty())
        val cleared = WidgetSnapshotJson.decodeFromString(WidgetSnapshot.serializer(), sink.signedOut.single())
        assertFalse(cleared.signedIn)
        assertEquals(1, reloader.count)
        assertTrue(avatars.cleared)
    }

    @Test
    fun switchingAccountsWhileAvatarsLoadCannotPublishTheOldOwnersSnapshot() = runTest {
        val sink = FakeSink()
        val reloader = FakeReloader()
        val sessions = FakeSessions(AuthState.SignedIn(AuthUser("me")))
        val owner = FakeOwner("me")
        val avatars = FakeAvatars()
        val gate = CompletableDeferred<Unit>()
        avatars.loadGate = gate
        WidgetSnapshotPublisher(
            dataSources = EmptyDataSources,
            notifications = FakeNotificationRepository(flowOf(AppResult.Success(NotificationPreferences.Default))),
            themePreferences = FakeThemePreferences(ThemePreference.System),
            sessions = sessions,
            owner = owner,
            sink = sink,
            avatars = avatars,
            reloader = reloader,
            ioDispatcher = Dispatchers.Unconfined,
            clock = Clock.System,
            applicationScope = backgroundScope,
        )
        runCurrent()
        advanceTimeBy(250)
        runCurrent()
        assertTrue(sink.publishes.isEmpty(), "The old account's avatar read is still in flight")

        sessions.state.value = AuthState.SignedIn(AuthUser("other"))
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertTrue(sink.publishes.isEmpty(), "An old draft cannot race with the new account's widget")
        assertEquals(1, sink.signedOut.size)
        assertTrue(avatars.cleared)
        assertEquals(1, reloader.count)
        owner.current.value = "other"
        advanceTimeBy(250)
        runCurrent()
        assertEquals(1, sink.publishes.size)
        assertEquals(2, reloader.count)
    }

    @Test
    fun aFailedOldOwnerWriteIsNotRetriedIntoTheNewAccount() = runTest {
        val sink = FakeSink(failures = 1)
        val sessions = FakeSessions(AuthState.SignedIn(AuthUser("me")))
        val owner = FakeOwner("me")
        WidgetSnapshotPublisher(
            dataSources = EmptyDataSources,
            notifications = FakeNotificationRepository(flowOf(AppResult.Success(NotificationPreferences.Default))),
            themePreferences = FakeThemePreferences(ThemePreference.System),
            sessions = sessions,
            owner = owner,
            sink = sink,
            avatars = FakeAvatars(),
            reloader = FakeReloader(),
            ioDispatcher = Dispatchers.Unconfined,
            clock = Clock.System,
            applicationScope = backgroundScope,
        )
        runCurrent()
        advanceTimeBy(250)
        runCurrent()
        assertEquals(1, sink.attempts)
        sessions.state.value = AuthState.SignedIn(AuthUser("other"))
        runCurrent()
        assertEquals(1, sink.signedOut.size, "A failed write must not delay account revocation")
        advanceTimeBy(500)
        runCurrent()

        assertEquals(1, sink.attempts, "The stale data write must not be retried")
        assertTrue(sink.publishes.isEmpty())
        assertEquals(1, sink.signedOut.size)
    }

    @Test
    fun aPreferenceRepositoryThatNeverEmitsDoesNotBlockTheFirstPublish() = runTest {
        val sink = FakeSink()
        val reloader = FakeReloader()
        harness(
            authState = AuthState.SignedIn(AuthUser("me")),
            ownerId = "me",
            preferences = emptyFlow(),
            confirmed = null,
            sink = sink,
            reloader = reloader,
        )

        // K1: without `onStart` the `combine` would wait forever for observePreferences().
        assertEquals(1, sink.publishes.size)
        val decoded = WidgetSnapshotJson.decodeFromString(WidgetSnapshot.serializer(), sink.publishes.single())
        assertTrue(decoded.signedIn)
        assertFalse(decoded.showPreviews, "Unconfirmed defaults must not publish E2EE plaintext")
        assertEquals(1, reloader.count)
    }

    @Test
    fun aCachedOnPreferenceNeverOverridesAFreshServerOffAnswer() = runTest {
        val sink = FakeSink()
        harness(
            authState = AuthState.SignedIn(AuthUser("me")),
            ownerId = "me",
            preferences = flowOf(AppResult.Success(NotificationPreferences(previewEnabled = true))),
            confirmed = NotificationPreferences(previewEnabled = false),
            sink = sink,
        )
        val snapshot = WidgetSnapshotJson.decodeFromString(WidgetSnapshot.serializer(), sink.publishes.single())
        assertFalse(snapshot.showPreviews)
    }

    @Test
    fun connectionLossScrubsOpenPreviewsAndReconnectionRetriesConfirmation() = runTest {
        val sink = FakeSink()
        val online = MutableStateFlow(true)
        val network = object : NetworkMonitor {
            override val isOnline: StateFlow<Boolean> = online
        }
        WidgetSnapshotPublisher(
            dataSources = EmptyDataSources,
            notifications = FakeNotificationRepository(flowOf(AppResult.Success(NotificationPreferences.Default))),
            themePreferences = FakeThemePreferences(ThemePreference.System),
            sessions = FakeSessions(AuthState.SignedIn(AuthUser("me"))),
            owner = FakeOwner("me"),
            sink = sink,
            avatars = FakeAvatars(),
            reloader = FakeReloader(),
            ioDispatcher = Dispatchers.Unconfined,
            clock = Clock.System,
            applicationScope = backgroundScope,
            network = network,
        )
        runCurrent()
        advanceTimeBy(250)
        runCurrent()
        assertTrue(WidgetSnapshotJson.decodeFromString(WidgetSnapshot.serializer(), sink.publishes.last()).showPreviews)

        online.value = false
        runCurrent()
        advanceTimeBy(250)
        runCurrent()
        assertFalse(WidgetSnapshotJson.decodeFromString(WidgetSnapshot.serializer(), sink.publishes.last()).showPreviews)

        online.value = true
        runCurrent()
        advanceTimeBy(250)
        runCurrent()
        assertTrue(WidgetSnapshotJson.decodeFromString(WidgetSnapshot.serializer(), sink.publishes.last()).showPreviews)
        assertEquals(3, sink.publishes.size)
    }

    @Test
    fun disabledPreviewsAndDarkThemeReachTheSnapshot() = runTest {
        val sink = FakeSink()
        harness(
            authState = AuthState.SignedIn(AuthUser("me")),
            ownerId = "me",
            preferences = flowOf(AppResult.Success(NotificationPreferences(previewEnabled = false))),
            theme = ThemePreference.Dark,
            sink = sink,
        )

        val decoded = WidgetSnapshotJson.decodeFromString(WidgetSnapshot.serializer(), sink.publishes.single())
        assertFalse(decoded.showPreviews)
        assertEquals(true, decoded.darkTheme)
    }

    @Test
    fun followingTheSystemLeavesDarkThemeNull() = runTest {
        val sink = FakeSink()
        harness(
            authState = AuthState.SignedIn(AuthUser("me")),
            ownerId = "me",
            theme = ThemePreference.System,
            sink = sink,
        )

        val decoded = WidgetSnapshotJson.decodeFromString(WidgetSnapshot.serializer(), sink.publishes.single())
        assertNull(decoded.darkTheme)
    }

    @Test
    fun aFailedWriteIsRetriedAndTheWidgetsOnlyReloadAfterSuccess() = runTest {
        val sink = FakeSink(failures = 1)
        val reloader = FakeReloader()
        harness(
            authState = AuthState.SignedIn(AuthUser("me")),
            ownerId = "me",
            sink = sink,
            reloader = reloader,
        )

        assertEquals(2, sink.attempts)
        assertEquals(1, sink.publishes.size)
        assertEquals(1, reloader.count)
    }

    private fun TestScope.harness(
        authState: AuthState,
        ownerId: String?,
        preferences: Flow<AppResult<NotificationPreferences, NotificationError>> =
            flowOf(AppResult.Success(NotificationPreferences.Default)),
        theme: ThemePreference = ThemePreference.System,
        confirmed: NotificationPreferences? = NotificationPreferences.Default,
        sink: FakeSink = FakeSink(),
        reloader: FakeReloader = FakeReloader(),
        avatars: FakeAvatars = FakeAvatars(),
    ) {
        WidgetSnapshotPublisher(
            dataSources = EmptyDataSources,
            notifications = FakeNotificationRepository(preferences, confirmed),
            themePreferences = FakeThemePreferences(theme),
            sessions = FakeSessions(authState),
            owner = FakeOwner(ownerId),
            sink = sink,
            avatars = avatars,
            reloader = reloader,
            ioDispatcher = Dispatchers.Unconfined,
            clock = Clock.System,
            applicationScope = backgroundScope,
        )
        // backgroundScope work is intentionally skipped by advanceUntilIdle. Drive the publisher's
        // debounce and the first retry explicitly so every assertion observes a completed write.
        runCurrent()
        advanceTimeBy(250)
        runCurrent()
        advanceTimeBy(500)
        runCurrent()
    }

    private object EmptyDataSources : WidgetDataSources {
        override fun conversations(): Flow<List<ConversationEntity>> = flowOf(emptyList())
        override fun recentMessages(viewerId: String, perChat: Int, limit: Int): Flow<List<MessageEntity>> =
            flowOf(emptyList())
    }

    private class FakeSessions(initial: AuthState) : SessionRepository {
        val state = MutableStateFlow(initial)
        override val authState: StateFlow<AuthState> = state
        override suspend fun signOut(): AppResult<Unit, AuthError> = AppResult.Success(Unit)
        override suspend fun sendReauthenticationCode(): AppResult<Unit, AuthError> = AppResult.Success(Unit)
    }

    private class FakeOwner(
        initial: String?,
        override val work: OwnerWork = OwnerWork.None,
    ) : LocalDataOwner {
        val current = MutableStateFlow(initial)
        override val userId: StateFlow<String?> = current
    }

    /** Records what the publisher registers, so the wiring P01-028 depends on is observed rather than assumed. */
    private class RecordingWork : OwnerWork {

        var registrations = 0
        val started = mutableListOf<Job>()

        override fun track(job: Job) = Unit

        override fun trackRestartable(work: RestartableWork) {
            registrations += 1
            started += work.start()
        }
    }

    @Test
    fun thePublisherRegistersRestartableWorkSoAnEraseCanStopAndRestartIt() = runTest {
        // P01-028: the collector is registered as restartable work, which is what lets an erase stop it and start it again for the next owner. Without this the
        // registry would have nothing to cancel and the widget would keep publishing through a delete.
        val work = RecordingWork()
        val sink = FakeSink()
        WidgetSnapshotPublisher(
            dataSources = EmptyDataSources,
            notifications = FakeNotificationRepository(flowOf(AppResult.Success(NotificationPreferences.Default))),
            themePreferences = FakeThemePreferences(ThemePreference.System),
            sessions = FakeSessions(AuthState.SignedIn(AuthUser("me"))),
            owner = FakeOwner("me", work = work),
            sink = sink,
            avatars = FakeAvatars(),
            reloader = FakeReloader(),
            ioDispatcher = Dispatchers.Unconfined,
            clock = Clock.System,
            applicationScope = backgroundScope,
        )
        runCurrent()

        assertEquals(1, work.registrations, "the publisher registered ${work.registrations} restartable jobs")
        assertTrue(work.started.single().isActive, "the registered work was not started")
    }

    private class FakeThemePreferences(initial: ThemePreference) : ThemePreferencesRepository {
        override val themePreference: StateFlow<ThemePreference> = MutableStateFlow(initial)
        override suspend fun setThemePreference(theme: ThemePreference) = Unit
    }

    private class FakeNotificationRepository(
        private val flow: Flow<AppResult<NotificationPreferences, NotificationError>>,
        private val confirmed: NotificationPreferences? = NotificationPreferences.Default,
    ) : NotificationRepository {
        override fun observePreferences(): Flow<AppResult<NotificationPreferences, NotificationError>> = flow
        override suspend fun confirmedPreferences(): NotificationPreferences? = confirmed
        override suspend fun updatePreferences(
            preferences: NotificationPreferences,
        ): AppResult<Unit, NotificationError> = AppResult.Success(Unit)

        override suspend fun setConversationMuted(
            conversationId: ConversationId,
            mutedUntil: Instant?,
        ): AppResult<Unit, ConversationError> = AppResult.Success(Unit)
    }

    private class FakeAvatars : WidgetAvatarProvider {
        var cleared = false
        var loadGate: CompletableDeferred<Unit>? = null
        override suspend fun load(refs: Set<WidgetAvatarRef>): Map<String, String> {
            loadGate?.await()
            return emptyMap()
        }
        override suspend fun clear() { cleared = true }
    }

    private class FakeReloader : WidgetReloader {
        var count = 0
        override fun reload() { count++ }
    }

    private class FakeSink(private val failures: Int = 0) : WidgetSnapshotSink {
        val publishes = mutableListOf<String>()
        val signedOut = mutableListOf<String>()
        var attempts = 0

        override suspend fun publish(snapshotJson: String, avatars: Map<String, String>) {
            attempts++
            if (attempts <= failures) error("Disk write failed")
            publishes += snapshotJson
        }

        override suspend fun publishSignedOut(signedOutJson: String) {
            signedOut += signedOutJson
        }
    }
}
