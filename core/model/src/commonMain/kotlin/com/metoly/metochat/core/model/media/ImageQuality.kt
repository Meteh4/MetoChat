package com.metoly.metochat.core.model.media

import kotlinx.serialization.Serializable

/**
 * How much a photo is reduced before it is sent, chosen per photo in the media editor (ADR 0024).
 * The sizes and encoder settings behind each level are the data layer's (`MessagePreparer`).
 */
@Serializable
public enum class ImageQuality {

    /** The default: comfortably small, sharp on a phone screen. */
    Standard,

    /** "HD": a larger, less compressed copy for photos whose detail matters. */
    High,
}
