@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import com.metoly.metochat.core.model.validation.ConfirmPasswordValidationError
import com.metoly.metochat.core.model.validation.PasswordValidationError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PasswordPolicyTest {

    @Test
    fun emptyPasswordIsBlank() {
        assertEquals(PasswordValidationError.Blank, PasswordPolicy.validate(""))
    }

    @Test
    fun shortPasswordIsRejected() {
        assertEquals(PasswordValidationError.TooShort, PasswordPolicy.validate("abc12"))
    }

    @Test
    fun passwordWithoutLetterIsRejected() {
        assertEquals(PasswordValidationError.MissingLetter, PasswordPolicy.validate("12345678"))
    }

    @Test
    fun passwordWithoutDigitIsRejected() {
        assertEquals(PasswordValidationError.MissingDigit, PasswordPolicy.validate("abcdefgh"))
    }

    @Test
    fun strongPasswordIsAccepted() {
        assertNull(PasswordPolicy.validate("s3curePassword"))
        assertTrue(PasswordPolicy.check("s3curePassword").isSatisfied)
    }

    @Test
    fun checksReportEachRequirement() {
        val checks = PasswordPolicy.check("abc")
        assertFalse(checks.hasMinLength)
        assertTrue(checks.hasLetter)
        assertFalse(checks.hasDigit)
    }

    @Test
    fun signInOnlyRequiresNonEmptyPassword() {
        assertNull(PasswordPolicy.validateForSignIn("x"))
        assertEquals(PasswordValidationError.Blank, PasswordPolicy.validateForSignIn(""))
    }

    @Test
    fun confirmationMustMatch() {
        assertEquals(ConfirmPasswordValidationError.Blank, PasswordPolicy.validateConfirmation("a1b2c3d4", ""))
        assertEquals(ConfirmPasswordValidationError.Mismatch, PasswordPolicy.validateConfirmation("a1b2c3d4", "a1b2c3d5"))
        assertNull(PasswordPolicy.validateConfirmation("a1b2c3d4", "a1b2c3d4"))
    }
}
