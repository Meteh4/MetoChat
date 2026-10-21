@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.presence

import kotlinx.serialization.Serializable

/** Domain failures returned by presence privacy operations (ADR 0039). */
@Serializable
public sealed interface PresenceError {

    @Serializable
    public data object InvalidVisibility : PresenceError

    @Serializable
    public data object Unauthorized : PresenceError

    @Serializable
    public data object Network : PresenceError

    @Serializable
    public data object Unknown : PresenceError
}
