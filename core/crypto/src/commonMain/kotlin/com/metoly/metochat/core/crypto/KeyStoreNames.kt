package com.metoly.metochat.core.crypto

/**
 * The names the identity and the trust list are stored under, exported so that a migration can name the class it moves (P01-012).
 *
 * They are part of the storage contract, not of the protocol: a name that appears in two places and is spelled differently in one of them is a secret that silently
 * stops being found.
 */
public const val IDENTITY_KEY_NAME: String = "e2ee_identity"

public const val TRUSTED_DEVICES_KEY_NAME: String = "e2ee_trusted_devices"
