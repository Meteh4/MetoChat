@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import com.metoly.metochat.core.model.media.AttachmentManifest
import com.metoly.metochat.core.model.media.AttachmentManifestException
import com.metoly.metochat.core.model.media.AttachmentManifestLimits
import com.metoly.metochat.core.model.media.AttachmentManifestProblem
import com.metoly.metochat.core.model.media.FileKey
import dev.whyoleg.cryptography.operations.HashFunction
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer

/**
 * The E2EE boundary of MetoChat (ADR 0048).
 *
 * The protocol is deliberately small enough to review in one sitting:
 *
 * 1. **Identity.** Every installation owns one P-256 key pair ([DeviceIdentity]). The public half
 *    is published to `device_keys`; the private half stays on the device and travels only inside
 *    the password-protected [KeyBackup].
 *
 * 2. **Sealing a message** — a *static-ephemeral* Diffie-Hellman, the same construction Signal's
 *    X3DH derives its initial shared secret from:
 *
 *    ```
 *    ss₁ = ECDH(my identity key,   peer identity key)   // authenticates the sender
 *    ss₂ = ECDH(fresh ephemeral key, peer identity key) // a secret of its own for this message
 *    key = HKDF-SHA256(ss₁ ‖ ss₂, salt = iv, info = "MetoChat E2EE v1 message")
 *    ```
 *
 *    The ephemeral pair is used for one message and dropped. A later thief of the sender's key
 *    cannot recompute `ss₂` for the *recipient payload*, but can open the stored **self-copy** with
 *    that same stolen key (below): the complete message is **not** forward secret. The static term
 *    authenticates the header *to its key*, not to the human behind an unverified directory key.
 *
 * 3. **Opening a message** mirrors it: the ephemeral and sender public keys travel inside the
 *    ciphertext header, and the receiver recomputes the same secret with its own identity key.
 *    Decryption is therefore stateless — a stored message can be opened again (or after a restart,
 *    or on a second pass of the timeline) and always yields the same result. There is no ratchet
 *    state to lose, which is why this shape is used instead of a stateful double ratchet: MetoChat
 *    re-renders stored history, and a lost chain key would silently make old messages unreadable.
 *
 * 4. **What a stolen identity key means.** This construction buys replayable history with a
 *    deliberate trade-off: the identity key is the master secret of that side's whole history. An
 *    attacker who has my private half can recompute `ss₁` and `ss₂` of every message I *received*
 *    (both are derivable from my static key plus the public keys in the header) and the self-copy
 *    of every message I *sent* (it is sealed to `ECDH(my private, my public)`). There is no
 *    post-compromise healing: a later message is not protected by an earlier one having been
 *    compromised. This is why the identity key is excluded from platform backups and only ever
 *    leaves the device inside the password-sealed backup, and why no wording, here or in the UI,
 *    may describe the conversation as forward secret. ADR 0048 §2.1 records the trade-off and the
 *    alternative that was rejected.
 *
 * 5. **Authenticity depends on the caller's pin.** [decryptSession] refuses a peer message whose
 *    sender key is not pinned ([CryptoError.KeyUntrusted]), even when the allowed-key list is empty.
 *    The first key comes from the server directory (TOFU), however: pinning detects later changes,
 *    not a substitution at first contact. Until users compare the safety number independently, the
 *    encrypted chat is unverified and the server could have supplied the wrong first key.
 *
 * The wire format of one [EncryptedMessage]:
 *
 * ```
 * ciphertext = base64url( len‖ephemeralPublic ‖ len‖senderPublic
 *                         ‖ len‖selfCopy ‖ AES-256-GCM(key, iv, plaintext) )
 * nonce      = base64url(iv, 12 bytes)
 * senderKeyId= fingerprint(senderPublic)
 * ```
 *
 * `selfCopy` is the same plaintext sealed under a key only this identity can derive
 * (`ECDH(my private, my public)`), so the sender can read its own message back from the stored row
 * and keep doing so after restoring the identity elsewhere. The recipient can open the message
 * without it.
 *
 * The header is passed to AES-GCM as associated data, so a tampered header fails authentication.
 *
 * All key material is raw bytes here; Base64 only appears at the storage/RPC boundary
 * (PROJECT_RULES R-DC-6).
 */
public class CryptoPlatform(
    private val keyStore: CryptoKeyStore = InMemoryCryptoKeyStore(),
) {

    private val identityMutex = Mutex()

    /** Written only under [identityMutex]; read from the non-suspending paths below. */
    @Volatile
    private var cachedIdentity: DeviceIdentity? = null

    /** Versioned, peer-scoped verification records; legacy unscoped numbers are never trusted. */
    @Volatile
    private var trustedFingerprints: Set<String> = emptySet()

    /** Explicit mismatches persist alongside verified keys; a failed write still blocks this process. */
    @Volatile
    private var rejectedFingerprints: Set<String> = emptySet()

    /** A damaged trust record must never turn a previously rejected key into a first-contact key. */
    @Volatile
    private var trustStoreHealthy: Boolean = false

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** The identity of this device, or `null` before [ensureIdentity] has run. */
    public fun identityOrNull(): DeviceIdentity? = cachedIdentity

    /**
     * Loads this device's identity, creating and storing a fresh one on first use.
     *
     * `core:data` calls this as soon as a user signs in, before any message is sealed or opened.
     */
    public suspend fun ensureIdentity(): DeviceIdentity = identityMutex.withLock {
        cachedIdentity?.let { return@withLock it }
        completeLoad(loadOrCreateIdentity())
    }

    /**
     * The same load, but allowed to say **no** (P01-012).
     *
     * [ensureIdentity] cannot tell `Absent` from `Locked`, because [CryptoKeyStore.read] answers `null` for both — and it then does the only thing a caller can do
     * with `null`: creates an identity. Against a store that can tell the difference ([StatefulCryptoKeyStore]) this method refuses instead, so a locked device
     * keeps the key that seals its history rather than being handed a replacement that cannot open it. **A record that does not parse is also refused**, because an
     * unreadable identity is not a fresh install.
     */
    public suspend fun ensureIdentityOrRefuse(): IdentityLoad = identityMutex.withLock {
        cachedIdentity?.let { return@withLock IdentityLoad.Loaded(it) }
        val stateful = keyStore as? StatefulCryptoKeyStore ?: return@withLock IdentityLoad.Loaded(completeLoad(loadOrCreateIdentity()))

        when (val read = stateful.readState(IDENTITY_KEY)) {
            is KeyStoreRead.Unreadable -> IdentityLoad.Refused(read.reason)
            KeyStoreRead.Absent -> IdentityLoad.Loaded(completeLoad(createStoredIdentity()))
            is KeyStoreRead.Value -> {
                val decoded = runCatching { json.decodeFromString(DeviceIdentity.serializer(), read.value) }.getOrNull()
                    ?: return@withLock IdentityLoad.Refused(KeyStoreUnreadable.Corrupt)
                IdentityLoad.Loaded(completeLoad(decoded))
            }
        }
    }

    /** The pre-vault load: `null` means "create one", because this store cannot mean anything else. */
    private suspend fun loadOrCreateIdentity(): DeviceIdentity {
        val stored = keyStore.read(IDENTITY_KEY)
            ?.let { value -> runCatching { json.decodeFromString(DeviceIdentity.serializer(), value) }.getOrNull() }
        return stored ?: createStoredIdentity()
    }

    private suspend fun createStoredIdentity(): DeviceIdentity = createIdentity().also { fresh ->
        val encoded = json.encodeToString(DeviceIdentity.serializer(), fresh)
        (keyStore as? StatefulCryptoKeyStore)?.writeState(IDENTITY_KEY, encoded) ?: keyStore.write(IDENTITY_KEY, encoded)
    }

    private suspend fun completeLoad(identity: DeviceIdentity): DeviceIdentity {
        loadTrustRecords()
        cachedIdentity = identity
        return identity
    }

    /** Load trust on both normal sign-in and key import, never treating a damaged record as TOFU. */
    private suspend fun loadTrustRecords() {
        // An unreadable trust list may contain an explicit rejection. Keep the identity readable,
        // but block sends until a comparison repairs the record.
        val rawTrust = keyStore.read(TRUSTED_KEY)
        val records = rawTrust?.let { value -> runCatching { json.decodeFromString(TRUSTED_LIST, value) }.getOrNull() }
        trustStoreHealthy = rawTrust == null || records != null
        // Unscoped old numbers are not verification; a malformed store must not look like TOFU.
        trustedFingerprints = records.orEmpty().filter { it.startsWith(TRUST_RECORD_PREFIX) }.toSet()
        rejectedFingerprints = records.orEmpty()
            .filter { it.startsWith(REJECTED_RECORD_PREFIX + TRUST_RECORD_PREFIX) }
            .map { it.removePrefix(REJECTED_RECORD_PREFIX) }
            .toSet()
    }

    /**
     * Forgets the identity held in memory and on the device — the account it belonged to is gone
     * (sign-out, account switch) or its keys were restored from a backup.
     */
    public suspend fun forgetIdentity() {
        identityMutex.withLock {
            cachedIdentity = null
            trustedFingerprints = emptySet()
            rejectedFingerprints = emptySet()
            trustStoreHealthy = false
            keyStore.delete(IDENTITY_KEY)
            keyStore.delete(TRUSTED_KEY)
        }
    }

    /** Generates a fresh P-256 key pair (Base64). Never stores it — see [ensureIdentity]. */
    public fun generateIdentityKeyPair(): KeyPair {
        val pair = CryptoPrimitives.generateKeyPair()
        return KeyPair(
            publicKey = Bytes.encode(pair.publicKey),
            privateKey = Bytes.encode(pair.privateKey),
        )
    }

    /**
     * Generates a one-time or signed prekey for asynchronous session setup. The private half is
     * kept by the device; the signed form is part of the exported key bundle today.
     */
    public fun generatePreKey(signed: Boolean): PreKey {
        val pair = CryptoPrimitives.generateKeyPair()
        val keyId = CryptoPrimitives.randomBytes(4).fold(0L) { acc, byte -> (acc shl 8) or (byte.toLong() and 0xFF) }
        return PreKey(
            keyId = keyId and Long.MAX_VALUE,
            publicKey = Bytes.encode(pair.publicKey),
            privateKey = Bytes.encode(pair.privateKey),
            signed = signed,
        )
    }

    /**
     * Seals [plaintext] for the device whose Base64 public key is [remotePublicKey].
     *
     * Throws [CryptoException] with [CryptoError.KeyNotFound] when this device has no identity yet
     * and with [CryptoError.EncryptionFailed] when the peer key is malformed.
     */
    public fun encryptSession(remotePublicKey: String, plaintext: ByteArray): EncryptedMessage {
        val identity = cachedIdentity ?: throw CryptoException(CryptoError.KeyNotFound)
        val peer = Bytes.decodeOrNull(remotePublicKey)
            ?: throw CryptoException(CryptoError.EncryptionFailed)

        val sealed = try {
            val ephemeral = CryptoPrimitives.generateKeyPair()
            val ikm = Bytes.concat(
                CryptoPrimitives.sharedSecret(privateKeyOf(identity), peer),
                CryptoPrimitives.sharedSecret(ephemeral.privateKey, peer),
            )
            val iv = CryptoPrimitives.randomBytes(IV_SIZE)
            val header = Bytes.concat(
                Bytes.lengthPrefixed(ephemeral.publicKey),
                Bytes.lengthPrefixed(publicKeyOf(identity)),
            )
            val key = CryptoPrimitives.hkdf(ikm, salt = iv, info = MESSAGE_INFO, sizeBytes = KEY_SIZE)
            val payload = CryptoPrimitives.seal(key, iv, plaintext, header)
            // A copy only this identity can open, so the sender can read its own message from the
            // stored row — including after a restore on another device (ADR 0048 §2.3).
            val selfCopy = CryptoPrimitives.seal(
                key = selfKey(identity, iv),
                iv = selfIv(identity, iv),
                plaintext = plaintext,
                associatedData = header,
            )
            EncryptedMessage(
                ciphertext = Bytes.encode(Bytes.concat(header, Bytes.lengthPrefixed(selfCopy), payload)),
                nonce = Bytes.encode(iv),
                senderKeyId = identity.keyId,
            )
        } catch (error: CryptoException) {
            throw error
        } catch (error: Exception) {
            throw CryptoException(CryptoError.EncryptionFailed)
        }

        return sealed
    }

    /**
     * Opens [ciphertext], which [encryptSession] on the sender's device produced.
     *
     * [expectedSenderKeys] are the peer keys the conversation is pinned to (Base64). `null` opts
     * out of peer authentication for non-chat uses (e.g. an independently checked device-link
     * envelope); an empty list fails closed for peer messages while the pin cannot be fetched.
     * A different sender key is refused with [CryptoError.KeyUntrusted]. [expectedSelfCopy] binds
     * the authenticated header key to the row's locally resolved sender role: `true` requires this
     * device's key; `false` requires the peer's. Chat readers must set it so the server cannot
     * relabel a self-copy as a peer message (or vice versa). `null` is for non-chat envelopes that
     * have their own independent sender authentication. Pinning alone only detects a substitution
     * *after* the initial directory answer, not one made at first contact.
     */
    public fun decryptSession(
        ciphertext: EncryptedMessage,
        expectedSenderKeys: List<String>? = null,
        expectedSelfCopy: Boolean? = null,
    ): ByteArray {
        val identity = cachedIdentity ?: throw CryptoException(CryptoError.KeyNotFound)

        val opened = try {
            val raw = Bytes.decodeOrNull(ciphertext.ciphertext)
                ?: throw CryptoException(CryptoError.DecryptionFailed)
            val (ephemeralPublic, afterEphemeral) = Bytes.splitLengthPrefixed(raw)
                ?: throw CryptoException(CryptoError.DecryptionFailed)
            val (senderPublic, payload) = Bytes.splitLengthPrefixed(afterEphemeral)
                ?: throw CryptoException(CryptoError.DecryptionFailed)

            // A message this device sealed itself is not "somebody else's key": the sender reads
            // its own copy, so the pin of the conversation does not apply to it.
            val mine = publicKeyOf(identity).contentEquals(senderPublic)
            if (expectedSelfCopy != null && mine != expectedSelfCopy) {
                throw CryptoException(CryptoError.KeyUntrusted)
            }
            if (!mine && expectedSenderKeys != null &&
                expectedSenderKeys.none { expected -> isSameKey(expected, senderPublic) }
            ) {
                throw CryptoException(CryptoError.KeyUntrusted)
            }

            // `sender_key_id` is the fingerprint of the key in the header; a row whose label does
            // not describe its own header is rejected instead of being routed or cached wrongly.
            val headerKeyId = fingerprintOf(Bytes.encode(senderPublic))
            if (ciphertext.senderKeyId.isNotBlank() && ciphertext.senderKeyId != headerKeyId) {
                throw CryptoException(CryptoError.DecryptionFailed)
            }

            val iv = Bytes.decodeOrNull(ciphertext.nonce)
                ?: throw CryptoException(CryptoError.DecryptionFailed)
            val header = Bytes.concat(
                Bytes.lengthPrefixed(ephemeralPublic),
                Bytes.lengthPrefixed(senderPublic),
            )
            if (mine) {
                // The copy the sender wrote for itself; the payload sealed for the peer needs the
                // peer key, which a second installation may not even have.
                val (selfCopy, _) = Bytes.splitLengthPrefixed(payload)
                    ?: throw CryptoException(CryptoError.DecryptionFailed)
                CryptoPrimitives.open(selfKey(identity, iv), selfIv(identity, iv), selfCopy, header)
            } else {
                val (_, sealedPayload) = Bytes.splitLengthPrefixed(payload)
                    ?: throw CryptoException(CryptoError.DecryptionFailed)
                val ikm = Bytes.concat(
                    CryptoPrimitives.sharedSecret(privateKeyOf(identity), senderPublic),
                    CryptoPrimitives.sharedSecret(privateKeyOf(identity), ephemeralPublic),
                )
                val key = CryptoPrimitives.hkdf(ikm, salt = iv, info = MESSAGE_INFO, sizeBytes = KEY_SIZE)
                CryptoPrimitives.open(key, iv, sealedPayload, header)
            }
        } catch (error: CryptoException) {
            throw error
        } catch (error: Exception) {
            // A wrong key, a truncated row or a modified header all end here.
            throw CryptoException(CryptoError.DecryptionFailed)
        }

        return opened
    }

    /**
     * [TrustDecision.Trusted] only for the peer account and safety number the user compared;
     * [TrustDecision.Unknown] for a first contact or another account; [TrustDecision.Untrusted]
     * for an explicit rejection or unreadable trust store. Even this device's own key id is not
     * proof of another person's identity. Unscoped records from older clients are ignored.
     */
    public fun trustDevice(deviceFingerprint: DeviceFingerprint): TrustDecision = when {
        deviceFingerprint.fingerprint.isBlank() -> TrustDecision.Untrusted
        deviceFingerprint.userId.value.isBlank() -> TrustDecision.Unknown
        !trustStoreHealthy -> TrustDecision.Untrusted
        verificationRecord(deviceFingerprint) in rejectedFingerprints -> TrustDecision.Untrusted
        verificationRecord(deviceFingerprint) in trustedFingerprints -> TrustDecision.Trusted
        else -> TrustDecision.Unknown
    }

    /** Verifies a peer key, or durably blocks a key whose safety number was rejected. */
    public suspend fun setDeviceTrusted(deviceFingerprint: DeviceFingerprint, trusted: Boolean) {
        if (deviceFingerprint.fingerprint.isBlank() || deviceFingerprint.userId.value.isBlank()) return
        identityMutex.withLock {
            val record = verificationRecord(deviceFingerprint)
            // Stop using a disproved key even if storage fails; a successful write persists the
            // refusal across restarts. One atomic record stores both decisions, never a partial
            // revoke that could turn an explicit mismatch into an acceptable first-use pin.
            if (!trusted) rejectedFingerprints = rejectedFingerprints + record
            val updatedTrusted = if (trusted) trustedFingerprints + record else trustedFingerprints - record
            val updatedRejected = if (trusted) rejectedFingerprints - record else rejectedFingerprints + record
            val records = updatedTrusted + updatedRejected.map { REJECTED_RECORD_PREFIX + it }
            keyStore.write(TRUSTED_KEY, json.encodeToString(TRUSTED_LIST, records.toList()))
            trustedFingerprints = updatedTrusted
            rejectedFingerprints = updatedRejected
            trustStoreHealthy = true
        }
    }

    /** Length-prefixing the account id avoids ambiguity; the safety number already binds both keys. */
    private fun verificationRecord(fingerprint: DeviceFingerprint): String =
        "$TRUST_RECORD_PREFIX${fingerprint.userId.value.length}:${fingerprint.userId.value}:${fingerprint.fingerprint}"

    /**
     * The safety number of *this* device and [peerPublicKey]: SHA-256 over both raw keys, 32
     * upper-case hex characters that the two people compare out of band (ADR 0048 §2.2).
     *
     * Both keys go into one digest, and in an order neither side chooses (the keys are sorted by
     * their hex, so the same pair always hashes the same way). A number that described only the
     * peer key would be *different on the two screens* — each side would read out the other's key —
     * and comparing them would prove nothing; with both keys, a server that put a key of its own in
     * the middle makes the two numbers disagree, which is exactly what the comparison is for.
     *
     * `null` when this device has no identity yet or [peerPublicKey] is not a Base64 key.
     */
    public fun safetyNumberOf(peerPublicKey: String): String? {
        val identity = identityOrNull() ?: return null
        val mine = Bytes.decodeOrNull(identity.publicKey) ?: return null
        val theirs = Bytes.decodeOrNull(peerPublicKey) ?: return null
        // Ordered by the key bytes, not by who is asking: both sides hash the same pair in the
        // same order, so both display the same number.
        val (first, second) = if (Bytes.hex(mine) <= Bytes.hex(theirs)) mine to theirs else theirs to mine
        val digest = CryptoPrimitives.sha256(
            Bytes.concat(Bytes.lengthPrefixed(first), Bytes.lengthPrefixed(second)),
        )
        return Bytes.hex(digest).uppercase().take(SAFETY_NUMBER_LENGTH)
    }

    /**
     * A directory key must be a usable P-256 point, not just decodable Base64. A local ECDH
     * agreement checks the point before it can become a TOFU or user-approved pin; this does not
     * establish who controls that key (only an independent safety-number comparison can do that).
     */
    public fun isUsablePeerPublicKey(peerPublicKey: String): Boolean {
        val identity = identityOrNull() ?: return false
        val bytes = Bytes.decodeOrNull(peerPublicKey) ?: return false
        if (bytes.size != 65 || bytes[0] != 0x04.toByte()) return false
        return runCatching { CryptoPrimitives.sharedSecret(privateKeyOf(identity), bytes) }.isSuccess
    }

    /**
     * The fingerprint of a Base64 device key: SHA-256 of the raw key, 32 upper-case hex
     * characters. Used as the key id in the message header and in the `sender_key_id` column, so
     * the sender of a row can be named without the key itself; user-facing comparison uses
     * [safetyNumberOf], which covers both sides.
     */
    public fun fingerprintOf(publicKey: String): String {
        val raw = Bytes.decodeOrNull(publicKey) ?: publicKey.encodeToByteArray()
        return Bytes.hex(CryptoPrimitives.sha256(raw)).uppercase().take(SAFETY_NUMBER_LENGTH)
    }

    /**
     * The secret half of this device — the identity key pair — as a JSON bundle.
     *
     * The bundle holds exactly what a restore needs, and nothing else: the protocol never asks for
     * a prekey (a message is sealed against the peer's *identity* key with a fresh ephemeral key,
     * see the class docs), so keeping an unused prekey in here would only widen the blob that has
     * to be protected. This is the only place the private key leaves the device, and it does so
     * encrypted — the caller seals the bundle under the user's backup password before it is stored.
     */
    public suspend fun exportKeyBundle(): String {
        val identity = ensureIdentity()
        val bundle = KeyBundle(
            deviceId = identity.deviceId,
            publicKey = identity.publicKey,
            privateKey = identity.privateKey,
            createdAt = identity.createdAt,
        )
        return json.encodeToString(KeyBundle.serializer(), bundle)
    }

    /** Generates a high-entropy one-time secret for a short-lived device-link QR request. */
    public fun generateDeviceLinkToken(): String = Bytes.encode(CryptoPrimitives.randomBytes(32))

    /**
     * Replaces this installation's identity with the one in [bundle] — recovery after reinstall.
     * Later messages sealed for the old key become readable again.
     */
    public suspend fun importKeyBundle(bundle: String): DeviceIdentity =
        installKeyBundle(bundle, deviceId = null)

    /**
     * Links a fresh installation to the existing account identity while retaining a distinct
     * installation id. The private key is shared across the user's linked installations, so each
     * linked installation can open the account's full history. See ADR 0052.
     */
    public suspend fun importKeyBundleAsLinkedDevice(bundle: String): DeviceIdentity =
        installKeyBundle(bundle, deviceId = randomDeviceId())

    private suspend fun installKeyBundle(bundle: String, deviceId: String?): DeviceIdentity {
        val decoded = try {
            json.decodeFromString(KeyBundle.serializer(), bundle)
        } catch (error: Exception) {
            throw CryptoException(CryptoError.KeyNotFound)
        }
        val identity = DeviceIdentity(
            deviceId = deviceId ?: decoded.deviceId,
            publicKey = decoded.publicKey,
            privateKey = decoded.privateKey,
            keyId = fingerprintOf(decoded.publicKey),
            createdAt = decoded.createdAt,
        )
        identityMutex.withLock {
            loadTrustRecords()
            keyStore.write(IDENTITY_KEY, json.encodeToString(DeviceIdentity.serializer(), identity))
            cachedIdentity = identity
        }
        return identity
    }

    /**
     * Seals a key bundle under [backupPassword]: PBKDF2-SHA256 (600 000 rounds, random 16-byte
     * salt) derives the AES-256-GCM key, and a random IV is prepended to the sealed bundle.
     *
     * The password is never stored, never sent and never logged: a wrong password simply fails to
     * open the backup.
     */
    public suspend fun sealBackup(backupPassword: String, bundle: String): KeyBackup {
        if (backupPassword.isBlank()) throw CryptoException(CryptoError.EncryptionFailed)
        val salt = CryptoPrimitives.randomBytes(SALT_SIZE)
        val iv = CryptoPrimitives.randomBytes(IV_SIZE)
        val sealed = try {
            val key = CryptoPrimitives.pbkdf2(
                password = backupPassword.encodeToByteArray(),
                salt = salt,
                iterations = PBKDF2_ITERATIONS,
                sizeBytes = KEY_SIZE,
            )
            CryptoPrimitives.seal(key, iv, bundle.encodeToByteArray(), BACKUP_INFO.encodeToByteArray())
        } catch (error: Exception) {
            throw CryptoException(CryptoError.EncryptionFailed)
        }
        return KeyBackup(
            encryptedKeyBundle = Bytes.encode(Bytes.concat(iv, sealed)),
            salt = Bytes.encode(salt),
            createdAt = Clock.System.now().toString(),
            version = BACKUP_VERSION,
        )
    }

    /**
     * Opens a backup created by [sealBackup]. Throws [CryptoException] with
     * [CryptoError.DecryptionFailed] when the password is wrong or the backup is damaged.
     */
    public suspend fun openBackup(backupPassword: String, backup: KeyBackup): String {
        val salt = Bytes.decodeOrNull(backup.salt) ?: throw CryptoException(CryptoError.DecryptionFailed)
        val sealed = Bytes.decodeOrNull(backup.encryptedKeyBundle)
            ?: throw CryptoException(CryptoError.DecryptionFailed)
        if (sealed.size <= IV_SIZE) throw CryptoException(CryptoError.DecryptionFailed)
        val iv = sealed.copyOfRange(0, IV_SIZE)
        val payload = sealed.copyOfRange(IV_SIZE, sealed.size)
        return try {
            val key = CryptoPrimitives.pbkdf2(
                password = backupPassword.encodeToByteArray(),
                salt = salt,
                iterations = PBKDF2_ITERATIONS,
                sizeBytes = KEY_SIZE,
            )
            CryptoPrimitives.open(key, iv, payload, BACKUP_INFO.encodeToByteArray()).decodeToString()
        } catch (error: Exception) {
            throw CryptoException(CryptoError.DecryptionFailed)
        }
    }

    /**
     * The key of the sender's own copy of a message.
     *
     * It comes from the identity's own key pair — `ECDH(my private, my public)` — so the sender can
     * recompute it for any message it ever sealed, on any installation holding the restored
     * identity, without the conversation's peer key. Nobody else can: the peer never sees this
     * private half.
     */
    private fun selfKey(identity: DeviceIdentity, iv: ByteArray): ByteArray =
        selfMaterial(identity, iv).copyOfRange(0, KEY_SIZE)

    /** The IV of the sender's own copy; unique per message because [iv] is. */
    private fun selfIv(identity: DeviceIdentity, iv: ByteArray): ByteArray =
        selfMaterial(identity, iv).copyOfRange(KEY_SIZE, KEY_SIZE + IV_SIZE)

    private fun selfMaterial(identity: DeviceIdentity, iv: ByteArray): ByteArray {
        val secret = CryptoPrimitives.sharedSecret(privateKeyOf(identity), publicKeyOf(identity))
        return CryptoPrimitives.hkdf(secret, salt = iv, info = SELF_INFO, sizeBytes = KEY_SIZE + IV_SIZE)
    }

    /** Bytes from the platform's cryptographically secure generator, for an IV that is stored beside a record (P01-006). */
    public fun randomBytes(size: Int): ByteArray = CryptoPrimitives.randomBytes(size)

    /**
     * AES-256-GCM over an arbitrary record, with [associatedData] authenticated (P01-006, ADR 0066 §3).
     *
     * The IV is the caller's because it is **stored with the record**: unlike a message key, a record key is not used once, so the caller
     * owns the "never reuse a nonce under one key" rule and the storage that makes it auditable. The AAD binds the record to its owner,
     * label, key name, schema generation and envelope version, so a row copied to another owner or another purpose fails to open.
     */
    public fun sealRecord(key: ByteArray, iv: ByteArray, plaintext: ByteArray, associatedData: ByteArray): ByteArray {
        require(key.size == KEY_SIZE) { "record key must be $KEY_SIZE bytes" }
        require(iv.size == IV_SIZE) { "record iv must be $IV_SIZE bytes" }
        return try {
            CryptoPrimitives.seal(key, iv, plaintext, associatedData)
        } catch (error: Exception) {
            throw CryptoException(CryptoError.EncryptionFailed)
        }
    }

    /**
     * A per-record key derived from the owner record master key (L3 in ADR 0066 §2): HKDF-SHA256 with [info] as the domain separation.
     *
     * No salt, because the master key is already uniform and the separation lives in [info]; the caller names the record, and a record
     * asking under another name derives a different key rather than being opened. Deriving rather than storing means a per-record key is
     * never written anywhere.
     */
    public fun deriveRecordKey(masterKey: ByteArray, info: String): ByteArray {
        require(masterKey.size == KEY_SIZE) { "the record master key must be $KEY_SIZE bytes" }
        return CryptoPrimitives.hkdf(masterKey, salt = ByteArray(0), info = info, sizeBytes = KEY_SIZE)
    }

    /**
     * Opens a record sealed by [sealRecord], or answers `null` when it does not authenticate — tampered, truncated, written under another
     * key, or **another context**: there is no partial plaintext and no exception for the caller to mistake for a retryable failure
     * (ADR 0066 §3 and §4).
     */
    public fun openRecord(key: ByteArray, iv: ByteArray, ciphertext: ByteArray, associatedData: ByteArray): ByteArray? {
        if (key.size != KEY_SIZE || iv.size != IV_SIZE) return null
        return runCatching { CryptoPrimitives.open(key, iv, ciphertext, associatedData) }.getOrNull()
    }

    /**
     * A fresh key for one media file (ADR 0048 §2.6), ready to travel inside a sealed message.
     *
     * The key never reaches the server: it is part of the [MessageContent] envelope that
     * `encryptSession` seals, so uploading a photo as ciphertext does not tell Storage anything
     * about how to read it.
     */
    public fun newFileKey(chunkSizeBytes: Int = FILE_CHUNK_SIZE): FileKey {
        require(chunkSizeBytes in MIN_FILE_CHUNK..MAX_FILE_CHUNK) { "chunk size out of range" }
        return FileKey(
            key = Bytes.encode(CryptoPrimitives.randomBytes(KEY_SIZE)),
            noncePrefix = Bytes.encode(CryptoPrimitives.randomBytes(NONCE_PREFIX_SIZE)),
            chunkSizeBytes = chunkSizeBytes,
        )
    }

    /**
     * Seals one chunk of a file: AES-256-GCM under [fileKey], with the chunk's index bound both in
     * the nonce and as associated data — so a server that reorders, drops or duplicates chunks
     * cannot make the file open as anything but a failure.
     */
    public fun sealFileChunk(fileKey: FileKey, index: Int, plaintext: ByteArray): ByteArray {
        require(index >= 0) { "chunk index must not be negative" }
        require(plaintext.size <= fileKey.chunkSizeBytes) { "chunk is larger than the chunk size" }
        val key = Bytes.decodeOrNull(fileKey.key) ?: throw CryptoException(CryptoError.EncryptionFailed)
        val nonce = fileNonce(fileKey, index) ?: throw CryptoException(CryptoError.EncryptionFailed)
        return try {
            CryptoPrimitives.seal(key, nonce, plaintext, fileChunkAd(index))
        } catch (error: Exception) {
            throw CryptoException(CryptoError.EncryptionFailed)
        }
    }

    /** Opens one chunk sealed by [sealFileChunk]; a reordered, truncated or tampered chunk fails. */
    public fun openFileChunk(fileKey: FileKey, index: Int, ciphertext: ByteArray): ByteArray {
        require(index >= 0) { "chunk index must not be negative" }
        val key = Bytes.decodeOrNull(fileKey.key) ?: throw CryptoException(CryptoError.DecryptionFailed)
        val nonce = fileNonce(fileKey, index) ?: throw CryptoException(CryptoError.DecryptionFailed)
        return try {
            CryptoPrimitives.open(key, nonce, ciphertext, fileChunkAd(index))
        } catch (error: Exception) {
            throw CryptoException(CryptoError.DecryptionFailed)
        }
    }

    /**
     * The size of a file sealed with [fileKey]: the plaintext size plus one 16-byte GCM tag per
     * chunk. Callers need it to upload (Storage is told the ciphertext size) and to download (the
     * chunk boundaries of the last chunk are derived from it).
     */
    public fun sealedFileSize(plainSizeBytes: Long, fileKey: FileKey): Long {
        val chunk = fileKey.chunkSizeBytes.toLong()
        val chunks = if (plainSizeBytes <= 0L) 1L else (plainSizeBytes + chunk - 1L) / chunk
        return plainSizeBytes + chunks * FILE_TAG_SIZE
    }

    /** How many chunks a file of [plainSizeBytes] has; `1` for an empty file. */
    public fun fileChunkCount(plainSizeBytes: Long, fileKey: FileKey): Int {
        val chunk = fileKey.chunkSizeBytes.toLong()
        return if (plainSizeBytes <= 0L) 1 else ((plainSizeBytes + chunk - 1L) / chunk).toInt()
    }

    /**
     * A running SHA-256: feed [update] with the bytes as they are written, read [hex] once at the end.
     *
     * The manifest's `cipher_sha256` covers the **stored ciphertext**, which for a 50 MiB video must never be held in memory
     * twice. Callers update it while sealing, so the digest costs no extra pass over the file.
     */
    public fun newSha256Digest(): Sha256Digest = Sha256Digest(CryptoPrimitives.sha256Stream())

    /**
     * SHA-256 of [bytes] as 64 lower-case hex characters.
     *
     * This is the digest a manifest carries over the **ciphertext as stored**, so a receiver can refuse substituted bytes before
     * decrypting any of them. It is not a substitute for the per-chunk GCM tags: those authenticate each chunk on its own, this
     * pins the whole object to one value the sender committed to inside the sealed message.
     */
    public fun sha256Hex(bytes: ByteArray): String = Bytes.hex(CryptoPrimitives.sha256(bytes))

    /**
     * Builds the manifest for a file that has just been sealed, before it is uploaded (P06-012).
     *
     * [cipherSha256] is the digest of the stored ciphertext — the caller computes it while writing the file, so a 50 MiB video is
     * never read back into memory to be hashed here. [plainSizeBytes] and [fileKey.chunkSizeBytes] decide the chunk count and the
     * ciphertext size: the caller states neither.
     *
     * The result is refused (throws [AttachmentManifestException]) if the file it describes could never be admissible, so the
     * silliest possible bug — a sender producing a manifest its own receiver will reject — fails here instead of at the peer.
     */
    public fun buildAttachmentManifest(
        fileKey: FileKey,
        objectPath: String,
        plainSizeBytes: Long,
        cipherSha256: String,
        context: String? = null,
    ): AttachmentManifest {
        val chunkSize = fileKey.chunkSizeBytes
        val draft = AttachmentManifest(
            // The version follows from what is being authenticated: a manifest that names its conversation is v2, and one that does not
            // is the v1 shape this app still reads. Asking the caller to pick a version would let the two disagree.
            version = if (context == null) AttachmentManifestLimits.MIN_VERSION else AttachmentManifestLimits.VERSION,
            objectPath = objectPath,
            plainSizeBytes = plainSizeBytes,
            chunkSizeBytes = chunkSize,
            chunkCount = AttachmentManifestLimits.chunkCountFor(plainSizeBytes, chunkSize),
            cipherSizeBytes = AttachmentManifestLimits.cipherSizeFor(plainSizeBytes, chunkSize),
            cipherSha256 = cipherSha256,
            finalTag = "",
            context = context,
        )
        // The draft has no tag yet; that field is the only thing this shape check may not judge.
        AttachmentManifestLimits.problem(draft.copy(finalTag = ZERO_TAG))?.let { throw AttachmentManifestException(it) }
        return draft.copy(finalTag = Bytes.hex(manifestTag(fileKey, draft)))
    }

    /**
     * Verifies a manifest from a received message, in the order the specification fixes (steps 1–7), and returns it unchanged.
     *
     * Steps 1–5 are pure arithmetic ([AttachmentManifestLimits.problem]) and run **before any byte is fetched**: a manifest claiming
     * 10^9 chunks is refused without allocating or decrypting anything (P06-021). Step 6 binds the manifest to [expectedObjectPath];
     * step 7 is the keyed tag, which is what makes a truncated object detectable rather than merely inconsistent — without it a
     * server could lower [AttachmentManifest.chunkCount] and the smaller file would be a perfectly valid shorter one.
     */
    public fun verifyAttachmentManifest(
        fileKey: FileKey,
        manifest: AttachmentManifest,
        expectedObjectPath: String? = null,
        expectedContext: String? = null,
    ): AttachmentManifest {
        AttachmentManifestLimits.problem(manifest)?.let { throw AttachmentManifestException(it) }
        if (expectedObjectPath != null && manifest.objectPath != expectedObjectPath) {
            throw AttachmentManifestException(AttachmentManifestProblem.ObjectMismatch)
        }
        // P06-014, before the tag: the same object offered to a different conversation is refused on the manifest's own word. A caller
        // that does not know its conversation passes `null` and keeps the pre-v2 behaviour, which the spec states rather than hides.
        if (expectedContext != null && manifest.context != null && manifest.context != expectedContext) {
            throw AttachmentManifestException(AttachmentManifestProblem.ContextMismatch)
        }
        val key = Bytes.decodeOrNull(fileKey.key)
            ?: throw AttachmentManifestException(AttachmentManifestProblem.BadFinalTag, "file key is not decodable")
        // Hex, not Base64: `decodeOrNull` would accept this string and return 48 nonsense bytes, which is how the first real download
        // failed with BadFinalTag.
        val tag = Bytes.unhex(manifest.finalTag)
            ?: throw AttachmentManifestException(AttachmentManifestProblem.BadFinalTag)
        if (!CryptoPrimitives.hmacSha256Verifies(key, canonicalManifestBytes(manifest), tag)) {
            throw AttachmentManifestException(AttachmentManifestProblem.BadFinalTag)
        }
        return manifest
    }

    /**
     * Step 8: the bytes on hand are exactly the ones the manifest describes — size and digest.
     *
     * A caller that streams to disk computes the digest over the stream instead of holding it in memory; this overload exists for
     * the paths that already have the bytes, and for tests that must be able to state the property.
     */
    public fun verifyManifestContent(manifest: AttachmentManifest, ciphertext: ByteArray) {
        if (ciphertext.size.toLong() != manifest.cipherSizeBytes) {
            throw AttachmentManifestException(AttachmentManifestProblem.ContentMismatch, "size differs from the manifest")
        }
        if (sha256Hex(ciphertext) != manifest.cipherSha256) {
            throw AttachmentManifestException(AttachmentManifestProblem.ContentMismatch, "digest differs from the manifest")
        }
    }

    /**
     * The HMAC-SHA256 tag over the canonical encoding, under the file key.
     *
     * Every field is length-prefixed, so `("ab","c")` and `("a","bc")` cannot collide; numbers are encoded as their ASCII decimal
     * plus a length prefix, so no field is ever reinterpreted as a different type. The tag field itself is excluded — it is the
     * output. The domain string is what stops this value from being usable as any other tag in the protocol.
     */
    private fun manifestTag(fileKey: FileKey, manifest: AttachmentManifest): ByteArray {
        val key = Bytes.decodeOrNull(fileKey.key) ?: throw CryptoException(CryptoError.EncryptionFailed)
        return CryptoPrimitives.hmacSha256(key, canonicalManifestBytes(manifest))
    }

    private fun canonicalManifestBytes(manifest: AttachmentManifest): ByteArray = Bytes.concat(
        Bytes.lengthPrefixed(MANIFEST_DOMAIN.encodeToByteArray()),
        Bytes.lengthPrefixed(manifest.objectPath.encodeToByteArray()),
        Bytes.lengthPrefixed(manifest.plainSizeBytes.toString().encodeToByteArray()),
        Bytes.lengthPrefixed(manifest.chunkSizeBytes.toString().encodeToByteArray()),
        Bytes.lengthPrefixed(manifest.chunkCount.toString().encodeToByteArray()),
        Bytes.lengthPrefixed(manifest.cipherSizeBytes.toString().encodeToByteArray()),
        Bytes.lengthPrefixed(manifest.cipherSha256.encodeToByteArray()),
        // v2 only, and appended rather than inserted: a v1 manifest's tag must keep verifying byte for byte, because those manifests were
        // sealed before this change and are in flight and in archives (P06-014).
        manifest.context?.let { Bytes.lengthPrefixed(it.encodeToByteArray()) } ?: ByteArray(0),
    )

    /** The 12-byte nonce of chunk [index]: an 8-byte random prefix and a 4-byte counter. */
    private fun fileNonce(fileKey: FileKey, index: Int): ByteArray? {
        val prefix = Bytes.decodeOrNull(fileKey.noncePrefix) ?: return null
        if (prefix.size != NONCE_PREFIX_SIZE) return null
        return Bytes.concat(
            prefix,
            byteArrayOf(
                (index ushr 24).toByte(),
                (index ushr 16).toByte(),
                (index ushr 8).toByte(),
                index.toByte(),
            ),
        )
    }

    private fun fileChunkAd(index: Int): ByteArray = Bytes.concat(
        FILE_INFO.encodeToByteArray(),
        byteArrayOf(
            (index ushr 24).toByte(),
            (index ushr 16).toByte(),
            (index ushr 8).toByte(),
            index.toByte(),
        ),
    )

    private fun createIdentity(): DeviceIdentity {
        val pair = CryptoPrimitives.generateKeyPair()
        val publicKey = Bytes.encode(pair.publicKey)
        return DeviceIdentity(
            deviceId = randomDeviceId(),
            publicKey = publicKey,
            privateKey = Bytes.encode(pair.privateKey),
            keyId = fingerprintOf(publicKey),
            createdAt = Clock.System.now().toString(),
        )
    }

    private fun privateKeyOf(identity: DeviceIdentity): ByteArray = Bytes.decode(identity.privateKey)

    private fun publicKeyOf(identity: DeviceIdentity): ByteArray = Bytes.decode(identity.publicKey)

    private fun isSameKey(expected: String, key: ByteArray): Boolean {
        if (expected == Bytes.encode(key)) return true
        val decoded = Bytes.decodeOrNull(expected) ?: return false
        return decoded.contentEquals(key)
    }

    /**
     * A random installation id: 16 bytes as a UUID-shaped string (version 4, RFC 4122), so it can
     * also be stored in a `uuid`-looking column without a parser.
     */
    private fun randomDeviceId(): String {
        val bytes = CryptoPrimitives.randomBytes(16)
        bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x40).toByte()
        bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()
        val hex = Bytes.hex(bytes)
        return buildString(36) {
            append(hex, 0, 8)
            append('-')
            append(hex, 8, 12)
            append('-')
            append(hex, 12, 16)
            append('-')
            append(hex, 16, 20)
            append('-')
            append(hex, 20, 32)
        }
    }

    /**
     * The stored form of the device identity (the backup payload).
     *
     * Every field is a `String`/`Int` on purpose: the payload is the one object that has to survive
     * a restore *before* any of this module's own state exists, so it stays free of nested types
     * whose serializers would have to resolve inside a private nested class. Unknown keys are
     * ignored on decode, so bundles written by an older build (which also carried a prekey) still
     * restore.
     */
    @Serializable
    private data class KeyBundle(
        val version: Int = BACKUP_VERSION,
        val deviceId: String,
        val publicKey: String,
        val privateKey: String,
        val createdAt: String,
    )

    private companion object {
        const val IDENTITY_KEY = IDENTITY_KEY_NAME
        const val TRUSTED_KEY = TRUSTED_DEVICES_KEY_NAME
        const val TRUST_RECORD_PREFIX = "v2:"
        const val REJECTED_RECORD_PREFIX = "rejected:"
        const val MESSAGE_INFO = "MetoChat E2EE v1 message"
        const val BACKUP_INFO = "MetoChat E2EE v1 key backup"
        const val SELF_INFO = "MetoChat E2EE v1 self copy"
        const val BACKUP_VERSION = 1
        const val IV_SIZE = 12
        const val KEY_SIZE = 32
        const val SALT_SIZE = 16

        /** OWASP 2023 recommendation for PBKDF2-HMAC-SHA256. */
        const val PBKDF2_ITERATIONS = 600_000

        const val SAFETY_NUMBER_LENGTH = 32

        const val FILE_INFO = "MetoChat E2EE v1 file"
        /** Domain separation for the manifest tag, so it cannot be replayed as any other tag in the protocol. */
        private const val MANIFEST_DOMAIN = "mc-manifest-v1"

        /** 32 zero bytes as hex: the draft tag's placeholder, present only so the shape check sees a well-formed field. */
        private const val ZERO_TAG =
            "0000000000000000000000000000000000000000000000000000000000000000"

        const val FILE_CHUNK_SIZE = 4 * 1024 * 1024
        const val MIN_FILE_CHUNK = 64 * 1024
        const val MAX_FILE_CHUNK = 16 * 1024 * 1024
        const val NONCE_PREFIX_SIZE = 8
        const val FILE_TAG_SIZE = 16L

        // The explicit type is the point: the trust list is the only place this file needs a
        // serializer it does not get from a `@Serializable` companion, and an untyped `val` here
        // made every use of it (`decodeFromString`, `encodeToString`) fail to infer.
        val TRUSTED_LIST: KSerializer<List<String>> = ListSerializer(serializer<String>())
    }
}

/**
 * A running SHA-256, fed as ciphertext is written (P06-012). [hex] finalises it and must be called once.
 *
 * It lives outside [CryptoPlatform] because the platform has no state to lend it: the digest belongs to one upload, and a caller
 * that has to hold a 50 MiB file in memory to hash it has already lost.
 */
public class Sha256Digest internal constructor(
    private val function: HashFunction,
) : AutoCloseable {
    private var finalised: String? = null
    private var closed = false

    /**
     * Feeds more bytes into the digest.
     *
     * Refuses to run once the digest has been finalised or closed. Silently ignoring the bytes would produce a digest that does not
     * describe what the caller thinks it does — a data-integrity bug, not an ordering one — so this is the one place the class is strict.
     */
    public fun update(bytes: ByteArray) {
        check(!closed && finalised == null) {
            "this digest is already finalised; feed bytes before asking for the result"
        }
        function.update(bytes)
    }

    /**
     * The 64 lower-case hex characters of everything fed so far. Finalises the digest.
     *
     * Asking twice returns the same value. The first version of this class threw "Already closed" when a caller finalised the digest on
     * the line *after* the block that closed it — a mistake that only showed up on a device, in an error that said nothing about the
     * cause. Finalising means the work is done, so [hex] stays quiet about ordering; [update] is where being wrong still matters.
     */
    public fun hex(): String {
        finalised?.let { return it }
        check(!closed) { "this digest was closed before its result was taken" }
        return Bytes.hex(function.hashToByteArray()).also { finalised = it }
    }

    /**
     * Releases the hasher. Finalises first if nobody asked for the result yet, so closing early and reading afterwards still works: the
     * cost of an unused finalisation is a few microseconds, and the alternative is a crash on a path that had no bug.
     */
    override fun close() {
        if (closed) return
        if (finalised == null) finalised = Bytes.hex(function.hashToByteArray())
        closed = true
        function.close()
    }
}
