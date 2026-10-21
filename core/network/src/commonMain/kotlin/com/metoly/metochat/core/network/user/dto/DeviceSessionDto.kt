@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.user.dto

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A row of `public.list_device_sessions()` (`20261101120000_device_sessions.sql`, ADR 0038).
 *
 * Every field but the id and the timestamps is nullable: a session that was backfilled from
 * Supabase Auth (or signed in before this feature) has reported nothing but what the user agent
 * says about its platform. The database never invents display text, so the app can localize a
 * neutral label for an unnamed device.
 */
@Serializable
public data class DeviceSessionDto(
    @SerialName("id") val id: String,
    @SerialName("device_name") val deviceName: String? = null,
    @SerialName("platform") val platform: String? = null,
    @SerialName("os_version") val osVersion: String? = null,
    @SerialName("app_version") val appVersion: String? = null,
    @SerialName("created_at")
    @Serializable(with = InstantIso8601Serializer::class)
    val createdAt: Instant,
    @SerialName("last_seen_at")
    @Serializable(with = InstantIso8601Serializer::class)
    val lastSeenAt: Instant,
    @SerialName("is_current") val isCurrent: Boolean = false,
)
