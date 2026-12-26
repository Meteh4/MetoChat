@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.core.navigation.Navigator
import com.metoly.metochat.feature.auth.api.ForgotPasswordRoute
import com.metoly.metochat.feature.auth.api.ResetPasswordRoute
import com.metoly.metochat.feature.auth.api.SignInRoute
import com.metoly.metochat.feature.auth.api.SignUpRoute
import com.metoly.metochat.feature.auth.api.VerifyEmailRoute
import com.metoly.metochat.feature.auth.impl.ui.forgotpassword.ForgotPasswordDestination
import com.metoly.metochat.feature.auth.impl.ui.resetpassword.ResetPasswordDestination
import com.metoly.metochat.feature.auth.impl.ui.signin.SignInDestination
import com.metoly.metochat.feature.auth.impl.ui.signup.SignUpDestination
import com.metoly.metochat.feature.auth.impl.ui.verifyemail.VerifyEmailDestination

/**
 * Registers the auth destinations. Successful authentication is not navigated here:
 * the app root reacts to the session and swaps the whole graph.
 */
internal class AuthEntryProviderInstaller : EntryProviderInstaller {

    override fun EntryProviderScope<NavKey>.install(navigator: Navigator) {
        entry<SignInRoute> {
            SignInDestination(
                onNavigateToSignUp = { navigator.navigate(SignUpRoute) },
                onNavigateToForgotPassword = { navigator.navigate(ForgotPasswordRoute) },
                onNavigateToVerifyEmail = { email ->
                    navigator.navigate(VerifyEmailRoute(email = email, codeJustSent = false))
                },
            )
        }
        entry<SignUpRoute> {
            SignUpDestination(
                onNavigateBack = { navigator.goBack() },
                onNavigateToVerifyEmail = { email -> navigator.navigate(VerifyEmailRoute(email)) },
            )
        }
        entry<VerifyEmailRoute> { route ->
            VerifyEmailDestination(
                email = route.email,
                codeJustSent = route.codeJustSent,
                onNavigateBack = { navigator.goBack() },
            )
        }
        entry<ForgotPasswordRoute> {
            ForgotPasswordDestination(
                onNavigateBack = { navigator.goBack() },
                onNavigateToResetPassword = { email -> navigator.navigate(ResetPasswordRoute(email)) },
            )
        }
        entry<ResetPasswordRoute> { route ->
            ResetPasswordDestination(
                email = route.email,
                onNavigateBack = { navigator.goBack() },
            )
        }
    }
}
