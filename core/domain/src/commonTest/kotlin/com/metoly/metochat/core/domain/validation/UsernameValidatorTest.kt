@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import com.metoly.metochat.core.model.validation.UsernameValidationError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UsernameValidatorTest {

    @Test
    fun blankUsernameIsRejected() {
        listOf("", "   ", "@", " @ ").forEach { assertEquals(UsernameValidationError.Blank, UsernameValidator.validate(it), it) }
    }

    @Test
    fun malformedUsernamesAreRejected() {
        listOf("ab", "a".repeat(21), "john doe", "john-doe", "jöhn", "john.doe")
            .forEach { assertEquals(UsernameValidationError.Invalid, UsernameValidator.validate(it), it) }
    }

    @Test
    fun validUsernamesAreAccepted() {
        listOf("abc", "john_doe", "User42", " @jane ", "a".repeat(20))
            .forEach { assertNull(UsernameValidator.validate(it), it) }
    }

    @Test
    fun normalizeTrimsDropsAtSignAndLowercases() {
        assertEquals("john_doe", UsernameValidator.normalize("  @John_Doe "))
    }
}
