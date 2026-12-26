@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.AudioAttachment
import com.metoly.metochat.core.model.message.AudioFileAttachment
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.DocumentAttachment
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.MediaFile
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessage
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.model.message.VideoAttachment
import com.metoly.metochat.core.model.message.isVisual
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class ConversationMediaMapperTest {

    private val me = UserId("me")
    private val jane = UserId("jane")
    private val conversation = ConversationId("conversation")
    private val sentAt = Instant.parse("2026-10-03T13:57:00Z")

    private fun photo(name: String) = ImageAttachment(MediaSource.Remote("c/$name.jpg"))

    private fun message(clientId: String, content: MessageContent, sender: UserId = jane) = Message(
        id = MessageId("id-$clientId"),
        clientId = ClientMessageId(clientId),
        conversationId = conversation,
        senderId = sender,
        content = content,
        sentAt = sentAt,
    )

    @Test
    fun mediaAreNewestFirstWithAlbumsFromTheirLastFile() {
        val timeline = MessageTimeline(
            viewerId = me,
            // Newest first, like the chat.
            messages = listOf(
                message("text", MessageContent.Text("Nice")),
                message("album", MessageContent.MultiImage(listOf(photo("a0"), photo("a1"), photo("a2")))),
                message("video", MessageContent.Video(VideoAttachment(MediaSource.Remote("c/v.mp4")))),
            ),
            hasOlderMessages = true,
            isLoaded = true,
        )

        val media = timeline.toConversationMedia()

        assertEquals(
            listOf("album" to 2, "album" to 1, "album" to 0, "video" to 0),
            media.items.map { it.clientId.value to it.position },
        )
        assertTrue(media.items.take(3).all { it.fileCount == 3 })
        assertTrue(media.items.last().file is MediaFile.Video)
        assertTrue(media.hasOlderMessages)
        assertTrue(media.isLoaded)
    }

    @Test
    fun voiceMessagesAndAudioFilesAreMediaButDocumentsAreNot() {
        val voice = AudioAttachment(MediaSource.Remote("c/voice.m4a"), durationMillis = 4_000, waveform = listOf(10, 90))
        val song = AudioFileAttachment(MediaSource.Remote("c/song.mp3"), fileName = "Song.mp3", mimeType = "audio/mpeg")
        val timeline = MessageTimeline(
            viewerId = me,
            messages = listOf(
                message("voice", MessageContent.Audio(voice)),
                message("document", MessageContent.Document(DocumentAttachment(MediaSource.Remote("c/a.pdf"), fileName = "a.pdf"))),
                message("song", MessageContent.AudioFile(song, caption = "Listen")),
            ),
            isLoaded = true,
        )

        val media = timeline.toConversationMedia()

        assertEquals(listOf("voice", "song"), media.items.map { it.clientId.value })
        assertEquals(MediaFile.Voice(voice), media.items[0].file)
        assertEquals(MediaFile.Audio(song), media.items[1].file)
        assertEquals(MediaSource.Remote("c/song.mp3"), media.items[1].source)
        assertEquals("audio/mpeg", media.items[1].mimeType)
        assertFalse(media.items.any { it.file.isVisual })
    }

    @Test
    fun unconfirmedMediaComeFirstAndAreTheViewers() {
        val timeline = MessageTimeline(
            viewerId = me,
            messages = listOf(message("stored", MessageContent.Image(photo("s")))),
            outgoing = listOf(
                OutgoingMessage(
                    clientId = ClientMessageId("pending"),
                    conversationId = conversation,
                    content = MessageContent.Image(ImageAttachment(MediaSource.Local("/cache/p.jpg"))),
                    createdAt = sentAt,
                    status = OutgoingMessageStatus.Sending,
                ),
            ),
        )

        val items = timeline.toConversationMedia().items

        assertEquals(listOf("pending", "stored"), items.map { it.clientId.value })
        assertEquals(me, items.first().senderId)
        // Not stored yet: no reply, no delete.
        assertNull(items.first().message)
        assertEquals(jane, items.last().senderId)
    }

    @Test
    fun emptyAlbumsAddNoItemsAndSingleFilesKeepAOneFileCount() {
        val timeline = MessageTimeline(
            viewerId = me,
            messages = listOf(
                message("empty-album", MessageContent.MultiImage(emptyList())),
                message("single", MessageContent.Image(photo("single"))),
            ),
            isLoaded = true,
        )

        val items = timeline.toConversationMedia().items

        assertEquals(listOf("single" to 0), items.map { it.clientId.value to it.position })
        assertEquals(1, items.single().fileCount)
        assertEquals(MediaFile.Photo(photo("single")), items.single().file)
    }

    @Test
    fun deletedAndNonMediaMessagesAreLeftOut() {
        val timeline = MessageTimeline(
            viewerId = me,
            messages = listOf(
                message("deleted", MessageContent.Deleted),
                message("text", MessageContent.Text("Hi")),
            ),
        )

        assertTrue(timeline.toConversationMedia().items.isEmpty())
    }
}
