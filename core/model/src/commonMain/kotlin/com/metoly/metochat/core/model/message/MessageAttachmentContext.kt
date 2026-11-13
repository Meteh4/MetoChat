@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.AttachmentManifest
import com.metoly.metochat.core.model.media.MediaSource

/**
 * The attachment manifests this content carries, in the order the content lists its files.
 *
 * A manifest describes a sealed object (P06-012): which object, how big, how many chunks, and — from version two — the
 * conversation it was sent in (P06-014). A file stored in the clear, or a message that predates manifests, contributes
 * nothing; a video's poster frame is a file of its own and contributes its own manifest.
 */
public fun MessageContent.attachmentManifests(): List<AttachmentManifest> =
    attachmentSources().mapNotNull { it.manifest }

/**
 * The manifests in this content that were sealed for a conversation **other than** [conversationId].
 *
 * A version one manifest makes no claim about a conversation, so it is never listed: it is not evidence of anything
 * being wrong, only of a message older than the binding. A version two manifest names the conversation it was built
 * for, and inside the tag, so this list is the reader's half of that claim: the sender either copied a manifest from
 * elsewhere or built the message so this device would open another conversation's object. An empty result is the
 * normal case.
 *
 * The comparison is on the raw id and nowhere else: no trimming, no case folding, no normalisation — the value inside
 * the tag is compared with the value of the conversation the row belongs to, byte for byte.
 */
public fun MessageContent.manifestsSealedOutside(conversationId: ConversationId): List<AttachmentManifest> =
    attachmentManifests().filter { it.context != null && it.context != conversationId.value }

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
        // Text, a location, a poll, a system notice, a tombstone and a sealed payload carry no files. The sealed row's
        // content arrives here only after it was opened, so this function runs on plaintext.
        is MessageContent.Text,
        is MessageContent.Location,
        is MessageContent.Poll,
        is MessageContent.System,
        is MessageContent.Encrypted,
        MessageContent.Deleted,
        MessageContent.Unsupported,
        -> Unit
    }
}
