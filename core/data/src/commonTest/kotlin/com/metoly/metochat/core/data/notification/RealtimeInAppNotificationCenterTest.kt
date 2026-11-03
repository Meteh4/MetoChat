@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.data.fake.FakeConversationRemote
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.data.fake.NoGroupRemote
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import com.metoly.metochat.core.domain.notification.PushMessaging
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.notification.InAppNotification
import com.metoly.metochat.core.model.notification.NotificationError
import com.metoly.metochat.core.model.notification.NotificationPreferences
import com.metoly.metochat.core.model.notification.PushPermission
import com.metoly.metochat.core.model.notification.PushPlatform
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import com.metoly.metochat.core.network.conversation.dto.ConversationCursorDto
import com.metoly.metochat.core.network.conversation.dto.ConversationParticipantDto
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import com.metoly.metochat.core.network.group.GroupRemoteDataSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** The relay supplies only a candidate. An announcement uses the list's native MLS opener. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class RealtimeInAppNotificationCenterTest {
    private val now = Clock.System.now()

    @Test
    fun incomingGroupAndDirectMessagesAreAnnouncedFromNativeHistoryWhileForeground() = runTest {
        val fixture = Fixture(now)
        val openedIds = mutableMapOf("direct" to "native-d1", "group" to "native-g1")
        val center = fixture.center(this) { row ->
            row.copy(
                lastMessage = LastMessagePreview(
                    id = MessageId(openedIds.getValue(row.id.value)),
                    senderId = UserId(PEER),
                    kind = MessageKind.Text,
                    text = "authenticated message",
                    sentAt = now,
                ),
                title = if (row.kind == ConversationKind.Group) "Authenticated group" else row.title,
            )
        }
        val announcements = mutableListOf<InAppNotification>()
        backgroundScope.launch { center.observeNotifications().collect { announcements += it } }
        runCurrent() // The first snapshot only sets the baseline.
        assertTrue(announcements.isEmpty())

        openedIds["direct"] = "native-d2"
        openedIds["group"] = "native-g2"
        fixture.signals.emit(Unit)
        runCurrent()

        assertEquals(setOf("native-d2", "native-g2"), announcements.map { it.id }.toSet())
        assertTrue(announcements.all { it.text == "authenticated message" })
        assertEquals("Authenticated group", announcements.single { it.isGroup }.groupTitle)
        assertEquals(listOf(30, 30), fixture.directLimits)
        assertEquals(listOf(30, 30), fixture.groupLimits)
    }

    @Test
    fun aLockedMlsPreviewCannotShowTheRelaysBodyOrTitle() = runTest {
        val fixture = Fixture(now)
        val center = fixture.center(this) { row ->
            row.copy(lastMessage = null, title = null)
        }
        val snapshot = center.snapshotFor(ME)!!
        assertEquals(2, snapshot.size)
        assertTrue(snapshot.all { it.lastMessage == null })
        assertNull(snapshot.single { it.kind == ConversationKind.Group }.title)
        assertTrue(InAppNotificationDecider().decide(
            snapshot, ME, null, NotificationPreferences.Default, now,
        ).isEmpty())
    }

    @Test
    fun oneUnreadableChatOrOneFailingListDoesNotSilenceTheOthers() = runTest {
        val fixture = Fixture(now)
        val center = fixture.center(this) { row ->
            if (row.kind == ConversationKind.Group) error("Locked MLS group")
            row.copy(lastMessage = LastMessagePreview(MessageId("native-d2"), UserId(PEER),
                MessageKind.Text, "opened", now))
        }
        assertEquals(listOf("direct"), center.snapshotFor(ME)!!.map { it.id.value })

        fixture.failDirects = true
        val groupOnly = fixture.center(this) { row -> row.copy(lastMessage = null, title = null) }
        assertEquals(listOf("group"), groupOnly.snapshotFor(ME)!!.map { it.id.value })
        fixture.failGroups = true
        assertNull(groupOnly.snapshotFor(ME)) // Neither list may erase the existing baseline.
    }

    @Test
    fun staleServerActivityDoesNotCatchUpOldNativeChatsOnEverySignal() = runTest {
        val fixture = Fixture(now)
        fixture.staleDirect = true
        val opened = mutableListOf<String>()
        val center = fixture.center(this) { row ->
            opened += row.id.value
            row.copy(lastMessage = null)
        }
        assertEquals(listOf("group"), center.snapshotFor(ME)!!.map { it.id.value })
        assertEquals(listOf("group"), opened)
    }

    @Test
    fun switchingAccountDuringNativeOpenDropsTheEntireSnapshot() = runTest {
        val fixture = Fixture(now)
        val center = fixture.center(this) { row ->
            fixture.owner.userId.value = "another-account"
            row
        }
        assertNull(center.snapshotFor(ME))
    }

    private class Fixture(private val now: Instant) {
        val owner = FakeLocalDataOwner(ME)
        val signals = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val directLimits = mutableListOf<Int>()
        val groupLimits = mutableListOf<Int>()
        var failDirects = false
        var failGroups = false
        var staleDirect = false

        private val directs = object : ConversationRemoteDataSource by FakeConversationRemote() {
            override suspend fun fetchMyConversations(
                before: ConversationCursorDto?, limit: Int, archived: Boolean,
            ): List<ConversationPreviewDto> {
                directLimits += limit
                if (failDirects) error("Direct RPC unavailable")
                val direct = row("direct", "direct")
                return listOf(
                    if (staleDirect) direct.copy(
                        createdAt = now - 3.minutes,
                        lastMessageAt = now - 3.minutes,
                    ) else direct,
                )
            }
            override fun conversationChanges(userId: String, conversationId: String?): Flow<Unit> = signals
        }
        private val groups = object : GroupRemoteDataSource by NoGroupRemote() {
            override suspend fun fetchMyGroups(before: ConversationCursorDto?, limit: Int): List<ConversationPreviewDto> {
                groupLimits += limit
                if (failGroups) error("Group RPC unavailable")
                return listOf(row("group", "group"))
            }
        }
        private val live = object : LiveUpdatesRepository {
            override val isAppInForeground = MutableStateFlow(true)
            override fun setAppInForeground(isInForeground: Boolean) {
                this.isAppInForeground.value = isInForeground
            }
        }
        private val preferences = object : NotificationRepository {
            override fun observePreferences(): Flow<AppResult<NotificationPreferences, NotificationError>> =
                flowOf(AppResult.Success(NotificationPreferences.Default))
            override suspend fun updatePreferences(preferences: NotificationPreferences): EmptyResult<NotificationError> =
                AppResult.Success(Unit)
            override suspend fun setConversationMuted(
                conversationId: ConversationId, mutedUntil: Instant?,
            ): EmptyResult<ConversationError> = AppResult.Success(Unit)
        }
        private val push = object : PushMessaging {
            override val isSupported = true
            override val platform = PushPlatform.Android
            override fun observePermission(): Flow<PushPermission> = emptyFlow()
            override fun observeTarget(): Flow<String?> = emptyFlow()
            override suspend fun requestRegistration() = Unit
        }

        fun center(
            scope: TestScope,
            open: suspend (ConversationPreview) -> ConversationPreview,
        ): RealtimeInAppNotificationCenter = RealtimeInAppNotificationCenter(
            remote = directs,
            groups = groups,
            owner = owner,
            network = FakeNetworkMonitor(),
            liveUpdates = live,
            preferences = preferences,
            decider = InAppNotificationDecider(),
            openPreview = open,
            clock = Clock.System,
            messaging = push,
            applicationScope = scope.backgroundScope,
        )

        private fun row(id: String, kind: String): ConversationPreviewDto = ConversationPreviewDto(
            conversationId = id,
            createdAt = now,
            lastMessageAt = now,
            peerId = if (kind == "direct") PEER else null,
            peerUsername = if (kind == "direct") "peer" else null,
            lastMessageId = "relay-id",
            lastMessageSenderId = PEER,
            lastMessageKind = "text",
            lastMessageBody = "untrusted relay body",
            lastMessageCreatedAt = now,
            conversationKind = kind,
            conversationTitle = if (kind == "group") "untrusted relay title" else null,
            participants = if (kind == "group") listOf(
                ConversationParticipantDto(userId = ME, username = "me", role = "admin"),
                ConversationParticipantDto(userId = PEER, username = "peer", role = "member"),
            ) else emptyList(),
        )
    }

    private companion object {
        const val ME = "user-me"
        const val PEER = "user-peer"
    }
}
