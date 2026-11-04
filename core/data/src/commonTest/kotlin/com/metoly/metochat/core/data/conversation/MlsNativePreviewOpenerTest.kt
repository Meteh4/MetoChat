@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.conversation

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.e2ee.FakeMlsApplicationRemote
import com.metoly.metochat.core.data.e2ee.FakeMlsApplicationStore
import com.metoly.metochat.core.data.e2ee.MlsGroupPhotoInline
import com.metoly.metochat.core.data.e2ee.MlsPollContent
import com.metoly.metochat.core.data.e2ee.MlsRoutingGate
import com.metoly.metochat.core.data.fake.FakeConversationDao
import com.metoly.metochat.core.data.fake.FakeDeviceKeyRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.data.fake.FakeMlsRoutingRemoteDataSource
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import io.github.yuroyami.imagekodec.ImageKodec
import io.github.yuroyami.imagekodec.KiteBitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

/** The native fixture models orchestration only, not OpenMLS cryptographic correctness. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class MlsNativePreviewOpenerTest {
    private val me = "11111111-1111-1111-1111-111111111111"
    private val peer = "22222222-2222-2222-2222-222222222222"
    private val other = "44444444-4444-4444-4444-444444444444"
    private val chat = "33333333-3333-3333-3333-333333333333"
    private val client = "55555555-5555-5555-5555-555555555555"
    private val id = "66666666-6666-6666-6666-666666666666"
    private val date = Instant.parse("2026-12-08T14:00:00Z")
    private val owner = FakeLocalDataOwner(me)
    private val network = FakeNetworkMonitor(isOnline = true)
    private val native = FakeMlsApplicationStore(me, "my-phone", "group-id")
    private val remote = FakeMlsApplicationRemote(me, "group-id")
    private val routingRemote = FakeMlsRoutingRemoteDataSource()
    private val routing = MlsRoutingGate(routingRemote, owner)

    private fun TestScope.opener(catchUp: (suspend (String) -> Unit)? = null): MlsNativePreviewOpener {
        val keyStore = E2eeKeyManager(
            crypto = CryptoPlatform(), deviceKeys = FakeDeviceKeyRemoteDataSource(),
            conversationOf = FakeConversationDao()::get, metadata = FakeMetadataDao(),
            owner = owner, applicationScope = backgroundScope,
        )
        return MlsNativePreviewOpener(native, owner,
            SealedPreviewOpener(CryptoPlatform(), keyStore, owner), network, routing, catchUp)
    }

    private fun preview(
        kind: ConversationKind = ConversationKind.Direct,
        peerId: String = peer,
    ): ConversationPreview = ConversationPreview(
        id = ConversationId(chat),
        peer = if (kind == ConversationKind.Direct) UserProfile(UserId(peerId), "peer") else null,
        kind = kind,
        title = if (kind == ConversationKind.Group) "My group" else null,
        lastActivityAt = date,
        participants = if (kind == ConversationKind.Group) listOf(
            ConversationParticipant(UserProfile(UserId(me), "me"), ConversationRole.Admin),
            ConversationParticipant(UserProfile(UserId(peer), "peer"), ConversationRole.Member),
        ) else emptyList(),
        lastMessage = LastMessagePreview(MessageId("legacy-id"), UserId(peer), MessageKind.Text,
            "stale server body", date),
        unreadCount = 1,
    )

    private suspend fun completed(content: MessageContent = MessageContent.Text("Opened only locally\nsecond line"),
                                  sender: String = peer, boundConversation: String = chat,
                                  senderWasGroupAdmin: Boolean = false) {
        val row = remote.row(id, client, chat, sender, createdAt = date,
            senderWasGroupAdmin = senderWasGroupAdmin)
        native.incomingContent[id] = SealedContent.encodeMls(content,
            SealedContent.Context(boundConversation, client))
        native.stage(me, row)
        native.complete(me, row)
    }

    private fun photo(): String = requireNotNull(MlsGroupPhotoInline.normalize(
        ImageKodec.encodePng(KiteBitmap(24, 24, IntArray(24 * 24) { 0xFF3276BA.toInt() })),
    ))

    @Test
    fun authenticatedPhotoIsOnlyInLivePreviewAndRemovalSupersedesIt() = runTest {
        val png = photo()
        completed(MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.PhotoChanged, "", "", newPhoto = png,
        )), senderWasGroupAdmin = true)
        network.isOnline.value = false
        val source = preview(ConversationKind.Group).copy(
            title = "Untrusted server name", groupPhotoPath = "relay/old-photo.png",
            groupPhotoInline = "data:image/png;base64,untrusted",
        )
        val opened = opener().open(source)
        assertEquals(MlsGroupPhotoInline.dataUri(png), opened.groupPhotoInline)
        assertNull(opened.groupPhotoPath)
        assertEquals("relay/old-photo.png", source.groupPhotoPath)
        val removalId = "77777777-7777-7777-7777-777777777777"
        val removalClient = "88888888-8888-8888-8888-888888888888"
        val removal = remote.row(removalId, removalClient, chat, peer,
            createdAt = Instant.fromEpochSeconds(date.epochSeconds + 1), senderWasGroupAdmin = true)
        native.incomingContent[removalId] = SealedContent.encodeMls(MessageContent.System(
            GroupMembershipEvent(GroupMembershipEvent.Kind.PhotoChanged, "", "", newPhoto = null),
        ), SealedContent.Context(chat, removalClient))
        native.stage(me, removal)
        native.complete(me, removal)
        assertNull(opener().open(source).groupPhotoInline)
        native.hideForMe(me, chat, listOf(removalId))
        assertEquals(MlsGroupPhotoInline.dataUri(png), opener().open(source).groupPhotoInline)
        native.hideForMe(me, chat, listOf(id))
        assertNull(opener().open(source).groupPhotoInline)
    }

    @Test
    fun newerNonAdminPhotoCannotReplaceAnOlderAuthenticatedPhoto() = runTest {
        val png = photo()
        completed(MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.PhotoChanged, "", "", newPhoto = png,
        )), senderWasGroupAdmin = true)
        val forgeryId = "77777777-7777-7777-7777-777777777777"
        val forgeryClient = "88888888-8888-8888-8888-888888888888"
        val forged = remote.row(forgeryId, forgeryClient, chat, peer,
            createdAt = Instant.fromEpochSeconds(date.epochSeconds + 1), senderWasGroupAdmin = false)
        native.incomingContent[forgeryId] = SealedContent.encodeMls(MessageContent.System(
            GroupMembershipEvent(GroupMembershipEvent.Kind.PhotoChanged, "", "", newPhoto = photo()),
        ), SealedContent.Context(chat, forgeryClient))
        native.stage(me, forged)
        native.complete(me, forged)
        network.isOnline.value = false
        assertEquals(MlsGroupPhotoInline.dataUri(png), opener().open(preview(ConversationKind.Group)).groupPhotoInline)
    }

    @Test
    fun photoBeforeFiveHundredNewerMessagesIsStillFoundFromNativeHistory() = runTest {
        val png = photo()
        completed(MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.PhotoChanged, "", "", newPhoto = png,
        )), senderWasGroupAdmin = true)
        repeat(501) { n ->
            val suffix = (n + 1).toString().padStart(12, '0')
            val messageId = "77777777-7777-4777-8777-$suffix"
            val clientId = "88888888-8888-4888-8888-$suffix"
            val row = remote.row(messageId, clientId, chat, peer,
                createdAt = Instant.fromEpochSeconds(date.epochSeconds + n + 1))
            native.incomingContent[messageId] = SealedContent.encodeMls(
                MessageContent.Text("newer"), SealedContent.Context(chat, clientId))
            native.stage(me, row)
            native.complete(me, row)
        }
        network.isOnline.value = false
        assertEquals(MlsGroupPhotoInline.dataUri(png), opener().open(preview(ConversationKind.Group)).groupPhotoInline)
    }

    @Test
    fun openedNativeTextOverridesUntrustedLegacyPreviewWithoutTouchingRoom() = runTest {
        completed()
        network.isOnline.value = false
        val opener = opener(catchUp = { error("Offline previews must not query the relay") })
        val source = preview()
        val result = opener.open(source)
        assertEquals(id, result.lastMessage?.id?.value)
        assertEquals(peer, result.lastMessage?.senderId?.value)
        assertEquals(MessageKind.Text, result.lastMessage?.kind)
        assertEquals("Opened only locally second line", result.lastMessage?.text)
        assertEquals("stale server body", source.lastMessage?.text)
        assertEquals(date, result.lastMessage?.sentAt)
    }

    @Test
    fun reactionEventDoesNotReplaceTheAuthenticatedLastMessage() = runTest {
        completed()
        val eventId = "77777777-7777-7777-7777-777777777777"
        val eventClient = "88888888-8888-8888-8888-888888888888"
        val event = remote.row(eventId, eventClient, chat, peer,
            createdAt = Instant.parse("2026-12-08T14:01:00Z"), deliveryOrder = 2)
        native.incomingContent[eventId] = SealedContent.encodeMls(
            MessageContent.Reaction(MessageId(id), "👍"), SealedContent.Context(chat, eventClient))
        native.stage(me, event)
        native.complete(me, event)
        network.isOnline.value = false
        val visible = opener().open(preview())
        assertEquals(id, visible.lastMessage?.id?.value)
        assertEquals("Opened only locally second line", visible.lastMessage?.text)
    }

    @Test
    fun aPollVoteDoesNotReplaceTheNativePollInTheConversationPreview() = runTest {
        val poll = requireNotNull(MlsPollContent.fromDraft(
            MessageDraft.Poll("Private question?", listOf("One", "Two"), false), client))
        completed(poll)
        val eventId = "77777777-7777-7777-7777-777777777777"
        val eventClient = "88888888-8888-8888-8888-888888888888"
        val event = remote.row(eventId, eventClient, chat, peer,
            createdAt = Instant.parse("2026-12-08T14:01:00Z"), deliveryOrder = 2)
        native.incomingContent[eventId] = SealedContent.encodeMls(
            MessageContent.PollVote(MessageId(id), listOf(poll.poll.options.first().id)),
            SealedContent.Context(chat, eventClient))
        native.stage(me, event)
        native.complete(me, event)
        network.isOnline.value = false
        val visible = opener().open(preview())
        assertEquals(id, visible.lastMessage?.id?.value)
        assertEquals(MessageKind.Poll, visible.lastMessage?.kind)
        assertEquals("", visible.lastMessage?.text)
        assertEquals(date, visible.lastMessage?.sentAt)
    }

    @Test
    fun inboxShowsLatestSealedEditOnTheOriginalMessageAndCanHideThatEventLocally() = runTest {
        completed()
        val eventId = "77777777-7777-7777-7777-777777777777"
        val eventClient = "88888888-8888-8888-8888-888888888888"
        val event = remote.row(eventId, eventClient, chat, peer,
            createdAt = Instant.parse("2026-12-08T14:03:00Z"), deliveryOrder = 2)
        native.incomingContent[eventId] = SealedContent.encodeMls(
            MessageContent.Edit(MessageId(id), "Updated only locally"),
            SealedContent.Context(chat, eventClient))
        native.stage(me, event)
        native.complete(me, event)
        network.isOnline.value = false
        val source = preview()
        val opened = opener().open(source)
        assertEquals(id, opened.lastMessage?.id?.value)
        assertEquals("Updated only locally", opened.lastMessage?.text)
        assertEquals(date, opened.lastMessage?.sentAt)
        assertEquals("stale server body", source.lastMessage?.text)
        native.hideForMe(me, chat, listOf(eventId))
        assertEquals("Opened only locally second line", opener().open(source).lastMessage?.text)
    }

    @Test
    fun inboxUsesTheOriginalIdAndDeletedKindAfterAnAuthenticatedRetraction() = runTest {
        completed()
        val eventId = "77777777-7777-7777-7777-777777777777"
        val eventClient = "88888888-8888-8888-8888-888888888888"
        val event = remote.row(eventId, eventClient, chat, peer,
            createdAt = Instant.parse("2026-12-08T14:01:00Z"), deliveryOrder = 2)
        native.incomingContent[eventId] = SealedContent.encodeMls(
            MessageContent.Retraction(MessageId(id)), SealedContent.Context(chat, eventClient))
        native.stage(me, event)
        native.complete(me, event)
        network.isOnline.value = false
        val opened = opener().open(preview())
        assertEquals(id, opened.lastMessage?.id?.value)
        assertEquals(MessageKind.Deleted, opened.lastMessage?.kind)
        assertEquals("", opened.lastMessage?.text)
        assertEquals(date, opened.lastMessage?.sentAt)
    }

    @Test
    fun localHideRemovesThePreviewWithoutResurrectingServerTextAndFindsTheNextVisibleRow() = runTest {
        completed()
        network.isOnline.value = false
        native.hideForMe(me, chat, listOf(id))
        assertNull(opener().open(preview()).lastMessage)
        val olderId = "66666666-6666-6666-6666-666666666665"
        val olderClient = "55555555-5555-5555-5555-555555555554"
        val older = remote.row(olderId, olderClient, chat, peer,
            createdAt = Instant.parse("2026-12-08T13:59:00Z"), deliveryOrder = 2)
        native.incomingContent[olderId] = SealedContent.encodeMls(
            MessageContent.Text("next visible native line"), SealedContent.Context(chat, olderClient))
        native.stage(me, older)
        native.complete(me, older)
        assertEquals(olderId, opener().open(preview()).lastMessage?.id?.value)
        assertEquals("next visible native line", opener().open(preview()).lastMessage?.text)
    }

    @Test
    fun failedCatchUpRetainsOnlyPreviouslyAuthenticatedGroupTitleAndPreview() = runTest {
        completed(MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.TitleChanged, "", "", "Private local title",
        )), senderWasGroupAdmin = true)
        val textId = "77777777-7777-7777-7777-777777777777"
        val textClient = "88888888-8888-8888-8888-888888888888"
        val text = remote.row(textId, textClient, chat, peer,
            createdAt = Instant.fromEpochSeconds(date.epochSeconds + 1), deliveryOrder = 2)
        native.incomingContent[textId] = SealedContent.encodeMls(
            MessageContent.Text("Completed protected message"), SealedContent.Context(chat, textClient))
        native.stage(me, text)
        native.complete(me, text)
        val source = preview(ConversationKind.Group).copy(title = "Untrusted server title",
            groupPhotoPath = "relay/untrusted.png")
        val opened = opener(catchUp = { error("relay unavailable") }).open(source)
        assertEquals("Private local title", opened.title)
        assertEquals("Completed protected message", opened.lastMessage?.text)
        assertNull(opened.groupPhotoPath)
        assertNull(opened.groupPhotoInline)
    }

    @Test
    fun failedPhotoScanCannotEraseIndependentlyAuthenticatedTitleOrLastMessage() = runTest {
        completed(MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.TitleChanged, "", "", "Protected title",
        )), senderWasGroupAdmin = true)
        val textId = "77777777-7777-7777-7777-777777777777"
        val textClient = "88888888-8888-8888-8888-888888888888"
        val text = remote.row(textId, textClient, chat, peer,
            createdAt = Instant.fromEpochSeconds(date.epochSeconds + 1), deliveryOrder = 2)
        native.incomingContent[textId] = SealedContent.encodeMls(
            MessageContent.Text("Protected message"), SealedContent.Context(chat, textClient))
        native.stage(me, text)
        native.complete(me, text)
        native.rejectHistoryReadNumber = 2 // The photo scan, after the verified preview/title.
        val source = preview(ConversationKind.Group).copy(title = "Untrusted title",
            groupPhotoPath = "relay/untrusted-photo.png")
        val opened = opener().open(source)
        assertEquals("Protected title", opened.title)
        assertEquals("Protected message", opened.lastMessage?.text)
        assertNull(opened.groupPhotoPath)
        assertNull(opened.groupPhotoInline)
    }

    @Test
    fun failedPreviewOrTitleIndexKeepsOnlyIndependentlyAuthenticatedContent() = runTest {
        completed(MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.TitleChanged, "", "", "Protected title",
        )), senderWasGroupAdmin = true)
        val source = preview(ConversationKind.Group).copy(title = "Untrusted title",
            groupPhotoPath = "relay/untrusted-photo.png")
        native.rejectHistoryReadNumber = 1 // Newest-message scan fails; title index still verifies.
        val titleOnly = opener().open(source)
        assertEquals("Protected title", titleOnly.title)
        assertNull(titleOnly.lastMessage)
        assertNull(titleOnly.groupPhotoPath)

        native.authenticatedRecordError = true // Title index refuses; newest message still opens.
        val messageOnly = opener().open(source)
        assertNull(messageOnly.title)
        assertEquals(id, messageOnly.lastMessage?.id?.value)
        assertNull(messageOnly.groupPhotoPath)
    }

    @Test
    fun failedCatchUpRetainsCompletedDirectMessageButNotServerPreview() = runTest {
        completed()
        assertEquals("Opened only locally second line",
            opener(catchUp = { error("relay unavailable") }).open(preview()).lastMessage?.text)
        native.hideForMe(me, chat, listOf(id))
        assertNull(opener(catchUp = { error("relay unavailable") }).open(preview()).lastMessage)
    }

    @Test
    fun aNewWireIsCompletedByTheSharedReceiverBeforeTheInboxPreviewOpens() = runTest {
        val row = remote.row(id, client, chat, peer, createdAt = date)
        remote.rows += row
        native.incomingContent[id] = SealedContent.encodeMls(
            MessageContent.Text("new incoming"), SealedContent.Context(chat, client))
        val service = com.metoly.metochat.core.data.e2ee.MlsApplicationMessages(
            native, remote,
            com.metoly.metochat.core.data.e2ee.MlsApplicationDelivery(native, remote, owner) { _, _ -> false },
            owner, backgroundScope, verifiedForSend = { _, _ -> false },
        )
        val result = opener(service::syncForPreview).open(preview())
        assertEquals("new incoming", result.lastMessage?.text)
        assertEquals(listOf(id), native.completed)
        assertEquals(id, native.receiveCursor(me, chat)?.messageId)
        assertTrue(native.pending(me).isEmpty())
    }

    @Test
    fun corruptInnerContextAndSpoofedPeerNeverShowServerBodyOrNativeContent() = runTest {
        completed(boundConversation = "foreign-chat")
        assertNull(opener().open(preview()).lastMessage)
        val validNative = FakeMlsApplicationStore(me, "my-phone", "group-id")
        // A signer from the protected store must match the direct peer shown in the header.
        val wrongPeer = preview(peerId = other)
        val row = remote.row(id, client, chat, peer, createdAt = date)
        validNative.incomingContent[id] = SealedContent.encodeMls(
            MessageContent.Text("do not relabel"), SealedContent.Context(chat, client))
        validNative.stage(me, row)
        validNative.complete(me, row)
        val e2ee = E2eeKeyManager(CryptoPlatform(), FakeDeviceKeyRemoteDataSource(),
            FakeConversationDao()::get, FakeMetadataDao(), owner, backgroundScope)
        val opened = MlsNativePreviewOpener(validNative, owner,
            SealedPreviewOpener(CryptoPlatform(), e2ee, owner), routing = routing)
        assertNull(opened.open(wrongPeer).lastMessage)
    }

    @Test
    fun groupMemberIsShownButAnUnattributedSignerIsNot() = runTest {
        completed()
        val group = preview(kind = ConversationKind.Group)
        assertEquals("Opened only locally second line", opener().open(group).lastMessage?.text)
        assertNull(opener().open(group.copy(participants = emptyList())).lastMessage)
    }

    @Test
    fun localOnlySearchNeverRequestsRoutingOrCatchUpAndStillOpensNativeTitle() = runTest {
        completed(MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.TitleChanged, "", "", "Private local title",
        )), senderWasGroupAdmin = true)
        val pending = preview(kind = ConversationKind.Group).copy(title = "untrusted cached title")
        var catchUpCalls = 0
        val opener = opener(catchUp = { catchUpCalls++ })
        assertEquals("Private local title", opener.open(pending, localOnly = true).title)
        native.groupConversations = emptySet()
        assertNull(opener.open(pending, localOnly = true).title)
        assertEquals(0, catchUpCalls)
        assertEquals(emptyList(), routingRemote.checked)
    }

    @Test
    fun openedTitleSurvivesNewerMessagesWithoutTrustingTheRelayOrRoom() = runTest {
        completed(MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.TitleChanged, "", "", "Private family plans",
        )), senderWasGroupAdmin = true)
        val nextId = "66666666-6666-6666-6666-666666666667"
        val nextClient = "55555555-5555-5555-5555-555555555557"
        val next = remote.row(nextId, nextClient, chat, peer,
            createdAt = Instant.parse("2026-12-08T14:01:00Z"), deliveryOrder = 2)
        native.incomingContent[nextId] = SealedContent.encodeMls(
            MessageContent.Text("newer line"), SealedContent.Context(chat, nextClient))
        native.stage(me, next)
        native.complete(me, next)
        val source = preview(kind = ConversationKind.Group).copy(
            title = "Forged relay title", groupPhotoPath = "relay/photo.jpg")
        val opened = opener().open(source)
        assertEquals("Private family plans", opened.title)
        assertEquals("newer line", opened.lastMessage?.text)
        assertNull(opened.groupPhotoPath)
        assertEquals("Forged relay title", source.title)
    }

    @Test
    fun indexedTitleSurvivesMoreThanFiveHundredMessagesAndLocalHideFindsPreviousTitle() = runTest {
        completed(MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.TitleChanged, "", "", "First private title",
        )), senderWasGroupAdmin = true)
        for (number in 1..501) {
            val suffix = number.toString().padStart(12, '0')
            val messageId = "77777777-7777-4777-8777-$suffix"
            val clientId = "88888888-8888-4888-8888-$suffix"
            val row = remote.row(messageId, clientId, chat, peer,
                createdAt = Instant.fromEpochSeconds(date.epochSeconds + number),
                deliveryOrder = number.toLong() + 1)
            native.incomingContent[messageId] = SealedContent.encodeMls(
                MessageContent.Text("later line"), SealedContent.Context(chat, clientId))
            native.stage(me, row)
            native.complete(me, row)
        }
        network.isOnline.value = false
        val source = preview(kind = ConversationKind.Group).copy(title = "forged relay title")
        assertEquals("First private title", opener().open(source).title)
        val secondId = "99999999-9999-4999-8999-999999999999"
        val secondClient = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        val second = remote.row(secondId, secondClient, chat, peer,
            createdAt = Instant.fromEpochSeconds(date.epochSeconds + 502),
            deliveryOrder = 503, senderWasGroupAdmin = true)
        native.incomingContent[secondId] = SealedContent.encodeMls(MessageContent.System(
            GroupMembershipEvent(GroupMembershipEvent.Kind.TitleChanged, "", "", "Second private title"),
        ), SealedContent.Context(chat, secondClient))
        native.stage(me, second)
        native.complete(me, second)
        assertEquals("Second private title", opener().open(source).title)
        native.hideForMe(me, chat, listOf(secondId))
        assertEquals("First private title", opener().open(source).title)
    }

    @Test
    fun inboxPreviewFindsAnOlderNativeMessageAfterFiveHundredSuppressedTitleEvents() = runTest {
        completed(MessageContent.Text("older authenticated message"))
        for (number in 1..501) {
            val suffix = number.toString().padStart(12, '0')
            val messageId = "77777777-7777-4777-8777-$suffix"
            val clientId = "88888888-8888-4888-8888-$suffix"
            val row = remote.row(messageId, clientId, chat, peer,
                createdAt = Instant.fromEpochSeconds(date.epochSeconds + number),
                deliveryOrder = number.toLong() + 1, senderWasGroupAdmin = false)
            native.incomingContent[messageId] = SealedContent.encodeMls(MessageContent.System(
                GroupMembershipEvent(GroupMembershipEvent.Kind.TitleChanged, "", "", "Not an admin"),
            ), SealedContent.Context(chat, clientId))
            native.stage(me, row)
            native.complete(me, row)
        }
        network.isOnline.value = false
        val source = preview(kind = ConversationKind.Group).copy(
            title = "untrusted relay title", groupPhotoPath = "untrusted/photo.jpg")
        val opened = opener().open(source)
        assertEquals(id, opened.lastMessage?.id?.value)
        assertEquals("older authenticated message", opened.lastMessage?.text)
        assertNull(opened.title)
        assertNull(opened.groupPhotoPath)
        assertEquals("stale server body", source.lastMessage?.text)
        assertEquals(502, native.completed.size)
    }

    @Test
    fun inboxPreviewSkipsAnUnattributedNativeSenderWithoutTrustingTheServerBody() = runTest {
        completed(MessageContent.Text("earlier attributable message"))
        val newerId = "99999999-9999-4999-8999-999999999999"
        val newerClient = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        val row = remote.row(newerId, newerClient, chat, other,
            createdAt = Instant.fromEpochSeconds(date.epochSeconds + 1), deliveryOrder = 2)
        native.incomingContent[newerId] = SealedContent.encodeMls(
            MessageContent.Text("not in the displayed group"), SealedContent.Context(chat, newerClient))
        native.stage(me, row)
        native.complete(me, row)
        val result = opener().open(preview(kind = ConversationKind.Group))
        assertEquals(id, result.lastMessage?.id?.value)
        assertEquals("earlier attributable message", result.lastMessage?.text)
    }

    @Test
    fun authenticatedMemberWithoutSendTimeAdminCannotRenameThePreview() = runTest {
        completed(MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.TitleChanged, "", "", "Forged member title",
        ))) // Valid MLS plaintext, but the server's immutable send-time admin bit is false.
        val nextId = "66666666-6666-6666-6666-666666666668"
        val nextClient = "55555555-5555-5555-5555-555555555558"
        val next = remote.row(nextId, nextClient, chat, peer,
            createdAt = Instant.parse("2026-12-08T14:01:00Z"), deliveryOrder = 2)
        native.incomingContent[nextId] = SealedContent.encodeMls(
            MessageContent.Text("still visible"), SealedContent.Context(chat, nextClient))
        native.stage(me, next)
        native.complete(me, next)
        val opened = opener().open(preview(kind = ConversationKind.Group).copy(title = "Relay title"))
        assertNull(opened.title)
        assertEquals("still visible", opened.lastMessage?.text)
    }

    @Test
    fun malformedNativeTitleCannotReviveARelayTitle() = runTest {
        completed(MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.TitleChanged, "forged actor", "", "Private family plans",
        )))
        val opened = opener().open(preview(kind = ConversationKind.Group))
        assertNull(opened.title)
        assertNull(opened.lastMessage)
    }

    @Test
    fun relayCannotSupplyTheTitleOrPhotoOfANativeOrUncertainMlsGroup() = runTest {
        completed()
        val group = preview(kind = ConversationKind.Group).copy(groupPhotoPath = "server/legacy-photo")
        val opened = opener().open(group)
        assertEquals("Opened only locally second line", opened.lastMessage?.text)
        assertNull(opened.title)
        assertNull(opened.groupPhotoPath)

        native.localGroupError = true
        val locked = opener().open(group)
        assertNull(locked.title)
        assertNull(locked.groupPhotoPath)
        assertNull(locked.lastMessage)
        native.localGroupError = false
        native.localGroup = false
        routingRemote.protectedConversations += chat
        val unjoined = opener().open(group)
        assertNull(unjoined.title)
        assertNull(unjoined.groupPhotoPath)
        assertNull(unjoined.lastMessage)

        // An explicitly routed, pre-existing legacy group is still allowed its server metadata.
        routingRemote.protectedConversations.clear()
        val legacyChat = group.copy(id = ConversationId(other),
            groupPhotoInline = "data:image/png;base64,stale-native-avatar")
        val explicitlyLegacy = opener().open(legacyChat)
        assertEquals("My group", explicitlyLegacy.title)
        assertEquals("server/legacy-photo", explicitlyLegacy.groupPhotoPath)
        assertNull(explicitlyLegacy.groupPhotoInline)
    }

    @Test
    fun aLockedVaultCannotResurrectAStaleRoomRowButAConfirmedLegacyChatStillCan() = runTest {
        native.localGroupError = true
        assertNull(opener().open(preview()).lastMessage)
        native.localGroupError = false
        native.localGroup = false
        assertEquals("stale server body", opener().open(preview()).lastMessage?.text)
    }

    @Test
    fun noLocalGroupDoesNotGrantLegacyDisplayToProtectedOrUnreachableChats() = runTest {
        native.localGroup = false
        routingRemote.protectedConversations += chat
        assertNull(opener().open(preview()).lastMessage)
        // A positive answer stays sticky even if the server later offers a false legacy route.
        routingRemote.protectedConversations.clear()
        assertNull(opener().open(preview()).lastMessage)

        val anotherChat = "99999999-9999-9999-9999-999999999999"
        routingRemote.failure = IllegalStateException("offline")
        assertNull(opener().open(preview().copy(id = ConversationId(anotherChat))).lastMessage)
    }

    @Test
    fun ownerChangeWhileSynchronizingNeverPublishesAnotherAccountsPreview() = runTest {
        assertFailsWith<CancellationException> {
            opener(catchUp = { owner.userId.value = other }).open(preview())
        }
    }
}
