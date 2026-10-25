@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

/**
 * The public E2EE key directory (`device_keys`, ADR 0048 §2.2).
 *
 * Only public keys ever travel: the private half of a device key never leaves the device. Methods
 * throw Supabase/Ktor exceptions; `core:data` decides which ones are retryable.
 */
public interface DeviceKeyRemoteDataSource {

    /**
     * Publishes (or replaces) this device's public key. Idempotent: called on every start, and
     * after a reinstall with the new key pair.
     */
    public suspend fun publishDeviceKey(deviceId: String, publicKey: String, fingerprint: String)

    /**
     * The public key to seal messages with for [userId], or `null` when that user has not
     * published a key (an older client, or a device that has not signed in yet).
     */
    public suspend fun fetchDeviceKey(userId: String): String?
}
