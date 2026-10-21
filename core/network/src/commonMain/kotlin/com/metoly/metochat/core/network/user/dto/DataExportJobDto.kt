@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.user.dto

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * JSON payload returned by `public.get_latest_data_export_job()` and `public.request_data_export()`
 * (`20261031120000_dsar_data_export.sql`, ADR 0037).
 */
@Serializable
public data class DataExportJobDto(
    @SerialName("id") val id: String,
    @SerialName("user_id") val userId: String,
    @SerialName("delivery_method") val deliveryMethod: String,
    @SerialName("status") val status: String,
    @SerialName("storage_path") val storagePath: String? = null,
    @SerialName("file_name") val fileName: String? = null,
    @SerialName("size_bytes") val sizeBytes: Long? = null,
    @SerialName("error_code") val errorCode: String? = null,
    @SerialName("requested_at")
    @Serializable(with = InstantIso8601Serializer::class)
    val requestedAt: Instant,
    @SerialName("completed_at")
    @Serializable(with = InstantIso8601Serializer::class)
    val completedAt: Instant? = null,
    @SerialName("expires_at")
    @Serializable(with = InstantIso8601Serializer::class)
    val expiresAt: Instant? = null,
    @SerialName("email_sent_at")
    @Serializable(with = InstantIso8601Serializer::class)
    val emailSentAt: Instant? = null,
    @SerialName("next_allowed_request_at")
    @Serializable(with = InstantIso8601Serializer::class)
    val nextAllowedRequestAt: Instant? = null,
)
