@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A frozen public device/identity record. A directory entry is NOT proof of human identity. */
@Serializable
public data class MlsWireRecipientDto(
    @SerialName("user_id") val userId: String,
    val revision: Long,
    @SerialName("device_id") val deviceId: String? = null,
    @SerialName("signature_key") val signatureKey: String? = null,
    @SerialName("credential_identity") val credentialIdentity: String? = null,
)
