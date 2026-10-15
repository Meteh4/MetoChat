package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassFab
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_cancel
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_discard_body
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_discard_confirm
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_discard_keep
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_discard_title
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_done
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_redo
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_reset
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_title
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_undo
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_zoom_fit
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingCard
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingTitlePill
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingTopBar
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The top row: cancel (which asks before discarding), the title pill, undo, redo and start over. */
@Composable
internal fun ImageEditTopBar(
    state: ImageEditState,
    enabled: Boolean,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMetoHaptics()
    val undo = stringResource(Res.string.chat_media_editor_undo)
    val redo = stringResource(Res.string.chat_media_editor_redo)
    val reset = stringResource(Res.string.chat_media_editor_reset)
    FloatingTopBar(onCancel, modifier, backLabel = stringResource(Res.string.chat_media_editor_cancel)) {
        FloatingTitlePill(title = stringResource(Res.string.chat_media_editor_title), modifier = Modifier.weight(1f))
        HistoryButton(MetoIcons.Undo, undo, enabled && state.canUndo) {
            state.undo()
            haptics.selectionChanged()
        }
        Spacer(modifier = Modifier.width(MetoSpacing.xs))
        HistoryButton(MetoIcons.Redo, redo, enabled && state.canRedo) {
            state.redo()
            haptics.selectionChanged()
        }
        Spacer(modifier = Modifier.width(MetoSpacing.xs))
        HistoryButton(MetoIcons.History, reset, enabled && state.hasChanges) {
            state.reset()
            haptics.discarded()
        }
    }
}

@Composable
private fun HistoryButton(icon: DrawableResource, label: String, enabled: Boolean, onClick: () -> Unit) {
    MetoGlassIconButton(onClick = onClick, tint = MetoGlassDefaults.chromeTint, enabled = enabled) {
        Icon(painter = painterResource(icon), contentDescription = label)
    }
}

/** The round glass button that brings a zoomed photo back to fit; shown only while it is zoomed. */
@Composable
internal fun FitToScreenButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    MetoGlassFab(onClick = onClick, shape = CircleShape, size = FitButtonSize, modifier = modifier) {
        Icon(
            painter = painterResource(MetoIcons.FitScreen),
            contentDescription = stringResource(Res.string.chat_media_editor_zoom_fit),
        )
    }
}

/**
 * The glass card at the bottom: what the current tool does, the tool's own controls (crop
 * shapes and turns, brushes and colours, text styles), the tool row and the button that keeps
 * the edits.
 */
@Composable
internal fun ImageEditCard(
    state: ImageEditState,
    enabled: Boolean,
    isRendering: Boolean,
    onAddText: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FloatingCard(modifier = modifier) {
        Text(
            text = stringResource(state.tool.hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AnimatedContent(targetState = state.tool, label = "imageEditPanel") { tool ->
            Column(modifier = Modifier.fillMaxWidth()) {
                when (tool) {
                    ImageEditTool.Crop -> CropPanel(state = state, enabled = enabled)
                    ImageEditTool.Draw -> DrawPanel(state = state, enabled = enabled)
                    ImageEditTool.Text -> TextPanel(state = state, enabled = enabled, onAddText = onAddText)
                }
            }
        }
        ImageEditToolRow(state = state, enabled = enabled)
        MetoPrimaryButton(
            text = stringResource(Res.string.chat_media_editor_done),
            onClick = onDone,
            enabled = enabled,
            loading = isRendering,
            modifier = Modifier.fillMaxWidth().padding(top = MetoSpacing.xs),
        )
    }
}

/** Asks before edits are thrown away (R-FB-7); keeping them is the safe default. [body] names what is lost. */
@Composable
internal fun DiscardImageEditsDialog(
    onKeepEditing: () -> Unit,
    onDiscard: () -> Unit,
    body: String = stringResource(Res.string.chat_media_editor_discard_body),
) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        icon = { Icon(painter = painterResource(MetoIcons.Delete), contentDescription = null) },
        title = { Text(stringResource(Res.string.chat_media_editor_discard_title)) },
        text = { Text(body) },
        confirmButton = {
            TextButton(
                onClick = onDiscard,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(stringResource(Res.string.chat_media_editor_discard_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onKeepEditing) { Text(stringResource(Res.string.chat_media_editor_discard_keep)) }
        },
    )
}

private val FitButtonSize = 44.dp
