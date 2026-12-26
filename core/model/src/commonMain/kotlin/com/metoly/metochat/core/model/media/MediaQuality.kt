@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.media

import kotlinx.serialization.Serializable

/**
 * How much a photo or a video is reduced before it is sent, chosen per file in the media editor
 * (ADR 0024, ADR 0028). The sizes and encoder settings behind each level are the data layer's
 * (`MessagePreparer`, the video transcoders).
 */
@Serializable
public enum class MediaQuality {

    /** The default: comfortably small, sharp on a phone screen. */
    Standard,

    /** "HD": a larger, less compressed copy for photos and videos whose detail matters. */
    High,
}
