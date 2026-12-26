@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.ConversationMediaItem
import com.metoly.metochat.core.model.message.MediaFile

/** Where the file of this item is stored. */
public val ConversationMediaItem.source: MediaSource
    get() = when (val file = file) {
        is MediaFile.Photo -> file.image.source
        is MediaFile.Video -> file.video.source
        is MediaFile.Voice -> file.audio.source
        is MediaFile.Audio -> file.audio.source
    }

public val ConversationMediaItem.isVideo: Boolean
    get() = file is MediaFile.Video

/** The file's MIME type, `null` while unknown. */
public val ConversationMediaItem.mimeType: String?
    get() = when (val file = file) {
        is MediaFile.Photo -> file.image.mimeType
        is MediaFile.Video -> file.video.mimeType
        is MediaFile.Voice -> file.audio.mimeType
        is MediaFile.Audio -> file.audio.mimeType
    }
