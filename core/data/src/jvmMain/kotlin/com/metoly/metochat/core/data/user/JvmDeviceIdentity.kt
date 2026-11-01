@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import com.metoly.metochat.core.data.settings.DevicePreferencesDataSource
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.filesDir
import io.github.vinceglb.filekit.path
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import kotlin.uuid.Uuid

/**
 * Desktop installation identity, independent of the backed-up general preferences. Restoring
 * those preferences on a new computer must not reuse a server-pinned device ID with a new signer.
 * A missing ID with an existing MLS vault is rejected by the vault, not silently re-enrolled.
 */
internal class JvmDeviceIdentity(
    private val preferences: DevicePreferencesDataSource,
    directory: Path = Path.of(FileKit.filesDir.path),
) : DeviceIdentity {
    private val lock = Any()
    private val file = directory.resolve("metochat-installation-id")

    override fun deviceInfo(): LocalDeviceInfo {
        val osName = System.getProperty("os.name")?.trim().orEmpty()
        val osVersion = System.getProperty("os.version")?.trim()?.takeIf { it.isNotEmpty() }
        return LocalDeviceInfo(
            deviceId = installationId(),
            deviceName = osName.ifBlank { "Desktop" },
            platform = DevicePlatform.DESKTOP,
            osVersion = listOfNotNull(osName.takeIf { it.isNotEmpty() }, osVersion)
                .joinToString(" ").ifBlank { null },
            appVersion = null,
        )
    }

    /** Called after SessionLocalDataOwner invalidates the durable account owner marker. */
    fun rotateInstallationId(): String = synchronized(lock) {
        val old = readExisting()
        storeNewId().also { check(it != old) { "Desktop installation rotation failed" } }
    }

    private fun installationId(): String = synchronized(lock) {
        readExisting()?.also { preferences.putString(DEVICE_ID_PREFERENCE_KEY, null) }
            ?: storeNewId()
    }

    private fun readExisting(): String? {
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return null
        check(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) == 36L) {
            "Desktop installation identity is unavailable"
        }
        val id = Files.readString(file, Charsets.US_ASCII)
        check(runCatching { Uuid.parse(id).toString() == id }.getOrDefault(false)) {
            "Desktop installation identity is invalid"
        }
        return id
    }

    private fun storeNewId(): String {
        Files.createDirectories(file.parent)
        check(Files.isDirectory(file.parent, LinkOption.NOFOLLOW_LINKS)) {
            "Desktop installation directory unavailable"
        }
        if (!System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
            Files.setPosixFilePermissions(file.parent, setOf(PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE))
        }
        val generated = Uuid.random().toString()
        val temporary = Files.createTempFile(file.parent, "metochat-installation-", ".tmp")
        try {
            if (!System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
                Files.setPosixFilePermissions(temporary, setOf(PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE))
            }
            FileChannel.open(temporary, StandardOpenOption.WRITE).use { channel ->
                val bytes = ByteBuffer.wrap(generated.toByteArray(Charsets.US_ASCII))
                while (bytes.hasRemaining()) channel.write(bytes)
                channel.force(true)
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
            preferences.putString(DEVICE_ID_PREFERENCE_KEY, null)
            return generated
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
}
