@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.repository

import com.metoly.metochat.core.model.message.MessageId
import kotlinx.serialization.Serializable

/** Result of checking a requested read against the owner's native-authenticated MLS history.
 * The server's read cursor is in delivery order, not timestamp order: [Ready.messageId] is the
 * latest contiguous native receive cursor, which may differ from the visible newest message.
 * Neither an unknown vault nor a missing row is permission to send the caller's raw ID. */
@Serializable
public sealed interface MlsReadBoundary {
    @Serializable public data class Ready(val messageId: MessageId) : MlsReadBoundary
    @Serializable public data object Invalid : MlsReadBoundary
    @Serializable public data object Unavailable : MlsReadBoundary
}
