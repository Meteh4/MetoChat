@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import com.metoly.metochat.core.domain.message.mimeType
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.ConversationMediaItem
import com.metoly.metochat.core.model.message.MediaFile
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * The name a copy of this file gets on the device (gallery, share sheet, save dialog), e.g.
 * "MetoChat-20261003-165700-2.jpg": when it was sent, plus the position for albums. Audio files
 * keep the name they were sent with. Always the same for the same item, so a downloaded copy is
 * reused.
 */
internal fun ConversationMediaItem.localFileName(timeZone: TimeZone): String {
    (file as? MediaFile.Audio)?.audio?.fileName?.sanitizedName()?.let { return it }
    return copyName(sentAt = sentAt, timeZone = timeZone, position = position, fileCount = fileCount, extension = extension())
}

/**
 * The name a downloaded copy of a message's file keeps — the same shape as [localFileName], so a
 * file downloaded from a bubble and one saved from the viewer are one file with one name, and the
 * device never holds two copies of it.
 *
 * Storage names a file per message ("0.jpg", "1.m4a"), which says nothing to a user reading the
 * storage list, sharing the file, or opening it in another app.
 *
 * @param position the file's place in its message, and [param fileCount] how many the message has:
 *   an album names its copies "…-1.jpg", "…-2.jpg".
 * @param sentName the name the file was sent with, kept when it has one (an audio file, a document).
 */
internal fun mediaCopyName(
    source: MediaSource,
    sentAt: Instant,
    timeZone: TimeZone,
    position: Int = 0,
    fileCount: Int = 1,
    sentName: String? = null,
): String {
    sentName?.sanitizedName()?.let { return it }
    return copyName(sentAt, timeZone, position, fileCount, storedNameOf(source).substringAfterLast('.', ""))
}

private fun copyName(sentAt: Instant, timeZone: TimeZone, position: Int, fileCount: Int, extension: String): String {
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
    val suffix = if (extension.isEmpty()) "" else ".$extension"
    return "MetoChat-$stamp$album$suffix"
}

/** A name a file system accepts and a user can read; `null` when nothing is left of it. */
private fun String.sanitizedName(): String? =
    replace('/', '_').replace('\\', '_').trim().takeIf { it.isNotEmpty() && it != "." && it != ".." }

private fun storedNameOf(source: MediaSource): String = when (source) {
    is MediaSource.Remote -> source.path
    is MediaSource.Local -> source.uri
}.substringAfterLast('/')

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
