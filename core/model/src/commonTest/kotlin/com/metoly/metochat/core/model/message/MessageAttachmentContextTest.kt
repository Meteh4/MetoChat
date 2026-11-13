@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.AttachmentManifest
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The reader's half of P06-014, before any crypto: which of the files a message names were sealed for a conversation other
 * than the one the message arrived in.
 *
 * The list this produces is what `DecryptMessageUseCase` refuses on, so it has to be complete — a file that is missed here
 * is a file the comparison never reaches — and it has to stay quiet about v1, which makes no claim about a conversation.
 */
class MessageAttachmentContextTest {

    @Test
    fun aPhotoOfAnotherConversationIsListedAndItsOwnIsNot() {
        val own = manifest(context = CHAT.value)
        val foreign = manifest(context = OTHER.value)

        assertTrue(MessageContent.Image(image(own)).manifestsSealedOutside(CHAT).isEmpty())
        assertEquals(listOf(foreign), MessageContent.Image(image(foreign)).manifestsSealedOutside(CHAT))
    }

    @Test
    fun everyFileOfAnAlbumIsCheckedNotJustTheFirst() {
        // One album is one message, so a single foreign manifest is enough to refuse all of it.
        val content = MessageContent.MultiImage(
            listOf(image(manifest(context = CHAT.value)), image(manifest(context = OTHER.value))),
        )

        assertEquals(1, content.manifestsSealedOutside(CHAT).size)
        assertEquals(2, content.attachmentManifests().size)
    }

    @Test
    fun aVersionOneManifestMakesNoClaimAndIsNeverListed() {
        // Every message sent before v2 has one of these; treating "unknown" as "wrong" would hide the whole history.
        val legacy = AttachmentManifest(
            version = 1,
            objectPath = PATH,
            plainSizeBytes = PLAIN_SIZE,
            chunkSizeBytes = CHUNK_SIZE,
            chunkCount = 1,
            cipherSizeBytes = PLAIN_SIZE + TAG_SIZE,
            cipherSha256 = "ab".repeat(32),
            finalTag = "cd".repeat(32),
        )

        assertTrue(MessageContent.Image(image(legacy)).manifestsSealedOutside(CHAT).isEmpty())
        assertTrue(MessageContent.Image(image(legacy)).manifestsSealedOutside(OTHER).isEmpty())
    }

    @Test
    fun aVideosPosterFrameIsAFileOfItsOwn() {
        val poster = MediaSource.Remote(path = "$PATH-thumb.jpg", key = KEY, manifest = manifest(context = OTHER.value))
        val content = MessageContent.Video(
            VideoAttachment(source = MediaSource.Remote(path = PATH, key = KEY, manifest = manifest(context = CHAT.value)), thumbnail = poster),
        )

        assertEquals(listOfNotNull(poster.manifest), content.manifestsSealedOutside(CHAT))
    }

    @Test
    fun textAndFilesOnThisDeviceCarryNothingToCheck() {
        assertTrue(MessageContent.Text("hello").manifestsSealedOutside(CHAT).isEmpty())
        assertTrue(
            MessageContent.Image(ImageAttachment(source = MediaSource.Local("content://picked/1")))
                .manifestsSealedOutside(CHAT)
                .isEmpty(),
        )
    }

    @Test
    fun theComparisonIsTheIdItself() {
        // No trimming, no case folding: the value inside the tag is compared with the conversation's value byte for byte, so
        // an id that differs by one character is another conversation.
        val padded = manifest(context = "${CHAT.value} ")

        assertEquals(listOf(padded), MessageContent.Image(image(padded)).manifestsSealedOutside(CHAT))
    }

    @Test
    fun anEnvelopeCarryingAnotherConversationsFileIsRefusedWhenItIsOpened() {
        // Every reader goes through SealedContent.open — the chat, the media viewer, search, starred messages, the
        // notification preview, the export — so the refusal belongs there and not at each caller.
        val sealed = SealedContent.encode(MessageContent.Image(image(manifest(context = OTHER.value))), sealedContext())

        assertTrue(SealedContent.open(sealed, sealedContext()) is SealedContent.Opened.Refused)
    }

    @Test
    fun anEnvelopeCarryingItsOwnConversationsFileOpens() {
        val content = MessageContent.Image(image(manifest(context = CHAT.value)))

        assertEquals(
            SealedContent.Opened.Content(content),
            SealedContent.open(SealedContent.encode(content, sealedContext()), sealedContext()),
        )
    }

    private fun sealedContext() = SealedContent.Context(conversationId = CHAT.value, clientId = "client")

    private fun image(manifest: AttachmentManifest?) = ImageAttachment(
        source = MediaSource.Remote(path = PATH, key = KEY, sizeBytes = PLAIN_SIZE, manifest = manifest),
        sizeBytes = PLAIN_SIZE,
        mimeType = "image/png",
    )

    private fun manifest(context: String?) = AttachmentManifest(
        version = 2,
        objectPath = PATH,
        plainSizeBytes = PLAIN_SIZE,
        chunkSizeBytes = CHUNK_SIZE,
        chunkCount = 1,
        cipherSizeBytes = PLAIN_SIZE + TAG_SIZE,
        cipherSha256 = "ab".repeat(32),
        finalTag = "cd".repeat(32),
        context = context,
    )

    private companion object {
        val CHAT = ConversationId("conversation")
        val OTHER = ConversationId("another-conversation")
        const val PATH = "chat/photos/a.png"
        const val PLAIN_SIZE = 3L
        const val CHUNK_SIZE = 65536
        const val TAG_SIZE = 16L
        val KEY = FileKey(key = "A".repeat(43), noncePrefix = "B".repeat(11), chunkSizeBytes = CHUNK_SIZE)
    }
}
