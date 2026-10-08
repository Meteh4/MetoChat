package com.metoly.metochat.core.model.message

import kotlinx.serialization.Serializable

/** The type of a message without its content (chat list previews, analytics, filters). */
@Serializable
public enum class MessageKind {
    Text,
    Image,
    MultiImage,
    Video,
    Audio,
    Document,
    Location,

    /** A kind this app version does not know yet. */
    Unsupported,

    /** A message deleted for everyone (whatever it was before). */
    Deleted,
}
