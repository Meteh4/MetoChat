@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Limits of media messages. Mirrored by the database (`send_message`, `message_attachments`) and
 * the `chat-media` Storage bucket (supabase/migrations/20261009120000_media_messages.sql).
 */
public object MessageLimits {

    /** Photos of one album message. */
    public const val MAX_IMAGES: Int = 10

    /** Upload limit of one file (also the Supabase free plan limit). */
    public const val MAX_FILE_BYTES: Long = 50L * 1024 * 1024

    /**
     * Upload limit of the `chat-media` bucket as it stands in Storage: exactly [MAX_FILE_BYTES].
     *
     * A **sealed** file is bigger than the file it seals — one 16-byte GCM tag per 4 MiB chunk —
     * so a file at [MAX_FILE_BYTES] becomes 208 bytes too large and Storage rejects it after it
     * has been sealed and uploaded. Senders check the sealed size against this before the first
     * byte leaves the device (ADR 0048 §2.6); the fix for a sender is to send a slightly smaller
     * file, and the error it shows is the ordinary "file too large".
     */
    public const val MAX_SEALED_FILE_BYTES: Long = 52_428_800

    /** Captions follow the text rules. */
    public const val MAX_CAPTION_LENGTH: Int = MessageValidator.MAX_LENGTH

    public const val MAX_LOCATION_LABEL_LENGTH: Int = 200
    /** Poll question and option lengths, as `send_message`'s poll rules (`create_poll`) accept them. */
    public const val MAX_POLL_QUESTION_LENGTH: Int = 300
    public const val MAX_POLL_OPTION_LENGTH: Int = 100
    public const val MIN_POLL_OPTIONS: Int = 2
    public const val MAX_POLL_OPTIONS: Int = 10

    /** Shorter recordings are discarded (an accidental tap). */
    public val MIN_VOICE_DURATION: Duration = 1.seconds

    /** Recording stops by itself at this length. */
    public val MAX_VOICE_DURATION: Duration = 15.minutes

    /** Bars of a voice message waveform. */
    public const val WAVEFORM_BARS: Int = 48

    /** Longest side of a photo after compression in standard quality. */
    public const val MAX_IMAGE_DIMENSION: Int = 2048

    /** Longest side of a photo sent in high quality ("HD", ADR 0024). */
    public const val MAX_HD_IMAGE_DIMENSION: Int = 4096

    /**
     * A picked video may be this large where videos are reduced before they are sent
     * (ADR 0028): what is uploaded is the reduced copy, which must fit [MAX_FILE_BYTES]. A device
     * that cannot reduce videos accepts [MAX_FILE_BYTES] only (ADR 0044).
     */
    public const val MAX_VIDEO_SOURCE_BYTES: Long = 2L * 1024 * 1024 * 1024

    /** Short side of a video sent in standard quality, in pixels (a 16:9 video becomes 1280×720). */
    public const val VIDEO_STANDARD_SHORT_SIDE: Int = 720

    /** Short side of a video sent in high quality ("HD"). */
    public const val VIDEO_HD_SHORT_SIDE: Int = 1080

    /** Target bit rate of a video re-encoded in standard quality, in bits per second. */
    public const val VIDEO_STANDARD_BITRATE: Int = 2_500_000

    /** Target bit rate of a video re-encoded in high quality, in bits per second. */
    public const val VIDEO_HD_BITRATE: Int = 6_000_000

    /** The least a trimmed video may keep. */
    public val MIN_VIDEO_DURATION: Duration = 1.seconds

    /**
     * Extensions of the audio files that can be sent (the audio picker offers these). Files whose
     * type the platform reports as `audio/…` are accepted too.
     */
    public val AUDIO_FILE_EXTENSIONS: Set<String> = setOf(
        "mp3", "m4a", "aac", "wav", "ogg", "oga", "opus", "flac", "amr", "aif", "aiff",
    )
}
