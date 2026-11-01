@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.user.IosProtectedLocalStorage
import kotlin.uuid.Uuid
import platform.Foundation.NSData
import platform.Foundation.NSFileProtectionCompleteUntilFirstUserAuthentication
import platform.Foundation.NSFileProtectionKey

/**
 * No-backup SQLCipher database + one owner/device-specific, non-migrating Keychain key.
 * Explicit create is only allowed after authenticated device registration. A missing Keychain
 * item, torn reservation, orphaned file, restored database or changed installation FAILS CLOSED;
 * it must never create a replacement signer during ordinary reads or retries.
 *
 * This namespace is separate from Room, media, the App Group and legacy general preferences.
 * All operations, including erasure, are serialized by IosMlsSessionBridge's mutex.
 */
internal class IosMlsKeyVault(
    private val root: String = "${IosProtectedLocalStorage.base}/mls-native",
    private val keychain: IosMlsKeychain = IosMlsKeychain(),
) {
    internal data class Opened(val db: String, val key: ByteArray)

    private val manager get() = IosProtectedLocalStorage.manager
    private fun ownerDirectory(ownerId: String) = "$root/$ownerId"
    private fun db(ownerId: String, deviceId: String) = "${ownerDirectory(ownerId)}/$deviceId.db"
    private fun marker(ownerId: String, deviceId: String) = "${ownerDirectory(ownerId)}/$deviceId.reserved"
    private fun account(ownerId: String, deviceId: String) = "$ownerId.$deviceId"

    /** Null means this namespace is entirely unused. Partial state is NEVER a new identity. */
    fun open(ownerId: String, deviceId: String): Opened? {
        validateIdentity(ownerId, deviceId)
        if (!manager.fileExistsAtPath(root)) {
            check(!keychain.hasAny()) { "MLS Keychain item has no database" }
            return null
        }
        check(IosProtectedLocalStorage.isDirectory(root)) { "MLS vault root unavailable" }
        val owners = IosProtectedLocalStorage.contents(root)
        if (owners.isEmpty()) {
            check(!keychain.hasAny()) { "MLS Keychain item has no database" }
            // An empty root is a torn create, not proof that the account is new.
            error("MLS vault reservation is incomplete")
        }
        check(owners.size == 1 && owners.single() == ownerId &&
            IosProtectedLocalStorage.isDirectory(ownerDirectory(ownerId))) {
            "MLS installation or account has changed"
        }
        val entries = IosProtectedLocalStorage.contents(ownerDirectory(ownerId))
        val allowed = databaseFiles(deviceId) + "$deviceId.reserved"
        check(entries.isNotEmpty() && entries.all { it in allowed &&
            IosProtectedLocalStorage.isRegularFile("${ownerDirectory(ownerId)}/$it") }) {
            "MLS installation identity changed or provisioning incomplete"
        }
        val database = db(ownerId, deviceId)
        val reservation = marker(ownerId, deviceId)
        check(IosProtectedLocalStorage.isRegularFile(database) &&
            IosProtectedLocalStorage.isRegularFile(reservation)) {
            "MLS database or reservation is incomplete"
        }
        val key = keychain.read(account(ownerId, deviceId))
            ?: error("MLS Keychain key is unavailable")
        return Opened(database, key)
    }

    fun provision(ownerId: String, deviceId: String): Opened {
        check(open(ownerId, deviceId) == null) { "MLS installation already exists" }
        IosProtectedLocalStorage.ensureDirectory(IosProtectedLocalStorage.base)
        IosProtectedLocalStorage.ensureDirectory(root)
        IosProtectedLocalStorage.ensureDirectory(ownerDirectory(ownerId))
        // Reserve a file BEFORE creating the key: a crash at any subsequent step must not be
        // misidentified as a fresh enrollment. Never overwrite an existing Keychain item.
        val reservation = marker(ownerId, deviceId)
        check(IosProtectedLocalStorage.contents(ownerDirectory(ownerId)).isEmpty() &&
            !manager.fileExistsAtPath(reservation)) { "MLS vault is not new" }
        check(manager.createFileAtPath(reservation, NSData(),
            mapOf(NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication))) {
            "MLS vault reservation failed"
        }
        IosProtectedLocalStorage.excludeFromBackup(reservation)
        val key = keychain.randomKey()
        try {
            keychain.add(account(ownerId, deviceId), key)
            return Opened(db(ownerId, deviceId), key.copyOf())
        } finally {
            key.fill(0)
        }
    }

    /** Called immediately after native create and before exposing its handle to consumers. */
    fun confirmCreated(database: String) {
        check(IosProtectedLocalStorage.isRegularFile(database)) { "MLS database not created" }
        check(manager.setAttributes(
            mapOf(NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication),
            ofItemAtPath = database, error = null,
        )) { "MLS database file protection failed" }
        IosProtectedLocalStorage.excludeFromBackup(database)
    }

    /** Delete the Keychain item first; never delete other owners or arbitrary app files. */
    fun erase(ownerId: String, deviceId: String) {
        validateIdentity(ownerId, deviceId)
        val dir = ownerDirectory(ownerId)
        if (manager.fileExistsAtPath(dir)) {
            check(IosProtectedLocalStorage.isDirectory(dir)) { "MLS owner directory unavailable" }
            check(IosProtectedLocalStorage.contents(dir).all { it in
                databaseFiles(deviceId) + "$deviceId.reserved" &&
                IosProtectedLocalStorage.isRegularFile("$dir/$it") }) {
                "MLS vault contains another installation"
            }
        }
        keychain.erase(account(ownerId, deviceId))
        if (manager.fileExistsAtPath(dir)) {
            check(manager.removeItemAtPath(dir, null)) { "MLS owner erasure failed" }
        }
        if (manager.fileExistsAtPath(root) && IosProtectedLocalStorage.contents(root).isEmpty()) {
            check(manager.removeItemAtPath(root, null)) { "MLS vault erasure failed" }
        }
    }

    /** Wipe ONLY this Keychain service and the checked native vault directory, including orphans. */
    fun eraseAll() {
        if (manager.fileExistsAtPath(root)) {
            check(IosProtectedLocalStorage.isDirectory(root)) { "MLS vault root unavailable" }
            IosProtectedLocalStorage.contents(root).forEach { owner ->
                check(validOwner(owner)) { "Unexpected MLS vault owner" }
                val dir = ownerDirectory(owner)
                check(IosProtectedLocalStorage.isDirectory(dir)) { "Unexpected MLS vault entry" }
                IosProtectedLocalStorage.contents(dir).forEach { name ->
                    check(knownVaultFile(name) && IosProtectedLocalStorage.isRegularFile("$dir/$name")) {
                        "Unexpected MLS vault file"
                    }
                }
            }
        }
        // ThisDeviceOnly items also survive an app uninstall on some iOS versions. Remove stale
        // items scoped to this service, even if the database directory no longer exists.
        keychain.eraseAll()
        if (manager.fileExistsAtPath(root)) {
            check(manager.removeItemAtPath(root, null)) { "MLS vault erasure failed" }
        }
    }

    private fun databaseFiles(deviceId: String) = setOf(
        "$deviceId.db", "$deviceId.db-wal", "$deviceId.db-shm", "$deviceId.db-journal",
    )

    private fun knownVaultFile(name: String): Boolean {
        val device = when {
            name.endsWith(".reserved") -> name.removeSuffix(".reserved")
            name.endsWith(".db-wal") -> name.removeSuffix(".db-wal")
            name.endsWith(".db-shm") -> name.removeSuffix(".db-shm")
            name.endsWith(".db-journal") -> name.removeSuffix(".db-journal")
            name.endsWith(".db") -> name.removeSuffix(".db")
            else -> return false
        }
        return validIosMlsDeviceId(device)
    }

    private fun validateIdentity(ownerId: String, deviceId: String) {
        require(validOwner(ownerId) && validIosMlsDeviceId(deviceId)) { "Invalid MLS owner or device" }
    }

    private fun validOwner(value: String) =
        runCatching { Uuid.parse(value).toString() == value }.getOrDefault(false)
}

internal fun validIosMlsDeviceId(value: String): Boolean = value.length in 8..128 &&
    value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }
