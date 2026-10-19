@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.validation

import kotlinx.serialization.Serializable

@Serializable
public enum class EmailValidationError {
    Blank,
    Invalid,
}

@Serializable
public enum class PasswordValidationError {
    Blank,
    TooShort,
    MissingLetter,
    MissingDigit,
}

@Serializable
public enum class ConfirmPasswordValidationError {
    Blank,
    Mismatch,
}

@Serializable
public enum class DisplayNameValidationError {
    Blank,
    TooShort,
    TooLong,
}

@Serializable
public enum class CodeValidationError {
    Blank,
    Invalid,
}

@Serializable
public enum class UsernameValidationError {
    Blank,
    Invalid,
}

@Serializable
public enum class BioValidationError {
    TooLong,
}
