package com.metoly.metochat.core.data.e2ee

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest

/**
 * Loads ONLY the manually built Rust SQLCipher engine and its matching JNI shim from this app's
 * packaged resources. Nothing is downloaded, loaded from PATH/java.library.path, or silently
 * replaced with the experimental plaintext probe. A missing/mismatched artifact stops MLS.
 * The distribution's signature and native dependency/license audit are separate release gates.
 */
internal object DesktopMlsNativeLoader {
    private val loaded by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { loadFromPackage() }

    fun ensureLoaded() { loaded }

    private fun loadFromPackage() {
        val os = System.getProperty("os.name").lowercase()
        val arch = when (System.getProperty("os.arch").lowercase()) {
            "aarch64", "arm64" -> "arm64"
            "amd64", "x86_64" -> "x64"
            else -> error("Unsupported MLS desktop architecture")
        }
        val (platform, suffix) = when {
            os.startsWith("mac") -> "macos-$arch" to ".dylib"
            os.startsWith("windows") && arch == "x64" -> "windows-$arch" to ".dll"
            os.startsWith("linux") -> "linux-$arch" to ".so"
            else -> error("Unsupported MLS desktop platform")
        }
        val engine = if (platform.startsWith("windows")) "metochat_mls_native$suffix"
            else "libmetochat_mls_native$suffix"
        val shim = if (platform.startsWith("windows")) "metochat_mls_jni$suffix"
            else "libmetochat_mls_jni$suffix"
        val prefix = "/metochat/mls-native/$platform/"
        val manifest = MlsNativeJni::class.java.getResourceAsStream(prefix + "sha256.txt")
            ?.use { input ->
                val bytes = input.readNBytes(513)
                check(bytes.size <= 512) { "Oversized MLS native artifact manifest" }
                bytes.toString(Charsets.US_ASCII)
            } ?: error("MLS desktop native artifacts are not packaged")
        val rows = manifest.lineSequence().filter { it.isNotBlank() }.toList()
        check(rows.size == 2) { "Invalid MLS native artifact manifest" }
        val hashes = rows.associate { line ->
            val parts = line.trim().split(Regex("\\s+"))
            check(parts.size == 2 && parts[0].matches(Regex("[0-9a-f]{64}")) &&
                parts[1] in setOf(engine, shim)) { "Invalid MLS native artifact manifest" }
            parts[1] to parts[0]
        }
        check(hashes.size == 2 && hashes.keys == setOf(engine, shim)) {
            "Incomplete MLS desktop native artifacts"
        }
        val directory = Files.createTempDirectory("metochat-mls-native-")
        // JVM's temporary directory is normally private; make the extracted executable
        // directory owner-only on POSIX too. Never load from a public writable directory.
        ownerOnly(directory, executable = true)
        for (name in listOf(engine, shim)) {
            val destination = directory.resolve(name)
            val digest = MessageDigest.getInstance("SHA-256")
            val resource = MlsNativeJni::class.java.getResourceAsStream(prefix + name)
                ?: error("Missing MLS desktop native artifact")
            resource.use { input ->
                Files.newOutputStream(destination).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        check(total <= 256L * 1024 * 1024) { "Oversized MLS native artifact" }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
            ownerOnly(destination, executable = false)
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            check(actual == hashes[name]) { "MLS desktop native artifact hash mismatch" }
            destination.toFile().deleteOnExit()
        }
        // A loaded DLL cannot be removed on Windows; JVM cleanup happens at process exit.
        directory.toFile().deleteOnExit()
        System.load(directory.resolve(engine).toAbsolutePath().toString())
        System.load(directory.resolve(shim).toAbsolutePath().toString())
    }

    private fun ownerOnly(path: Path, executable: Boolean) {
        if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) return
        val permissions = mutableSetOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
        if (executable) permissions += PosixFilePermission.OWNER_EXECUTE
        Files.setPosixFilePermissions(path, permissions)
    }
}

/** JNI entrypoints are implemented by the same checked C shim used for the Android product. */
internal class MlsNativeJni {
    init {
        DesktopMlsNativeLoader.ensureLoaded()
        check(abiVersion() == 2 && operationSetVersion() == 1) {
            "Incompatible MLS native operation set"
        }
    }

    external fun abiVersion(): Int
    external fun operationSetVersion(): Int
    external fun create(path: ByteArray, owner: ByteArray, device: ByteArray, key: ByteArray): Long
    external fun open(path: ByteArray, owner: ByteArray, device: ByteArray, key: ByteArray): Long
    external fun close(handle: Long)
    external fun signatureKey(handle: Long): ByteArray
    external fun observeDirectory(handle: Long, user: ByteArray, revision: Long, roster: ByteArray): Int
    external fun generatePackages(handle: Long, count: Int, expiry: Long, now: Long)
    external fun unpublishedPackages(handle: Long, now: Long): ByteArray
    external fun markPublishedBatch(handle: Long, references: ByteArray)
    external fun execute(handle: Long, request: ByteArray): ByteArray
}
