@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId

/** Typed parse/encode refusal; callers must not retry these bytes through the legacy decoder. */
public enum class MlsTransportEnvelopeFailure {
    /** Header, field encoding, UTF-8, or trailing bytes are invalid. */
    Malformed,

    /** The envelope version is not supported by this client. */
    UnsupportedVersion,

    /** The MLS ciphersuite is not the single suite allowed by the current policy. */
    UnsupportedCiphersuite,

    /** The total envelope or a bounded field exceeds the local resource policy. */
    Oversized,

    /** The envelope's conversation does not match the receiver's requested conversation. */
    WrongConversation,

    /** The envelope's epoch does not match the caller's expected committed epoch. */
    WrongEpoch,
}

/** Stable, payload-free failure thrown by [MlsTransportEnvelope.parse] and [MlsTransportEnvelope.encode]. */
public class MlsTransportEnvelopeException(
    public val failure: MlsTransportEnvelopeFailure,
) : Exception(failure.name)

/**
 * MLS transport routing context. Every field is serialized into the authenticated-data projection;
 * callers must use that exact projection when encrypting and decrypting the enclosed MLS message.
 * [accountId] is the authenticated sender/account identity bound by the caller and is deliberately
 * not carried in the transport envelope. The receiver must supply that identity from its
 * authenticated message row, as well as its expected [conversationId], while parsing; an
 * unauthenticated caller-provided account is not a substitute for either value. [epoch] is the
 * committed MLS application-message epoch and is part of both the wire envelope and AAD.
 */
public class MlsTransportContext(
    public val accountId: UserId,
    public val conversationId: ConversationId,
    groupId: ByteArray,
    public val senderDeviceId: String,
    public val clientMessageId: String,
    public val epoch: Long,
) {
    private val groupIdBytes: ByteArray = groupId.copyOf()

    /** Returns a defensive copy of the MLS GroupId bytes. */
    public fun copyGroupId(): ByteArray = groupIdBytes.copyOf()

    /** Canonical, domain-separated MLS AAD projection for this version of the transport format. */
    public fun authenticatedData(): ByteArray {
        validateContext(this)
        return encodeFields(
            domain = AAD_DOMAIN,
            prefix = VERSION_AND_CIPHERSUITE,
            fields = listOf(
                accountId.value.encodeToByteArray(),
                conversationId.value.encodeToByteArray(),
                groupIdBytes,
                senderDeviceId.encodeToByteArray(),
                clientMessageId.encodeToByteArray(),
                epochBytes(epoch),
            ),
        )
    }

    /** Structural equality compares the identifier bytes by content. */
    override fun equals(other: Any?): Boolean =
        other is MlsTransportContext &&
            accountId == other.accountId &&
            conversationId == other.conversationId &&
            groupIdBytes.contentEquals(other.groupIdBytes) &&
            senderDeviceId == other.senderDeviceId &&
            clientMessageId == other.clientMessageId &&
            epoch == other.epoch

    override fun hashCode(): Int {
        var result = accountId.hashCode()
        result = 31 * result + conversationId.hashCode()
        result = 31 * result + groupIdBytes.contentHashCode()
        result = 31 * result + senderDeviceId.hashCode()
        result = 31 * result + clientMessageId.hashCode()
        result = 31 * result + epoch.hashCode()
        return result
    }
}

/**
 * Version 2 binary transport envelope for one MLS wire message.
 *
 * Layout: `MTCM` magic, one-byte envelope version, two-byte ciphersuite ID, then six
 * length-prefixed fields in order: UTF-8 conversation ID, MLS GroupId bytes, UTF-8 sender device
 * ID, UTF-8 client-message ID, unsigned big-endian eight-byte epoch, and the opaque MLS message
 * bytes. Lengths are unsigned 32-bit big-endian values. This type is MLS-only; legacy ciphertext
 * must use its own explicit decoder.
 *
 * Parsing is bounded before any variable-size field is copied. The envelope is limited to 1 MiB;
 * conversation, sender-device, and client-message identifiers are limited to 128 UTF-8 bytes each;
 * MLS GroupId is limited to 1–255 bytes. Parsing rejects unknown versions/suites and trailing data.
 * Version 2 is intentionally incompatible with the earlier five-field projection: an old transport
 * cannot be accepted as an attempt whose epoch is known.
 */
public class MlsTransportEnvelope(
    public val context: MlsTransportContext,
    message: MlsProtocolBytes,
) {
    private val messageBytes: ByteArray = message.copyBytes()

    /** Returns the opaque MLS message bytes; no text encoding is applied. */
    public fun copyMessage(): MlsProtocolBytes = MlsProtocolBytes(messageBytes)

    /** Serializes a valid envelope without interpreting or transforming the MLS protocol bytes. */
    public fun encode(): ByteArray {
        validateContext(context)
        if (messageBytes.isEmpty()) malformed()
        if (messageBytes.size > MAX_ENVELOPE_BYTES) oversized()
        val fields = listOf(
            context.conversationId.value.encodeToByteArray(),
            context.copyGroupId(),
            context.senderDeviceId.encodeToByteArray(),
            context.clientMessageId.encodeToByteArray(),
            epochBytes(context.epoch),
            messageBytes,
        )
        return encodeFields(
            domain = ENVELOPE_MAGIC,
            prefix = VERSION_AND_CIPHERSUITE,
            fields = fields,
        )
    }

    /** The AAD bytes that bind this envelope's routing metadata to the MLS message. */
    public fun authenticatedData(): ByteArray = context.authenticatedData()

    public companion object {
        /**
         * Parses only the supported MLS envelope format. Failures are typed and must never trigger
         * legacy decoding or any OpenMLS state mutation.
         */
        public fun parse(
            encoded: ByteArray,
            authenticatedAccountId: UserId,
            expectedConversationId: ConversationId,
            expectedEpoch: Long? = null,
        ): MlsTransportEnvelope {
            if (encoded.size > MAX_ENVELOPE_BYTES) oversized()
            if (encoded.size < HEADER_SIZE + FIELD_LENGTH_BYTES * MIN_FIELD_COUNT + 1) malformed()
            for (index in ENVELOPE_MAGIC.indices) {
                if (encoded[index] != ENVELOPE_MAGIC[index]) malformed()
            }
            val version = encoded[ENVELOPE_MAGIC.size].toInt() and 0xff
            if (version != ENVELOPE_VERSION) {
                throw MlsTransportEnvelopeException(MlsTransportEnvelopeFailure.UnsupportedVersion)
            }
            val suiteOffset = ENVELOPE_MAGIC.size + 1
            val suite = ((encoded[suiteOffset].toInt() and 0xff) shl 8) or
                (encoded[suiteOffset + 1].toInt() and 0xff)
            if (suite != MLS_CIPHERSUITE_ID) {
                throw MlsTransportEnvelopeException(MlsTransportEnvelopeFailure.UnsupportedCiphersuite)
            }

            val reader = EnvelopeReader(encoded, HEADER_SIZE)
            val conversationId = readTextField(reader, MAX_IDENTIFIER_BYTES)
            if (ConversationId(conversationId) != expectedConversationId) {
                throw MlsTransportEnvelopeException(MlsTransportEnvelopeFailure.WrongConversation)
            }
            val groupId = readField(reader, MAX_GROUP_ID_BYTES).also {
                if (it.isEmpty()) malformed()
            }
            val senderDeviceId = readTextField(reader, MAX_IDENTIFIER_BYTES)
            val clientMessageId = readTextField(reader, MAX_IDENTIFIER_BYTES)
            val epoch = readEpochField(reader)
            val message = readField(reader, MAX_ENVELOPE_BYTES).also {
                if (it.isEmpty()) malformed()
            }
            if (!reader.exhausted()) malformed()
            if (expectedEpoch != null && epoch != expectedEpoch) {
                throw MlsTransportEnvelopeException(MlsTransportEnvelopeFailure.WrongEpoch)
            }

            val context = MlsTransportContext(
                accountId = authenticatedAccountId,
                conversationId = ConversationId(conversationId),
                groupId = groupId,
                senderDeviceId = senderDeviceId,
                clientMessageId = clientMessageId,
                epoch = epoch,
            )
            validateContext(context)
            return MlsTransportEnvelope(context, MlsProtocolBytes(message))
        }

        /** Returns the SHA-256 binding of the exact serialized MLS message bytes. */
        public fun serializedMessageDigest(serializedMessage: ByteArray): ByteArray =
            CryptoPrimitives.sha256(serializedMessage)
    }

    /** Returns the SHA-256 binding of this envelope's exact serialized MLS message bytes. */
    public fun copySerializedMessageDigest(): ByteArray =
        Companion.serializedMessageDigest(messageBytes)
}

private const val ENVELOPE_VERSION: Int = 2
private const val MLS_CIPHERSUITE_ID: Int = 0x0001
private const val MAX_ENVELOPE_BYTES: Int = 1_048_576
private const val MAX_IDENTIFIER_BYTES: Int = 128
private const val MAX_GROUP_ID_BYTES: Int = 255
private const val FIELD_LENGTH_BYTES: Int = 4
private const val EPOCH_BYTES: Int = 8
private const val MIN_FIELD_COUNT: Int = 6
private const val HEADER_SIZE: Int = 7
private val ENVELOPE_MAGIC: ByteArray = byteArrayOf(0x4d, 0x54, 0x43, 0x4d) // MTCM
private val AAD_DOMAIN: ByteArray = "MetoChat MLS transport AAD\u0000".encodeToByteArray()
private val VERSION_AND_CIPHERSUITE: ByteArray = byteArrayOf(
    ENVELOPE_VERSION.toByte(),
    (MLS_CIPHERSUITE_ID ushr 8).toByte(),
    MLS_CIPHERSUITE_ID.toByte(),
)

private fun validateContext(context: MlsTransportContext) {
    val accountId = context.accountId.value.encodeToByteArray()
    val conversationId = context.conversationId.value.encodeToByteArray()
    val senderDeviceId = context.senderDeviceId.encodeToByteArray()
    val clientMessageId = context.clientMessageId.encodeToByteArray()
    val groupId = context.copyGroupId()
    if (accountId.isEmpty() || conversationId.isEmpty() || senderDeviceId.isEmpty() || clientMessageId.isEmpty()) malformed()
    if (context.epoch < 0L) malformed()
    if (accountId.size > MAX_IDENTIFIER_BYTES ||
        conversationId.size > MAX_IDENTIFIER_BYTES ||
        senderDeviceId.size > MAX_IDENTIFIER_BYTES ||
        clientMessageId.size > MAX_IDENTIFIER_BYTES ||
        groupId.size > MAX_GROUP_ID_BYTES
    ) {
        oversized()
    }
    if (groupId.isEmpty()) malformed()
}

private fun readTextField(reader: EnvelopeReader, maximumBytes: Int): String {
    val raw = readField(reader, maximumBytes)
    if (raw.isEmpty()) malformed()
    return try {
        raw.decodeToString(throwOnInvalidSequence = true)
    } catch (_: Exception) {
        malformed()
    }
}

private fun readField(reader: EnvelopeReader, maximumBytes: Int): ByteArray {
    val length = reader.readLength() ?: malformed()
    if (length > maximumBytes.toLong()) oversized()
    if (length > reader.remaining().toLong()) malformed()
    return reader.readBytes(length.toInt()) ?: malformed()
}

private fun readEpochField(reader: EnvelopeReader): Long {
    val raw = readField(reader, EPOCH_BYTES)
    if (raw.size != EPOCH_BYTES) malformed()
    var value = 0L
    for (byte in raw) {
        if (value > (Long.MAX_VALUE ushr 8)) malformed()
        value = (value shl 8) or (byte.toLong() and 0xffL)
    }
    return value
}

private fun epochBytes(epoch: Long): ByteArray {
    if (epoch < 0L) malformed()
    return ByteArray(EPOCH_BYTES) { index ->
        (epoch ushr ((EPOCH_BYTES - 1 - index) * 8)).toByte()
    }
}

/** Emits domain and fixed prefix bytes, then length-prefixed fields in network byte order. */
private fun encodeFields(domain: ByteArray, prefix: ByteArray, fields: List<ByteArray>): ByteArray {
    val encodedSize = domain.size.toLong() + prefix.size + fields.sumOf { FIELD_LENGTH_BYTES.toLong() + it.size }
    if (encodedSize > MAX_ENVELOPE_BYTES) oversized()
    val output = ByteArray(encodedSize.toInt())
    var offset = 0
    domain.copyInto(output, destinationOffset = offset)
    offset += domain.size
    prefix.copyInto(output, destinationOffset = offset)
    offset += prefix.size
    for (field in fields) {
        val size = field.size
        output[offset++] = (size ushr 24).toByte()
        output[offset++] = (size ushr 16).toByte()
        output[offset++] = (size ushr 8).toByte()
        output[offset++] = size.toByte()
        field.copyInto(output, destinationOffset = offset)
        offset += size
    }
    return output
}

private class EnvelopeReader(private val bytes: ByteArray, private var offset: Int) {
    fun remaining(): Int = bytes.size - offset

    fun exhausted(): Boolean = offset == bytes.size

    fun readLength(): Long? {
        if (remaining() < FIELD_LENGTH_BYTES) return null
        val length = ((bytes[offset].toLong() and 0xff) shl 24) or
            ((bytes[offset + 1].toLong() and 0xff) shl 16) or
            ((bytes[offset + 2].toLong() and 0xff) shl 8) or
            (bytes[offset + 3].toLong() and 0xff)
        offset += FIELD_LENGTH_BYTES
        return length
    }

    fun readBytes(length: Int): ByteArray? {
        if (length < 0 || length > remaining()) return null
        val result = bytes.copyOfRange(offset, offset + length)
        offset += length
        return result
    }
}

private fun malformed(): Nothing =
    throw MlsTransportEnvelopeException(MlsTransportEnvelopeFailure.Malformed)

private fun oversized(): Nothing =
    throw MlsTransportEnvelopeException(MlsTransportEnvelopeFailure.Oversized)
