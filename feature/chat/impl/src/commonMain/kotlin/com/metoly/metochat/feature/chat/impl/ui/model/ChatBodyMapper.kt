@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

/**
 * The body of a message as the list draws it: what a stored `MessageContent` becomes, and the
 * small parts around it — a quote, reactions, the shape of a photo, the details line of a file.
 * Kept apart from `ChatItemsMapper`, which builds the rows themselves.
 */
package com.metoly.metochat.feature.chat.impl.ui.model

import com.metoly.metochat.core.domain.message.MessageLinks
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessagePoll
import com.metoly.metochat.core.model.message.MessageReaction
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.ui.media.mediaCopyName
import kotlin.time.Instant
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.datetime.TimeZone

/**
 * The body of a message, ready to render. [sentAt] and [timeZone] name the copies its files get on
 * this device, the way the viewer names a saved one (see [mediaCopyName]).
 *
 * @param mentions the members the message calls by name; [mentionNames] says how each of them is
 *   written after `@`, and [viewerId] makes the reader's own mention the stronger one (ADR 0040).
 */
internal fun MessageContent.toBodyUi(
    sentAt: Instant,
    timeZone: TimeZone,
    mentions: List<UserId> = emptyList(),
    mentionNames: Map<String, String> = emptyMap(),
    viewerId: UserId? = null,
    linkPreview: LinkPreview? = null,
): MessageBodyUi = when (this) {
    is MessageContent.Text -> MessageBodyUi.Text(
        text = body,
        mentions = mentionSpans(text = body, mentions = mentions, names = mentionNames, viewerId = viewerId),
        links = MessageLinks.extractLinks(body)
            .map { span -> TextLinkUi(start = span.start, end = span.end, url = span.url) }
            .toImmutableList(),
        linkPreview = linkPreview?.toLinkPreviewUi(),
    )
    is MessageContent.Image -> MessageBodyUi.Images(persistentListOf(image.toImageUi(sentAt, timeZone)), caption)
    is MessageContent.MultiImage -> MessageBodyUi.Images(
        images.mapIndexed { position, image -> image.toImageUi(sentAt, timeZone, position, images.size) }.toImmutableList(),
        caption,
    )
    is MessageContent.Video -> MessageBodyUi.Video(
        source = video.source,
        file = MediaFileUi(
            fileName = mediaCopyName(video.source, sentAt, timeZone),
            kind = MediaFileKind.Video,
            mimeType = video.mimeType,
            sizeBytes = video.sizeBytes,
        ),
        thumbnail = video.thumbnail,
        aspectRatio = aspectRatio(video.width, video.height),
        durationLabel = video.durationMillis?.let(MediaFormatter::duration),
        caption = caption,
    )
    is MessageContent.Audio -> MessageBodyUi.Audio(
        source = audio.source,
        file = MediaFileUi(
            fileName = mediaCopyName(audio.source, sentAt, timeZone),
            kind = MediaFileKind.Audio,
            mimeType = audio.mimeType,
            sizeBytes = audio.sizeBytes,
        ),
        durationMillis = audio.durationMillis,
        waveform = audio.waveform.toImmutableList(),
    )
    is MessageContent.AudioFile -> MessageBodyUi.AudioFile(
        source = audio.source,
        file = MediaFileUi(
            // An audio file keeps the name it was sent with: it is what the user knows it as.
            fileName = mediaCopyName(audio.source, sentAt, timeZone, sentName = audio.fileName),
            kind = MediaFileKind.Audio,
            mimeType = audio.mimeType,
            sizeBytes = audio.sizeBytes,
        ),
        fileName = audio.fileName,
        durationMillis = audio.durationMillis,
        details = documentDetails(audio.fileName, audio.sizeBytes),
        caption = caption,
    )
    is MessageContent.Document -> MessageBodyUi.Document(
        source = document.source,
        fileName = document.fileName,
        details = documentDetails(document.fileName, document.sizeBytes),
        caption = caption,
    )
    is MessageContent.Location -> MessageBodyUi.Location(point.latitude, point.longitude, label)
    is MessageContent.Sticker -> MessageBodyUi.Sticker(art.toStickerUi(sentAt, timeZone))
    is MessageContent.Poll -> MessageBodyUi.Poll(poll.toPollUi())
    is MessageContent.System -> if (event.kind == GroupMembershipEvent.Kind.PhotoChanged) {
        // ChatUiState/MessageBodyUi are serializable (e.g. SavedState). The PNG remains only in
        // native history and the in-memory avatar; the event row needs merely set vs removed.
        MessageBodyUi.System(event.copy(newPhoto = null), photoWasSet = event.newPhoto != null)
    } else MessageBodyUi.System(event)
    // This sealed event is projected onto its target before it reaches the timeline.
    is MessageContent.Reaction, is MessageContent.Edit,
    is MessageContent.Retraction, is MessageContent.PollVote -> MessageBodyUi.Unsupported
    MessageContent.Unsupported -> MessageBodyUi.Unsupported
    MessageContent.Deleted -> MessageBodyUi.Deleted
    // Still encrypted: this device has not opened it (yet), so there is nothing to render — but
    // the message is understood, only sealed, and the bubble says exactly that (ADR 0048 §2.3).
    is MessageContent.Encrypted -> MessageBodyUi.Encrypted
}

/**
 * Where each mention sits in [text]: the `@` and the documented name of every mentioned member,
 * found at a word boundary. A name that is no longer in the text (an edit, or a member who renamed
 * themselves) simply has no span — the bubble then shows plain text, never a highlight of nothing.
 */
internal fun mentionSpans(
    text: String,
    mentions: List<UserId>,
    names: Map<String, String>,
    viewerId: UserId?,
): ImmutableList<MentionUi> {
    if (text.isEmpty() || mentions.isEmpty() || names.isEmpty()) return persistentListOf()
    val spans = ArrayList<MentionUi>(mentions.size)
    mentions.forEach { userId ->
        val name = names[userId.value]?.takeIf { it.isNotBlank() } ?: return@forEach
        val token = "@$name"
        var index = text.indexOf(token, ignoreCase = true)
        while (index >= 0) {
            val end = index + token.length
            val startsToken = index == 0 || !text[index - 1].isLetterOrDigit()
            val endsToken = end == text.length || !text[end].isLetterOrDigit()
            if (startsToken && endsToken && spans.none { span -> index < span.end && end > span.start }) {
                spans += MentionUi(start = index, end = end, isViewer = userId == viewerId)
            }
            index = text.indexOf(token, startIndex = index + 1, ignoreCase = true)
        }
    }
    return spans.sortedBy { it.start }.toImmutableList()
}

/** The quote shown above a reply (and in the composer while replying). */
internal fun ReplyPreview.toReplyUi(
    viewerId: UserId,
    senderNames: Map<String, String> = emptyMap(),
): ReplyUi = ReplyUi(
    messageId = messageId.value,
    isFromMe = senderId == viewerId,
    senderName = if (senderId == viewerId) null else senderNames[senderId.value],
    kind = kind,
    text = text,
    detail = fileName ?: durationMillis?.let(MediaFormatter::duration),
    thumbnail = thumbnail,
)

/** Groups reactions by emoji, in the order each emoji was first given. */
internal fun List<MessageReaction>.toReactionUi(viewerId: UserId): ImmutableList<ReactionUi> {
    if (isEmpty()) return persistentListOf()
    return groupBy { it.emoji }
        .map { (emoji, reactions) -> ReactionUi(emoji = emoji, count = reactions.size, isMine = reactions.any { it.userId == viewerId }) }
        .toImmutableList()
}

private fun ImageAttachment.toImageUi(
    sentAt: Instant,
    timeZone: TimeZone,
    position: Int = 0,
    fileCount: Int = 1,
): ImageUi = ImageUi(
    source = source,
    file = MediaFileUi(
        fileName = mediaCopyName(source, sentAt, timeZone, position, fileCount),
        kind = MediaFileKind.Image,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
    ),
    aspectRatio = aspectRatio(width, height),
)

private fun aspectRatio(width: Int?, height: Int?): Float? =
    if (width != null && height != null && width > 0 && height > 0) width.toFloat() / height else null

/** "PDF · 1.2 MB"; parts that are unknown are left out. */
internal fun documentDetails(fileName: String, sizeBytes: Long?): String {
    val dot = fileName.lastIndexOf('.')
    val extension = if (dot > 0 && dot < fileName.lastIndex) fileName.substring(dot + 1).uppercase() else null
    return listOfNotNull(
        extension?.takeIf { it.length <= MAX_EXTENSION_LABEL_LENGTH },
        sizeBytes?.takeIf { it >= 0 }?.let(MediaFormatter::fileSize),
    ).joinToString(separator = " · ")
}

private const val MAX_EXTENSION_LABEL_LENGTH = 5

private fun StickerArt.toStickerUi(sentAt: Instant, timeZone: TimeZone): StickerUi = when (this) {
    // A sticker is rendered from its bytes, never downloaded on purpose: the name is not used.
    is StickerArt.Uploaded -> StickerUi.Uploaded(image.toImageUi(sentAt, timeZone))
    is StickerArt.Bundled -> StickerUi.Bundled(id)
}

private fun MessagePoll.toPollUi(): PollUi = PollUi(
    question = question,
    multiple = multiple,
    options = options.map { PollOptionUi(it.id, it.text, it.votes, it.selected) }.toImmutableList(),
    votesAvailable = votesAvailable,
)
