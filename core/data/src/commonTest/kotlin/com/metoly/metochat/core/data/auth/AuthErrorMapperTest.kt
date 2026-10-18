@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.auth

import com.metoly.metochat.core.model.auth.AuthError
import kotlin.test.Test
import kotlin.test.assertEquals

class AuthErrorMapperTest {

    @Test
    fun unknownThrowableMapsToUnknown() {
        assertEquals(AuthError.Unknown, IllegalStateException("boom").toAuthError())
    }

    @Test
    fun callbackAccessDeniedMapsToCancelled() {
        assertEquals(AuthError.SignInCancelled, authErrorFromCallbackCode(errorCode = null, error = "access_denied"))
    }

    @Test
    fun callbackOtpExpiredMapsToInvalidCode() {
        assertEquals(
            AuthError.InvalidOrExpiredCode,
            authErrorFromCallbackCode(errorCode = "otp_expired", error = "access_denied"),
        )
    }

    @Test
    fun callbackUnknownCodeMapsToUnknown() {
        assertEquals(AuthError.Unknown, authErrorFromCallbackCode(errorCode = "something_new", error = "server_error"))
    }
}
