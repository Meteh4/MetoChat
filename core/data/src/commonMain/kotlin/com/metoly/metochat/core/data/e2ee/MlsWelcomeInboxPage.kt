@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/** Stop on a failed native join without skipping that Welcome's keyset cursor. */
@Serializable
internal data class MlsWelcomeInboxPage(
    val acknowledged: Int,
    @Serializable(with = InstantIso8601Serializer::class)
    val nextCreatedAt: Instant? = null,
    val nextConversationId: String? = null,
    val stoppedOn: MlsInitialJoinOutcome? = null,
)
