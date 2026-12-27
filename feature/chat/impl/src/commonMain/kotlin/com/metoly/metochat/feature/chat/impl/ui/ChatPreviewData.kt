@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

/**
 * The messages a chat preview shows: every kind of body, in the order a real list has them
 * (newest first). Kept apart from the previews themselves so both files stay readable.
 */
package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.attachment.AttachmentPickers
import com.metoly.metochat.feature.chat.impl.ui.model.ChatPeerUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import com.metoly.metochat.feature.chat.impl.ui.model.ImageUi
import com.metoly.metochat.feature.chat.impl.ui.model.LinkPreviewUi
import com.metoly.metochat.feature.chat.impl.ui.model.MediaFileUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageStatusUi
import com.metoly.metochat.feature.chat.impl.ui.model.PollOptionUi
import com.metoly.metochat.feature.chat.impl.ui.model.PollUi
import com.metoly.metochat.feature.chat.impl.ui.model.ReactionUi
import com.metoly.metochat.feature.chat.impl.ui.model.ReplyUi
import com.metoly.metochat.feature.chat.impl.ui.model.TextLinkUi
import kotlinx.collections.immutable.persistentListOf

internal val PreviewPeer = ChatPeerUi(title = "Jane Doe", handle = "@jane", avatarUrl = null)

internal val ReadmePreviewChatItems = persistentListOf(
    previewMessage(5, "Saturday it is. I'll book a table!", isMine = true, status = MessageStatusUi.Seen).copy(
        messageId = "readme-reply",
        reply = ReplyUi(
            messageId = "readme-plan",
            isFromMe = false,
            senderName = "Jane",
            kind = MessageKind.Text,
            text = "Coffee by the waterfront this weekend?",
        ),
        reactions = persistentListOf(ReactionUi(emoji = "❤️", count = 1, isMine = false)),
    ),
    previewMessage(4, "", isMine = false).copy(
        messageId = "readme-poll",
        senderName = "Riley",
        body = MessageBodyUi.Poll(
            PollUi(
                question = "When should we meet?",
                multiple = false,
                options = persistentListOf(
                    PollOptionUi(id = "saturday", text = "Saturday, 10 AM", votes = 2, selected = true),
                    PollOptionUi(id = "sunday", text = "Sunday, 11 AM", votes = 1, selected = false),
                ),
            ),
        ),
    ),
    previewMessage(3, "", isMine = false).copy(messageId = "readme-deleted", body = MessageBodyUi.Deleted),
    previewMessage(2, "Coffee by the waterfront this weekend?", isMine = false).copy(
        messageId = "readme-plan",
        senderName = "Jane",
        reactions = persistentListOf(ReactionUi(emoji = "☕", count = 1, isMine = true)),
    ),
    DaySeparatorUi(key = "readme-day", label = DateLabel.Today),
)

internal fun previewMessage(
    id: Int,
    text: String,
    isMine: Boolean,
    status: MessageStatusUi? = null,
    isFirstInGroup: Boolean = true,
    isLastInGroup: Boolean = true,
) = MessageItemUi(
    key = "preview:$id",
    clientId = "client-$id",
    body = MessageBodyUi.Text(text),
    time = "14:0$id",
    isMine = isMine,
    status = status,
    isFirstInGroup = isFirstInGroup,
    isLastInGroup = isLastInGroup,
)

// Newest first, like the real list.
internal val PreviewItems = persistentListOf(
    previewMessage(7, "This one did not go through", isMine = true, status = MessageStatusUi.Failed),
    previewMessage(6, "On my way 🚀", isMine = true, status = MessageStatusUi.Sending, isFirstInGroup = false),
    previewMessage(5, "Perfect, see you there!", isMine = true, status = MessageStatusUi.Seen, isLastInGroup = false).copy(
        messageId = "id-5",
        reply = ReplyUi(messageId = "id-4", isFromMe = false, kind = MessageKind.Text, text = "How about the café at 3?"),
        isEdited = true,
        reactions = persistentListOf(ReactionUi(emoji = "❤️", count = 1, isMine = false)),
    ),
    MessageItemUi(
        key = "preview:deleted",
        clientId = "client-deleted",
        messageId = "id-deleted",
        body = MessageBodyUi.Deleted,
        time = "14:04",
        isMine = false,
        status = null,
        isFirstInGroup = true,
        isLastInGroup = true,
    ),
    MessageItemUi(
        key = "preview:location",
        clientId = "client-location",
        body = MessageBodyUi.Location(latitude = 41.2867, longitude = 36.33, label = "Samsun Clock Tower"),
        time = "14:04",
        isMine = false,
        status = null,
        isFirstInGroup = false,
        isLastInGroup = true,
    ),
    MessageItemUi(
        key = "preview:photo",
        clientId = "client-photo",
        body = MessageBodyUi.Images(
            images = persistentListOf(
                ImageUi(
                    source = MediaSource.Remote("preview/photo.jpg"),
                    file = MediaFileUi(
                        fileName = "MetoChat-20261003-140400.jpg",
                        kind = MediaFileKind.Image,
                        mimeType = "image/jpeg",
                        sizeBytes = 486_211,
                    ),
                    aspectRatio = 0.8f,
                ),
            ),
            caption = "The view from the café",
        ),
        time = "14:04",
        // Somebody else's photo: the preview shows the tile before its file is on this device.
        isMine = false,
        status = null,
        isFirstInGroup = false,
        isLastInGroup = false,
    ),
    MessageItemUi(
        key = "preview:video",
        clientId = "client-video",
        body = MessageBodyUi.Video(
            source = MediaSource.Remote("preview/clip.mp4"),
            file = MediaFileUi(
                fileName = "MetoChat-20261003-140400.mp4",
                kind = MediaFileKind.Video,
                mimeType = "video/mp4",
                sizeBytes = 8_412_660,
            ),
            thumbnail = MediaSource.Remote("preview/clip-poster.jpg"),
            aspectRatio = 1.6f,
            durationLabel = "0:12",
            caption = null,
        ),
        time = "14:04",
        isMine = false,
        status = null,
        isFirstInGroup = false,
        isLastInGroup = false,
    ),
    MessageItemUi(
        key = "preview:voice",
        clientId = "client-voice",
        body = MessageBodyUi.Audio(
            source = MediaSource.Remote("preview/voice.m4a"),
            file = MediaFileUi(
                fileName = "MetoChat-20261003-140400.m4a",
                kind = MediaFileKind.Audio,
                mimeType = "audio/mp4",
                sizeBytes = 96_512,
            ),
            durationMillis = 7_000,
            waveform = persistentListOf(10, 40, 80, 100, 60, 30, 50, 90, 70, 20, 40, 60, 30, 10),
        ),
        time = "14:04",
        isMine = false,
        status = null,
        isFirstInGroup = false,
        isLastInGroup = false,
    ),
    MessageItemUi(
        key = "preview:audio-file",
        clientId = "client-audio-file",
        body = MessageBodyUi.AudioFile(
            source = MediaSource.Remote("preview/song.mp3"),
            file = MediaFileUi(
                fileName = "Midnight Jazz.mp3",
                kind = MediaFileKind.Audio,
                mimeType = "audio/mpeg",
                sizeBytes = 4_928_331,
            ),
            fileName = "Midnight Jazz.mp3",
            durationMillis = 213_000,
            details = "MP3 · 4.9 MB",
            caption = "Our song 🎶",
        ),
        time = "14:04",
        isMine = true,
        status = MessageStatusUi.Seen,
        isFirstInGroup = true,
        isLastInGroup = true,
    ),
    MessageItemUi(
        key = "preview:document",
        clientId = "client-document",
        body = MessageBodyUi.Document(
            source = MediaSource.Remote("preview/menu.pdf"),
            fileName = "Café menu.pdf",
            details = "PDF · 1.2 MB",
            caption = null,
        ),
        time = "14:04",
        isMine = false,
        status = null,
        isFirstInGroup = false,
        isLastInGroup = false,
    ),
    previewMessage(4, "How about the café at 3?", isMine = false).copy(
        messageId = "id-4",
        reactions = persistentListOf(ReactionUi(emoji = "👍", count = 2, isMine = true)),
    ),
    MessageItemUi(
        key = "preview:link",
        clientId = "client-link",
        messageId = "id-link",
        body = MessageBodyUi.Text(
            text = "Menu & directions: https://kotlinlang.org/docs/multiplatform.html",
            links = persistentListOf(
                TextLinkUi(
                    start = 19,
                    end = 65,
                    url = "https://kotlinlang.org/docs/multiplatform.html",
                ),
            ),
            linkPreview = LinkPreviewUi(
                url = "https://kotlinlang.org/docs/multiplatform.html",
                domain = "kotlinlang.org",
                siteName = "Kotlin",
                title = "Kotlin Multiplatform — Share logic and UI across mobile & desktop",
                description = "Build native-quality Android, iOS, and Desktop applications from one codebase.",
            ),
        ),
        time = "14:02",
        isMine = false,
        status = null,
        isFirstInGroup = false,
        isLastInGroup = false,
    ),
    previewMessage(3, "Sure, where?", isMine = false, isFirstInGroup = false, isLastInGroup = false),
    previewMessage(2, "Hey! Want to grab a coffee today?", isMine = true, status = MessageStatusUi.Seen),
    DaySeparatorUi(key = "day:today", label = DateLabel.Today),
    previewMessage(1, "Good night 🌙", isMine = false),
    DaySeparatorUi(key = "day:monday", label = DateLabel.Text("Monday, 5 October")),
)

internal val PreviewNavigation = ChatNavigation(
    onBack = {},
    onOpenMedia = { _, _ -> },
    onOpenLocation = {},
    onPickLocation = {},
    onOpenStarred = {},
    onOpenContact = {},
    onOpenGroup = {},
)
internal val PreviewPickers = AttachmentPickers(pickMedia = {}, takePhoto = {}, pickDocuments = {}, pickAudio = {}, pickStickers = {}, pickStickerPhoto = {})
