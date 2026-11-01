@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.feature.chat.impl.ui.model.GroupEventItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.LinkPreviewUi
import com.metoly.metochat.feature.chat.impl.ui.model.MediaFileUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageStatusUi
import com.metoly.metochat.feature.chat.impl.ui.model.PollUi
import com.metoly.metochat.feature.chat.impl.ui.model.ReplyUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.collections.immutable.persistentListOf

class MessageListContentTypeTest {

    @Test
    fun contentTypesAreUniqueForEachMessageLayoutVariant() {
        val bodies = listOf(
            MessageBodyUi.Text("text"),
            MessageBodyUi.Text("text with preview", linkPreview = LinkPreviewUi(url = "https://example.com", domain = "example.com")),
            MessageBodyUi.Images(persistentListOf(), caption = null),
            MessageBodyUi.Video(
                source = MediaSource.Local("/video.mp4"),
                file = MediaFileUi(fileName = "video.mp4", kind = MediaFileKind.Video),
                thumbnail = null,
                aspectRatio = null,
                durationLabel = null,
                caption = null,
            ),
            MessageBodyUi.Audio(
                source = MediaSource.Local("/voice.ogg"),
                file = MediaFileUi(fileName = "voice.ogg", kind = MediaFileKind.Audio),
                durationMillis = 0L,
                waveform = persistentListOf(),
            ),
            MessageBodyUi.AudioFile(
                source = MediaSource.Local("/audio.mp3"),
                file = MediaFileUi(fileName = "audio.mp3", kind = MediaFileKind.Audio),
                fileName = "audio.mp3",
                durationMillis = null,
                details = "",
                caption = null,
            ),
            MessageBodyUi.Document(MediaSource.Local("/file.pdf"), fileName = "file.pdf", details = "PDF", caption = null),
            MessageBodyUi.Location(latitude = 0.0, longitude = 0.0, label = null),
            MessageBodyUi.Sticker(StickerUi.Bundled("heart")),
            MessageBodyUi.Poll(PollUi(question = "Question", multiple = false, options = persistentListOf())),
            MessageBodyUi.System(
                GroupMembershipEvent(
                    kind = GroupMembershipEvent.Kind.MemberAdded,
                    actorName = "Alex",
                    memberName = "Sam",
                ),
            ),
            MessageBodyUi.Unsupported,
            MessageBodyUi.Deleted,
            MessageBodyUi.Encrypted,
        )
        val reply = ReplyUi(
            messageId = "reply",
            isFromMe = false,
            kind = MessageKind.Text,
            text = "quoted text",
        )
        val contentTypes = buildSet {
            bodies.forEachIndexed { index, body ->
                listOf(false, true).forEach { isMine ->
                    listOf(null, reply).forEachIndexed { replyIndex, quoted ->
                        add(
                            MessageItemUi(
                                key = "$index-$isMine-$replyIndex",
                                clientId = "client-$index",
                                body = body,
                                time = "12:00",
                                isMine = isMine,
                                status = MessageStatusUi.Sent.takeIf { isMine },
                                reply = quoted,
                                isFirstInGroup = true,
                                isLastInGroup = true,
                            ).contentType(),
                        )
                    }
                }
            }
        }

        // Fourteen layouts (including text with preview and sealed content), two sides, two reply states.
        assertEquals(56, contentTypes.size)
        assertFalse(0 in contentTypes || 1 in contentTypes || 2 in contentTypes)
        assertFalse(
            GroupEventItemUi(
                key = "event",
                event = GroupMembershipEvent(
                    kind = GroupMembershipEvent.Kind.MemberAdded,
                    actorName = "Alex",
                    memberName = "Sam",
                ),
                time = "12:00",
                isMine = false,
            ).contentType() in contentTypes,
        )
    }
}
