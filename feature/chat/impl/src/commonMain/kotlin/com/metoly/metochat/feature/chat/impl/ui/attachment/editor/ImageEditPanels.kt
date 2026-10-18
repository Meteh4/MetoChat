@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoLabeledIconButton
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_add_text
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_aspect_16_9
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_aspect_3_4
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_aspect_4_3
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_aspect_9_16
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_aspect_free
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_aspect_original
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_aspect_square
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_brush_eraser
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_brush_marker
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_brush_pen
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_clear_crop
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_flip
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_remove_text
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_rotate
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_text_style_outline
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_text_style_pill
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_text_style_plain
import com.metoly.metochat.feature.chat.impl.ui.model.TextStyleUi
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The three tools as a selectable family of labelled discs, as in the attachment menu. */
@Composable
internal fun ImageEditToolRow(
    state: ImageEditState,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    val haptics = rememberMetoHaptics()
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        verticalAlignment = Alignment.Top,
    ) {
        ImageEditTool.entries.forEach { tool ->
            MetoLabeledIconButton(
                icon = tool.icon,
                label = stringResource(tool.label),
                tint = tool.tint,
                onClick = {
                    haptics.selectionChanged()
                    state.tool = tool
                },
                enabled = enabled,
                selected = state.tool == tool,
                modifier = Modifier.width(ToolWidth),
            )
        }
    }
}

/** The crop shapes as pills, then the two turns and the way out of a crop. */
@Composable
internal fun CropPanel(state: ImageEditState, enabled: Boolean) {
    val haptics = rememberMetoHaptics()
    Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
        ChoicePillRow(
            options = CropAspect.entries,
            selected = state.aspect,
            enabled = enabled,
            label = { stringResource(it.label) },
            onSelect = state::applyAspect,
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TurnButton(
                MetoIcons.RotateRight,
                stringResource(Res.string.chat_media_editor_rotate),
                enabled
            ) {
                haptics.selectionChanged()
                state.rotate()
            }
            TurnButton(MetoIcons.Flip, stringResource(Res.string.chat_media_editor_flip), enabled) {
                haptics.selectionChanged()
                state.mirror()
            }
            AnimatedVisibility(visible = !state.edits.crop.isFull) {
                TextButton(onClick = state::clearCrop, enabled = enabled) {
                    Text(stringResource(Res.string.chat_media_editor_clear_crop))
                }
            }
        }
    }
}

@Composable
private fun TurnButton(
    icon: DrawableResource,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    MetoLabeledIconButton(
        icon = icon,
        label = label,
        tint = MetoAttachmentColors.Document,
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.width(ToolWidth),
    )
}

/** Pen, marker and eraser; the width for the brushes and the palette for the two that paint. */
@Composable
internal fun DrawPanel(state: ImageEditState, enabled: Boolean) {
    val haptics = rememberMetoHaptics()
    Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
        ChoicePillRow(
            options = Brush.entries,
            selected = state.brush,
            enabled = enabled,
            label = { stringResource(it.label) },
            onSelect = { state.brush = it },
        )
        AnimatedVisibility(visible = state.brush != Brush.Eraser) {
            Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
                BrushWidthSlider(
                    value = state.brushWidthDp,
                    color = Color(state.brushColor),
                    enabled = enabled,
                    onValueChange = { state.brushWidthDp = it },
                )
                ColorPaletteRow(
                    selected = state.brushColor,
                    enabled = enabled,
                    modifier = Modifier,
                    onSelect = {
                        haptics.selectionChanged()
                        state.brushColor = it
                    }
                )
            }
        }
    }
}

/**
 * Adding a text, and the style and colour of the selected one (or of the next one when none is
 * selected); a selected text can also be removed here.
 */
@Composable
internal fun TextPanel(state: ImageEditState, enabled: Boolean, onAddText: () -> Unit) {
    val selected = state.selectedText
    Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
        ChoicePillRow(
            options = TextStyleUi.entries,
            selected = selected?.style ?: state.textStyle,
            enabled = enabled,
            label = { stringResource(it.label) },
            onSelect = { style ->
                state.textStyle = style
                selected?.let { text -> state.updateText(text.id) { it.copy(style = style) } }
            },
        )
        ColorPaletteRow(
            selected = selected?.color ?: state.textColor,
            enabled = enabled,
            modifier = Modifier,
            onSelect = { color ->
                state.textColor = color
                selected?.let { text -> state.updateText(text.id) { it.copy(color = color) } }
            }
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MetoLabeledIconButton(
                icon = MetoIcons.Add,
                label = stringResource(Res.string.chat_media_editor_add_text),
                tint = MetoAttachmentColors.Location,
                onClick = onAddText,
                enabled = enabled,
                modifier = Modifier.width(ToolWidth),
            )
            AnimatedVisibility(visible = selected != null) {
                TextButton(
                    onClick = { selected?.let { state.removeText(it.id) } },
                    enabled = enabled
                ) {
                    Text(
                        text = stringResource(Res.string.chat_media_editor_remove_text),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

private val CropAspect.label: StringResource
    get() = when (this) {
        CropAspect.Free -> Res.string.chat_media_editor_aspect_free
        CropAspect.Original -> Res.string.chat_media_editor_aspect_original
        CropAspect.Square -> Res.string.chat_media_editor_aspect_square
        CropAspect.FourByThree -> Res.string.chat_media_editor_aspect_4_3
        CropAspect.ThreeByFour -> Res.string.chat_media_editor_aspect_3_4
        CropAspect.SixteenByNine -> Res.string.chat_media_editor_aspect_16_9
        CropAspect.NineBySixteen -> Res.string.chat_media_editor_aspect_9_16
    }

private val Brush.label: StringResource
    get() = when (this) {
        Brush.Pen -> Res.string.chat_media_editor_brush_pen
        Brush.Marker -> Res.string.chat_media_editor_brush_marker
        Brush.Eraser -> Res.string.chat_media_editor_brush_eraser
    }

private val TextStyleUi.label: StringResource
    get() = when (this) {
        TextStyleUi.Plain -> Res.string.chat_media_editor_text_style_plain
        TextStyleUi.Pill -> Res.string.chat_media_editor_text_style_pill
        TextStyleUi.Outline -> Res.string.chat_media_editor_text_style_outline
    }

private val ToolWidth = 72.dp
