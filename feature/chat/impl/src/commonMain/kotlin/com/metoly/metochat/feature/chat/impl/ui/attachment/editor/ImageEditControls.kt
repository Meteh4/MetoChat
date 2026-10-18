@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoSlider
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_brush_size
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_color_option
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_hint_crop
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_hint_draw
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_hint_text
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_tool_crop
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_tool_draw
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_tool_text
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** One colour per tool, from the attachment palette, so the tool row reads like the attachment menu. */
internal val ImageEditTool.tint: Color
    get() = when (this) {
        ImageEditTool.Crop -> MetoAttachmentColors.Audio
        ImageEditTool.Draw -> MetoAttachmentColors.Camera
        ImageEditTool.Text -> MetoAttachmentColors.Location
    }

internal val ImageEditTool.icon: DrawableResource
    get() = when (this) {
        ImageEditTool.Crop -> MetoIcons.Crop
        ImageEditTool.Draw -> MetoIcons.Draw
        ImageEditTool.Text -> MetoIcons.Title
    }

internal val ImageEditTool.label: StringResource
    get() = when (this) {
        ImageEditTool.Crop -> Res.string.chat_media_editor_tool_crop
        ImageEditTool.Draw -> Res.string.chat_media_editor_tool_draw
        ImageEditTool.Text -> Res.string.chat_media_editor_tool_text
    }

internal val ImageEditTool.hint: StringResource
    get() = when (this) {
        ImageEditTool.Crop -> Res.string.chat_media_editor_hint_crop
        ImageEditTool.Draw -> Res.string.chat_media_editor_hint_draw
        ImageEditTool.Text -> Res.string.chat_media_editor_hint_text
    }

/** The colours a stroke or a text can take: the ones that read on any photo. */
internal val EDIT_PALETTE: List<Int> = listOf(
    0xFFFFFFFF.toInt(),
    0xFF000000.toInt(),
    0xFFFF3B30.toInt(),
    0xFFFF9500.toInt(),
    0xFFFFCC00.toInt(),
    0xFF34C759.toInt(),
    0xFF5AC8FA.toInt(),
    0xFF007AFF.toInt(),
    0xFFAF52DE.toInt(),
    0xFFFF2D55.toInt(),
)

/** A row of choices as pills, one of them selected; scrolls sideways when the row is too long. */
@Composable
internal fun <T> ChoicePillRow(
    options: List<T>,
    selected: T,
    enabled: Boolean,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMetoHaptics()
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        options.forEach { option ->
            ChoicePill(text = label(option), selected = option == selected, enabled = enabled) {
                haptics.selectionChanged()
                onSelect(option)
            }
        }
    }
}

@Composable
private fun ChoicePill(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val container by animateColorAsState(
        if (selected) colors.secondaryContainer else colors.surfaceContainerHighest.copy(alpha = PILL_IDLE_ALPHA),
        motion.defaultEffectsSpec(),
        label = "pillContainer",
    )
    val content = if (selected) colors.onSecondaryContainer else colors.onSurface
    // The animated container colour is read in the draw phase only.
    Box(
        modifier = Modifier
            .heightIn(min = PillHeight)
            .clip(CircleShape)
            .drawBehind { drawRect(container) }
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.xs),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = MaterialTheme.typography.labelLarge, color = content)
    }
}

/** The palette as round swatches; the selected one wears the primary ring. */
@Composable
internal fun ColorPaletteRow(
    selected: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMetoHaptics()
    val ring = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EDIT_PALETTE.forEachIndexed { index, argb ->
            val description = stringResource(Res.string.chat_media_editor_color_option, index + 1, EDIT_PALETTE.size)
            val isSelected = argb == selected
            Box(
                modifier = Modifier
                    .size(SwatchSize)
                    .clip(CircleShape)
                    .selectable(selected = isSelected, enabled = enabled, role = Role.RadioButton) {
                        haptics.selectionChanged()
                        onSelect(argb)
                    }
                    .semantics { contentDescription = description },
            ) {
                Canvas(modifier = Modifier.size(SwatchSize)) {
                    val inset = if (isSelected) SwatchRingInset.toPx() else 0f
                    drawCircle(color = Color(argb), radius = size.minDimension / 2f - inset)
                    drawCircle(color = outline, radius = size.minDimension / 2f - inset, style = Stroke(1.dp.toPx()))
                    if (isSelected) drawCircle(color = ring, style = Stroke(SwatchRingWidth.toPx()))
                }
            }
        }
    }
}

/** The brush diameter, with a dot in the brush's colour that shows the size as it changes. */
@Composable
internal fun BrushWidthSlider(
    value: Float,
    color: Color,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        Text(
            text = stringResource(Res.string.chat_media_editor_brush_size),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        MetoSlider(
            value = value,
            onValueChange = onValueChange,
            valueRange = ImageEditState.MIN_BRUSH_DP..ImageEditState.MAX_BRUSH_DP,
            enabled = enabled,
            modifier = Modifier.weight(1f),
        )
        Canvas(modifier = Modifier.size(ImageEditState.MAX_BRUSH_DP.dp)) {
            drawCircle(color = color.copy(alpha = DOT_FILL_ALPHA), radius = value.dp.toPx() / 2f)
            drawCircle(color = color, radius = value.dp.toPx() / 2f, style = Stroke(1.5.dp.toPx()))
        }
    }
}

private val PillHeight = 36.dp
private val SwatchSize = 32.dp
private val SwatchRingWidth = 2.dp
private val SwatchRingInset = 4.dp
private const val PILL_IDLE_ALPHA = 0.6f
private const val DOT_FILL_ALPHA = 0.25f
