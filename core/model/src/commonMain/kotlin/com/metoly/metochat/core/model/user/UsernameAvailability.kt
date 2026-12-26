@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.user

import kotlinx.serialization.Serializable

/** Whether a username can be chosen by the signed-in user. */
@Serializable
public enum class UsernameAvailability {
    /** Nobody has it. */
    Available,

    /** It is the signed-in user's current username. */
    Yours,

    /** Another user has it. */
    Taken,
}
