@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.auth

import kotlinx.serialization.Serializable

/**
 * Domain-level authentication errors. Infrastructure exceptions are mapped to these
 * in `core:data`; the UI maps them to localized strings.
 */
@Serializable
public sealed interface AuthError {

    @Serializable
    public data object InvalidCredentials : AuthError

    @Serializable
    public data object EmailNotConfirmed : AuthError

    @Serializable
    public data object EmailAlreadyRegistered : AuthError

    @Serializable
    public data object InvalidEmail : AuthError

    @Serializable
    public data object WeakPassword : AuthError

    @Serializable
    public data object SamePassword : AuthError

    @Serializable
    public data object InvalidOrExpiredCode : AuthError

    @Serializable
    public data object RateLimited : AuthError

    /**
     * Supabase refused to send another email (project email quota, e.g. 2/hour on the built-in
     * mail service, or the per-user 60 s window).
     */
    @Serializable
    public data object EmailSendLimitReached : AuthError

    /** Supabase could not deliver the email (e.g. SMTP misconfigured or sender domain not verified). */
    @Serializable
    public data object EmailDeliveryFailed : AuthError

    @Serializable
    public data object SignUpDisabled : AuthError

    @Serializable
    public data object ProviderDisabled : AuthError

    @Serializable
    public data object SessionExpired : AuthError

    /** The user cancelled or denied consent on the provider page. */
    @Serializable
    public data object SignInCancelled : AuthError

    @Serializable
    public data object Network : AuthError

    @Serializable
    public data object Unknown : AuthError
}
