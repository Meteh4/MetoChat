@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.user

import com.metoly.metochat.core.model.validation.CodeValidationError
import com.metoly.metochat.core.model.validation.EmailValidationError
import kotlinx.serialization.Serializable

/**
 * Errors of deleting the signed-in user's account (ADR 0036). Validation errors are decided on
 * the device before anything is sent; infrastructure and RPC exceptions are mapped in `core:data`.
 */
@Serializable
public sealed interface AccountDeletionError {

    @Serializable
    public data class InvalidEmail(val reason: EmailValidationError) : AccountDeletionError

    /** The entered email address does not match the signed-in account's email (`MC022`). */
    @Serializable
    public data object EmailMismatch : AccountDeletionError

    @Serializable
    public data class InvalidCode(val reason: CodeValidationError) : AccountDeletionError

    /** The server rejected the verification code as wrong or expired (`MC023`). */
    @Serializable
    public data object InvalidOrExpiredCode : AccountDeletionError

    @Serializable
    public data object RateLimited : AccountDeletionError

    /**
     * Supabase refused to send another verification email (project email quota or the per-user
     * 60-second cooldown window).
     */
    @Serializable
    public data object EmailSendLimitReached : AccountDeletionError

    /** Supabase could not deliver the verification email. */
    @Serializable
    public data object EmailDeliveryFailed : AccountDeletionError

    @Serializable
    public data object SessionExpired : AccountDeletionError

    @Serializable
    public data object Network : AccountDeletionError

    @Serializable
    public data object Unknown : AccountDeletionError
}
