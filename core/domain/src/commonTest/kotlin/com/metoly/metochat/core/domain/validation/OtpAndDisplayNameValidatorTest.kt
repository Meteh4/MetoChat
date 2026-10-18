@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import com.metoly.metochat.core.model.validation.CodeValidationError
import com.metoly.metochat.core.model.validation.DisplayNameValidationError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OtpAndDisplayNameValidatorTest {

    @Test
    fun otpCodeRules() {
        assertEquals(CodeValidationError.Blank, OtpCodeValidator.validate(""))
        assertEquals(CodeValidationError.Invalid, OtpCodeValidator.validate("12345"))
        assertEquals(CodeValidationError.Invalid, OtpCodeValidator.validate("12345a"))
        assertEquals(CodeValidationError.Invalid, OtpCodeValidator.validate("12345678901"))
        assertNull(OtpCodeValidator.validate("123456"))
        assertNull(OtpCodeValidator.validate(" 123 456 "))
        assertNull(OtpCodeValidator.validate("1234567890"))
    }

    @Test
    fun displayNameRules() {
        assertEquals(DisplayNameValidationError.Blank, DisplayNameValidator.validate("  "))
        assertEquals(DisplayNameValidationError.TooShort, DisplayNameValidator.validate("a"))
        assertEquals(DisplayNameValidationError.TooLong, DisplayNameValidator.validate("a".repeat(33)))
        assertNull(DisplayNameValidator.validate("Mete"))
    }
}
