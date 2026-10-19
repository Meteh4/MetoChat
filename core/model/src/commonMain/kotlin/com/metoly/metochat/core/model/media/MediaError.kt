@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.media

import kotlinx.serialization.Serializable

/** Errors of reading stored media (playback links, downloads). */
@Serializable
public sealed interface MediaError {

    /** The file does not exist (any more) or the user may not read it. */
    @Serializable
    public data object NotFound : MediaError

    @Serializable
    public data object SessionExpired : MediaError

    @Serializable
    public data object Network : MediaError

    @Serializable
    public data object Unknown : MediaError
}
