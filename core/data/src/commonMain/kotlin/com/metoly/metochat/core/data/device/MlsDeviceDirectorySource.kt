@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private val log = Logger.withTag("MlsDeviceDirectory")

/** One row of `public.mls_devices` as PostgREST returns it. */
@Serializable
internal data class MlsDeviceRowDto(
    @SerialName("device_id") val deviceId: String,
    @SerialName("key_version") val keyVersion: Int = 1,
    @SerialName("ciphersuite") val ciphersuite: String,
    @SerialName("signing_key_fingerprint") val signingKeyFingerprint: String,
    @SerialName("lifecycle") val lifecycle: String,
    @SerialName("user_id") val userId: String,
)

/** One row of `public.mls_device_key_history` as PostgREST returns it. */
@Serializable
internal data class MlsDeviceHistoryRowDto(
    @SerialName("device_id") val deviceId: String,
    @SerialName("key_version") val keyVersion: Int,
    @SerialName("signing_key_fingerprint") val signingKeyFingerprint: String,
    @SerialName("lifecycle") val lifecycle: String,
    @SerialName("change_kind") val changeKind: String,
    @SerialName("recorded_at") val recordedAt: String,
)

/** What the history row says happened, in the vocabulary the server uses. */
internal enum class KeyChangeKind { Registered, Approved, Revoked, Rotated, Updated }

/**
 * One entry of a device's published history (P02-015), as the client reads it.
 *
 * [fingerprint] is the key the device had **at that point**, not the key it has now — the whole reason the server keeps the table.
 */
internal data class DeviceKeyHistoryEntry(
    val deviceId: String,
    val keyVersion: Int,
    val fingerprint: String,
    val lifecycle: DeviceLifecycle,
    val kind: KeyChangeKind,
    val recordedAt: String,
)

/**
 * Reads the MLS directory and its history from the server.
 *
 * Both reads are **best-effort and non-fatal**: an installation that cannot reach the directory still has a ledger and a session, and crashing a settings screen over a
 * read it can retry would be worse than showing the last known state. What must never happen is a *wrong* answer, so an unparseable lifecycle is not guessed — the row is
 * dropped and reported, because a made-up state would become a made-up recipient.
 */
internal interface MlsDeviceDirectorySource {
    suspend fun loadDirectory(accountId: String): AppResult<List<DeviceDirectoryEntry>, String>
    suspend fun loadHistory(deviceId: String): AppResult<List<DeviceKeyHistoryEntry>, String>
}

internal class SupabaseMlsDeviceDirectorySource(
    private val supabase: SupabaseClient,
) : MlsDeviceDirectorySource {

    override suspend fun loadDirectory(accountId: String): AppResult<List<DeviceDirectoryEntry>, String> =
        suspendRunCatching {
            supabase.postgrest
                .from("mls_devices")
                .select(
                    Columns.list(
                        "device_id",
                        "key_version",
                        "ciphersuite",
                        "signing_key_fingerprint",
                        "lifecycle",
                        "user_id",
                    ),
                ) {
                    filter { eq("user_id", accountId) }
                }
                .decodeList<MlsDeviceRowDto>()
                .mapNotNull(::toDirectoryEntry)
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { failure ->
                log.w(failure) { "mls_devices read failed" }
                AppResult.Failure(failure.message ?: "mls_devices read failed")
            },
        )

    override suspend fun loadHistory(deviceId: String): AppResult<List<DeviceKeyHistoryEntry>, String> =
        suspendRunCatching {
            supabase.postgrest
                .from("mls_device_key_history")
                .select(
                    Columns.list(
                        "device_id",
                        "key_version",
                        "signing_key_fingerprint",
                        "lifecycle",
                        "change_kind",
                        "recorded_at",
                    ),
                ) {
                    filter { eq("device_id", deviceId) }
                    // Ascending: the history reads forwards, and the first entry is what the device looked like when it arrived.
                    order("id", Order.ASCENDING)
                }
                .decodeList<MlsDeviceHistoryRowDto>()
                .mapNotNull(::toHistoryEntry)
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { failure ->
                log.w(failure) { "mls_device_key_history read failed" }
                AppResult.Failure(failure.message ?: "mls_device_key_history read failed")
            },
        )
}

/**
 * Directory row → the client's entry, or `null` when the state is one this build does not understand.
 *
 * Dropping is the safe direction: an unknown lifecycle treated as `PendingApproval` would quietly make a device *not* a recipient (fine), but treated as anything
 * sendable would make an unknown state a sender. Neither guess is worth making, so the row is reported and left out — the directory read is not the authority on whether
 * the device exists, only on what state it is in.
 */
internal fun toDirectoryEntry(row: MlsDeviceRowDto): DeviceDirectoryEntry? {
    val lifecycle = parseLifecycle(row.lifecycle)
    if (lifecycle == null) {
        log.w { "unknown device lifecycle '${row.lifecycle}' for ${row.deviceId}; row skipped" }
        return null
    }
    if (row.ciphersuite !in DeviceBindingFormat.SUPPORTED_CIPHERSUITES) {
        log.w { "unsupported device ciphersuite '${row.ciphersuite}' for ${row.deviceId}; row skipped" }
        return null
    }
    if (row.signingKeyFingerprint.isBlank() || row.deviceId.isBlank()) {
        log.w { "incomplete directory row for '${row.deviceId}'; row skipped" }
        return null
    }
    return DeviceDirectoryEntry(
        binding = DeviceBinding(deviceId = row.deviceId, signingKeyFingerprint = row.signingKeyFingerprint),
        lifecycle = lifecycle,
        version = row.keyVersion,
        ciphersuite = row.ciphersuite,
    )
}

internal fun toHistoryEntry(row: MlsDeviceHistoryRowDto): DeviceKeyHistoryEntry? {
    val lifecycle = parseLifecycle(row.lifecycle) ?: return null
    val kind = when (row.changeKind) {
        "registered" -> KeyChangeKind.Registered
        "approved" -> KeyChangeKind.Approved
        "revoked" -> KeyChangeKind.Revoked
        "rotated" -> KeyChangeKind.Rotated
        "updated" -> KeyChangeKind.Updated
        else -> {
            log.w { "unknown change_kind '${row.changeKind}' for ${row.deviceId}; row skipped" }
            return null
        }
    }
    if (row.signingKeyFingerprint.isBlank()) return null
    return DeviceKeyHistoryEntry(
        deviceId = row.deviceId,
        keyVersion = row.keyVersion,
        fingerprint = row.signingKeyFingerprint,
        lifecycle = lifecycle,
        kind = kind,
        recordedAt = row.recordedAt,
    )
}

internal fun parseLifecycle(value: String): DeviceLifecycle? = when (value) {
    "pending_approval" -> DeviceLifecycle.PendingApproval
    "active" -> DeviceLifecycle.Active
    "revoked" -> DeviceLifecycle.Revoked
    "replaced" -> DeviceLifecycle.Replaced
    "legacy_only" -> DeviceLifecycle.LegacyOnly
    else -> null
}
