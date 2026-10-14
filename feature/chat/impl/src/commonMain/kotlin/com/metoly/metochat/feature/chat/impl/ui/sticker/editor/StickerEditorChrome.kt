package com.metoly.metochat.feature.chat.impl.ui.sticker.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_cancel
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_clear_crop
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_discard_body
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_discard_confirm
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_discard_keep
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_discard_title
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_redo
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_reset
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_save
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_title
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_undo
import com.metoly.metochat.feature.chat.impl.ui.StickerEditorUi
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingCard
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingTitlePill
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingTopBar
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The top row: back (which asks before discarding), the title pill, undo, redo and start over. */
@Composable
internal fun StickerEditorTopBar(
    state: StickerEditorState,
    enabled: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMetoHaptics()
    val title = stringResource(Res.string.chat_sticker_editor_title)
    val undo = stringResource(Res.string.chat_sticker_editor_undo)
    val redo = stringResource(Res.string.chat_sticker_editor_redo)
    val reset = stringResource(Res.string.chat_sticker_editor_reset)
    val cancel = stringResource(Res.string.chat_sticker_editor_cancel)
    FloatingTopBar(onBack = onBack, modifier = modifier, backLabel = cancel) {
        FloatingTitlePill(title = title, modifier = Modifier.weight(1f))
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
        HistoryButton(MetoIcons.History, reset, enabled && state.hasEdits) {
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

/**
 * The glass card at the bottom: what the current tool does, the brush size for the brushes, a
 * way out of a crop, the tool row and the button that leads to naming and saving.
 */
@Composable
internal fun StickerEditorCard(
    state: StickerEditorState,
    editor: StickerEditorUi,
    onAutoCutout: () -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val locked = editor.isSaving || editor.isCuttingOut
    val usesBrush = state.tool == StickerEditorTool.Erase || state.tool == StickerEditorTool.Restore
    FloatingCard(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                StickerToolHint(state = state, isCuttingOut = editor.isCuttingOut, modifier = Modifier.weight(1f))
                if (state.tool == StickerEditorTool.Crop && !state.crop.isFull) {
                    TextButton(onClick = state::clearCrop, enabled = !locked) {
                        Text(stringResource(Res.string.chat_sticker_editor_clear_crop))
                    }
                }
            }
            AnimatedVisibility(visible = usesBrush) {
                BrushSizeControl(state = state, enabled = !locked)
            }
            StickerToolRow(
                state = state,
                enabled = !locked,
                canAutoCutout = editor.canAutoCutout,
                isCuttingOut = editor.isCuttingOut,
                onAutoCutout = onAutoCutout,
            )
            MetoPrimaryButton(
                text = stringResource(Res.string.chat_sticker_editor_save),
                onClick = onContinue,
                enabled = !locked,
                loading = editor.isSaving,
                modifier = Modifier.fillMaxWidth().padding(top = MetoSpacing.xs),
            )
        }
    }
}

/** Asks before edits are thrown away (R-FB-7); keeping them is the safe default. */
@Composable
internal fun DiscardStickerDialog(onKeepEditing: () -> Unit, onDiscard: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        icon = { Icon(painter = painterResource(MetoIcons.Delete), contentDescription = null) },
        title = { Text(stringResource(Res.string.chat_sticker_editor_discard_title)) },
        text = { Text(stringResource(Res.string.chat_sticker_editor_discard_body)) },
        confirmButton = {
            TextButton(
                onClick = onDiscard,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(stringResource(Res.string.chat_sticker_editor_discard_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onKeepEditing) { Text(stringResource(Res.string.chat_sticker_editor_discard_keep)) }
        },
    )
}
