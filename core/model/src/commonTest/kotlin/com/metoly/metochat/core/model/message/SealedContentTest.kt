@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The inside of a sealed message (ADR 0048 §2.3): the whole content travels in the envelope, and
 * only content whose plaintext never leaves the ciphertext is allowed to be sealed.
 */
class SealedContentTest {

    @Test
    fun everySealableKindSurvivesTheEnvelope() {
        val contents = listOf(
            MessageContent.Text(body = "hello there"),
            MessageContent.Location(point = GeoPoint(41.29, 36.33), label = "Samsun"),
            MessageContent.Sticker(art = StickerArt.Bundled(id = "wave")),
        )

        for (content in contents) {
            val opened = assertIs<SealedContent.Opened.Content>(
                SealedContent.open(SealedContent.encode(content, CONTEXT), CONTEXT),
            )
            assertEquals(content, opened.content)
        }
    }

    @Test
    fun aPayloadOnlyOpensInTheMessageItWasSealedFor() {
        val encoded = SealedContent.encode(MessageContent.Text(body = "for you only"), CONTEXT)

        // Moved into another conversation, or re-delivered under a fresh client id (F-14, F-15).
        assertIs<SealedContent.Opened.Refused>(
            SealedContent.open(encoded, SealedContent.Context(conversationId = "another-chat", clientId = CLIENT)),
        )
        assertIs<SealedContent.Opened.Refused>(
            SealedContent.open(encoded, SealedContent.Context(conversationId = CHAT, clientId = "another-client")),
        )
        // A caller that only knows the conversation (the chat-list preview) checks just that much.
        assertIs<SealedContent.Opened.Content>(
            SealedContent.open(encoded, SealedContent.Context(conversationId = CHAT)),
        )
    }

    @Test
    fun mlsAcceptsOnlyTheExactConversationAndClientBoundEnvelope() {
        val content = MessageContent.Text("encrypted on this installation")
        val encoded = SealedContent.encode(content, CONTEXT)
        assertEquals(content, assertIs<SealedContent.Opened.Content>(
            SealedContent.openMls(encoded, CONTEXT),
        ).content)
        assertIs<SealedContent.Opened.Refused>(SealedContent.openMls(
            encoded, SealedContent.Context(CHAT, "other-client"),
        ))
        assertIs<SealedContent.Opened.Refused>(SealedContent.openMls(
            encoded, SealedContent.Context("other-chat", CLIENT),
        ))
        assertIs<SealedContent.Opened.Refused>(SealedContent.openMls(
            encoded, SealedContent.Context(CHAT),
        ))
        assertIs<SealedContent.Opened.Refused>(SealedContent.openMls(
            "legacy raw text".encodeToByteArray(), CONTEXT,
        ))
        val legacy = byteArrayOf(1) + Json.encodeToString(MessageContent.serializer(), content).encodeToByteArray()
        assertIs<SealedContent.Opened.Refused>(SealedContent.openMls(legacy, CONTEXT))
        val missingId = SealedContent.encode(content, SealedContent.Context(CHAT))
        assertIs<SealedContent.Opened.Refused>(SealedContent.openMls(missingId, CONTEXT))
    }

    @Test
    fun mlsGroupTitleHasTheCanonicalBoundShapeRequiredForNativeCompletion() {
        val title = MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.TitleChanged, "", "", "Family 💬",
        ))
        val payload = SealedContent.encodeMls(title, CONTEXT)
        assertEquals(2, payload[0].toInt())
        val bound = Json.parseToJsonElement(payload.decodeToString(startIndex = 1)).jsonObject
        assertEquals(CHAT, bound.getValue("conversationId").jsonPrimitive.content)
        assertEquals(CLIENT, bound.getValue("clientId").jsonPrimitive.content)
        val content = bound.getValue("content").jsonObject
        assertEquals("com.metoly.metochat.core.model.message.MessageContent.System",
            content.getValue("type").jsonPrimitive.content)
        val event = content.getValue("event").jsonObject
        assertEquals("TitleChanged", event.getValue("kind").jsonPrimitive.content)
        assertEquals("Family 💬", event.getValue("newTitle").jsonPrimitive.content)
        assertEquals("", event.getValue("actorName").jsonPrimitive.content)
        assertEquals("", event.getValue("memberName").jsonPrimitive.content)
        // The SQLCipher title index requires exactly these four event fields. An optional MLS
        // photo field, even a JSON null, would silently make all new group titles unindexable.
        assertEquals(setOf("kind", "actorName", "memberName", "newTitle"), event.keys)
    }

    @Test
    fun mlsPhotoIsBoundToItsMessageAndDoesNotChangeTheExistingTitleEnvelope() {
        val photo = MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.PhotoChanged, "", "", newPhoto = "opaque-image-bytes",
        ))
        val encoded = SealedContent.encodeMls(photo, CONTEXT)
        val event = Json.parseToJsonElement(encoded.decodeToString(startIndex = 1)).jsonObject
            .getValue("content").jsonObject.getValue("event").jsonObject
        assertEquals("PhotoChanged", event.getValue("kind").jsonPrimitive.content)
        assertEquals("opaque-image-bytes", event.getValue("newPhoto").jsonPrimitive.content)
        assertEquals(photo, assertIs<SealedContent.Opened.Content>(
            SealedContent.openMls(encoded, CONTEXT),
        ).content)
        assertIs<SealedContent.Opened.Refused>(SealedContent.openMls(encoded,
            SealedContent.Context(CHAT, "another-client")))
    }

    @Test
    fun mlsReplyAndMentionsTravelInTheBoundInnerEnvelopeOnly() {
        val reply = ReplyPreview(MessageId("quoted-id"), UserId("author-id"), MessageKind.Text, text = "private quote")
        val mentions = listOf(UserId("mentioned-id"))
        val payload = SealedContent.encodeMls(MessageContent.Text("hey"), CONTEXT, reply, mentions)
        val opened = assertIs<SealedContent.Opened.Content>(SealedContent.openMls(payload, CONTEXT))
        assertEquals(MessageContent.Text("hey"), opened.content)
        assertEquals(reply, opened.replyTo)
        assertEquals(mentions, opened.mentions)
        assertIs<SealedContent.Opened.Refused>(SealedContent.openMls(
            payload, SealedContent.Context(CHAT, "different-client"),
        ))
        assertIs<SealedContent.Opened.Refused>(SealedContent.openMls(
            payload, SealedContent.Context("different-chat", CLIENT),
        ))
    }

    @Test
    fun mlsPlainTextKeepsTheOriginalBoundBytesForProtectedOutboxRetries() {
        val content = MessageContent.Text("same protected attempt")
        assertContentEquals(SealedContent.encode(content, CONTEXT), SealedContent.encodeMls(content, CONTEXT))
        val oldPayload = SealedContent.encode(content, CONTEXT)
        val opened = assertIs<SealedContent.Opened.Content>(SealedContent.openMls(oldPayload, CONTEXT))
        assertEquals(null, opened.replyTo)
        assertTrue(opened.mentions.isEmpty())
    }

    @Test
    fun mlsQuoteCannotCarryAnUnsealedThumbnail() {
        val reply = ReplyPreview(
            MessageId("quoted-id"), UserId("author-id"), MessageKind.Image,
            thumbnail = MediaSource.Local("file:///private/photo.jpg"),
        )
        assertFailsWith<IllegalArgumentException> {
            SealedContent.encodeMls(MessageContent.Text("reply"), CONTEXT, reply)
        }
    }

    @Test
    fun aPayloadWithoutTheVersionByteIsRawTextOfAnEarlierBuild() {
        // Not an envelope: the caller reads these bytes as the message body, which is what a build
        // that sealed the text alone produced.
        assertEquals(
            SealedContent.Opened.RawText("plain text"),
            SealedContent.open("plain text".encodeToByteArray(), CONTEXT),
        )
        assertEquals(SealedContent.Opened.RawText(""), SealedContent.open(ByteArray(0), CONTEXT))
    }

    @Test
    fun anEnvelopeOfTheEarlierVersionStillOpens() {
        // What a build before the message binding wrote: version 1, then the content alone.
        val body = Json.encodeToString(MessageContent.serializer(), MessageContent.Text(body = "old")).encodeToByteArray()
        val legacy = ByteArray(body.size + 1).also { bytes ->
            bytes[0] = 1
            body.copyInto(bytes, destinationOffset = 1)
        }

        // It cannot be checked against a message — that is the recorded limitation of old rows —
        // and it is still the content the sender sealed, not a corrupt payload.
        val opened = assertIs<SealedContent.Opened.Content>(SealedContent.open(legacy, CONTEXT))
        assertEquals(MessageContent.Text(body = "old"), opened.content)
    }

    @Test
    fun aDamagedEnvelopeIsNotMistakenForSomethingElse() {
        val encoded = SealedContent.encode(MessageContent.Text(body = "hi"), CONTEXT)
        val damaged = encoded.copyOf()
        damaged[damaged.lastIndex] = '!'.code.toByte()

        // Ours and unreadable: never re-read as raw text, which would show the JSON as the message.
        assertIs<SealedContent.Opened.Refused>(SealedContent.open(damaged, CONTEXT))
    }

    @Test
    fun textAndBundledStickersAreAlwaysSealed() {
        assertTrue(MessageContent.Text(body = "hi").isSealableEndToEnd)
        assertTrue(MessageContent.Location(point = GeoPoint(0.0, 0.0)).isSealableEndToEnd)
        assertTrue(MessageContent.Sticker(art = StickerArt.Bundled(id = "wave")).isSealableEndToEnd)
    }

    @Test
    fun aFileIsSealedOnlyWhenItsStoredObjectIsCiphertext() {
        val sealed = MediaSource.Remote(path = "chat/1/2/0.jpg", key = FILE_KEY)
        val plain = MediaSource.Remote(path = "chat/1/2/0.jpg")

        assertTrue(MessageContent.Image(image = ImageAttachment(source = sealed)).isSealableEndToEnd)
        // A caption over a plaintext object must not pretend to be private.
        assertFalse(MessageContent.Image(image = ImageAttachment(source = plain)).isSealableEndToEnd)
        // The optimistic copy on the sending device is a local file: not sealed yet.
        assertFalse(MessageContent.Image(image = ImageAttachment(source = MediaSource.Local("file:///tmp/a.jpg"))).isSealableEndToEnd)

        // Every file of an album, and the poster of a video, has to be sealed too.
        assertTrue(
            MessageContent.MultiImage(
                images = listOf(ImageAttachment(source = sealed), ImageAttachment(source = sealed)),
            ).isSealableEndToEnd,
        )
        assertFalse(
            MessageContent.MultiImage(
                images = listOf(ImageAttachment(source = sealed), ImageAttachment(source = plain)),
            ).isSealableEndToEnd,
        )
        assertFalse(
            MessageContent.Video(
                video = VideoAttachment(source = sealed, thumbnail = plain),
            ).isSealableEndToEnd,
        )
        assertTrue(
            MessageContent.Video(
                video = VideoAttachment(source = sealed, thumbnail = sealed),
            ).isSealableEndToEnd,
        )
        assertTrue(
            MessageContent.Audio(audio = AudioAttachment(source = sealed, durationMillis = 1_000)).isSealableEndToEnd,
        )
        assertTrue(
            MessageContent.Document(document = DocumentAttachment(source = sealed, fileName = "a.pdf")).isSealableEndToEnd,
        )
        assertFalse(
            MessageContent.Sticker(art = StickerArt.Uploaded(ImageAttachment(source = plain))).isSealableEndToEnd,
        )
    }

    @Test
    fun pollsCanBeSealedButPlaceholdersCannot() {
        // The poll definition travels inside the sealed message.
        assertTrue(
            MessageContent.Poll(
                poll = MessagePoll(
                    question = "Lunch?",
                    multiple = false,
                    options = listOf(MessagePollOption(id = "1", text = "Yes")),
                ),
            ).isSealableEndToEnd,
        )
        assertFalse(MessageContent.Unsupported.isSealableEndToEnd)
        assertFalse(MessageContent.Deleted.isSealableEndToEnd)
    }

    private companion object {
        const val CHAT = "conversation-1"
        const val CLIENT = "client-1"
        val CONTEXT = SealedContent.Context(conversationId = CHAT, clientId = CLIENT)
        val FILE_KEY = FileKey(key = "a2V5", noncePrefix = "bm9uY2U", chunkSizeBytes = 4 * 1024 * 1024)
    }
}
