package com.metoly.metochat.feature.chat.impl.ui.media

import com.metoly.metochat.core.domain.message.mimeType
import com.metoly.metochat.core.model.message.ConversationMediaItem
import com.metoly.metochat.core.model.message.MediaFile
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * The name a copy of this file gets on the device (gallery, share sheet, save dialog), e.g.
 * "MetoChat-20261003-165700-2.jpg": when it was sent, plus the position for albums. Audio files
 * keep the name they were sent with. Always the same for the same item, so a downloaded copy is
 * reused.
 */
internal fun ConversationMediaItem.localFileName(timeZone: TimeZone): String {
    (file as? MediaFile.Audio)?.audio?.fileName
        ?.replace('/', '_')?.replace('\\', '_')?.trim()
        ?.takeIf { it.isNotEmpty() && it != "." && it != ".." }
        ?.let { return it }
    val time = sentAt.toLocalDateTime(timeZone)
    val stamp = buildString {
        append(time.year.pad(YEAR_DIGITS))
        append(time.month.ordinal.plus(1).pad(2))
        append(time.day.pad(2))
        append('-')
        append(time.hour.pad(2))
        append(time.minute.pad(2))
        append(time.second.pad(2))
    }
    val album = if (fileCount > 1) "-${position + 1}" else ""
    return "MetoChat-$stamp$album.${extension()}"
}

private const val YEAR_DIGITS = 4

private fun Int.pad(length: Int): String = toString().padStart(length, '0')

private fun ConversationMediaItem.extension(): String {
    val type = mimeType?.lowercase()
    return when (file) {
        is MediaFile.Photo -> when (type) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            "image/heic" -> "heic"
            "image/heif" -> "heif"
            else -> "jpg"
        }
        is MediaFile.Video -> when (type) {
            "video/quicktime" -> "mov"
            "video/webm" -> "webm"
            "video/3gpp" -> "3gp"
            else -> "mp4"
        }
        is MediaFile.Voice, is MediaFile.Audio -> when (type) {
            "audio/mpeg" -> "mp3"
            "audio/aac" -> "aac"
            "audio/ogg" -> "ogg"
            "audio/opus" -> "opus"
            "audio/wav", "audio/x-wav" -> "wav"
            "audio/flac" -> "flac"
            else -> "m4a"
        }
    }
}
