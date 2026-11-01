package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.NativeSessionEraser
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Product Desktop binding for the SAME owner/installation-bound Rust v1+v2 SQLCipher handle.
 * The OS-vault key, JNI and every native operation run on IO under one lock. An ordinary read
 * can only open an existing signer; no missing/corrupt store may create an identity implicitly.
 */
internal class DesktopMlsSessionBridge(
    private val installationIdProvider: () -> String,
    private val vault: DesktopMlsKeyVault = DesktopMlsKeyVault(),
    private val rotateInstallation: (() -> String)? = null,
) : NativeMlsSessionBridge, NativeSessionEraser {
    private val lock = Mutex()
    private val native by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { MlsNativeJni() }
    private var installationId: String? = null
    private var currentOwner: String? = null
    private var handle: Long = 0

    private fun installedId(): String = installationId ?: installationIdProvider().also { id ->
        require(validDevice(id)) { "Invalid MLS installation ID" }
        installationId = id
    }

    /** Only the authenticated, registered-device onboarding flow may create an MLS identity. */
    suspend fun provisionForRegisteredDevice(ownerId: String, deviceId: String) = ioLocked {
        checkDevice(deviceId)
        val owner = nativeMlsUuidBytes(ownerId)
        try {
            val engine = native // ABI/artifact check BEFORE reserving the OS credential
            check(handle == 0L && currentOwner == null) { "MLS handle is already open" }
            val reserved = vault.provision(ownerId, installedId())
            try {
                val created = engine.create(reserved.db.toString().toByteArray(Charsets.UTF_8),
                    owner, installedId().toByteArray(Charsets.US_ASCII), reserved.key)
                check(created != 0L) { "MLS database creation failed" }
                try {
                    vault.confirmCreated(reserved.db)
                } catch (failure: Throwable) {
                    engine.close(created)
                    throw failure
                }
                handle = created
                currentOwner = ownerId
            } finally { reserved.key.fill(0) }
        } finally { owner.fill(0) }
    }

    private fun open(ownerId: String): Long {
        val owner = nativeMlsUuidBytes(ownerId)
        try {
            if (currentOwner != null && currentOwner != ownerId) closeHandle()
            if (handle != 0L) return handle
            val existing = vault.open(ownerId, installedId())
                ?: error("MLS installation is not provisioned")
            try {
                val opened = native.open(existing.db.toString().toByteArray(Charsets.UTF_8),
                    owner, installedId().toByteArray(Charsets.US_ASCII), existing.key)
                check(opened != 0L) { "MLS database open failed" }
                handle = opened
                currentOwner = ownerId
                return opened
            } finally { existing.key.fill(0) }
        } finally { owner.fill(0) }
    }

    private fun closeHandle() {
        if (handle != 0L) {
            val previous = handle
            handle = 0
            currentOwner = null
            native.close(previous)
        }
    }

    /** Close without erasing protected history (e.g. app restart). */
    suspend fun close() = ioLocked { closeHandle() }

    /** Sign-out/account switch must finish before SessionLocalDataOwner publishes another owner. */
    override suspend fun eraseAll() = ioLocked {
        closeHandle()
        rotateInstallation?.let { rotate ->
            val next = rotate()
            check(validDevice(next) && next != installationId) { "MLS installation rotation failed" }
            installationId = next
        }
        vault.eraseAll()
    }

    override suspend fun signatureKey(ownerId: String, deviceId: String): ByteArray? = ioLocked {
        checkDevice(deviceId)
        nativeMlsUuidBytes(ownerId).fill(0)
        if (currentOwner != null && currentOwner != ownerId) closeHandle()
        val existing = if (handle == 0L) vault.open(ownerId, installedId()) else null
        existing?.key?.fill(0)
        if (handle == 0L && existing == null) null
        else native.signatureKey(open(ownerId)).also { check(it.size == 32) }
    }

    override suspend fun observeDirectory(
        ownerId: String, userId: String, revision: Long, devices: List<MlsPinnedDevice>,
    ): MlsDirectoryObservation = ioLocked {
        require(revision > 0 && devices.size in 1..256) { "Invalid MLS directory" }
        val wire = nativeMlsRoster(devices)
        val user = nativeMlsUuidBytes(userId)
        try {
            when (native.observeDirectory(open(ownerId), user, revision, wire)) {
                0 -> MlsDirectoryObservation.FirstObservedUnverified
                1 -> MlsDirectoryObservation.UnchangedUnverified
                2 -> MlsDirectoryObservation.Changed
                3 -> MlsDirectoryObservation.Rollback
                else -> error("Invalid MLS directory observation")
            }
        } finally { user.fill(0) }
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
        try { nativeMlsPackages(bytes) } finally { bytes.fill(0) }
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

    private fun validDevice(value: String): Boolean = value.length in 8..128 &&
        value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }
}
