package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.NativeSessionEraser
import kotlin.time.Instant
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One owner-bound SQLCipher/OpenMLS handle. All FFI, Keychain and filesystem calls run off the UI
 * thread, serialized across enrollment, session requests and sign-out. Open NEVER creates; the
 * only creation path is explicit authenticated device-session onboarding. An interrupted create
 * deliberately leaves a blocked marker. No plaintext fallback and no independently verified send.
 */
@OptIn(ExperimentalForeignApi::class)
internal class IosMlsSessionBridge(
    private val installationIdProvider: () -> String,
    private val vault: IosMlsKeyVault = IosMlsKeyVault(),
    private val rotateInstallation: (() -> String)? = null,
) : NativeMlsSessionBridge, NativeSessionEraser {
    private val lock = Mutex()
    private val native by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { IosMlsNative() }
    private var installationId: String? = null
    private var currentOwner: String? = null
    private var handle: COpaquePointer? = null

    private fun installedId(): String = installationId ?: installationIdProvider().also { id ->
        require(validIosMlsDeviceId(id)) { "Invalid MLS installation ID" }
        installationId = id
    }

    /** Only the authenticated, registered-device onboarding flow may call this. */
    suspend fun provisionForRegisteredDevice(ownerId: String, deviceId: String) = ioLocked {
        checkDevice(deviceId)
        val owner = nativeMlsUuidBytes(ownerId)
        try {
            // Check the ABI BEFORE reserving a Keychain item or a database.
            val engine = native
            check(handle == null && currentOwner == null) { "MLS handle already open" }
            val reserved = vault.provision(ownerId, installedId())
            try {
                val created = engine.create(reserved.db, owner, installedId(), reserved.key)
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

    private fun open(ownerId: String): COpaquePointer {
        val owner = nativeMlsUuidBytes(ownerId)
        try {
            if (currentOwner != null && currentOwner != ownerId) closeHandle()
            handle?.let { return it }
            val existing = vault.open(ownerId, installedId())
                ?: error("MLS installation is not provisioned")
            try {
                val opened = native.open(existing.db, owner, installedId(), existing.key)
                handle = opened
                currentOwner = ownerId
                return opened
            } finally { existing.key.fill(0) }
        } finally { owner.fill(0) }
    }

    private fun closeHandle() {
        val previous = handle ?: return
        handle = null
        currentOwner = null
        native.close(previous)
    }

    /** Close but retain the encrypted store; process restart opens exactly the same signer. */
    suspend fun close() = ioLocked { closeHandle() }

    override suspend fun eraseAll() = ioLocked {
        closeHandle()
        // Room's durable owner marker is already invalidated by SessionLocalDataOwner. Rotate
        // FIRST: a crash during Keychain/file deletion must not reuse the old server device ID.
        rotateInstallation?.let { rotate ->
            val next = rotate()
            check(validIosMlsDeviceId(next) && next != installationId) { "MLS rotation failed" }
            installationId = next
        }
        vault.eraseAll()
    }

    suspend fun eraseOwner(ownerId: String, deviceId: String) = ioLocked {
        nativeMlsUuidBytes(ownerId).fill(0)
        checkDevice(deviceId)
        if (currentOwner == ownerId) closeHandle()
        vault.erase(ownerId, installedId())
    }

    override suspend fun signatureKey(ownerId: String, deviceId: String): ByteArray? = ioLocked {
        checkDevice(deviceId)
        nativeMlsUuidBytes(ownerId).fill(0)
        if (currentOwner != null && currentOwner != ownerId) closeHandle()
        val existing = if (handle == null) vault.open(ownerId, installedId()) else null
        existing?.key?.fill(0)
        if (handle == null && existing == null) null
        else native.signatureKey(open(ownerId)).also { check(it.size == 32) }
    }

    override suspend fun observeDirectory(
        ownerId: String, userId: String, revision: Long, devices: List<MlsPinnedDevice>,
    ): MlsDirectoryObservation = ioLocked {
        require(revision > 0) { "Invalid MLS directory revision" }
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
}
