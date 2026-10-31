@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.network.e2ee.MlsPreparedWelcomeDto
import kotlinx.serialization.Serializable

/** Exact Welcome outbox loaded from the owner-bound native encrypted store, not Room. */
@Serializable
internal data class MlsProtectedWelcome(val ownerId: String, val prepared: MlsPreparedWelcomeDto)
