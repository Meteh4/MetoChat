@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.model.media.MediaSource

/** Every file of this content that lives in Storage, the poster frame of a video included. */
public fun MessageContent.attachmentSources(): List<MediaSource.Remote> = buildList {
    // Named `addRemote`, not `add`: a local `add` would shadow the list's own and the call inside it would resolve to
    // itself — which compiles and then recurses until the stack ends.
    fun addRemote(source: MediaSource?) {
        if (source is MediaSource.Remote) add(source)
    }
    when (this@attachmentSources) {
        is MessageContent.Image -> addRemote(image.source)
        is MessageContent.MultiImage -> images.forEach { addRemote(it.source) }
        is MessageContent.Video -> {
            addRemote(video.source)
            addRemote(video.thumbnail)
        }
        is MessageContent.Audio -> addRemote(audio.source)
        is MessageContent.AudioFile -> addRemote(audio.source)
        is MessageContent.Document -> addRemote(document.source)
        is MessageContent.Sticker -> (art as? StickerArt.Uploaded)?.let { addRemote(it.image.source) }
        is MessageContent.Text,
        is MessageContent.Location,
        is MessageContent.Poll,
        is MessageContent.System,
        MessageContent.Deleted,
        MessageContent.Unsupported,
        -> Unit
    }
}
