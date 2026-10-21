@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.user

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * How the user wants to receive their DSAR personal data archive (ADR 0037).
 */
@Serializable
public enum class DataExportDeliveryMethod(public val wireName: String) {
    @SerialName("in_app")
    IN_APP("in_app"),

    @SerialName("email")
    EMAIL("email"),
    ;

    public companion object {
        public fun fromWireName(value: String): DataExportDeliveryMethod =
            entries.firstOrNull { it.wireName.equals(value.trim(), ignoreCase = true) } ?: IN_APP
    }
}

/**
 * Server-side lifecycle state of an asynchronous DSAR data export job (ADR 0037).
 */
@Serializable
public enum class DataExportStatus(public val wireName: String) {
    @SerialName("pending")
    PENDING("pending"),

    @SerialName("processing")
    PROCESSING("processing"),

    @SerialName("ready")
    READY("ready"),

    @SerialName("expired")
    EXPIRED("expired"),

    @SerialName("failed")
    FAILED("failed"),
    ;

    public companion object {
        public fun fromWireName(value: String): DataExportStatus =
            entries.firstOrNull { it.wireName.equals(value.trim(), ignoreCase = true) } ?: PENDING
    }
}

/**
 * Snapshot of the signed-in user's most recent DSAR personal data export job (`public.dsar_export_jobs`,
 * ADR 0037).
 *
 * @property id unique identifier of the export job.
 * @property userId owner of the export job.
 * @property deliveryMethod requested delivery channel ([DataExportDeliveryMethod.IN_APP] or [DataExportDeliveryMethod.EMAIL]).
 * @property status current lifecycle state.
 * @property storagePath path inside the private `dsar-exports` Storage bucket once [status] is [DataExportStatus.READY].
 * @property fileName user-facing `.zip` filename (e.g. `metochat-export-2026-10-21.zip`).
 * @property sizeBytes byte size of the generated `.zip` archive when [status] is [DataExportStatus.READY].
 * @property errorCode optional machine-readable failure reason when [status] is [DataExportStatus.FAILED].
 * @property requestedAt server timestamp when the export was requested.
 * @property completedAt server timestamp when the worker finished (`ready` or `failed`).
 * @property expiresAt server timestamp when the archive and its signed media URLs expire (24 hours after completion).
 * @property emailSentAt server timestamp when the email download link was dispatched, if applicable.
 * @property nextAllowedRequestAt earliest server timestamp when the user may request a new export under the
 *   1-per-24-hours rate limit (`null` when the user may request immediately).
 */
@Serializable
public data class DataExportJob(
    val id: String,
    val userId: UserId,
    val deliveryMethod: DataExportDeliveryMethod,
    val status: DataExportStatus,
    val storagePath: String? = null,
    val fileName: String? = null,
    val sizeBytes: Long? = null,
    val errorCode: String? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    val requestedAt: Instant,
    @Serializable(with = InstantIso8601Serializer::class)
    val completedAt: Instant? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    val expiresAt: Instant? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    val emailSentAt: Instant? = null,
    @Serializable(with = InstantIso8601Serializer::class)
    val nextAllowedRequestAt: Instant? = null,
) {
    /** `true` while the job is queued or actively being packaged by `export-user-data`. */
    public val isActive: Boolean
        get() = status == DataExportStatus.PENDING || status == DataExportStatus.PROCESSING

    /** `true` when the `.zip` archive is ready in `dsar-exports` and has a downloadable path. */
    public val canDownload: Boolean
        get() = status == DataExportStatus.READY && !storagePath.isNullOrBlank()

    /** `true` when the job is already marked expired or its 24-hour [expiresAt] window has elapsed at [now]. */
    public fun isExpiredAt(now: Instant): Boolean =
        status == DataExportStatus.EXPIRED || (expiresAt != null && expiresAt <= now)

    /** `true` when the `.zip` archive is ready, has a storage path, and has not expired at [now]. */
    public fun canDownloadAt(now: Instant): Boolean =
        canDownload && !isExpiredAt(now)
}
