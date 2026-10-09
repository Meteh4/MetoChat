package com.metoly.metochat.core.model.media

import kotlinx.serialization.Serializable

/** Errors of reading the device's photo library. */
@Serializable
public sealed interface MediaLibraryError {

    /** This platform has no photo library the app can read (desktop). */
    @Serializable
    public data object Unsupported : MediaLibraryError

    /** The user has not allowed access to their photos. */
    @Serializable
    public data object AccessDenied : MediaLibraryError

    /** The item is gone, or could not be downloaded (e.g. an iCloud photo while offline). */
    @Serializable
    public data object Unavailable : MediaLibraryError

    /** Anything else; details are in the log. */
    @Serializable
    public data object Unknown : MediaLibraryError
}
