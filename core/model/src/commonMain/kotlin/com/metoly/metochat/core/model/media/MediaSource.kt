@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.media

import kotlinx.serialization.Serializable

/** Where the bytes of a photo, video, voice message or document are. */
@Serializable
public sealed interface MediaSource {

    /** A file in the app's Supabase Storage bucket, identified by its object path. */
    @Serializable
    public data class Remote(val path: String) : MediaSource

    /**
     * A file on this device: an absolute path or a platform URI (`content://` on Android). Used
     * for messages that are still being sent, so they show at once without a download.
     */
    @Serializable
    public data class Local(val uri: String) : MediaSource
}
