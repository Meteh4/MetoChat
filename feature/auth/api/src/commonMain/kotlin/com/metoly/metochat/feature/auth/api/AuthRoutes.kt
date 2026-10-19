@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.api

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic

/** Email + password sign-in, plus Google / Apple. Start destination of the auth graph. */
@Serializable
public data object SignInRoute : NavKey

@Serializable
public data object SignUpRoute : NavKey

/** Enter the email that should receive a password recovery code. */
@Serializable
public data object ForgotPasswordRoute : NavKey

/** Enter the recovery code sent to [email] and choose a new password. */
@Serializable
public data class ResetPasswordRoute(val email: String) : NavKey

/** Enter the sign-up confirmation code sent to [email]. */
@Serializable
public data class VerifyEmailRoute(
    val email: String,
    /** False when arriving from sign-in with an unconfirmed account: no code was sent just now. */
    val codeJustSent: Boolean = true,
) : NavKey

/** Polymorphic serializers so the back stack survives process death on every platform. */
public val authNavKeySerializers: SerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(SignInRoute::class, SignInRoute.serializer())
        subclass(SignUpRoute::class, SignUpRoute.serializer())
        subclass(ForgotPasswordRoute::class, ForgotPasswordRoute.serializer())
        subclass(ResetPasswordRoute::class, ResetPasswordRoute.serializer())
        subclass(VerifyEmailRoute::class, VerifyEmailRoute.serializer())
    }
}
