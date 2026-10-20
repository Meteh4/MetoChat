@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.forward

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

@Immutable
@Serializable
internal data class ForwardTargetUi(
    val conversationId: String,
    val title: String,
    val subtitle: String?,
    val avatarUrl: String?,
    val photoPath: String?,
    val isGroup: Boolean,
    val isOnline: Boolean = false,
)

@Immutable
@Serializable
internal data class ForwardUiState(
    val isLoading: Boolean = true,
    val targets: ImmutableList<ForwardTargetUi> = persistentListOf(),
    val filteredTargets: ImmutableList<ForwardTargetUi> = persistentListOf(),
    val query: String = "",
    val isForwarding: Boolean = false,
    val forwardingTargetId: String? = null,
    val error: String? = null,
    val isOffline: Boolean = false,
)

@Serializable
internal sealed interface ForwardAction {
    @Serializable data class QueryChanged(val query: String) : ForwardAction
    @Serializable data class SelectTarget(val conversationId: String) : ForwardAction
    @Serializable data object Retry : ForwardAction
    @Serializable data object Dismiss : ForwardAction
}

@Serializable
internal sealed interface ForwardEffect {
    @Serializable data class Forwarded(val targetConversationId: String) : ForwardEffect
    @Serializable data class ShowError(val message: String) : ForwardEffect
}
