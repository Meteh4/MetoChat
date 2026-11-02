@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.network.e2ee.MlsKeyPackageRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsKeyPackageWriteDto
import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A public MLS package whose private key and exact wire are ALREADY committed in SQLCipher. */
internal data class MlsLocallyPreparedPackage(
    val reference: ByteArray,
    val wire: ByteArray,
    val expiresAt: Instant,
)

/** The native signer and package outbox MUST be the very same owner/device-bound store used by
 * the Welcome and application ratchets. No fake or unencrypted implementation is app-registered.
 * `createPackages` is transactional; `markPublished` atomically acknowledges an entire RPC batch.
 * A vault key loss or an unopenable DB must throw/return null, NEVER make a new identity here. */
internal interface MlsNativeEnrollmentStore {
    suspend fun signatureKey(ownerId: String, deviceId: String): ByteArray?
    suspend fun unpublishedPackages(ownerId: String, deviceId: String, now: Instant): List<MlsLocallyPreparedPackage>
    suspend fun createPackages(ownerId: String, deviceId: String, count: Int, now: Instant, expiresAt: Instant)
    suspend fun markPublished(ownerId: String, deviceId: String, references: List<ByteArray>): Boolean
}

/** Called only after this exact installation's authenticated device session was registered.
 * An offline/unauthorized or native-failed outcome is not a send permit; keep exact local retry
 * bytes for the next registration. No other platform is implicitly enrolled by this interface. */
internal interface MlsDeviceOnboarding {
    suspend fun afterRegisteredDeviceSession(ownerId: String, deviceId: String, now: Instant): MlsEnrollmentOutcome
}

/** Foreground replenishment of an ALREADY enrolled installation. It never provisions a signer;
 * the server rechecks that this exact authenticated device session still owns its public key. */
internal interface MlsExistingDevicePackageSupply {
    suspend fun refreshExisting(ownerId: String, deviceId: String, now: Instant): MlsEnrollmentOutcome
}

/** An explicit chat-creation retry must register and refresh THIS authenticated device session
 * before calling the same post-registration onboarding used at startup. It cannot create a
 * signer just because the server listed an unverified or different installation. */
internal interface MlsRegisteredDeviceSetup {
    suspend fun ensureForChat(ownerId: String, deviceId: String): MlsEnrollmentOutcome
}

internal sealed interface MlsEnrollmentOutcome {
    /** Supply is an advisory server count, NOT a proof of recipient trust or a send permit. */
    data class Available(val packageCount: Int) : MlsEnrollmentOutcome
    data object SessionChanged : MlsEnrollmentOutcome
    data object NativeUnavailable : MlsEnrollmentOutcome
    data object RemoteUnavailable : MlsEnrollmentOutcome
    /** Retry only the packages already committed in native storage; never replace the signer. */
    data object RetryExactPackages : MlsEnrollmentOutcome
}

/** Register this existing installation's native Ed25519 identity, publish an immutable pending
 * KeyPackage batch, then replenish a low one-time supply. Requires the authenticated device
 * session to have been registered BEFORE this call. Does not initialize the OS vault/DB, bypass
 * verification, create a conversation, or imply that an MLS session has been joined.
 *
 * The mutex serializes retry/generation. A network error after publishing may mean the remote
 * accepted the exact wire; the next call confirms that exact public wire/expiry even if a peer
 * has already claimed it. Only missing references are republished, never fresh retry keys.
 */
internal class MlsDeviceEnrollment(
    private val native: MlsNativeEnrollmentStore,
    private val remote: MlsKeyPackageRemoteDataSource,
    private val owner: LocalDataOwner,
) : MlsExistingDevicePackageSupply {
    private val lock = Mutex()

    override suspend fun refreshExisting(ownerId: String, deviceId: String, now: Instant): MlsEnrollmentOutcome {
        if (owner.userId.value != ownerId) return MlsEnrollmentOutcome.SessionChanged
        // Unlike post-registration onboarding, this path NEVER provisions a missing identity.
        // ensurePackages reads its existing signer and the server verifies the live device session
        // before any committed KeyPackage is published or a new one generated.
        val outcome = ensurePackages(deviceId, now, now + 7.days)
        return if (owner.userId.value == ownerId) outcome else MlsEnrollmentOutcome.SessionChanged
    }

    suspend fun ensurePackages(deviceId: String, now: Instant, expiresAt: Instant): MlsEnrollmentOutcome =
        lock.withLock {
            val ownerId = owner.userId.value ?: return@withLock MlsEnrollmentOutcome.SessionChanged
            if (deviceId.length !in 8..128 ||
                !deviceId.all { (it.isLetterOrDigit() && it.code < 128) || it == '_' || it == '-' } ||
                expiresAt - now < 1.minutes || expiresAt - now > 30.days
            ) return@withLock MlsEnrollmentOutcome.NativeUnavailable

            val signatureKey = attempt { native.signatureKey(ownerId, deviceId) }.getOrNull()
                ?: return@withLock MlsEnrollmentOutcome.NativeUnavailable
            if (signatureKey.size != 32 || signatureKey.all { it == 0.toByte() }) {
                return@withLock MlsEnrollmentOutcome.NativeUnavailable
            }
            if (!stillOwner(ownerId)) return@withLock MlsEnrollmentOutcome.SessionChanged
            val revision = attempt {
                remote.registerDevice(deviceId, Base64.Default.encode(signatureKey))
            }.getOrElse { return@withLock MlsEnrollmentOutcome.RemoteUnavailable }
            if (!stillOwner(ownerId)) return@withLock MlsEnrollmentOutcome.SessionChanged
            if (revision <= 0) return@withLock MlsEnrollmentOutcome.RemoteUnavailable

            val previous = attempt { native.unpublishedPackages(ownerId, deviceId, now) }
                .getOrElse { return@withLock MlsEnrollmentOutcome.NativeUnavailable }
            if (!validPackages(previous, now)) return@withLock MlsEnrollmentOutcome.NativeUnavailable
            publish(ownerId, deviceId, previous).let { failed ->
                if (failed != null) return@withLock failed
            }
            if (!stillOwner(ownerId)) return@withLock MlsEnrollmentOutcome.SessionChanged

            val available = attempt { remote.availablePackageCount(deviceId) }
                .getOrElse { return@withLock MlsEnrollmentOutcome.RemoteUnavailable }
            if (!stillOwner(ownerId)) return@withLock MlsEnrollmentOutcome.SessionChanged
            if (available !in 0..100) return@withLock MlsEnrollmentOutcome.RemoteUnavailable
            if (available >= REPLENISH_BELOW) return@withLock MlsEnrollmentOutcome.Available(available)

            val count = TARGET_PACKAGES - available
            attempt { native.createPackages(ownerId, deviceId, count, now, expiresAt) }
                .getOrElse { return@withLock MlsEnrollmentOutcome.NativeUnavailable }
            if (!stillOwner(ownerId)) return@withLock MlsEnrollmentOutcome.SessionChanged
            // Never transmit bytes returned only in memory by a native call. Load the *committed*
            // outbox, including any uncertain result after an interrupted native write.
            val prepared = attempt { native.unpublishedPackages(ownerId, deviceId, now) }
                .getOrElse { return@withLock MlsEnrollmentOutcome.NativeUnavailable }
            if (prepared.size != count || !validPackages(prepared, now)) {
                return@withLock MlsEnrollmentOutcome.NativeUnavailable
            }
            publish(ownerId, deviceId, prepared).let { failed ->
                if (failed != null) return@withLock failed
            }
            MlsEnrollmentOutcome.Available(available + count)
        }

    private suspend fun publish(
        ownerId: String, deviceId: String, packages: List<MlsLocallyPreparedPackage>,
    ): MlsEnrollmentOutcome? {
        for (batch in packages.chunked(25)) {
            if (!stillOwner(ownerId)) return MlsEnrollmentOutcome.SessionChanged
            val payload = batch.map { packageEntry ->
                MlsKeyPackageWriteDto(
                    packageRef = Base64.Default.encode(packageEntry.reference),
                    keyPackage = Base64.Default.encode(packageEntry.wire),
                    expiresAt = packageEntry.expiresAt.toString(),
                )
            }
            val alreadyPublished = attempt { remote.confirmPublished(deviceId, payload) }
                .getOrElse { return MlsEnrollmentOutcome.RetryExactPackages }
            if (!stillOwner(ownerId)) return MlsEnrollmentOutcome.SessionChanged
            val refs = alreadyPublished.toSet()
            if (alreadyPublished.size != refs.size || refs.any { ref -> payload.none { it.packageRef == ref } }) {
                return MlsEnrollmentOutcome.RemoteUnavailable
            }
            val confirmed = batch.filterIndexed { index, _ -> payload[index].packageRef in refs }
            if (confirmed.isNotEmpty()) {
                val marked = attempt {
                    native.markPublished(ownerId, deviceId, confirmed.map { it.reference })
                }.getOrElse { return MlsEnrollmentOutcome.RetryExactPackages }
                if (!marked) return MlsEnrollmentOutcome.RetryExactPackages
                if (!stillOwner(ownerId)) return MlsEnrollmentOutcome.SessionChanged
            }
            val missing = batch.filterIndexed { index, _ -> payload[index].packageRef !in refs }
            if (missing.isEmpty()) continue
            val missingPayload = payload.filter { it.packageRef !in refs }
            attempt { remote.publishPackages(deviceId, missingPayload) }
                .getOrElse { return MlsEnrollmentOutcome.RetryExactPackages }
            if (!stillOwner(ownerId)) return MlsEnrollmentOutcome.SessionChanged
            val marked = attempt { native.markPublished(ownerId, deviceId, missing.map { it.reference }) }
                .getOrElse { return MlsEnrollmentOutcome.RetryExactPackages }
            if (!marked) return MlsEnrollmentOutcome.RetryExactPackages
        }
        return null
    }

    private fun validPackages(packages: List<MlsLocallyPreparedPackage>, now: Instant): Boolean {
        if (packages.size > 100) return false
        val references = mutableSetOf<String>()
        return packages.all { packageEntry ->
            packageEntry.reference.size == 32 && packageEntry.wire.size in 32..32768 &&
                packageEntry.expiresAt - now >= 1.minutes &&
                packageEntry.expiresAt - now <= 30.days &&
                references.add(Base64.Default.encode(packageEntry.reference))
        }
    }

    private fun stillOwner(ownerId: String): Boolean = owner.userId.value == ownerId

    private suspend fun <T> attempt(action: suspend () -> T): Result<T> = try {
        Result.success(action())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    private companion object {
        const val REPLENISH_BELOW = 10
        const val TARGET_PACKAGES = 25
    }
}
