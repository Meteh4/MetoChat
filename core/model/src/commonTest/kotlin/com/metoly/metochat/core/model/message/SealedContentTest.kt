@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.model.location.GeoPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
            assertEquals(content, SealedContent.decode(SealedContent.encode(content)))
        }
    }

    @Test
    fun aPayloadWithoutTheVersionByteIsRawTextOfAnEarlierBuild() {
        // Not an envelope: the caller reads these bytes as the message body, which is what a build
        // that sealed the text alone produced.
        assertNull(SealedContent.decode("plain text".encodeToByteArray()))
        assertNull(SealedContent.decode(ByteArray(0)))
    }

    @Test
    fun aDamagedEnvelopeIsNotMistakenForSomethingElse() {
        val encoded = SealedContent.encode(MessageContent.Text(body = "hi"))
        val damaged = encoded.copyOf()
        damaged[damaged.lastIndex] = '!'.code.toByte()

        assertNull(SealedContent.decode(damaged))
    }

    @Test
    fun onlyContentThatLeavesNothingInTheClearIsSealed() {
        assertTrue(MessageContent.Text(body = "hi").isSealableEndToEnd)
        assertTrue(MessageContent.Location(point = GeoPoint(0.0, 0.0)).isSealableEndToEnd)
        assertTrue(MessageContent.Sticker(art = StickerArt.Bundled(id = "wave")).isSealableEndToEnd)

        // Files stay readable in the Storage bucket, so sealing their caption would be theatre.
        assertFalse(MessageContent.Unsupported.isSealableEndToEnd)
        assertFalse(MessageContent.Deleted.isSealableEndToEnd)
        // A poll is counted by the server, which cannot read a ciphertext.
        assertFalse(
            MessageContent.Poll(
                poll = MessagePoll(
                    question = "Lunch?",
                    multiple = false,
                    options = listOf(MessagePollOption(id = "1", text = "Yes")),
                ),
            ).isSealableEndToEnd,
        )
    }
}
