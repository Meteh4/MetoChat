package com.metoly.metochat.core.data.e2ee

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Per-installation SQLCipher key, wrapped by a non-exportable Android Keystore AES-GCM key.
 * Neither file is backed up: both live under noBackupFilesDir. An absent Keystore key, torn
 * envelope or orphaned DB is a hard error, NEVER a reason to silently create a new identity.
 * This is OS-backed storage; it does not claim hardware-backed protection on every device.
 *
 * The caller serializes all access, closes the native handle before erasing, and provisions
 * ONLY after authenticated device-session registration. No operation here reads account tokens.
 */
internal class AndroidMlsKeyVault(
    context: Context,
    private val root: File = File(context.applicationContext.noBackupFilesDir, "mls-native"),
    private val aliasPrefix: String = "metochat.mls.v1",
) {
    internal data class Opened(val db: File, val key: ByteArray)

    private fun directory(ownerId: String) = File(root, ownerId)
    private fun database(ownerId: String, deviceId: String) = File(directory(ownerId), "$deviceId.db")
    private fun envelope(ownerId: String, deviceId: String) = File(directory(ownerId), "$deviceId.key")
    private fun alias(ownerId: String, deviceId: String) = "$aliasPrefix.$ownerId.$deviceId"

    private fun keystore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    /** Return null ONLY for a genuinely never-provisioned installation. */
    fun open(ownerId: String, deviceId: String): Opened? {
        val dir = directory(ownerId)
        if (!dir.exists()) return null
        check(dir.isDirectory) { "MLS vault directory unavailable" }
        val entries = dir.listFiles() ?: error("MLS vault directory unavailable")
        val db = database(ownerId, deviceId)
        val blob = envelope(ownerId, deviceId)
        // A missing installation preference must not turn an existing DB for another device ID
        // into a new installation. Nor may we silently ignore a torn provisioning temp file.
        val sidecars = setOf("$deviceId.db-wal", "$deviceId.db-shm", "$deviceId.db-journal")
        check(entries.all { it == db || it == blob || it.isFile && it.name in sidecars }) {
            "MLS installation identity changed"
        }
        if (entries.isEmpty()) return null
        check(db.isFile && blob.isFile) { "MLS vault or database is incomplete" }
        check(blob.length() == ENVELOPE_SIZE.toLong()) { "MLS vault envelope is invalid" }
        val wrapped = blob.readBytes()
        check(wrapped.size == ENVELOPE_SIZE && wrapped.copyOfRange(0, HEADER.size).contentEquals(HEADER)) {
            "MLS vault envelope is invalid"
        }
        val secret = keystore().getKey(alias(ownerId, deviceId), null) as? SecretKey
            ?: error("MLS Keystore key is unavailable")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secret, javax.crypto.spec.GCMParameterSpec(128,
            wrapped.copyOfRange(HEADER.size, HEADER.size + IV_SIZE)))
        // Bind the envelope to this owner/device independently of the native DB owner record.
        cipher.updateAAD("$ownerId:$deviceId".toByteArray(Charsets.US_ASCII))
        val raw = cipher.doFinal(wrapped, HEADER.size + IV_SIZE, KEY_SIZE + TAG_SIZE)
        check(raw.size == KEY_SIZE) { "Invalid MLS database key" }
        return Opened(db, raw)
    }

    /**
     * Explicit one-time provisioning, NOT an open fallback. The marker is reserved before the
     * database is created; a crash at any point leaves a detectable, unusable partial identity.
     * Returning a key does not mean registration or KeyPackage publication has succeeded.
     */
    fun provision(ownerId: String, deviceId: String): Opened {
        check(open(ownerId, deviceId) == null) { "MLS installation already exists" }
        val dir = directory(ownerId)
        check(dir.isDirectory || dir.mkdirs()) { "MLS vault directory unavailable" }
        check(dir.listFiles()?.isEmpty() == true) { "MLS installation identity changed" }
        check(!keystore().containsAlias(alias(ownerId, deviceId))) { "MLS Keystore alias already exists" }
        val blob = envelope(ownerId, deviceId)
        val db = database(ownerId, deviceId)
        check(!db.exists() && blob.createNewFile()) { "MLS vault reservation failed" }
        val secret = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias(ownerId, deviceId),
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build())
        }.generateKey()
        val raw = ByteArray(KEY_SIZE).also(SecureRandom()::nextBytes)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secret)
            cipher.updateAAD("$ownerId:$deviceId".toByteArray(Charsets.US_ASCII))
            val iv = cipher.iv
            check(iv.size == IV_SIZE) { "Unsupported MLS Keystore IV" }
            val sealed = cipher.doFinal(raw)
            check(sealed.size == KEY_SIZE + TAG_SIZE) { "Unsupported MLS Keystore tag" }
            val temporary = File.createTempFile("$deviceId-", ".tmp", dir)
            try {
                FileOutputStream(temporary).use { output ->
                    output.write(HEADER)
                    output.write(iv)
                    output.write(sealed)
                    output.fd.sync()
                }
                check(temporary.renameTo(blob)) { "MLS vault envelope commit failed" }
            } finally {
                // If this fails after reservation, the marker remains incomplete (fail closed).
                temporary.delete()
            }
            return Opened(db, raw.copyOf())
        } finally {
            raw.fill(0)
        }
    }

    /** Erase this exact account/installation. Call on sign-out *before* opening another owner. */
    fun erase(ownerId: String, deviceId: String) {
        val dir = directory(ownerId)
        // Invalidate the wrapped secret first: an interrupted file deletion cannot expose it.
        val store = keystore()
        if (store.containsAlias(alias(ownerId, deviceId))) store.deleteEntry(alias(ownerId, deviceId))
        if (!dir.exists()) return
        val allowed = setOf("$deviceId.db", "$deviceId.db-wal", "$deviceId.db-shm",
            "$deviceId.db-journal", "$deviceId.key")
        val entries = dir.listFiles() ?: error("MLS vault directory unavailable")
        check(entries.all { it.isFile && (it.name in allowed ||
            it.name.startsWith("$deviceId-") && it.name.endsWith(".tmp")) }) {
            "MLS vault contains another installation"
        }
        entries.forEach { check(it.delete()) { "MLS vault deletion failed" } }
        check(dir.delete()) { "MLS vault directory deletion failed" }
    }

    /**
     * Sign-out/account-switch cleanup. Scan only this vault namespace, not filesDir or user data.
     * Deleting the Room owner marker first (by SessionLocalDataOwner) makes a failed/interrupted
     * cleanup retry on the next sign-in, including one to the *same* account. We invalidate the
     * Keystore keys before deleting the encrypted files; unexpected names stop the wipe safely.
     */
    fun eraseAll() {
        val store = keystore()
        if (root.exists()) {
            check(root.isDirectory) { "MLS vault root unavailable" }
            val owners = root.listFiles() ?: error("MLS vault root unavailable")
            for (owner in owners) {
                check(owner.isDirectory && runCatching {
                    java.util.UUID.fromString(owner.name).toString() == owner.name
                }.getOrDefault(false)) { "Unexpected MLS vault owner" }
                val entries = owner.listFiles() ?: error("MLS vault owner directory unavailable")
                val devices = entries.mapNotNull { entry ->
                    when {
                        entry.name.endsWith(".db-journal") -> entry.name.removeSuffix(".db-journal")
                        entry.name.endsWith(".db-wal") -> entry.name.removeSuffix(".db-wal")
                        entry.name.endsWith(".db-shm") -> entry.name.removeSuffix(".db-shm")
                        entry.name.endsWith(".db") -> entry.name.removeSuffix(".db")
                        entry.name.endsWith(".key") -> entry.name.removeSuffix(".key")
                        else -> null
                    }
                }.toSet()
                check(entries.isEmpty() || devices.isNotEmpty()) { "Unrecognized MLS vault file" }
                check(devices.all { DEVICE_ID.matches(it) } && entries.all { entry ->
                    entry.isFile && devices.any { device ->
                        entry.name in setOf("$device.db", "$device.db-wal", "$device.db-shm",
                            "$device.db-journal", "$device.key") ||
                            entry.name.startsWith("$device-") && entry.name.endsWith(".tmp")
                    }
                }) { "Unrecognized MLS vault file" }
                for (device in devices) {
                    val name = alias(owner.name, device)
                    if (store.containsAlias(name)) store.deleteEntry(name)
                }
                entries.forEach { check(it.delete()) { "MLS vault deletion failed" } }
                check(owner.delete()) { "MLS vault owner directory deletion failed" }
            }
            check(root.delete()) { "MLS vault root deletion failed" }
        }
        // A crash may leave a Keystore alias but no file. Remove ONLY this app vault prefix;
        // other aliases (legacy E2EE, test stores, other apps) must not be touched.
        val aliases = store.aliases()
        val orphaned = mutableListOf<String>()
        while (aliases.hasMoreElements()) {
            val name = aliases.nextElement()
            if (name.startsWith("$aliasPrefix.")) orphaned += name
        }
        orphaned.forEach(store::deleteEntry)
    }

    private companion object {
        val DEVICE_ID = Regex("[A-Za-z0-9_-]{8,128}")
        val HEADER = byteArrayOf('M'.code.toByte(), 'C'.code.toByte(), 'K'.code.toByte(), 1)
        const val IV_SIZE = 12
        const val KEY_SIZE = 32
        const val TAG_SIZE = 16
        const val ENVELOPE_SIZE = 4 + IV_SIZE + KEY_SIZE + TAG_SIZE
    }
}
