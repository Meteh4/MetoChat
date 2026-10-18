@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import com.metoly.metochat.core.model.validation.BioValidationError
import com.metoly.metochat.core.model.validation.DisplayNameValidationError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ProfileValidatorsTest {

    @Test
    fun `person names are trimmed and inner whitespace collapsed`() {
        assertEquals("Ada Lovelace", PersonNameValidator.normalize("  Ada \t  Lovelace "))
    }

    @Test
    fun `the first name is required and bounded like the display name`() {
        assertEquals(DisplayNameValidationError.Blank, PersonNameValidator.validateFirstName("  "))
        assertEquals(DisplayNameValidationError.TooShort, PersonNameValidator.validateFirstName("A"))
        assertEquals(DisplayNameValidationError.TooLong, PersonNameValidator.validateFirstName("a".repeat(33)))
        assertNull(PersonNameValidator.validateFirstName("Al"))
    }

    @Test
    fun `the last name is optional and only bounded above`() {
        assertNull(PersonNameValidator.validateLastName(""))
        assertNull(PersonNameValidator.validateLastName("   "))
        assertNull(PersonNameValidator.validateLastName("a".repeat(32)))
        assertEquals(DisplayNameValidationError.TooLong, PersonNameValidator.validateLastName("a".repeat(33)))
    }

    @Test
    fun `a bio is trimmed and an empty one means none`() {
        assertNull(BioValidator.normalize("   \n "))
        assertEquals("Hello", BioValidator.normalize("  Hello \n"))
        assertEquals("One\n\nTwo", BioValidator.normalize("One\n\n\n\nTwo"))
    }

    @Test
    fun `a bio longer than the limit is refused and one at the limit accepted`() {
        assertNull(BioValidator.validate(""))
        assertNull(BioValidator.validate("x".repeat(BioValidator.MAX_LENGTH)))
        assertEquals(BioValidationError.TooLong, BioValidator.validate("x".repeat(BioValidator.MAX_LENGTH + 1)))
    }
}
