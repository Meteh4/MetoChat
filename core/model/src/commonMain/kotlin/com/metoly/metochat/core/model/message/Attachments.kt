@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.model.media.MediaSource
import kotlinx.serialization.Serializable

/**
 * A photo of a message.
 *
 * @property width pixel width as displayed (after EXIF rotation), `null` while unknown.
 * @property height pixel height as displayed, `null` while unknown.
 * @property sizeBytes `null` while unknown (a message that is still being prepared).
 */
@Serializable
public data class ImageAttachment(
    val source: MediaSource,
    val width: Int? = null,
    val height: Int? = null,
    val sizeBytes: Long? = null,
    val mimeType: String? = null,
)

/**
 * A video of a message.
 *
 * @property thumbnail poster frame, `null` when the sending device could not create one.
 * @property durationMillis `null` when the sending device could not read it.
 */
@Serializable
public data class VideoAttachment(
    val source: MediaSource,
    val thumbnail: MediaSource? = null,
    val width: Int? = null,
    val height: Int? = null,
    val durationMillis: Long? = null,
    val sizeBytes: Long? = null,
    val mimeType: String? = null,
    /** Plaintext poster size, separately authenticated when the poster is a sealed MLS object. */
    val thumbnailSizeBytes: Long? = null,
)

/**
 * A voice message.
 *
 * @property waveform loudness over time, 0..100 per bar; empty when unknown.
 */
@Serializable
public data class AudioAttachment(
    val source: MediaSource,
    val durationMillis: Long,
    val waveform: List<Int> = emptyList(),
    val sizeBytes: Long? = null,
    val mimeType: String? = null,
)

/**
 * A picked audio file (music, a recording made in another app), unlike [AudioAttachment] which is
 * a voice message recorded in the app.
 *
 * @property fileName the original name, shown as the title.
 * @property durationMillis `null` when the sending device could not read it (the player finds out).
 */
@Serializable
public data class AudioFileAttachment(
    val source: MediaSource,
    val fileName: String,
    val durationMillis: Long? = null,
    val sizeBytes: Long? = null,
    val mimeType: String? = null,
)

/** A file of any type, shown with its name and opened in another app. */
@Serializable
public data class DocumentAttachment(
    val source: MediaSource,
    val fileName: String,
    val sizeBytes: Long? = null,
    val mimeType: String? = null,
)
