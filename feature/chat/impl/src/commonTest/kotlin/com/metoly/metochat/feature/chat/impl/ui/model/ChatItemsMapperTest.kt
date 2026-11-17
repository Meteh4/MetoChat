@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.message.MessageReaction
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessage
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.message.VideoAttachment
import com.metoly.metochat.core.model.message.toReplyPreview
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.component.AccessibleLinkTarget
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.LinkPreviewImageLayout
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.formatLinkPreviewHeader
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.initialPreviewImageLayout
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.resolveLinkPreviewImageLayout
import com.metoly.metochat.feature.chat.impl.ui.component.contentType
import com.metoly.metochat.feature.chat.impl.ui.component.resolveAccessibleLinkTargets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.collections.immutable.toImmutableList
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

class ChatItemsMapperTest {

    private val conversation = ConversationId("conversation")
    private val today = LocalDate(2026, 10, 8)

    /** When a file was sent: the name its copy on this device gets. */
    private val sentAt = Instant.parse("2026-10-08T10:09:00Z")

    private fun message(n: Int, sender: String, at: String) = Message(
        id = MessageId("id-$n"),
        clientId = ClientMessageId("client-$n"),
        conversationId = conversation,
        senderId = UserId(sender),
        content = MessageContent.Text("Message $n"),
        sentAt = Instant.parse(at),
    )

    private fun build(
        messages: List<Message>,
        outgoing: List<OutgoingMessage> = emptyList(),
        hasOlder: Boolean = false,
        peerLastReadAt: Instant? = null,
        senderNames: Map<String, String> = emptyMap(),
        groupMembers: List<ConversationParticipant> = emptyList(),
        rowIdentityCache: ChatItemIdentityCache? = null,
    ): List<ChatItemUi> = buildChatItems(
        timeline = MessageTimeline(
            viewerId = UserId("me"),
            messages = messages,
            outgoing = outgoing,
            hasOlderMessages = hasOlder,
            isLoaded = true,
        ),
        peerLastReadAt = peerLastReadAt,
        senderNames = senderNames,
        timeZone = TimeZone.UTC,
        today = today,
        groupMembers = groupMembers,
        rowIdentityCache = rowIdentityCache,
    )

    @Test
    fun unchangedRowsKeepIdentityAcrossPrependAndOnlyChangedContentIsReplaced() {
        val cache = ChatItemIdentityCache()
        val newer = message(2, "alice", "2026-10-08T10:02:00Z")
        val older = message(1, "bob", "2026-10-08T10:01:00Z")
        val initial = build(listOf(newer, older), rowIdentityCache = cache)
        val newMessage = message(3, "carol", "2026-10-08T10:03:00Z")
        val afterPrepend = build(listOf(newMessage, newer, older), rowIdentityCache = cache)
        val repeated = build(listOf(newMessage, newer, older), rowIdentityCache = cache)

        assertTrue(initial.first { it.key == "alice:client-2" } === afterPrepend.first { it.key == "alice:client-2" })
        assertTrue(initial.first { it.key == "bob:client-1" } === afterPrepend.first { it.key == "bob:client-1" })
        assertTrue(afterPrepend === repeated)

        val edited = newer.copy(content = MessageContent.Text("Edited"))
        val afterEdit = build(listOf(newMessage, edited, older), rowIdentityCache = cache)
        assertFalse(
            afterPrepend.first { it.key == "alice:client-2" } === afterEdit.first { it.key == "alice:client-2" },
        )
        assertTrue(afterPrepend.first { it.key == "bob:client-1" } === afterEdit.first { it.key == "bob:client-1" })
    }

    @Test
    fun indexRevisionIgnoresContentChangesButTracksAStoredIdTransition() {
        val cache = ChatItemIdentityCache()
        val outgoing = OutgoingMessage(
            clientId = ClientMessageId("client-revision"),
            conversationId = conversation,
            content = MessageContent.Text("uploading"),
            createdAt = Instant.parse("2026-10-08T10:09:00Z"),
            status = OutgoingMessageStatus.Uploading(0.4f),
        )
        build(messages = emptyList(), outgoing = listOf(outgoing), rowIdentityCache = cache)
        val optimisticRevision = cache.itemIndexRevision()

        build(
            messages = emptyList(),
            outgoing = listOf(outgoing.copy(status = OutgoingMessageStatus.Uploading(0.7f))),
            rowIdentityCache = cache,
        )
        assertEquals(optimisticRevision, cache.itemIndexRevision())

        val stored = Message(
            id = MessageId("server-revision"),
            clientId = outgoing.clientId,
            conversationId = conversation,
            senderId = UserId("me"),
            content = outgoing.content,
            sentAt = outgoing.createdAt,
        )
        build(messages = listOf(stored), rowIdentityCache = cache)
        assertTrue(cache.itemIndexRevision() > optimisticRevision)
    }

    @Test
    fun burstRevisionIgnoresUploadProgressButTracksTheSendingTransition() {
        val cache = ChatItemIdentityCache()
        val outgoing = OutgoingMessage(
            clientId = ClientMessageId("client-burst-revision"),
            conversationId = conversation,
            content = MessageContent.Text("uploading"),
            createdAt = Instant.parse("2026-10-08T10:09:00Z"),
            status = OutgoingMessageStatus.Uploading(0.4f),
        )
        build(messages = emptyList(), outgoing = listOf(outgoing), rowIdentityCache = cache)
        val sendingRevision = cache.burstRevision()

        build(
            messages = emptyList(),
            outgoing = listOf(outgoing.copy(status = OutgoingMessageStatus.Uploading(0.8f))),
            rowIdentityCache = cache,
        )
        assertEquals(sendingRevision, cache.burstRevision())

        val stored = Message(
            id = MessageId("server-burst-revision"),
            clientId = outgoing.clientId,
            conversationId = conversation,
            senderId = UserId("me"),
            content = outgoing.content,
            sentAt = outgoing.createdAt,
        )
        build(messages = listOf(stored), rowIdentityCache = cache)
        assertTrue(cache.burstRevision() > sendingRevision)
    }

    @Test
    fun burstRevisionTracksOnlyFactsUsedByDeletionAnimations() {
        val cache = ChatItemIdentityCache()
        val ordinary = MessageItemUi(
            key = "me:burst-cache",
            clientId = "burst-cache",
            body = MessageBodyUi.Text("hello"),
            time = "12:00",
            isMine = false,
            status = MessageStatusUi.Sent,
            isFirstInGroup = true,
            isLastInGroup = true,
        )
        cache.reuse(arrayListOf(ordinary))
        var revision = cache.burstRevision()

        val changedFacts = listOf(
            ordinary.copy(isMine = true),
            ordinary.copy(status = MessageStatusUi.Sending),
            ordinary.copy(body = MessageBodyUi.Sticker(StickerUi.Bundled("sticker"))),
            ordinary.copy(body = MessageBodyUi.Deleted),
        )
        for (row in changedFacts) {
            cache.reuse(arrayListOf(row))
            assertTrue(cache.burstRevision() > revision)
            revision = cache.burstRevision()
        }
    }

    /**
     * The upload fast path and the "Seen by" sheet read these indices, so a stale one must never point at
     * a neighbouring row (P03-046 audit).
     *
     * Two facts are pinned, both documented on [buildChatItems]: unconfirmed rows lead the timeline, so
     * prepending *stored* history leaves an outgoing row where it was, while a newer unconfirmed attempt
     * pushed above it does move it. A previous version of this test expected the stored prepend itself to
     * shift the row to index 1, which is not the ordering the mapper implements — the assertion failed,
     * not the cache.
     */
    @Test
    fun outgoingIndexCacheFollowsRowsWhenTheTimelineIsPrepended() {
        val cache = ChatItemIdentityCache()
        val outgoing = OutgoingMessage(
            clientId = ClientMessageId("client-progress"),
            conversationId = conversation,
            content = MessageContent.Text("uploading"),
            createdAt = Instant.parse("2026-10-08T10:09:00Z"),
            status = OutgoingMessageStatus.Uploading(0.4f),
        )
        val first = build(messages = emptyList(), outgoing = listOf(outgoing), rowIdentityCache = cache)
        assertEquals(0, cache.outgoingItemIndices()["client-progress"])

        val prepended = build(
            messages = listOf(message(2, "me", "2026-10-08T10:10:00Z")),
            outgoing = listOf(outgoing),
            rowIdentityCache = cache,
        )
        val afterPrepend = assertNotNull(cache.outgoingItemIndices()["client-progress"])

        assertEquals(0, afterPrepend)
        assertEquals("client-progress", (prepended[afterPrepend] as MessageItemUi).clientId)
        assertEquals("client-progress", (first[0] as MessageItemUi).clientId)

        val queued = outgoing.copy(
            clientId = ClientMessageId("client-queued"),
            createdAt = Instant.parse("2026-10-08T10:11:00Z"),
        )
        val shifted = build(
            messages = listOf(message(2, "me", "2026-10-08T10:10:00Z")),
            outgoing = listOf(queued, outgoing),
            rowIdentityCache = cache,
        )
        val afterShift = assertNotNull(cache.outgoingItemIndices()["client-progress"])

        assertEquals(1, afterShift)
        assertEquals("client-progress", (shifted[afterShift] as MessageItemUi).clientId)
        assertEquals("client-queued", (shifted[0] as MessageItemUi).clientId)
    }

    @Test
    fun groupReplyQuoteUsesTheSenderName() {
        val preview = ReplyPreview(
            messageId = MessageId("quoted-message"),
            senderId = UserId("member"),
            kind = MessageKind.Text,
            text = "Hello",
        )

        val reply = preview.toReplyUi(UserId("me"), mapOf("member" to "Alex"))

        assertEquals("Alex", reply.senderName)
        assertNull(preview.toReplyUi(UserId("member"), mapOf("member" to "Alex")).senderName)
    }

    @Test
    fun groupMessageReplyShowsQuotedMember() {
        val quote = ReplyPreview(
            messageId = MessageId("quoted-message"),
            senderId = UserId("member"),
            kind = MessageKind.Text,
            text = "Hello",
        )
        val reply = message(1, "me", "2026-10-08T10:00:00Z").copy(replyTo = quote)

        val item = build(listOf(reply), senderNames = mapOf("member" to "Alex"))
            .filterIsInstance<MessageItemUi>()
            .single()

        assertEquals("Alex", item.reply?.senderName)
    }

    @Test
    fun daySeparatorsFollowTheOldestMessageOfEachDay() {
        val items = build(
            listOf(
                message(3, "peer", "2026-10-08T10:00:00Z"),
                message(2, "me", "2026-10-07T22:00:00Z"),
                message(1, "peer", "2026-10-07T21:00:00Z"),
            ),
        )

        assertEquals(
            listOf("peer:client-3", "day:2026-10-08", "me:client-2", "peer:client-1", "day:2026-10-07"),
            items.map { it.key },
        )
        assertEquals(DateLabel.Today, (items[1] as DaySeparatorUi).label)
        assertEquals(DateLabel.Yesterday, (items[4] as DaySeparatorUi).label)
    }

    @Test
    fun persistedMembershipEventsBecomeNonInteractiveRows() {
        val event = message(1, "me", "2026-10-08T10:00:00Z").copy(
            content = MessageContent.System(
                GroupMembershipEvent(
                    kind = GroupMembershipEvent.Kind.MemberAdded,
                    actorName = "Alex",
                    memberName = "Sana",
                ),
            ),
        )

        val items = build(listOf(event))
        val eventItem = items.filterIsInstance<GroupEventItemUi>().single()

        assertEquals("me:client-1", eventItem.key)
        assertEquals("Sana", eventItem.event.memberName)
        assertTrue(eventItem.isMine)
        assertFalse(items.any { it is MessageItemUi })
    }

    @Test
    fun oldestDayHasNoSeparatorWhileOlderMessagesCanStillLoad() {
        val items = build(listOf(message(1, "peer", "2026-10-08T10:00:00Z")), hasOlder = true)

        assertEquals(listOf("peer:client-1"), items.map { it.key })
    }

    @Test
    fun messagesOfOneSenderWithinFiveMinutesAreGrouped() {
        val items = build(
            listOf(
                message(4, "peer", "2026-10-08T10:20:00Z"), // 10 minutes later: new group.
                message(3, "peer", "2026-10-08T10:10:00Z"),
                message(2, "peer", "2026-10-08T10:06:00Z"),
                message(1, "me", "2026-10-08T10:05:00Z"),
            ),
        ).filterIsInstance<MessageItemUi>()

        assertEquals(
            listOf(true to true, false to true, true to false, true to true),
            items.map { it.isFirstInGroup to it.isLastInGroup },
        )
    }

    @Test
    fun sendConfirmationKeepsTheClientKeyAcrossTheOutboxToStoredTransition() {
        val clientId = ClientMessageId("client-9")
        val sentAt = Instant.parse("2026-10-08T10:09:00Z")
        val sending = OutgoingMessage(
            clientId = clientId,
            conversationId = conversation,
            content = MessageContent.Text("Delivered once"),
            createdAt = sentAt,
            status = OutgoingMessageStatus.Sending,
        )
        val outboxRow = build(messages = emptyList(), outgoing = listOf(sending))
            .filterIsInstance<MessageItemUi>()
            .single()
        val storedMessage = message(9, "me", "2026-10-08T10:09:00Z").copy(clientId = clientId)
        val storedRow = build(messages = listOf(storedMessage))
            .filterIsInstance<MessageItemUi>()
            .single()

        assertEquals("me:client-9", outboxRow.key)
        assertEquals(outboxRow.key, storedRow.key)
        assertEquals(MessageStatusUi.Sending, outboxRow.status)
        assertEquals(MessageStatusUi.Sent, storedRow.status)
    }

    @Test
    fun ownMessagesShowDeliveryState() {
        val outgoing = listOf(
            OutgoingMessage(
                clientId = ClientMessageId("client-9"),
                conversationId = conversation,
                content = MessageContent.Text("Failed"),
                createdAt = Instant.parse("2026-10-08T10:09:00Z"),
                status = OutgoingMessageStatus.Failed(MessageError.Network),
            ),
            OutgoingMessage(
                clientId = ClientMessageId("client-8"),
                conversationId = conversation,
                content = MessageContent.Text("Sending"),
                createdAt = Instant.parse("2026-10-08T10:08:00Z"),
                status = OutgoingMessageStatus.Sending,
            ),
        )
        val items = build(
            messages = listOf(
                message(3, "me", "2026-10-08T10:03:00Z"),
                message(2, "peer", "2026-10-08T10:02:00Z"),
                message(1, "me", "2026-10-08T10:01:00Z"),
            ),
            outgoing = outgoing,
            peerLastReadAt = Instant.parse("2026-10-08T10:02:30Z"),
        ).filterIsInstance<MessageItemUi>()

        assertEquals(
            listOf(MessageStatusUi.Failed, MessageStatusUi.Sending, MessageStatusUi.Sent, null, MessageStatusUi.Seen),
            items.map { it.status },
        )
        assertEquals("10:09", items.first().time)
    }

    @Test
    fun keysAreUniqueEvenWithDuplicatedData() {
        val duplicate = message(1, "peer", "2026-10-08T10:00:00Z")

        val items = build(listOf(duplicate, duplicate))

        assertEquals(items.map { it.key }.toSet().size, items.size)
        assertTrue(items.any { it is DaySeparatorUi })
    }

    @Test
    fun aDisputedSendAndTheOlderStoredRowRemainSeparateActionableBubbles() {
        val stored = message(1, "me", "2026-10-08T10:00:00Z")
        val failed = OutgoingMessage(
            clientId = stored.clientId,
            conversationId = conversation,
            content = MessageContent.Text("a different encrypted attempt"),
            createdAt = Instant.parse("2026-10-08T10:09:00Z"),
            status = OutgoingMessageStatus.Failed(MessageError.ConfirmationUnknown),
        )
        val timeline = MessageTimeline(viewerId = UserId("me"), messages = listOf(stored), outgoing = listOf(failed))

        val items = build(listOf(stored), listOf(failed)).filterIsInstance<MessageItemUi>()

        assertEquals(2, items.size)
        assertEquals(listOf("outbox:me:client-1", "me:client-1"), items.map { it.key })
        assertEquals(listOf(MessageStatusUi.Failed, MessageStatusUi.Sent), items.map { it.status })
        assertEquals(items.first().key, timeline.outgoingItemKey(failed))
        assertNotNull(items.last().messageId)
        assertNull(items.first().messageId)
    }

    @Test
    fun uploadProgressIsShownOnTheSendingMessage() {
        val outgoing = OutgoingMessage(
            clientId = ClientMessageId("client-9"),
            conversationId = conversation,
            content = MessageContent.Text("x"),
            createdAt = Instant.parse("2026-10-08T10:09:00Z"),
            status = OutgoingMessageStatus.Uploading(0.4f),
        )

        val item = build(messages = emptyList(), outgoing = listOf(outgoing)).first() as MessageItemUi

        assertEquals(MessageStatusUi.Sending, item.status)
        assertEquals(0.4f, item.uploadProgress)
    }

    @Test
    fun uploadProgressOnlyUpdateReusesEveryOtherMappedRow() {
        val stored = message(1, "me", "2026-10-08T10:00:00Z")
        val messages = listOf(stored)
        val outgoing = OutgoingMessage(
            clientId = ClientMessageId("client-progress"),
            conversationId = conversation,
            content = MessageContent.Text("uploading"),
            createdAt = Instant.parse("2026-10-08T10:09:00Z"),
            status = OutgoingMessageStatus.Uploading(0.4f),
        )
        val previousTimeline = MessageTimeline(
            viewerId = UserId("me"),
            messages = messages,
            outgoing = listOf(outgoing),
            isLoaded = true,
        )
        val nextTimeline = previousTimeline.copy(
            outgoing = listOf(outgoing.copy(status = OutgoingMessageStatus.Uploading(0.65f))),
        )
        val previousItems = build(messages, listOf(outgoing)).toImmutableList()

        val updated = assertNotNull(
            updateOutgoingProgressRows(
                previousTimeline = previousTimeline,
                nextTimeline = nextTimeline,
                items = previousItems,
                outgoingItemIndices = mapOf("client-progress" to 0),
            ),
        )

        assertEquals(0.65f, (updated[0] as MessageItemUi).uploadProgress)
        assertTrue(updated[1] === previousItems[1])
        assertEquals(previousItems.size, updated.size)
    }

    @Test
    fun uploadProgressFastPathPatchesMultipleRowsUsingTheirCachedIndices() {
        val stored = message(1, "me", "2026-10-08T10:00:00Z")
        val first = OutgoingMessage(
            clientId = ClientMessageId("client-first"),
            conversationId = conversation,
            content = MessageContent.Text("first"),
            createdAt = Instant.parse("2026-10-08T10:09:00Z"),
            status = OutgoingMessageStatus.Uploading(0.1f),
        )
        val second = OutgoingMessage(
            clientId = ClientMessageId("client-second"),
            conversationId = conversation,
            content = MessageContent.Text("second"),
            createdAt = Instant.parse("2026-10-08T10:08:00Z"),
            status = OutgoingMessageStatus.Preparing(0.3f),
        )
        val previousTimeline = MessageTimeline(
            viewerId = UserId("me"),
            messages = listOf(stored),
            outgoing = listOf(first, second),
            isLoaded = true,
        )
        val nextTimeline = previousTimeline.copy(
            outgoing = listOf(
                first.copy(status = OutgoingMessageStatus.Uploading(0.2f)),
                second.copy(status = OutgoingMessageStatus.Preparing(0.4f)),
            ),
        )
        val previousItems = build(listOf(stored), listOf(first, second)).toImmutableList()
        val indexCache = ChatItemIdentityCache(previousItems)
        val indices = indexCache.outgoingItemIndices()

        val updated = assertNotNull(
            updateOutgoingProgressRows(previousTimeline, nextTimeline, previousItems, indices),
        )

        assertEquals(0.2f, (updated[indices.getValue("client-first")] as MessageItemUi).uploadProgress)
        assertEquals(0.4f, (updated[indices.getValue("client-second")] as MessageItemUi).uploadProgress)
        val storedIndex = previousItems.indexOfFirst { it is MessageItemUi && it.messageId == "id-1" }
        assertTrue(updated[storedIndex] === previousItems[storedIndex])
    }

    @Test
    fun uploadProgressFastPathRejectsOtherOutgoingChanges() {
        val outgoing = OutgoingMessage(
            clientId = ClientMessageId("client-progress"),
            conversationId = conversation,
            content = MessageContent.Text("uploading"),
            createdAt = Instant.parse("2026-10-08T10:09:00Z"),
            status = OutgoingMessageStatus.Uploading(0.4f),
        )
        val timeline = MessageTimeline(viewerId = UserId("me"), outgoing = listOf(outgoing), isLoaded = true)
        val items = build(messages = emptyList(), outgoing = listOf(outgoing)).toImmutableList()

        val contentChangedMessage = outgoing.copy(
            content = MessageContent.Text("changed"),
            status = OutgoingMessageStatus.Uploading(0.5f),
        )
        val contentChanged = timeline.copy(outgoing = listOf(contentChangedMessage))
        val phaseChanged = timeline.copy(
            outgoing = listOf(outgoing.copy(status = OutgoingMessageStatus.Preparing(0.5f))),
        )

        val outgoingIndices = mapOf("client-progress" to 0)
        assertNull(updateOutgoingProgressRows(timeline, contentChanged, items, outgoingIndices))
        assertNull(updateOutgoingProgressRows(timeline, phaseChanged, items, outgoingIndices))
        val progressChanged = timeline.copy(
            outgoing = listOf(outgoing.copy(status = OutgoingMessageStatus.Uploading(0.5f))),
        )
        assertNull(updateOutgoingProgressRows(timeline, progressChanged, items, emptyMap()))
    }

    @Test
    fun aMentionIsFoundWhereItsNameStandsInTheText() {
        val text = "Morning @Ada Lovelace, and @Grace"

        val spans = mentionSpans(
            text = text,
            mentions = listOf(UserId("ada"), UserId("grace")),
            names = mapOf("ada" to "Ada Lovelace", "grace" to "Grace"),
            viewerId = UserId("grace"),
        )

        assertEquals(
            listOf(MentionUi(start = 8, end = 21, isViewer = false), MentionUi(start = 27, end = 33, isViewer = true)),
            spans.toList(),
        )
    }

    @Test
    fun aMentionWhoseNameWasEditedAwayHasNoSpan() {
        // The message says the same text but no longer carries the name the mention points at.
        val spans = mentionSpans(
            text = "Morning everyone",
            mentions = listOf(UserId("ada")),
            names = mapOf("ada" to "Ada Lovelace"),
            viewerId = null,
        )

        assertTrue(spans.isEmpty())
    }

    @Test
    fun aMentionOfAnUnknownMemberIsSkipped() {
        val spans = mentionSpans(
            text = "Morning @Ada Lovelace",
            mentions = listOf(UserId("gone")),
            names = mapOf("ada" to "Ada Lovelace"),
            viewerId = null,
        )

        assertTrue(spans.isEmpty())
    }

    @Test
    fun aMentionReachesTheBubbleThroughTheMapper() {
        val mentioned = message(1, "peer", "2026-10-08T10:00:00Z").copy(
            content = MessageContent.Text("Morning @Ada Lovelace"),
            mentions = listOf(UserId("ada")),
        )

        val item = buildChatItems(
            timeline = MessageTimeline(
                viewerId = UserId("me"),
                messages = listOf(mentioned),
                outgoing = emptyList(),
                hasOlderMessages = false,
                isLoaded = true,
            ),
            peerLastReadAt = null,
            timeZone = TimeZone.UTC,
            today = today,
            mentionNames = mapOf("ada" to "Ada Lovelace"),
        ).filterIsInstance<MessageItemUi>().single()

        assertEquals(
            listOf(MentionUi(start = 8, end = 21, isViewer = false)),
            (item.body as MessageBodyUi.Text).mentions.toList(),
        )
    }

    @Test
    fun albumKeepsItsPhotosAndAspectRatios() {
        val content = MessageContent.MultiImage(
            images = listOf(
                ImageAttachment(MediaSource.Remote("a.jpg"), width = 400, height = 200),
                ImageAttachment(MediaSource.Remote("b.jpg")),
            ),
            caption = "Trip",
        )

        val body = content.toBodyUi(sentAt, TimeZone.UTC) as MessageBodyUi.Images

        assertEquals(listOf(2f, null), body.images.map { it.aspectRatio })
        assertEquals("Trip", body.caption)
    }

    @Test
    fun videoShowsItsLength() {
        val content = MessageContent.Video(
            VideoAttachment(MediaSource.Remote("v.mp4"), width = 1080, height = 1920, durationMillis = 65_000),
        )

        val body = content.toBodyUi(sentAt, TimeZone.UTC) as MessageBodyUi.Video

        assertEquals("1:05", body.durationLabel)
        assertEquals(1080f / 1920f, body.aspectRatio)
    }

    @Test
    fun locationAndUnknownKindsAreMapped() {
        assertEquals(
            MessageBodyUi.Location(41.2867, 36.33, "Samsun"),
            MessageContent.Location(GeoPoint(41.2867, 36.33), "Samsun").toBodyUi(sentAt, TimeZone.UTC),
        )
        assertEquals(MessageBodyUi.Unsupported, MessageContent.Unsupported.toBodyUi(sentAt, TimeZone.UTC))
    }

    /**
     * A sealed message this device has not opened is *not* "a message kind this version cannot
     * show" (ADR 0048 §2.3): it has its own body, so the bubble can say "encrypted message"
     * instead of claiming the app is out of date.
     */
    @Test
    fun aSealedRowHasItsOwnBodyAndIsNeverTheUnsupportedOne() {
        val sealed = MessageContent.Encrypted(ciphertext = "ciphertext", nonce = "nonce", senderKeyId = "key")

        assertEquals(MessageBodyUi.Encrypted, sealed.toBodyUi(sentAt, TimeZone.UTC))
    }

    @Test
    fun documentDetailsShowTypeAndSize() {
        assertEquals("PDF · 1.5 MB", documentDetails("report.pdf", 1_572_864))
        assertEquals("512 B", documentDetails("README", 512))
        assertEquals("ZIP", documentDetails("archive.zip", null))
        assertEquals("", documentDetails(".hidden", null))
        assertEquals("12 KB", documentDetails("data.verylongextension", 12 * 1_024))
    }

    @Test
    fun repliesEditsAndReactionsAreShown() {
        val quoted = message(1, "peer", "2026-10-08T10:00:00Z")
        val reply = message(2, "me", "2026-10-08T10:01:00Z").copy(
            replyTo = quoted.toReplyPreview(),
            editedAt = Instant.parse("2026-10-08T10:02:00Z"),
            reactions = listOf(
                MessageReaction(UserId("peer"), "❤️"),
                MessageReaction(UserId("me"), "👍"),
                MessageReaction(UserId("other"), "❤️"),
            ),
        )

        val item = build(listOf(reply, quoted)).first() as MessageItemUi

        assertEquals("id-2", item.messageId)
        assertEquals(ReplyUi(messageId = "id-1", isFromMe = false, kind = MessageKind.Text, text = "Message 1"), item.reply)
        assertTrue(item.isEdited)
        assertEquals(
            listOf(ReactionUi(emoji = "❤️", count = 2, isMine = false), ReactionUi(emoji = "👍", count = 1, isMine = true)),
            item.reactions,
        )
    }

    @Test
    fun aDeletedMessageKeepsNeitherQuoteNorReactions() {
        val quoted = message(1, "peer", "2026-10-08T10:00:00Z")
        val deleted = message(2, "peer", "2026-10-08T10:01:00Z").copy(
            content = MessageContent.Deleted,
            replyTo = quoted.toReplyPreview(),
            editedAt = Instant.parse("2026-10-08T10:02:00Z"),
            reactions = listOf(MessageReaction(UserId("me"), "👍")),
        )

        val item = build(listOf(deleted, quoted)).first() as MessageItemUi

        assertEquals(MessageBodyUi.Deleted, item.body)
        assertNull(item.reply)
        assertFalse(item.isEdited)
        assertTrue(item.reactions.isEmpty())
    }

    @Test
    fun textMessagesCarryInlineLinkSpansAndUnfurledPreviewCardsWhileAntiSpoofingHeaderKeepsDomainFirst() {
        val preview = LinkPreview(
            url = "https://kotlinlang.org/docs/multiplatform.html",
            domain = "kotlinlang.org",
            title = "Kotlin Multiplatform",
            description = "Share code across platforms.",
            siteName = "Kotlin Docs",
        )
        val stored = message(1, "peer", "2026-10-08T10:00:00Z").copy(
            content = MessageContent.Text("Docs: https://kotlinlang.org/docs/multiplatform.html!"),
            linkPreview = preview,
        )

        val item = build(listOf(stored)).first() as MessageItemUi
        val body = item.body as MessageBodyUi.Text

        assertEquals(
            listOf(TextLinkUi(start = 6, end = 52, url = "https://kotlinlang.org/docs/multiplatform.html")),
            body.links.toList(),
        )
        assertEquals("kotlinlang.org", body.linkPreview?.domain)
        assertEquals("Kotlin Multiplatform", body.linkPreview?.title)
        assertEquals(
            "evil.example" to "PayPal Security Center — Verify Your Account Immediately",
            formatLinkPreviewHeader("Evil.Example ", "PayPal Security Center — Verify Your Account Immediately"),
        )
        assertEquals(
            "github.com" to null,
            formatLinkPreviewHeader("github.com", "GitHub.com"),
        )
    }

    @Test
    fun mentionsAndInlineLinksCoexistWithoutOverlappingSpans() {
        val preview = LinkPreview(
            url = "https://kotlinlang.org/",
            domain = "kotlinlang.org",
            title = "Kotlin",
        )
        val message = message(1, "peer", "2026-10-08T10:00:00Z").copy(
            content = MessageContent.Text("Hey @Ada Lovelace, check https://kotlinlang.org!"),
            mentions = listOf(UserId("ada")),
            linkPreview = preview,
        )

        val item = buildChatItems(
            timeline = MessageTimeline(
                viewerId = UserId("ada"),
                messages = listOf(message),
                outgoing = emptyList(),
                hasOlderMessages = false,
                isLoaded = true,
            ),
            peerLastReadAt = null,
            timeZone = TimeZone.UTC,
            today = today,
            mentionNames = mapOf("ada" to "Ada Lovelace"),
        ).filterIsInstance<MessageItemUi>().single()

        val body = item.body as MessageBodyUi.Text
        assertEquals(listOf(MentionUi(start = 4, end = 17, isViewer = true)), body.mentions.toList())
        assertEquals(
            listOf(TextLinkUi(start = 25, end = 47, url = "https://kotlinlang.org")),
            body.links.toList(),
        )
        assertEquals("Kotlin", body.linkPreview?.title)
    }

    @Test
    fun adaptiveImageLayoutBareLinkReplyQuotesAndMultiLinkAccessibilityTargetsResolveCleanly() {
        assertEquals(LinkPreviewImageLayout.HeroBanner, resolveLinkPreviewImageLayout(1280f, 720f))
        assertEquals(LinkPreviewImageLayout.HeroBanner, resolveLinkPreviewImageLayout(1200f, 630f))
        assertEquals(LinkPreviewImageLayout.CompactThumbnail, resolveLinkPreviewImageLayout(640f, 640f))
        assertEquals(LinkPreviewImageLayout.CompactThumbnail, resolveLinkPreviewImageLayout(720f, 1280f))
        assertEquals(LinkPreviewImageLayout.Hidden, resolveLinkPreviewImageLayout(1f, 1f))
        assertEquals(
            LinkPreviewImageLayout.HeroBanner,
            initialPreviewImageLayout("https://cdn.example.com/yt.jpg", imageWidth = 1280, imageHeight = 720),
        )
        assertEquals(
            LinkPreviewImageLayout.CompactThumbnail,
            initialPreviewImageLayout("https://cdn.example.com/spotify.jpg", imageWidth = 640, imageHeight = 640),
        )

        // Plain-text and link-preview bubbles use distinct LazyColumn contentType buckets so recycling never bleeds:
        val plainRow = build(listOf(message(20, "peer", "2026-10-08T10:00:00Z"))).filterIsInstance<MessageItemUi>().single()
        val cardRow = build(
            listOf(
                message(21, "peer", "2026-10-08T10:01:00Z").copy(
                    content = MessageContent.Text("https://youtu.be/s3a4OQR-10M"),
                    linkPreview = LinkPreview(
                        url = "https://youtu.be/s3a4OQR-10M",
                        domain = "youtu.be",
                        title = "Tame Impala - Loser",
                        imageWidth = 1280,
                        imageHeight = 720,
                    ),
                ),
            ),
        ).filterIsInstance<MessageItemUi>().single()
        assertNotEquals(plainRow.contentType(), cardRow.contentType())

        val bareYoutube = message(10, "peer", "2026-10-08T10:00:00Z").copy(
            content = MessageContent.Text("https://youtu.be/s3a4OQR-10M?list=RDs3a4OQR-10M"),
            linkPreview = LinkPreview(
                url = "https://youtu.be/s3a4OQR-10M?list=RDs3a4OQR-10M",
                domain = "youtu.be",
                title = "Tame Impala - Loser (Official Video)",
            ),
        )
        assertEquals("Tame Impala - Loser (Official Video)", bareYoutube.toReplyPreview().text)

        val commentedYoutube = bareYoutube.copy(
            content = MessageContent.Text("Listen to this track https://youtu.be/s3a4OQR-10M?list=RDs3a4OQR-10M"),
        )
        assertEquals(
            "Listen to this track https://youtu.be/s3a4OQR-10M?list=RDs3a4OQR-10M",
            commentedYoutube.toReplyPreview().text,
        )

        val multiLinkBody = MessageContent.Text(
            "Compare https://github.com/JetBrains/kotlin with https://github.com/Meteh4/MetoChat and https://kotlinlang.org",
        ).toBodyUi(
            sentAt = sentAt,
            timeZone = TimeZone.UTC,
            linkPreview = LinkPreview(
                url = "https://github.com/JetBrains/kotlin",
                domain = "github.com",
                title = "JetBrains/kotlin",
            ),
        ) as MessageBodyUi.Text

        assertEquals(
            listOf(
                AccessibleLinkTarget(
                    url = "https://github.com/JetBrains/kotlin",
                    labelTarget = "github.com/JetBrains/kotlin",
                ),
                AccessibleLinkTarget(
                    url = "https://github.com/Meteh4/MetoChat",
                    labelTarget = "github.com/Meteh4/MetoChat",
                ),
                AccessibleLinkTarget(
                    url = "https://kotlinlang.org",
                    labelTarget = "kotlinlang.org",
                ),
            ),
            resolveAccessibleLinkTargets(multiLinkBody),
        )
    }

    /** A group member with their own read cursor (ADR 0046). */
    private fun member(
        name: String,
        readAt: String?,
        role: ConversationRole = ConversationRole.Member,
        joinedAt: String? = null,
    ) = ConversationParticipant(
        profile = UserProfile(id = UserId(name), username = name, displayName = name.replaceFirstChar { it.uppercase() }),
        role = role,
        lastReadAt = readAt?.let(Instant::parse),
        joinedAt = joinedAt?.let(Instant::parse),
    )

    private fun statusOf(items: List<ChatItemUi>, messageId: String): MessageStatusUi? =
        items.filterIsInstance<MessageItemUi>().first { it.messageId == messageId }.status

    private fun receiptOf(items: List<ChatItemUi>, messageId: String): GroupReceiptUi? =
        items.filterIsInstance<MessageItemUi>().first { it.messageId == messageId }.groupReceipt

    @Test
    fun groupReceiptSplitsMembersByTheirOwnReadCursor() {
        val items = build(
            messages = listOf(message(1, "me", "2026-10-08T10:03:00Z")),
            groupMembers = listOf(
                member("ann", readAt = "2026-10-08T10:05:00Z"),
                member("ben", readAt = "2026-10-08T10:02:00Z"),
                member("cy", readAt = null),
                member("me", readAt = "2026-10-08T10:09:00Z", role = ConversationRole.Admin),
            ),
        )

        val receipt = receiptOf(items, "id-1")
        assertEquals(listOf("Ann"), receipt?.seen?.map { it.name })
        assertEquals(listOf("Ben", "Cy"), receipt?.notSeen?.map { it.name })
    }

    @Test
    fun groupReceiptPutsTheMostRecentReaderFirst() {
        val items = build(
            messages = listOf(message(1, "me", "2026-10-08T10:03:00Z")),
            groupMembers = listOf(
                member("ann", readAt = "2026-10-08T10:04:00Z"),
                member("dee", readAt = "2026-10-08T10:06:00Z"),
            ),
        )

        assertEquals(listOf("Dee", "Ann"), receiptOf(items, "id-1")?.seen?.map { it.name })
    }

    @Test
    fun groupReceiptIsOnlyForOwnStoredMessagesInAGroup() {
        val items = build(
            messages = listOf(
                message(1, "me", "2026-10-08T10:03:00Z"),
                message(2, "ann", "2026-10-08T10:04:00Z"),
            ),
            groupMembers = listOf(member("ann", readAt = "2026-10-08T10:05:00Z")),
        )

        assertNotNull(receiptOf(items, "id-1"))
        assertNull(receiptOf(items, "id-2"))
    }

    @Test
    fun directChatHasNoGroupReceipt() {
        val items = build(messages = listOf(message(1, "me", "2026-10-08T10:03:00Z")))

        assertNull(receiptOf(items, "id-1"))
    }

    @Test
    fun deletedMessageHasNoGroupReceipt() {
        val deleted = message(1, "me", "2026-10-08T10:03:00Z").copy(content = MessageContent.Deleted)
        val items = build(
            messages = listOf(deleted),
            groupMembers = listOf(member("ann", readAt = "2026-10-08T10:05:00Z")),
        )

        assertNull(receiptOf(items, "id-1"))
    }

    @Test
    fun groupMemberAddedAfterTheMessageIsNotWaitingForIt() {
        val items = build(
            messages = listOf(message(1, "me", "2026-10-08T10:03:00Z")),
            groupMembers = listOf(
                member("ann", readAt = "2026-10-08T10:05:00Z"),
                // Added after the message: never had the chance to read it.
                member("late", readAt = null, joinedAt = "2026-10-08T10:20:00Z"),
            ),
        )

        val receipt = receiptOf(items, "id-1")
        assertEquals(listOf("Ann"), receipt?.seen?.map { it.name })
        assertEquals(emptyList(), receipt?.notSeen?.map { it.name })
        assertEquals(MessageStatusUi.Seen, statusOf(items, "id-1"))
    }

    @Test
    fun groupMessageIsSeenOnlyWhenEveryMemberWhoWasThereHasRead() {
        val members = listOf(
            member("ann", readAt = "2026-10-08T10:05:00Z"),
            member("ben", readAt = null, joinedAt = "2026-10-08T09:00:00Z"),
        )

        val items = build(messages = listOf(message(1, "me", "2026-10-08T10:03:00Z")), groupMembers = members)

        assertEquals(MessageStatusUi.Sent, statusOf(items, "id-1"))
    }

    @Test
    fun groupStatusFollowsEveryMemberNotTheEarliestCursorOfTheGroup() {
        val items = build(
            messages = listOf(message(1, "me", "2026-10-08T10:03:00Z")),
            // A peer cursor that says "read" must not override the per-member answer.
            peerLastReadAt = Instant.parse("2026-10-08T10:30:00Z"),
            groupMembers = listOf(
                member("ann", readAt = "2026-10-08T10:05:00Z"),
                member("ben", readAt = "2026-10-08T10:02:00Z", joinedAt = "2026-10-08T09:00:00Z"),
            ),
        )

        assertEquals(MessageStatusUi.Sent, statusOf(items, "id-1"))
        assertEquals(listOf("Ben"), receiptOf(items, "id-1")?.notSeen?.map { it.name })
    }

    @Test
    fun groupReceiptKeepsBothOrdersWithMixedReadersAndLateJoiners() {
        val items = build(
            messages = listOf(message(1, "me", "2026-10-08T10:03:00Z")),
            groupMembers = listOf(
                member("ann", readAt = "2026-10-08T10:05:00Z"),
                member("ben", readAt = null, joinedAt = "2026-10-08T09:00:00Z"),
                member("cy", readAt = "2026-10-08T10:02:00Z"),
                member("dee", readAt = null, joinedAt = "2026-10-08T10:20:00Z"),
                member("ed", readAt = "2026-10-08T10:07:00Z"),
                member("fay", readAt = "2026-10-08T10:04:00Z"),
                member("me", readAt = "2026-10-08T10:09:00Z", role = ConversationRole.Admin),
            ),
        )

        val receipt = receiptOf(items, "id-1")
        // seen follows the once-sorted "most recent reader first" order, not membership order.
        assertEquals(listOf("Ed", "Ann", "Fay"), receipt?.seen?.map { it.name })
        // notSeen keeps membership order; Dee joined after the message and is not waiting for it.
        assertEquals(listOf("Ben", "Cy"), receipt?.notSeen?.map { it.name })
        assertEquals(MessageStatusUi.Sent, statusOf(items, "id-1"))
    }

    @Test
    fun groupReceiptWithNoEligibleReaderIsPresentButEmpty() {
        val items = build(
            messages = listOf(message(1, "me", "2026-10-08T10:03:00Z")),
            groupMembers = listOf(
                member("late-a", readAt = null, joinedAt = "2026-10-08T11:00:00Z"),
                member("late-b", readAt = null, joinedAt = "2026-10-08T12:00:00Z"),
            ),
        )

        val receipt = assertNotNull(receiptOf(items, "id-1"))
        assertEquals(emptyList<String>(), receipt.seen.map { it.name })
        assertEquals(emptyList<String>(), receipt.notSeen.map { it.name })
    }

    @Test
    fun everyOwnMessageIsJudgedByItsOwnSentAt() {
        val items = build(
            messages = listOf(
                message(1, "me", "2026-10-08T10:01:00Z"),
                message(2, "me", "2026-10-08T10:05:00Z"),
                message(3, "ann", "2026-10-08T10:06:00Z"),
            ),
            groupMembers = listOf(member("ann", readAt = "2026-10-08T10:04:00Z")),
        )

        // Ann's cursor reaches the earlier message but not the later one.
        assertEquals(listOf("Ann"), receiptOf(items, "id-1")?.seen?.map { it.name })
        assertEquals(listOf("Ann"), receiptOf(items, "id-2")?.notSeen?.map { it.name })
        assertNull(receiptOf(items, "id-3"))
    }

    @Test
    fun keysStayUniqueAcrossALongTimelineWithManyDaySeparators() {
        // 240 rows, each on its own day: the presized key set must still de-duplicate both the
        // message keys and the day separator keys without dropping or duplicating a row.
        val messages = (1..240).map { n ->
            val month = (n - 1) / 20 + 1
            val day = (n - 1) % 20 + 1
            val monthText = month.toString().padStart(2, '0')
            val dayText = day.toString().padStart(2, '0')
            message(n, "me", "2026-$monthText-${dayText}T12:00:00Z")
        }
        val items = build(messages = messages)

        assertEquals(items.size, items.map { it.key }.toSet().size)
        assertEquals(240, items.count { it is DaySeparatorUi })
        assertEquals(240, items.count { it is MessageItemUi })
    }

}
