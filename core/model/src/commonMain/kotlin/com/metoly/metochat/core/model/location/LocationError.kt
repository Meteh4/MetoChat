@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.location

import kotlinx.serialization.Serializable

/** Errors of finding the device location and of place lookups. */
@Serializable
public sealed interface LocationError {

    /** The user has not allowed location access. */
    @Serializable
    public data object PermissionDenied : LocationError

    /** Location services are switched off. */
    @Serializable
    public data object Disabled : LocationError

    /** No position could be determined (no fix in time, or no location hardware). */
    @Serializable
    public data object Unavailable : LocationError

    @Serializable
    public data object Network : LocationError

    @Serializable
    public data object Unknown : LocationError
}
