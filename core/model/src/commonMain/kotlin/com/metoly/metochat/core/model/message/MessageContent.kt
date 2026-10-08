package com.metoly.metochat.core.model.message

import kotlinx.serialization.Serializable

/** What a message carries. New kinds (images, files, ...) are added as new subtypes. */
@Serializable
public sealed interface MessageContent {

    @Serializable
    public data class Text(val body: String) : MessageContent
}
