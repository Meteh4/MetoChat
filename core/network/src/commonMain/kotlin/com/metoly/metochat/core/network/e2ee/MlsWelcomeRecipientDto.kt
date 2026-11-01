@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Exact, single-use MLS KeyPackage reference for an enrolled recipient installation. */
@Serializable
public data class MlsWelcomeRecipientDto(
    @SerialName("user_id") val userId: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("package_ref") val packageRef: String,
)
