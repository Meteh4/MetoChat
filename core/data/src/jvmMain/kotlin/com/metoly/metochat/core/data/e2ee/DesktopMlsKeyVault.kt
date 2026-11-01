package com.metoly.metochat.core.data.e2ee

import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.filesDir
import io.github.vinceglb.filekit.path
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.OpenOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.security.SecureRandom
import kotlin.uuid.Uuid

/**
 * Isolated SQLCipher store. macOS Keychain, Windows CurrentUser DPAPI and Linux Secret Service
 * protect the 32-byte DB key; only an explicitly registered device may create a new identity.
 * A missing/locked OS secret, restored DB, wrong owner/device or partial write fails closed.
 * The directory lock prevents two desktop processes from racing one OpenMLS/SQLite identity.
 */
internal class DesktopMlsKeyVault(
    private val root: Path = Path.of(FileKit.filesDir.path).resolve("mls-native"),
    private val platform: String = System.getProperty("os.name").lowercase(),
    private val serviceName: String = DESKTOP_MLS_PRODUCTION_SERVICE,
) {
    internal data class Opened(val db: Path, val key: ByteArray)

    private val lockChannel: FileChannel
    private val processLock: FileLock
    private val macKeychain by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        DesktopMlsMacKeychain(serviceName)
    }
    private val linuxSecret by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        DesktopMlsLinuxSecretService(service = serviceName)
    }
    private val windows: Boolean = platform.startsWith("windows")

    init {
        check(platform.startsWith("mac") || platform.startsWith("linux") || windows) {
            "Unsupported MLS desktop credential store"
        }
        // Product credentials require FileKit's actual app directory. An isolated fixture has
        // an explicit temporary root and MUST NOT initialize or inspect the product FileKit.
        val path = root.toAbsolutePath().normalize()
        if (serviceName == DESKTOP_MLS_PRODUCTION_SERVICE) {
            val productRoot = Path.of(FileKit.filesDir.path).resolve("mls-native")
                .toAbsolutePath().normalize()
            check(path == productRoot) { "Production MLS credential requires the product vault" }
        } else {
            val testId = serviceName.removePrefix(DESKTOP_MLS_TEST_SERVICE_PREFIX)
            check(serviceName.startsWith(DESKTOP_MLS_TEST_SERVICE_PREFIX) &&
                runCatching { Uuid.parse(testId).toString() == testId }.getOrDefault(false) &&
                path.fileName.toString() == "mls-native" &&
                path.parent.fileName.toString().startsWith("metochat-mls-native-test-") &&
                path.startsWith(Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize())) {
                "Invalid isolated MLS test service or vault"
            }
        }
        Files.createDirectories(root.parent)
        check(Files.isDirectory(root.parent, LinkOption.NOFOLLOW_LINKS)) {
            "MLS desktop data directory unavailable"
        }
        ownerOnly(root.parent, directory = true)
        val lockFile = root.parent.resolve("metochat-mls-native.lock")
        lockChannel = FileChannel.open(lockFile, setOf<OpenOption>(StandardOpenOption.CREATE,
            StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS))
        try {
            processLock = lockChannel.tryLock() ?: error("MLS desktop vault is open in another process")
        } catch (failure: Throwable) {
            lockChannel.close()
            throw failure
        }
        ownerOnly(lockFile, directory = false)
    }

    private fun ownerDirectory(ownerId: String): Path = root.resolve(ownerId)
    private fun database(ownerId: String, deviceId: String): Path = ownerDirectory(ownerId).resolve("$deviceId.db")
    private fun marker(ownerId: String, deviceId: String): Path = ownerDirectory(ownerId).resolve("$deviceId.reserved")
    private fun account(ownerId: String, deviceId: String): String = "$ownerId.$deviceId"

    private fun secret(ownerId: String): DesktopMlsSecretStore = when {
        platform.startsWith("mac") -> macKeychain
        platform.startsWith("linux") -> linuxSecret
        windows -> DesktopMlsWindowsDpapi(ownerDirectory(ownerId))
        else -> error("Unsupported MLS desktop credential store")
    }

    /** Null is ONLY a wholly new namespace, not a missing key for an existing native DB. */
    fun open(ownerId: String, deviceId: String): Opened? {
        validate(ownerId, deviceId)
        val store = secret(ownerId)
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            check(!store.hasAny()) { "MLS credential has no database" }
            return null
        }
        check(Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) { "MLS vault root unavailable" }
        val owners = contents(root)
        check(owners.size == 1 && owners.single().fileName.toString() == ownerId &&
            Files.isDirectory(ownerDirectory(ownerId), LinkOption.NOFOLLOW_LINKS)) {
            "MLS installation or account has changed"
        }
        val entries = contents(ownerDirectory(ownerId))
        val allowed = allowedFiles(deviceId)
        check(entries.isNotEmpty() && entries.all { entry ->
            entry.fileName.toString() in allowed && Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)
        }) { "MLS installation identity or provisioning is incomplete" }
        val db = database(ownerId, deviceId)
        check(Files.isRegularFile(db, LinkOption.NOFOLLOW_LINKS) &&
            Files.isRegularFile(marker(ownerId, deviceId), LinkOption.NOFOLLOW_LINKS)) {
            "MLS database or reservation is incomplete"
        }
        val key = store.read(account(ownerId, deviceId)) ?: error("MLS OS credential is unavailable")
        if (key.size != 32) {
            key.fill(0)
            error("Invalid MLS database key")
        }
        return Opened(db, key)
    }

    /** Reserve first; a crash before native create leaves a visibly incomplete identity. */
    fun provision(ownerId: String, deviceId: String): Opened {
        check(open(ownerId, deviceId) == null) { "MLS installation already exists" }
        Files.createDirectory(root)
        ownerOnly(root, directory = true)
        val dir = ownerDirectory(ownerId)
        Files.createDirectory(dir)
        ownerOnly(dir, directory = true)
        val reservation = marker(ownerId, deviceId)
        Files.createFile(reservation)
        ownerOnly(reservation, directory = false)
        val key = ByteArray(32).also(SecureRandom()::nextBytes)
        try {
            secret(ownerId).add(account(ownerId, deviceId), key)
            return Opened(database(ownerId, deviceId), key.copyOf())
        } finally { key.fill(0) }
    }

    /** Called after native create, before the handle is exposed to application code. */
    fun confirmCreated(db: Path) {
        check(Files.isRegularFile(db, LinkOption.NOFOLLOW_LINKS)) { "MLS database was not created" }
        ownerOnly(db, directory = false)
    }

    /** Never touch other app files, Room, media, legacy keys, or foreign credential services. */
    fun eraseAll() {
        if (Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            check(Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) { "MLS vault root unavailable" }
            contents(root).forEach { owner ->
                check(validOwner(owner.fileName.toString()) &&
                    Files.isDirectory(owner, LinkOption.NOFOLLOW_LINKS)) { "Unexpected MLS owner" }
                contents(owner).forEach { entry ->
                    check(knownFile(entry.fileName.toString()) &&
                        Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                        "Unexpected MLS vault file"
                    }
                }
            }
        }
        // Invalidate the OS key first; never delete an encrypted DB and leave a reusable signer.
        when {
            platform.startsWith("mac") -> macKeychain.eraseAll()
            platform.startsWith("linux") -> linuxSecret.eraseAll()
            windows -> Unit // DPAPI blobs are stored ONLY beneath the validated vault root.
        }
        if (Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            contents(root).forEach { owner ->
                // On Windows delete the DPAPI envelope before its SQLCipher database.
                val entries = contents(owner)
                entries.filter { it.fileName.toString().endsWith(".protected") }
                    .forEach(Files::delete)
                entries.filterNot { it.fileName.toString().endsWith(".protected") }
                    .forEach(Files::delete)
                Files.delete(owner)
            }
            Files.delete(root)
        }
    }

    private fun allowedFiles(deviceId: String): Set<String> = setOf(
        "$deviceId.db", "$deviceId.db-wal", "$deviceId.db-shm", "$deviceId.db-journal",
        "$deviceId.reserved",
    ) + if (windows) setOf("$deviceId.protected") else emptySet()

    private fun knownFile(name: String): Boolean {
        // An interrupted Windows DPAPI envelope staging write is invalid for open, but must
        // still be removable during the owner-checked sign-out cleanup.
        if (windows && name.matches(Regex("metochat-mls-[A-Za-z0-9_-]{6,64}\\.tmp"))) return true
        val device = when {
            name.endsWith(".db-wal") -> name.removeSuffix(".db-wal")
            name.endsWith(".db-shm") -> name.removeSuffix(".db-shm")
            name.endsWith(".db-journal") -> name.removeSuffix(".db-journal")
            name.endsWith(".db") -> name.removeSuffix(".db")
            name.endsWith(".reserved") -> name.removeSuffix(".reserved")
            windows && name.endsWith(".protected") -> name.removeSuffix(".protected")
            else -> return false
        }
        return validDevice(device)
    }

    private fun contents(directory: Path): List<Path> =
        Files.newDirectoryStream(directory).use { stream -> stream.toList() }

    private fun ownerOnly(path: Path, directory: Boolean) {
        if (windows) return // CurrentUser DPAPI protects the key; files inherit the user profile ACL.
        val permissions = mutableSetOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
        if (directory) permissions += PosixFilePermission.OWNER_EXECUTE
        Files.setPosixFilePermissions(path, permissions)
    }

    private fun validate(ownerId: String, deviceId: String) {
        require(validOwner(ownerId) && validDevice(deviceId)) { "Invalid MLS owner or device" }
    }

    private fun validOwner(value: String): Boolean =
        runCatching { Uuid.parse(value).toString() == value }.getOrDefault(false)

    private fun validDevice(value: String): Boolean = value.length in 8..128 &&
        value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }
}
