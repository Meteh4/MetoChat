@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/** The first failed join keeps this pass unhealthy; only an ephemeral cursor may advance
 * to independent chats. The next foreground pass starts again at the pending Welcome. */
@Serializable
internal data class MlsWelcomeInboxPage(
    val acknowledged: Int,
    @Serializable(with = InstantIso8601Serializer::class)
    val nextCreatedAt: Instant? = null,
    val nextConversationId: String? = null,
    val stoppedOn: MlsInitialJoinOutcome? = null,
)
