@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.e2ee.MlsRoutingGate
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMlsRoutingRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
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
import com.metoly.metochat.core.model.widget.WidgetContentKind
import kotlinx.coroutines.CompletableDeferred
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
            sink = sink,
            reloader = reloader,
        )

        // K1: without `onStart` the `combine` would wait forever for observePreferences().
        assertEquals(1, sink.publishes.size)
        val decoded = WidgetSnapshotJson.decodeFromString(WidgetSnapshot.serializer(), sink.publishes.single())
        assertTrue(decoded.signedIn)
        assertTrue(decoded.showPreviews)
        assertEquals(1, reloader.count)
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
    fun accountSwitchDuringNativeWidgetReadCannotPublishTheOldOwner() = runTest {
        val sink = FakeSink()
        val sessions = FakeSessions(AuthState.SignedIn(AuthUser("me")))
        val owner = FakeOwner("me")
        val gate = CompletableDeferred<Unit>()
        val metadata = object : MlsWidgetMetadataSource {
            override suspend fun recent(ownerId: String, conversationIds: List<String>, perChat: Int): List<MlsWidgetHistory> {
                gate.await()
                return listOf(MlsWidgetHistory("old-owner", null, emptyList()))
            }
        }
        WidgetSnapshotPublisher(
            dataSources = EmptyDataSources,
            notifications = FakeNotificationRepository(flowOf(AppResult.Success(NotificationPreferences.Default))),
            themePreferences = FakeThemePreferences(ThemePreference.System),
            sessions = sessions, owner = owner, sink = sink,
            avatars = FakeAvatars(), reloader = FakeReloader(),
            ioDispatcher = Dispatchers.Unconfined, clock = Clock.System,
            applicationScope = backgroundScope, mlsMetadata = metadata,
        )
        runCurrent()
        advanceTimeBy(250)
        runCurrent()
        assertTrue(sink.publishes.isEmpty())
        sessions.state.value = AuthState.SignedIn(AuthUser("other"))
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertTrue(sink.publishes.isEmpty())
        assertEquals(1, sink.signedOut.size)
    }

    @Test
    fun signedInPublisherAddsNativeMetadataWithoutWritingAnMlsBody() = runTest {
        val sink = FakeSink()
        val chat = ConversationEntity(
            id = "c1", lastActivityMicros = 1_700_000_000_000_000,
            peerId = "peer", peerUsername = "peer", peerDisplayName = "Peer", peerAvatarUrl = null,
            peerLastReadMicros = null, unreadCount = 1,
            lastMessageId = null, lastMessageSenderId = null, lastMessageKind = null,
            lastMessageText = null, lastMessageSentMicros = null, lastMessageAttachmentCount = 0,
            lastMessageFileName = null, lastMessageDurationMillis = null,
        )
        val dataSources = object : WidgetDataSources {
            override fun conversations(): Flow<List<ConversationEntity>> = flowOf(listOf(chat))
            override fun recentMessages(viewerId: String, perChat: Int, limit: Int): Flow<List<MessageEntity>> =
                flowOf(emptyList())
        }
        val metadata = object : MlsWidgetMetadataSource {
            override suspend fun recent(ownerId: String, conversationIds: List<String>, perChat: Int): List<MlsWidgetHistory> {
                assertEquals("me", ownerId)
                assertEquals(listOf("c1"), conversationIds)
                val item = MlsWidgetMessage("native-id", "c1", "peer", 1_700_000_000_000L)
                return listOf(MlsWidgetHistory("c1", item, listOf(item)))
            }
        }
        harness(AuthState.SignedIn(AuthUser("me")), "me", sink = sink,
            dataSources = dataSources, mlsMetadata = metadata)
        val snapshot = WidgetSnapshotJson.decodeFromString(WidgetSnapshot.serializer(), sink.publishes.single())
        assertEquals(WidgetContentKind.Encrypted, snapshot.chats.single().subtitleKind)
        assertEquals("native-id", snapshot.messages.single().messageId)
        assertNull(snapshot.messages.single().text)
        assertEquals(1, snapshot.unreadTotal)
    }

    @Test
    fun missingLocalGroupIsNotPermissionToUseCachedMlsTitleOrPreview() = runTest {
        val sink = FakeSink()
        val remote = FakeMlsRoutingRemoteDataSource().apply { protectedConversations += "c1" }
        harness(AuthState.SignedIn(AuthUser("me")), "me", sink = sink,
            dataSources = cachedWidgetChats(),
            mlsRouting = MlsRoutingGate(remote, FakeLocalDataOwner("me")),
            network = FakeNetworkMonitor(true))
        val snapshot = WidgetSnapshotJson.decodeFromString(WidgetSnapshot.serializer(), sink.publishes.single())
        val protected = snapshot.chats.first { it.conversationId == "c1" }
        assertEquals("Group", protected.title)
        assertNull(protected.subtitle)
        assertNull(protected.avatarFileName)
        assertEquals("allowed legacy text", snapshot.chats.first { it.conversationId == "c2" }.subtitle)
        assertFalse("old group title" in sink.publishes.single())
        assertFalse("stale group body" in sink.publishes.single())
        assertFalse("old-group-photo" in sink.publishes.single())
        assertEquals(listOf(listOf("c1", "c2")), remote.batchRequests)
    }

    @Test
    fun failedNativeMetadataSourceCannotRestoreOldRoomMessagesEvenWithLegacyRouting() = runTest {
        val sink = FakeSink()
        val remote = FakeMlsRoutingRemoteDataSource()
        val brokenVault = object : MlsWidgetMetadataSource {
            override suspend fun recent(ownerId: String, conversationIds: List<String>, perChat: Int): List<MlsWidgetHistory> =
                error("native vault unavailable")
        }
        harness(AuthState.SignedIn(AuthUser("me")), "me", sink = sink,
            dataSources = cachedWidgetChats(), mlsMetadata = brokenVault,
            mlsRouting = MlsRoutingGate(remote, FakeLocalDataOwner("me")), network = FakeNetworkMonitor(true))
        assertEquals(1, sink.publishes.size)
        assertEquals("Group", WidgetSnapshotJson.decodeFromString(WidgetSnapshot.serializer(),
            sink.publishes.single()).chats.first().title)
        assertFalse("stale group body" in sink.publishes.single())
        assertFalse("allowed legacy text" in sink.publishes.single())
    }

    @Test
    fun stalledRoutingBatchPublishesGenericRowsInsteadOfKeepingOldWidgetSnapshot() = runTest {
        val sink = FakeSink()
        val remote = FakeMlsRoutingRemoteDataSource().apply { batchGate = CompletableDeferred<Unit>() }
        harness(AuthState.SignedIn(AuthUser("me")), "me", sink = sink,
            dataSources = cachedWidgetChats(),
            mlsRouting = MlsRoutingGate(remote, FakeLocalDataOwner("me")), network = FakeNetworkMonitor(true))
        assertTrue(sink.publishes.isEmpty())
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(1, sink.publishes.size)
        assertFalse("stale group body" in sink.publishes.single())
        assertFalse("allowed legacy text" in sink.publishes.single())
    }

    @Test
    fun stalledNativeSourcePublishesGenericRowsAfterTimeout() = runTest {
        val sink = FakeSink()
        val block = CompletableDeferred<Unit>()
        val stalledVault = object : MlsWidgetMetadataSource {
            override suspend fun recent(ownerId: String, conversationIds: List<String>, perChat: Int): List<MlsWidgetHistory> {
                block.await()
                return emptyList()
            }
        }
        harness(AuthState.SignedIn(AuthUser("me")), "me", sink = sink,
            dataSources = cachedWidgetChats(), mlsMetadata = stalledVault,
            mlsRouting = MlsRoutingGate(FakeMlsRoutingRemoteDataSource(), FakeLocalDataOwner("me")),
            network = FakeNetworkMonitor(true))
        assertTrue(sink.publishes.isEmpty())
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(1, sink.publishes.size)
        assertFalse("stale group body" in sink.publishes.single())
        assertFalse("allowed legacy text" in sink.publishes.single())
    }

    @Test
    fun offlineAndFailedBatchHideOldContentUntilConnectionReturnsWithAFullAnswer() = runTest {
        val sink = FakeSink()
        val remote = FakeMlsRoutingRemoteDataSource().apply { failure = IllegalStateException("offline") }
        val network = FakeNetworkMonitor(false)
        harness(AuthState.SignedIn(AuthUser("me")), "me", sink = sink,
            dataSources = cachedWidgetChats(),
            mlsRouting = MlsRoutingGate(remote, FakeLocalDataOwner("me")), network = network)
        assertTrue(remote.batchRequests.isEmpty(), "offline widget must not start an RPC")
        assertFalse("stale group body" in sink.publishes.last())
        assertFalse("allowed legacy text" in sink.publishes.last())

        network.isOnline.value = true
        runCurrent()
        advanceTimeBy(250)
        runCurrent()
        assertEquals(1, remote.batchRequests.size)
        assertFalse("stale group body" in sink.publishes.last(), "a failed RPC is not a legacy answer")

        remote.failure = null
        network.isOnline.value = false
        runCurrent()
        advanceTimeBy(250)
        runCurrent()
        network.isOnline.value = true
        runCurrent()
        advanceTimeBy(250)
        runCurrent()
        assertEquals(2, remote.batchRequests.size)
        assertTrue("allowed legacy text" in sink.publishes.last())
        assertTrue("stale group body" in sink.publishes.last(),
            "only an explicit legacy answer may preserve an actual legacy Room snapshot")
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
        sink: FakeSink = FakeSink(),
        reloader: FakeReloader = FakeReloader(),
        avatars: FakeAvatars = FakeAvatars(),
        dataSources: WidgetDataSources = EmptyDataSources,
        mlsMetadata: MlsWidgetMetadataSource? = null,
        mlsRouting: MlsRoutingGate? = null,
        network: NetworkMonitor? = null,
    ) {
        WidgetSnapshotPublisher(
            dataSources = dataSources,
            notifications = FakeNotificationRepository(preferences),
            themePreferences = FakeThemePreferences(theme),
            sessions = FakeSessions(authState),
            owner = FakeOwner(ownerId),
            sink = sink,
            avatars = avatars,
            reloader = reloader,
            ioDispatcher = Dispatchers.Unconfined,
            clock = Clock.System,
            applicationScope = backgroundScope,
            mlsMetadata = mlsMetadata,
            mlsRouting = mlsRouting,
            network = network,
        )
        // backgroundScope work is intentionally skipped by advanceUntilIdle. Drive the publisher's
        // debounce and the first retry explicitly so every assertion observes a completed write.
        runCurrent()
        advanceTimeBy(250)
        runCurrent()
        advanceTimeBy(500)
        runCurrent()
    }

    private fun cachedWidgetChats(): WidgetDataSources {
        val group = ConversationEntity(
            id = "c1", lastActivityMicros = 1_700_000_000_000_000,
            peerId = null, peerUsername = null, peerDisplayName = null, peerAvatarUrl = null,
            peerLastReadMicros = null, unreadCount = 1,
            lastMessageId = "m1", lastMessageSenderId = "peer", lastMessageKind = "text",
            lastMessageText = "stale group body", lastMessageSentMicros = 1_700_000_000_000_000,
            lastMessageAttachmentCount = 0, lastMessageFileName = null, lastMessageDurationMillis = null,
            kind = "group", title = "old group title", groupPhotoPath = "groups/old-group-photo.jpg",
        )
        val legacy = group.copy(
            id = "c2", kind = "direct", title = null, groupPhotoPath = null,
            peerId = "peer", peerUsername = "peer", peerDisplayName = "Peer",
            lastMessageText = "allowed legacy text",
        )
        return object : WidgetDataSources {
            override fun conversations(): Flow<List<ConversationEntity>> = flowOf(listOf(group, legacy))
            override fun recentMessages(viewerId: String, perChat: Int, limit: Int): Flow<List<MessageEntity>> =
                flowOf(emptyList())
        }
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

    private class FakeOwner(initial: String?) : LocalDataOwner {
        val current = MutableStateFlow(initial)
        override val userId: StateFlow<String?> = current
    }

    private class FakeThemePreferences(initial: ThemePreference) : ThemePreferencesRepository {
        override val themePreference: StateFlow<ThemePreference> = MutableStateFlow(initial)
        override suspend fun setThemePreference(theme: ThemePreference) = Unit
    }

    private class FakeNotificationRepository(
        private val flow: Flow<AppResult<NotificationPreferences, NotificationError>>,
    ) : NotificationRepository {
        override fun observePreferences(): Flow<AppResult<NotificationPreferences, NotificationError>> = flow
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
