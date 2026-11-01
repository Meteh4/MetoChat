package com.metoly.metochat.core.data.e2ee

import android.content.Context
import com.metoly.metochat.core.data.local.NativeSessionEraser
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Product Android transport for v1+v2 on ONE SQLCipher/OpenMLS handle per installation. Keystore,
 * JNI and SQLCipher work run off the main thread under the same lock. An ordinary read can only
 * open an existing owner/device identity. Never create after a missing/torn key or DB.
 *
 * Registered in Android app DI for enrollment/epoch-1 storage, but independently verified
 * send, ordered membership Commits, signed artifacts and full cross-platform acceptance remain
 * release gates. Device instrumentation tests provision synthetic isolated installations.
 */
internal class AndroidMlsSessionBridge(
    context: Context,
    private val installationIdProvider: () -> String,
    private val vault: AndroidMlsKeyVault = AndroidMlsKeyVault(context),
    private val rotateInstallation: (() -> String)? = null,
) : NativeMlsSessionBridge, NativeSessionEraser {
    private var installationId: String? = null
    private val lock = Mutex()
    private val native by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { MlsNativeJni() }
    private var currentOwner: String? = null
    private var handle: Long = 0

    // Identity creation and durable preference writes are delayed until an IO-dispatched native
    // operation, rather than happening on Application.onCreate while DI creates the eraser.
    private fun installedId(): String = installationId ?: installationIdProvider().also { id ->
        require(validDeviceId(id)) { "Invalid MLS installation ID" }
        installationId = id
    }

    /** Only the authenticated, registered-device onboarding flow may call this in production. */
    suspend fun provisionForRegisteredDevice(ownerId: String, deviceId: String) = ioLocked {
        checkDevice(deviceId)
        val owner = uuidBytes(ownerId)
        // Check that JNI and the ABI are actually present BEFORE reserving a key envelope.
        val jni = native
        check(handle == 0L && currentOwner == null) { "MLS handle already open" }
        val device = installedId()
        val provisioned = vault.provision(ownerId, device)
        try {
            handle = jni.create(provisioned.db.absolutePath.toByteArray(Charsets.UTF_8),
                owner, device.toByteArray(Charsets.US_ASCII), provisioned.key)
            check(handle != 0L) { "MLS database creation failed" }
            currentOwner = ownerId
        } finally {
            provisioned.key.fill(0)
            owner.fill(0)
        }
    }

    /** Fail closed on account changes; the caller's owner lifecycle must erase on sign-out. */
    private fun open(ownerId: String): Long {
        val owner = uuidBytes(ownerId)
        try {
            if (currentOwner != null && currentOwner != ownerId) closeHandle()
            if (handle != 0L) return handle
            val device = installedId()
            val existing = vault.open(ownerId, device)
                ?: error("MLS installation is not provisioned")
            try {
                val opened = native.open(existing.db.absolutePath.toByteArray(Charsets.UTF_8),
                    owner, device.toByteArray(Charsets.US_ASCII), existing.key)
                check(opened != 0L) { "MLS database open failed" }
                handle = opened
                currentOwner = ownerId
                return opened
            } finally {
                existing.key.fill(0)
            }
        } finally {
            owner.fill(0)
        }
    }

    private fun closeHandle() {
        if (handle != 0L) {
            val previous = handle
            handle = 0
            currentOwner = null
            native.close(previous)
        }
    }

    /** Close without deleting protected history (e.g. process background or restart test). */
    suspend fun close() = ioLocked { closeHandle() }

    /** Erase all production MLS owners before SessionLocalDataOwner publishes a new account. */
    override suspend fun eraseAll() = ioLocked {
        closeHandle()
        // Rotate the durable device ID FIRST. A process death after this point cannot reuse an
        // old server-pinned MLS device ID for a new signer. The owner marker is already invalid.
        rotateInstallation?.let { rotate ->
            val next = rotate()
            check(validDeviceId(next) && next != installationId) { "MLS installation rotation failed" }
            installationId = next
        }
        vault.eraseAll()
    }

    /** Explicit sign-out/owner erasure. Other accounts and unrelated files are never touched. */
    suspend fun eraseOwner(ownerId: String, deviceId: String) = ioLocked {
        uuidBytes(ownerId).fill(0)
        checkDevice(deviceId)
        if (currentOwner == ownerId) closeHandle()
        vault.erase(ownerId, installedId())
    }

    override suspend fun signatureKey(ownerId: String, deviceId: String): ByteArray? = ioLocked {
        checkDevice(deviceId)
        uuidBytes(ownerId).fill(0)
        if (currentOwner != null && currentOwner != ownerId) closeHandle()
        // Absent means never provisioned. Corruption/alias loss must throw, not return null.
        // Wipe even this short-lived copy; open() performs the actual second unwrap.
        val existing = if (handle == 0L) vault.open(ownerId, installedId()) else null
        existing?.key?.fill(0)
        if (handle == 0L && existing == null) null
        else native.signatureKey(open(ownerId)).also { check(it.size == 32) }
    }

    override suspend fun observeDirectory(
        ownerId: String, userId: String, revision: Long, devices: List<MlsPinnedDevice>,
    ): MlsDirectoryObservation = ioLocked {
        require(revision > 0 && devices.size in 1..256) { "Invalid MLS directory" }
        val ids = devices.map { it.deviceId }
        require(ids.distinct().size == ids.size && ids.all(::validDeviceId) &&
            devices.all { it.signatureKey.size == 32 }) { "Invalid MLS device roster" }
        val size = 2 + devices.sumOf { 1 + it.deviceId.length + 32 }
        val wire = ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN).apply {
            putShort(devices.size.toShort())
            devices.forEach { member ->
                put(member.deviceId.length.toByte())
                put(member.deviceId.toByteArray(Charsets.US_ASCII))
                put(member.signatureKey)
            }
        }.array()
        val user = uuidBytes(userId)
        try {
            when (native.observeDirectory(open(ownerId), user, revision, wire)) {
                0 -> MlsDirectoryObservation.FirstObservedUnverified
                1 -> MlsDirectoryObservation.UnchangedUnverified
                2 -> MlsDirectoryObservation.Changed
                3 -> MlsDirectoryObservation.Rollback
                else -> error("Invalid MLS directory observation")
            }
        } finally {
            user.fill(0)
        }
    }

    override suspend fun generatePackages(
        ownerId: String, deviceId: String, count: Int, now: Instant, expiresAt: Instant,
    ) = ioLocked {
        checkDevice(deviceId)
        require(count in 1..25 && expiresAt.epochSeconds > now.epochSeconds) {
            "Invalid MLS package supply"
        }
        native.generatePackages(open(ownerId), count, expiresAt.epochSeconds, now.epochSeconds)
    }

    override suspend fun unpublishedPackages(
        ownerId: String, deviceId: String, now: Instant,
    ): List<MlsLocallyPreparedPackage> = ioLocked {
        checkDevice(deviceId)
        val bytes = native.unpublishedPackages(open(ownerId), now.epochSeconds)
        try { decodePackages(bytes) } finally { bytes.fill(0) }
    }

    override suspend fun markPublished(
        ownerId: String, deviceId: String, references: List<ByteArray>,
    ): Boolean = ioLocked {
        checkDevice(deviceId)
        require(references.size in 1..25 && references.all { it.size == 32 }) {
            "Invalid MLS publication confirmation"
        }
        val wire = ByteArray(references.size * 32)
        references.forEachIndexed { index, reference -> reference.copyInto(wire, index * 32) }
        try {
            native.markPublishedBatch(open(ownerId), wire)
            true
        } finally { wire.fill(0) }
    }

    override suspend fun execute(ownerId: String, request: ByteArray): ByteArray = ioLocked {
        require(request.size in 1..2 * 1024 * 1024) { "Invalid MLS request length" }
        native.execute(open(ownerId), request)
    }

    private suspend fun <T> ioLocked(block: () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock { block() }
    }

    private fun checkDevice(deviceId: String) {
        require(deviceId == installedId()) { "MLS installation changed" }
    }

    private fun uuidBytes(value: String): ByteArray {
        val parsed = UUID.fromString(value)
        require(parsed.toString() == value) { "Invalid MLS account ID" }
        return ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
            .putLong(parsed.mostSignificantBits).putLong(parsed.leastSignificantBits).array()
    }

    private fun decodePackages(bytes: ByteArray): List<MlsLocallyPreparedPackage> {
        if (bytes.isEmpty()) return emptyList()
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        require(input.remaining() >= 4) { "Invalid MLS package buffer" }
        val count = input.int
        require(count in 1..100) { "Invalid MLS package count" }
        val packages = ArrayList<MlsLocallyPreparedPackage>(count)
        repeat(count) {
            require(input.remaining() >= 32 + 8 + 4) { "Truncated MLS package buffer" }
            val reference = ByteArray(32)
            input.get(reference)
            val expiry = input.long
            val length = input.int
            require(length in 32..32768 && input.remaining() >= length) { "Invalid MLS package wire" }
            val wire = ByteArray(length)
            input.get(wire)
            packages.add(MlsLocallyPreparedPackage(reference, wire, Instant.fromEpochSeconds(expiry)))
        }
        require(!input.hasRemaining()) { "Trailing MLS package bytes" }
        return packages
    }

    private companion object {
        fun validDeviceId(value: String) = value.length in 8..128 &&
            value.all { (it in 'a'..'z') || (it in 'A'..'Z') || (it in '0'..'9') ||
                it == '_' || it == '-' }
    }
}
