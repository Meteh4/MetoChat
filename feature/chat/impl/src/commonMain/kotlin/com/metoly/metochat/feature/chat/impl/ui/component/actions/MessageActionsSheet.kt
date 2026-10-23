@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.actions

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.clipboard.plainTextClipEntry
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_copy
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_copy_link
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_delete
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_edit
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_edit_offline_reason
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_forward
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_open_in_viewer
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_react
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_remove_reaction
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_reply
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_star
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_unstar
import com.metoly.metochat.feature.chat.impl.ui.ChatAction
import com.metoly.metochat.feature.chat.impl.ui.model.MessageActionsUi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val EmojiButtonSize = 48.dp
private val EmojiSize = 24.sp

/** The quick reactions pop in one after another as the sheet rises. */
private const val EMOJI_STAGGER_MILLIS = 30L
private const val EMOJI_ENTER_SCALE = 0.4f
private const val EMOJI_SELECTED_SCALE = 1.12f
private const val EMOJI_PRESSED_SCALE = 0.85f
private const val DISABLED_ALPHA = 0.38f

/**
 * What can be done with one selected message: one-tap reactions on top, then Reply, Forward, Copy,
 * Star, Edit, Open in full screen and Delete, each only when [MessageActionsUi] offers it. The
 * sheet slides away before the chosen action runs, so the composer or a dialog appears after it,
 * not under it.
 *
 * This is a contextual menu of the chat screen's state, not a destination (R-NAV-16).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MessageActionsSheet(
    actions: MessageActionsUi,
    onAction: (ChatAction) -> Unit,
    onCopied: () -> Unit,
    onOpenInViewer: (clientId: String) -> Unit,
    isOffline: Boolean = false,
) {
    val sheetState = rememberMetoModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val haptics = rememberMetoHaptics()
    // One action per sheet: a double tap while it slides away must not act twice.
    val hasActed = remember { booleanArrayOf(false) }
    val closeThen = { action: ChatAction ->
        if (!hasActed[0]) {
            hasActed[0] = true
            scope.launch { sheetState.hide() }.invokeOnCompletion { onAction(action) }
        }
        Unit
    }

    MetoGlassModalBottomSheet(
        onDismissRequest = { onAction(ChatAction.DismissMessageActions) },
        sheetState = sheetState,
    ) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = MetoSpacing.md)) {
            val messageId = actions.messageId
            if (actions.reactions.isNotEmpty() && messageId != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.sm),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    actions.reactions.forEachIndexed { index, emoji ->
                        EmojiButton(
                            emoji = emoji,
                            index = index,
                            isSelected = emoji == actions.selectedReaction,
                            onClick = {
                                if (!hasActed[0]) haptics.toggled(isOn = emoji != actions.selectedReaction)
                                closeThen(ChatAction.ToggleReaction(messageId, emoji))
                            },
                        )
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = MetoSpacing.xs))
            }
            if (actions.canReply) {
                ActionRow(MetoIcons.Reply, Res.string.chat_actions_reply) { closeThen(ChatAction.StartReply(actions.key)) }
            }
            if (actions.canForward && actions.messageId != null) {
                ActionRow(MetoIcons.Forward, Res.string.chat_actions_forward) { closeThen(ChatAction.RequestForward(actions.key)) }
            }
            actions.copyText?.let { text ->
                ActionRow(MetoIcons.ContentCopy, Res.string.chat_actions_copy) {
                    if (hasActed[0]) return@ActionRow
                    hasActed[0] = true
                    scope.launch {
                        clipboard.setClipEntry(plainTextClipEntry(text))
                        sheetState.hide()
                    }.invokeOnCompletion {
                        onAction(ChatAction.DismissMessageActions)
                        onCopied()
                    }
                }
            }
            actions.primaryLinkUrl?.let { linkUrl ->
                ActionRow(MetoIcons.Link, Res.string.chat_actions_copy_link) {
                    if (hasActed[0]) return@ActionRow
                    hasActed[0] = true
                    scope.launch {
                        clipboard.setClipEntry(plainTextClipEntry(linkUrl))
                        sheetState.hide()
                    }.invokeOnCompletion {
                        onAction(ChatAction.DismissMessageActions)
                        onCopied()
                    }
                }
            }
            if (messageId != null) {
                ActionRow(
                    MetoIcons.Star,
                    if (actions.isStarred) Res.string.chat_actions_unstar else Res.string.chat_actions_star,
                ) { closeThen(ChatAction.ToggleStar(messageId, starred = !actions.isStarred)) }
            }
            if (actions.canEdit && messageId != null) {
                val editState = resolveEditActionRowState(isOffline)
                ActionRow(
                    icon = MetoIcons.Edit,
                    label = Res.string.chat_actions_edit,
                    enabled = editState.enabled,
                    supportingText = editState.supportingTextRes,
                ) {
                    closeThen(ChatAction.StartEdit(messageId))
                }
            }
            if (actions.canOpenInViewer) {
                ActionRow(MetoIcons.OpenInNew, Res.string.chat_actions_open_in_viewer) {
                    scope.launch { sheetState.hide() }.invokeOnCompletion {
                        onAction(ChatAction.DismissMessageActions)
                        onOpenInViewer(actions.clientId)
                    }
                }
            }
            if (actions.canDelete) {
                ActionRow(MetoIcons.Delete, Res.string.chat_actions_delete, color = MaterialTheme.colorScheme.error) {
                    closeThen(ChatAction.RequestMessageDeletion(actions.key))
                }
            }
        }
    }
}

/** [index]: position in the row, for the staggered entrance. */
@Composable
private fun EmojiButton(emoji: String, index: Int, isSelected: Boolean, onClick: () -> Unit) {
    val description = stringResource(if (isSelected) Res.string.chat_actions_remove_reaction else Res.string.chat_actions_react, emoji)
    val motion = MaterialTheme.motionScheme
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val appearance = remember { Animatable(0f) }
    val appearanceSpec = motion.fastSpatialSpec<Float>()
    LaunchedEffect(appearance) {
        delay((index * EMOJI_STAGGER_MILLIS).milliseconds)
        appearance.animateTo(1f, appearanceSpec)
    }
    val scale by animateFloatAsState(
        targetValue = when {
            isPressed -> EMOJI_PRESSED_SCALE
            isSelected -> EMOJI_SELECTED_SCALE
            else -> 1f
        },
        animationSpec = motion.fastSpatialSpec(),
        label = "emojiScale",
    )
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        interactionSource = interactionSource,
        modifier = Modifier
            // Animated values are read in the layer phase only.
            .graphicsLayer {
                val progress = appearance.value
                val entrance = EMOJI_ENTER_SCALE + (1f - EMOJI_ENTER_SCALE) * progress
                scaleX = entrance * scale
                scaleY = entrance * scale
                alpha = progress.coerceIn(0f, 1f)
            }
            .size(EmojiButtonSize)
            .semantics {
                contentDescription = description
                selected = isSelected
            },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(text = emoji, fontSize = EmojiSize)
        }
    }
}

@Composable
private fun ActionRow(
    icon: DrawableResource,
    label: StringResource,
    color: Color = Color.Unspecified,
    enabled: Boolean = true,
    supportingText: StringResource? = null,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(stringResource(label), color = color) },
        supportingContent = if (supportingText != null) {
            {
                Text(
                    text = stringResource(supportingText),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            null
        },
        leadingContent = {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else color,
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
            .graphicsLayer { alpha = if (enabled) 1f else DISABLED_ALPHA }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    )
}

internal data class EditActionRowState(
    val enabled: Boolean,
    val supportingTextRes: StringResource?,
)

internal fun resolveEditActionRowState(isOffline: Boolean): EditActionRowState = EditActionRowState(
    enabled = !isOffline,
    supportingTextRes = if (isOffline) Res.string.chat_actions_edit_offline_reason else null,
)

