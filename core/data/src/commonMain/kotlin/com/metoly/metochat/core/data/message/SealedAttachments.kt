@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.media.AttachmentManifest
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.message.VideoAttachment

/**
 * Rewrites the optimistic content of an outgoing message — which points at files *on this device* —
 * into the content that is sealed for the recipient (ADR 0048 §2.6).
 *
 * Two things change per file: its [MediaSource.Local] becomes the [MediaSource.Remote] object that
 * was uploaded, and that object carries the [FileKey] that opens it. The result is what travels
 * inside the ciphertext, so the recipient can download a photo it cannot name, and the server can
 * do neither.
 *
 * A file that did not get an object (an upload that failed, a local source with no matching upload)
 * is left as it is: the message then fails the sealability check and is refused, which is what
 * keeps a message from describing a file that is not really there.
 *
 * @param remotePathOf the Storage object a local file was uploaded to, or `null` when unknown.
 * @param keyOf the key that object was sealed with, or `null` for an object left in the clear.
 */
internal fun MessageContent.withSealedFiles(
    remotePathOf: (localUri: String) -> String?,
    keyOf: (remotePath: String) -> FileKey?,
    manifestOf: (remotePath: String) -> AttachmentManifest? = { null },
): MessageContent {
    // The plaintext size travels with the object (ADR 0048 §2.6): the recipient needs it to tell a
    // complete download from one that was cut on a chunk boundary, and only the two people in the
    // conversation ever see it — it is sealed like the rest of the content.
    fun MediaSource.sealedOrSame(sizeBytes: Long?): MediaSource = when (this) {
        is MediaSource.Local -> remotePathOf(uri)
            ?.let { path ->
                val key = keyOf(path)
                MediaSource.Remote(
                    path = path,
                    key = key,
                    sizeBytes = sizeBytes,
                    // The manifest only exists for an object this app sealed (P06-012); a plaintext upload has none.
                    manifest = if (key == null) null else manifestOf(path),
                )
            }
            ?: this
        is MediaSource.Remote -> keyOf(path)
            ?.let { key -> copy(key = key, sizeBytes = sizeBytes, manifest = manifestOf(path) ?: manifest) }
            ?: this
    }

    fun ImageAttachment.sealed(): ImageAttachment = copy(source = source.sealedOrSame(sizeBytes))

    fun VideoAttachment.sealed(): VideoAttachment = copy(
        source = source.sealedOrSame(sizeBytes),
        // A poster frame has no size of its own in the message; only the video's is declared.
        thumbnail = thumbnail?.sealedOrSame(sizeBytes = null),
    )

    return when (this) {
        is MessageContent.Text,
        is MessageContent.Location,
        is MessageContent.Poll,
        is MessageContent.System,
        MessageContent.Unsupported,
        MessageContent.Deleted,
        is MessageContent.Encrypted,
        -> this

        is MessageContent.Image -> copy(image = image.sealed())
        is MessageContent.MultiImage -> copy(images = images.map { it.sealed() })
        is MessageContent.Video -> copy(video = video.sealed())
        is MessageContent.Audio -> copy(audio = audio.copy(source = audio.source.sealedOrSame(audio.sizeBytes)))
        is MessageContent.AudioFile -> copy(audio = audio.copy(source = audio.source.sealedOrSame(audio.sizeBytes)))
        is MessageContent.Document ->
            copy(document = document.copy(source = document.source.sealedOrSame(document.sizeBytes)))

        is MessageContent.Sticker -> copy(
            art = when (val sticker = art) {
                is StickerArt.Bundled -> sticker
                is StickerArt.Uploaded -> StickerArt.Uploaded(sticker.image.sealed())
            },
        )
    }
}
