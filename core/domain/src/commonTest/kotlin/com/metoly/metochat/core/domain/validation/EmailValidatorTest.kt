@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import com.metoly.metochat.core.model.validation.EmailValidationError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EmailValidatorTest {

    @Test
    fun blankEmailIsRejected() {
        assertEquals(EmailValidationError.Blank, EmailValidator.validate("   "))
    }

    @Test
    fun malformedEmailsAreRejected() {
        listOf("user", "user@", "@example.com", "user@example", "user@@example.com", "us er@example.com")
            .forEach { assertEquals(EmailValidationError.Invalid, EmailValidator.validate(it), it) }
    }

    @Test
    fun validEmailsAreAccepted() {
        listOf("user@example.com", "first.last+tag@sub.example.co", "  padded@example.com  ")
            .forEach { assertNull(EmailValidator.validate(it), it) }
    }

    @Test
    fun normalizeTrimsWhitespace() {
        assertEquals("user@example.com", EmailValidator.normalize("  user@example.com "))
    }
}
