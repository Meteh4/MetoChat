package com.metoly.metochat.core.data.e2ee

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Base64
import java.util.concurrent.TimeUnit

/** OS credential storage only. A lost/locked secret is NEVER replaced during an ordinary open. */
internal interface DesktopMlsSecretStore {
    fun hasAny(): Boolean
    fun read(account: String): ByteArray?
    fun add(account: String, key: ByteArray)
    fun eraseAll()
}

/** macOS uses Security.framework directly, not `security -w <secret>` (argv exposes secrets). */
internal class DesktopMlsMacKeychain(
    private val service: String = DESKTOP_MLS_PRODUCTION_SERVICE,
) : DesktopMlsSecretStore {
    init { DesktopMlsNativeLoader.ensureLoaded() }
    override fun hasAny(): Boolean = hasAnyNative(service)
    override fun read(account: String): ByteArray? = readNative(service, account)
    override fun add(account: String, key: ByteArray) = addNative(service, account, key)
    override fun eraseAll() = eraseAllNative(service)

    // Native code accepts ONLY the product service or an isolated, UUID-suffixed test service.
    private external fun hasAnyNative(service: String): Boolean
    private external fun readNative(service: String, account: String): ByteArray?
    private external fun addNative(service: String, account: String, key: ByteArray)
    private external fun eraseAllNative(service: String)
}

internal const val DESKTOP_MLS_PRODUCTION_SERVICE = "com.metoly.metochat.mls.native.v1"
internal const val DESKTOP_MLS_TEST_SERVICE_PREFIX = "com.metoly.metochat.mls.test.desktop."

/**
 * Linux Secret Service (system `secret-tool`). A Linux desktop without an unlocked credential
 * service fails closed; there is no file-only/unencrypted fallback. The secret is piped on stdin,
 * not included in argv. This binary is provided by the OS, not bundled or linked into the app.
 */
internal class DesktopMlsLinuxSecretService(
    private val tool: String = "/usr/bin/secret-tool",
    private val service: String = DESKTOP_MLS_PRODUCTION_SERVICE,
) : DesktopMlsSecretStore {
    private val args = listOf("metochat-service", service)

    override fun hasAny(): Boolean {
        // `search --unlock` includes locked entries after unlocking. It also PRINTS secrets;
        // never log its output and wipe the captured bytes immediately after checking presence.
        val result = desktopSecretCommand(listOf(tool, "search", "--all", "--unlock") + args)
        try {
            check(result.code == 0) { "MLS Linux credential service is unavailable" }
            return result.output.isNotEmpty()
        } finally { result.output.fill(0) }
    }

    override fun read(account: String): ByteArray? {
        val result = desktopSecretCommand(listOf(tool, "lookup") + args + listOf("account", account))
        try {
            if (result.code == 1 && result.output.isEmpty()) return null
            check(result.code == 0) { "MLS Linux credential lookup failed" }
            val key = Base64.getDecoder().decode(result.output)
            check(key.size == 32) { "Invalid MLS Linux credential" }
            return key
        } finally { result.output.fill(0) }
    }

    override fun add(account: String, key: ByteArray) {
        require(key.size == 32) { "Invalid MLS database key" }
        // secret-tool updates an existing matching item; do not overwrite any previous identity.
        check(!hasAny()) { "An MLS Linux credential already exists" }
        val encoded = Base64.getEncoder().encode(key)
        try {
            val result = desktopSecretCommand(listOf(tool, "store", "--label=MetoChat MLS database key") +
                args + listOf("account", account), encoded)
            try { check(result.code == 0) { "MLS Linux credential reservation failed" } }
            finally { result.output.fill(0) }
        } finally { encoded.fill(0) }
    }

    override fun eraseAll() {
        // The dedicated service attribute limits erasure to this app, including orphaned items.
        val result = desktopSecretCommand(listOf(tool, "clear") + args)
        try { check(result.code == 0) { "MLS Linux credential erasure failed" } }
        finally { result.output.fill(0) }
        check(!hasAny()) { "MLS Linux credentials remain after erasure" }
    }
}

/**
 * Windows CurrentUser DPAPI. Only ciphertext is stored in the app-private vault. The JNI shim
 * calls CryptProtectData/CryptUnprotectData without starting a process or exporting a password.
 */
internal class DesktopMlsWindowsDpapi(private val ownerDirectory: Path) : DesktopMlsSecretStore {
    init { DesktopMlsNativeLoader.ensureLoaded() }
    private external fun protect(input: ByteArray, context: ByteArray): ByteArray
    private external fun unprotect(input: ByteArray, context: ByteArray): ByteArray

    override fun hasAny(): Boolean = false // all DPAPI blobs are in the checked vault directory

    override fun read(account: String): ByteArray? {
        val file = blob(account)
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return null
        check(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) in 1L..4096L) {
            "MLS Windows protected key is invalid"
        }
        val protected = Files.readAllBytes(file)
        try { return dpapi("Unprotect", protected, account) }
        finally { protected.fill(0) }
    }

    override fun add(account: String, key: ByteArray) {
        require(key.size == 32) { "Invalid MLS database key" }
        val file = blob(account)
        check(!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) { "MLS Windows key already exists" }
        val protected = dpapi("Protect", key, account)
        val temporary = Files.createTempFile(ownerDirectory, "metochat-mls-", ".tmp")
        try {
            FileChannel.open(temporary, StandardOpenOption.WRITE).use { channel ->
                val bytes = ByteBuffer.wrap(protected)
                while (bytes.hasRemaining()) channel.write(bytes)
                channel.force(true)
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            protected.fill(0)
            Files.deleteIfExists(temporary)
        }
    }

    override fun eraseAll() { /* DPAPI files are erased by DesktopMlsKeyVault after validation. */ }

    private fun blob(account: String): Path {
        val device = account.substringAfterLast('.')
        require(device.matches(Regex("[A-Za-z0-9_-]{8,128}"))) { "Invalid MLS device ID" }
        return ownerDirectory.resolve("$device.protected")
    }

    private fun dpapi(operation: String, input: ByteArray, account: String): ByteArray {
        val context = "metochat.mls.v1:$account".toByteArray(Charsets.UTF_8)
        try {
            return when (operation) {
                "Protect" -> protect(input, context)
                "Unprotect" -> unprotect(input, context)
                else -> error("Invalid MLS DPAPI operation")
            }
        } finally { context.fill(0) }
    }
}

private data class DesktopCommandResult(val code: Int, val output: ByteArray)

/** Bounded, non-shell subprocess: never print, persist or interpolate its secret-bearing output. */
private fun desktopSecretCommand(argv: List<String>, stdin: ByteArray? = null): DesktopCommandResult {
    val process = ProcessBuilder(argv).redirectErrorStream(true).start()
    try {
        process.outputStream.use { input -> if (stdin != null) input.write(stdin) }
        if (!process.waitFor(20, TimeUnit.SECONDS)) error("MLS credential service timed out")
        val output = process.inputStream.readNBytes(8193)
        if (output.size > 8192) {
            output.fill(0)
            error("MLS credential response is too large")
        }
        return DesktopCommandResult(process.exitValue(), output)
    } finally {
        if (process.isAlive) process.destroyForcibly()
        process.inputStream.close()
        process.errorStream.close()
    }
}
