@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.media

import kotlinx.serialization.Serializable

/** Errors of saving a received photo or video to the device's gallery. */
@Serializable
public sealed interface MediaSaveError {

    /** The file could not be downloaded: no connection. */
    @Serializable
    public data object Network : MediaSaveError

    /** The file does not exist (any more) or the user may not read it. */
    @Serializable
    public data object NotFound : MediaSaveError

    /** Anything else (e.g. the gallery refused the file); details are in the log. */
    @Serializable
    public data object Unknown : MediaSaveError
}
