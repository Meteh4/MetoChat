@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassFab
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoGlassToggle
import com.metoly.metochat.core.designsystem.component.MetoLabeledIconButton
import com.metoly.metochat.core.designsystem.component.MetoSlider
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.ChoicePillRow
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.ColorPaletteRow
import com.metoly.metochat.feature.chat.impl.ui.model.DrawToolUi
import com.metoly.metochat.feature.chat.impl.ui.model.TextStyleUi
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_auto
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_brush_size
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_crop
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_cutout
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_draw
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_erase
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_flip
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_hint_auto
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_hint_crop
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_hint_cutout
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_hint_erase
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_hint_move
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_hint_restore
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_move
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_outline
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_outline_description
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_restore
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_text
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_hint_draw
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_hint_text
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_rotate
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_zoom_fit
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_zoom_in
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_zoom_level
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_zoom_out
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** One color per tool, from the attachment palette, so the tool row reads like the attachment menu. */
internal val StickerEditorTool.tint: Color
    get() = when (this) {
        StickerEditorTool.Cutout -> MetoAttachmentColors.Sticker
        StickerEditorTool.Erase -> MetoAttachmentColors.Camera
        StickerEditorTool.Restore -> MetoAttachmentColors.Location
        StickerEditorTool.Crop -> MetoAttachmentColors.Audio
        StickerEditorTool.Move -> MetoAttachmentColors.Document
        StickerEditorTool.Draw -> MetoAttachmentColors.Camera
        StickerEditorTool.Text -> MetoAttachmentColors.Location
    }

internal val StickerEditorTool.icon: DrawableResource
    get() = when (this) {
        StickerEditorTool.Cutout -> MetoIcons.Gesture
        StickerEditorTool.Erase -> MetoIcons.Eraser
        StickerEditorTool.Restore -> MetoIcons.Brush
        StickerEditorTool.Crop -> MetoIcons.Crop
        StickerEditorTool.Move -> MetoIcons.OpenWith
        StickerEditorTool.Draw -> MetoIcons.Draw
        StickerEditorTool.Text -> MetoIcons.Title
    }

internal val StickerEditorTool.label: StringResource
    get() = when (this) {
        StickerEditorTool.Cutout -> Res.string.chat_sticker_editor_cutout
        StickerEditorTool.Erase -> Res.string.chat_sticker_editor_erase
        StickerEditorTool.Restore -> Res.string.chat_sticker_editor_restore
        StickerEditorTool.Crop -> Res.string.chat_sticker_editor_crop
        StickerEditorTool.Move -> Res.string.chat_sticker_editor_move
        StickerEditorTool.Draw -> Res.string.chat_sticker_editor_draw
        StickerEditorTool.Text -> Res.string.chat_sticker_editor_text
    }

internal val StickerEditorTool.hint: StringResource
    get() = when (this) {
        StickerEditorTool.Cutout -> Res.string.chat_sticker_editor_hint_cutout
        StickerEditorTool.Erase -> Res.string.chat_sticker_editor_hint_erase
        StickerEditorTool.Restore -> Res.string.chat_sticker_editor_hint_restore
        StickerEditorTool.Crop -> Res.string.chat_sticker_editor_hint_crop
        StickerEditorTool.Move -> Res.string.chat_sticker_editor_hint_move
        StickerEditorTool.Draw -> Res.string.chat_sticker_editor_hint_draw
        StickerEditorTool.Text -> Res.string.chat_sticker_editor_hint_text
    }

/** The hint under the canvas: what the active tool does, or that the automatic cutout is running. */
@Composable
internal fun StickerToolHint(state: StickerEditorState, isCuttingOut: Boolean, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(if (isCuttingOut) Res.string.chat_sticker_editor_hint_auto else state.tool.hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/**
 * The tool row: the automatic cutout (where the device has one), the editing tools as a selectable
 * family, then the two turns. Labeled discs as in the attachment menu, scrolling sideways on
 * narrow screens.
 */
@Composable
internal fun StickerToolRow(
    state: StickerEditorState,
    enabled: Boolean,
    canAutoCutout: Boolean,
    isCuttingOut: Boolean,
    onAutoCutout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        verticalAlignment = Alignment.Top,
    ) {
        if (canAutoCutout) {
            MetoLabeledIconButton(
                icon = MetoIcons.AutoFix,
                label = stringResource(Res.string.chat_sticker_editor_auto),
                tint = MetoAttachmentColors.Gallery,
                onClick = onAutoCutout,
                enabled = enabled && !isCuttingOut,
                modifier = Modifier.width(ToolWidth),
            )
        }
        StickerEditorTool.entries.forEach { tool ->
            MetoLabeledIconButton(
                icon = tool.icon,
                label = stringResource(tool.label),
                tint = tool.tint,
                onClick = { state.tool = tool },
                enabled = enabled,
                selected = state.tool == tool,
                modifier = Modifier.width(ToolWidth),
            )
        }
        MetoLabeledIconButton(
            icon = MetoIcons.RotateRight,
            label = stringResource(Res.string.chat_sticker_editor_rotate),
            tint = MetoAttachmentColors.Document,
            onClick = state::rotate,
            enabled = enabled,
            modifier = Modifier.width(ToolWidth),
        )
        MetoLabeledIconButton(
            icon = MetoIcons.Flip,
            label = stringResource(Res.string.chat_sticker_editor_flip),
            tint = MetoAttachmentColors.Document,
            onClick = state::mirror,
            enabled = enabled,
            modifier = Modifier.width(ToolWidth),
        )
    }
}

/** The brush diameter for the two brushes, with a dot that shows the size as it changes. */
@Composable
internal fun BrushSizeControl(state: StickerEditorState, enabled: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        Text(
            text = stringResource(Res.string.chat_sticker_editor_brush_size),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        MetoSlider(
            value = state.brushSizeDp,
            onValueChange = { state.brushSizeDp = it },
            valueRange = MIN_BRUSH_DP..MAX_BRUSH_DP,
            enabled = enabled,
            modifier = Modifier.weight(1f),
        )
        BrushSizeDot(sizeDp = state.brushSizeDp, color = state.tool.tint)
    }
}

@Composable
private fun BrushSizeDot(sizeDp: Float, color: Color) {
    Canvas(modifier = Modifier.size(MAX_BRUSH_DP.dp)) {
        drawCircle(color = color.copy(alpha = 0.25f), radius = sizeDp.dp.toPx() / 2f)
        drawCircle(color = color, radius = sizeDp.dp.toPx() / 2f, style = Stroke(1.5.dp.toPx()))
    }
}

/** Whether the saved sticker gets the white border, as a quiet switch row inside the card. */
@Composable
internal fun OutlineSwitchRow(state: StickerEditorState, enabled: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
            Text(
                text = stringResource(Res.string.chat_sticker_editor_outline),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = stringResource(Res.string.chat_sticker_editor_outline_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        MetoGlassToggle(checked = state.outline, onCheckedChange = { state.outline = it }, enabled = enabled)
    }
}

/**
 * The fine zoom controls floating at the canvas' edge: in, out and fit as round glass buttons
 * (the map's zoom buttons), with the level above them so a pinch is readable as a number.
 */
@Composable
internal fun ZoomControls(state: StickerEditorState, enabled: Boolean, modifier: Modifier = Modifier) {
    val canZoomIn = enabled && state.viewport.zoom < StickerViewport.MAX_ZOOM
    val canZoomOut = enabled && state.viewport.zoom > StickerViewport.MIN_ZOOM
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        ZoomLevelPill(zoom = state.viewport.zoom)
        ZoomButton(MetoIcons.ZoomIn, stringResource(Res.string.chat_sticker_editor_zoom_in), canZoomIn) {
            state.zoomStep(StickerViewport.ZOOM_STEP)
        }
        ZoomButton(MetoIcons.ZoomOut, stringResource(Res.string.chat_sticker_editor_zoom_out), canZoomOut) {
            state.zoomStep(1f / StickerViewport.ZOOM_STEP)
        }
        ZoomButton(MetoIcons.FitScreen, stringResource(Res.string.chat_sticker_editor_zoom_fit), canZoomOut) {
            state.fitToCanvas()
        }
    }
}

@Composable
private fun ZoomLevelPill(zoom: Float) {
    MetoGlassSurface(shape = CircleShape, tint = MetoGlassDefaults.chromeTint, fullyBlurred = true) {
        Text(
            text = stringResource(Res.string.chat_sticker_editor_zoom_level, (zoom * 100).roundToInt()),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        )
    }
}

@Composable
private fun ZoomButton(icon: DrawableResource, label: String, enabled: Boolean, onClick: () -> Unit) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    MetoGlassFab(onClick = { if (enabled) onClick() }, shape = CircleShape, size = ZoomButtonSize) {
        Icon(
            painter = painterResource(icon),
            contentDescription = label,
            tint = if (enabled) onSurface else onSurface.copy(alpha = DISABLED_ALPHA),
        )
    }
}

private val ToolWidth = 72.dp
private val ZoomButtonSize = 44.dp
private const val DISABLED_ALPHA = 0.38f
private const val MIN_BRUSH_DP = 8f
private const val MAX_BRUSH_DP = 48f
