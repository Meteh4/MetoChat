@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.actions

import androidx.compose.runtime.Immutable
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_edit_offline_reason
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_react_offline_reason
import org.jetbrains.compose.resources.StringResource

/** Pure UI state for the Edit item in [MessageActionsMenu], disabling edits offline (`R-OFF-10`). */
@Immutable
internal data class EditActionRowState(
    val enabled: Boolean,
    val supportingTextRes: StringResource?,
)

/** Pure UI state for the reaction strip and emoji picker when connectivity changes (`R-OFF-10`). */
@Immutable
internal data class ReactionBarState(
    val enabled: Boolean,
    val supportingTextRes: StringResource?,
)

internal fun resolveEditActionRowState(isOffline: Boolean): EditActionRowState = EditActionRowState(
    enabled = !isOffline,
    supportingTextRes = if (isOffline) Res.string.chat_actions_edit_offline_reason else null,
)

internal fun resolveReactionBarState(isOffline: Boolean): ReactionBarState = ReactionBarState(
    enabled = !isOffline,
    supportingTextRes = if (isOffline) Res.string.chat_actions_react_offline_reason else null,
)
