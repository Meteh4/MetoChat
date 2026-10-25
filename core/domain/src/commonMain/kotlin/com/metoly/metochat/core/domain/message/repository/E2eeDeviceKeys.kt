@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.repository

/**
 * This device's E2EE public key in the server's key directory (`device_keys`, ADR 0048 §2.2).
 *
 * Publishing happens automatically when a conversation is activated; it has to be repeated after
 * a key restore, because the account must advertise the restored key instead of the one of the
 * installation it replaced.
 */
public interface E2eeDeviceKeys {

    /** Publishes (or replaces) this device's public key for the signed-in account. */
    public suspend fun publishDeviceKey()
}
