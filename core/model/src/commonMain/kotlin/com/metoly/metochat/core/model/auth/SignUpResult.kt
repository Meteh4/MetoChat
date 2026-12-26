@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.auth

import kotlinx.serialization.Serializable

@Serializable
public sealed interface SignUpResult {

    /** Email confirmation is disabled on the project; the user is signed in immediately. */
    @Serializable
    public data object SignedIn : SignUpResult

    /** A one-time code was emailed and must be verified before a session is issued. */
    @Serializable
    public data class ConfirmationRequired(val email: String) : SignUpResult
}
