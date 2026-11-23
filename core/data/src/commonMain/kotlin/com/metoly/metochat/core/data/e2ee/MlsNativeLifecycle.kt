@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/** Public registration material returned by native provisioning. Private OpenMLS state never crosses this record. */
internal class MlsNativeDeviceProvisioning(
    publicKey: ByteArray,
    fingerprint: ByteArray,
    binding: ByteArray,
    bindingSignature: ByteArray,
    proofSignature: ByteArray,
    keyPackage: ByteArray,
) {
    val publicKey: ByteArray = publicKey.copyOf()
    val fingerprint: ByteArray = fingerprint.copyOf()
    val binding: ByteArray = binding.copyOf()
    val bindingSignature: ByteArray = bindingSignature.copyOf()
    val proofSignature: ByteArray = proofSignature.copyOf()
    val keyPackage: ByteArray = keyPackage.copyOf()

    fun clear() {
        publicKey.fill(0)
        fingerprint.fill(0)
        binding.fill(0)
        bindingSignature.fill(0)
        proofSignature.fill(0)
        keyPackage.fill(0)
    }
}

/** Result of an owner/device-bound OpenMLS create/add/join operation. */
internal class MlsNativeGroupLifecycle(
    val kind: Kind,
    val epoch: Long,
    val operationId: String,
    commit: ByteArray,
    commitHash: ByteArray,
    welcomes: List<ByteArray>,
    senderBinding: ByteArray = ByteArray(0),
    selectedKeyPackages: List<ByteArray> = emptyList(),
    committedLeafSet: ByteArray = ByteArray(0),
) {
    /**
     * [ForkReadded] (native wire kind 5) and [ForkRebooted] (kind 6) are the staged ADR 0078 §2
     * `readd` and `reboot` recoveries (P04-059). Both must carry one Welcome and the fresh packages
     * they consume; a reboot's epoch is the new group's first epoch.
     */
    enum class Kind { CreatedOrChanged, AlreadyPresent, Joined, SelfUpdated, ForkReadded, ForkRebooted }

    val commit: ByteArray = commit.copyOf()
    val commitHash: ByteArray = commitHash.copyOf()
    val welcomes: List<ByteArray> = welcomes.map { it.copyOf() }
    /** Authenticated BasicCredential identity of a joined Welcome's sender; empty for create/add. */
    val senderBinding: ByteArray = senderBinding.copyOf()
    val selectedKeyPackages: List<ByteArray> = selectedKeyPackages.map { it.copyOf() }
    /** Bounded public BasicCredential projection of the native committed tree. */
    val committedLeafSet: ByteArray = committedLeafSet.copyOf()

    fun clear() {
        commit.fill(0)
        commitHash.fill(0)
        welcomes.forEach { it.fill(0) }
        senderBinding.fill(0)
        selectedKeyPackages.forEach { it.fill(0) }
        committedLeafSet.fill(0)
    }
}

/**
 * The native lifecycle wire format is intentionally small and length-framed. It is not an MLS
 * serialization and must never be persisted as a substitute for provider state.
 */
internal object MlsNativeLifecycleCodec {
    private const val MAX_FIELD_BYTES = 4 * 1024 * 1024
    private const val MAX_FIELDS = 8

    fun encodeKeyPackages(packages: List<ByteArray>): ByteArray {
        require(packages.size <= 64)
        val output = ByteArrayBuilder()
        output.writeInt(packages.size)
        packages.forEach { packageBytes ->
            require(packageBytes.isNotEmpty() && packageBytes.size <= MAX_FIELD_BYTES)
            output.writeFrame(packageBytes)
        }
        return output.toByteArray()
    }

    fun parseProvisioning(bytes: ByteArray): MlsNativeDeviceProvisioning? = runCatching {
        val reader = Reader(bytes)
        if (reader.byte() != 1) return null
        val fields = reader.frames(6)
        if (!reader.exhausted()) return null
        MlsNativeDeviceProvisioning(
            publicKey = fields[0],
            fingerprint = fields[1],
            binding = fields[2],
            bindingSignature = fields[3],
            proofSignature = fields[4],
            keyPackage = fields[5],
        )
    }.getOrNull()

    fun parseGroupLifecycle(bytes: ByteArray): MlsNativeGroupLifecycle? = runCatching {
        val reader = Reader(bytes)
        if (reader.byte() != 2) return null
        val kind = when (reader.byte()) {
            1 -> MlsNativeGroupLifecycle.Kind.CreatedOrChanged
            2 -> MlsNativeGroupLifecycle.Kind.AlreadyPresent
            3 -> MlsNativeGroupLifecycle.Kind.Joined
            4 -> MlsNativeGroupLifecycle.Kind.SelfUpdated
            5 -> MlsNativeGroupLifecycle.Kind.ForkReadded
            6 -> MlsNativeGroupLifecycle.Kind.ForkRebooted
            else -> return null
        }
        val epoch = reader.long()
        if (epoch < 0) return null
        val operationId = reader.text() ?: return null
        if (operationId.length > 256) return null
        val commit = reader.frame()
        val commitHash = reader.frame()
        if (commitHash.isNotEmpty() && commitHash.size != 32) return null
        val count = reader.int()
        if (count !in 0..64) return null
        val welcomes = List(count) { reader.frame() }
        val senderBinding = reader.frame()
        if (senderBinding.size > MAX_FIELD_BYTES) return null
        if ((kind == MlsNativeGroupLifecycle.Kind.Joined) != senderBinding.isNotEmpty()) return null
        val packageCount = reader.int()
        if (packageCount !in 0..64) return null
        val selectedKeyPackages = List(packageCount) { reader.frame() }
        if (selectedKeyPackages.any { it.isEmpty() }) return null
        if (kind == MlsNativeGroupLifecycle.Kind.Joined && selectedKeyPackages.isNotEmpty()) return null
        val committedLeafSet = reader.frame()
        if (committedLeafSet.isEmpty()) return null
        if (!reader.exhausted()) return null
        if (
            (kind == MlsNativeGroupLifecycle.Kind.ForkReadded || kind == MlsNativeGroupLifecycle.Kind.ForkRebooted) &&
            (operationId.isEmpty() || commit.isEmpty() || commitHash.size != 32 ||
                welcomes.size != 1 || welcomes.single().isEmpty() || selectedKeyPackages.isEmpty())
        ) return null
        MlsNativeGroupLifecycle(
            kind,
            epoch,
            operationId,
            commit,
            commitHash,
            welcomes,
            senderBinding,
            selectedKeyPackages,
            committedLeafSet,
        )
    }.getOrNull()

    private class Reader(private val bytes: ByteArray) {
        private var offset = 0

        fun exhausted(): Boolean = offset == bytes.size

        fun byte(): Int {
            if (offset >= bytes.size) error("truncated")
            return bytes[offset++].toInt() and 0xff
        }

        fun int(): Int {
            if (bytes.size - offset < 4) error("truncated")
            val value = ((bytes[offset].toInt() and 0xff) shl 24) or
                ((bytes[offset + 1].toInt() and 0xff) shl 16) or
                ((bytes[offset + 2].toInt() and 0xff) shl 8) or
                (bytes[offset + 3].toInt() and 0xff)
            offset += 4
            return value
        }

        fun long(): Long {
            if (bytes.size - offset < 8) error("truncated")
            var value = 0L
            repeat(8) { value = (value shl 8) or (bytes[offset++].toLong() and 0xff) }
            return value
        }

        fun frame(): ByteArray {
            val length = int()
            if (length < 0 || length > MAX_FIELD_BYTES || length > bytes.size - offset) error("invalid frame")
            return bytes.copyOfRange(offset, offset + length).also { offset += length }
        }

        fun text(): String? = frame().decodeToString(throwOnInvalidSequence = true)

        fun frames(count: Int): List<ByteArray> {
            require(count in 0..MAX_FIELDS)
            return List(count) { frame() }
        }
    }

    private class ByteArrayBuilder {
        private val bytes = mutableListOf<Byte>()

        fun writeInt(value: Int) {
            bytes += (value ushr 24).toByte()
            bytes += (value ushr 16).toByte()
            bytes += (value ushr 8).toByte()
            bytes += value.toByte()
        }

        fun writeFrame(value: ByteArray) {
            writeInt(value.size)
            bytes += value.toList()
        }

        fun toByteArray(): ByteArray = ByteArray(bytes.size) { bytes[it] }
    }
}
