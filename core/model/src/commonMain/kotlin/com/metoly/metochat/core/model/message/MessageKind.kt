@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import kotlinx.serialization.Serializable

/** The type of a message without its content (chat list previews, analytics, filters). */
@Serializable
public enum class MessageKind {
    Text,
    Image,
    MultiImage,
    Video,
    /** A voice message recorded in the app. */
    Audio,

    /** A picked audio file (music, a recording from another app). */
    AudioFile,
    Document,
    Location,

    /** A sticker: an uploaded image or a bundled one, shown without a bubble. */
    Sticker,

    /** A poll: a question with options, each participant votes (one or several options). */
    Poll,
    /** A server-authored system event, such as a group membership change. */
    System,
    /** A kind this app version does not know yet. */
    Unsupported,

    /** A message deleted for everyone (whatever it was before). */
    Deleted,
    /** E2EE ciphertext message (ADR 0048). */
    Encrypted,
}
