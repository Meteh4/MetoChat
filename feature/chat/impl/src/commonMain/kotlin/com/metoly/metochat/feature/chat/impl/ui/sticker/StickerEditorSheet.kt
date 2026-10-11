package com.metoly.metochat.feature.chat.impl.ui.sticker

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_cancel
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_crop
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_cutout
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_erase
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_hint_crop
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_hint_cutout
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_hint_erase
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_hint_restore
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_load_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_name
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_restore
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_reset
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_save
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_save_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_title
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_editor_undo
import com.metoly.metochat.feature.chat.impl.ui.StickerEditorUi
import io.github.yuroyami.imagekodec.ImageKodec
import io.github.yuroyami.imagekodec.KiteBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MAX_SOURCE_DIMENSION = 30_000
private const val MAX_SOURCE_PIXELS = 16_000_000L
private const val EDITOR_DECODE_SIZE = 1_024
private const val MAX_STICKER_NAME_LENGTH = 96

/** A local, on-device editor: crop, trace a cutout, then refine with erase/restore brushes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StickerEditorSheet(
    editor: StickerEditorUi,
    onSave: (packId: String, name: String, pngBytes: ByteArray) -> Unit,
    onDismiss: () -> Unit,
) {
    val sourceBytes = editor.sourceBytes
    val decodeState by produceState<StickerDecodeState>(
        initialValue = if (sourceBytes == null) StickerDecodeState.Failed else StickerDecodeState.Loading,
        key1 = sourceBytes,
    ) {
        if (sourceBytes == null) {
            value = StickerDecodeState.Failed
        } else {
            value = withContext(Dispatchers.Default) {
                try {
                    val info = ImageKodec.probe(sourceBytes)
                    val valid = info.isDecodable &&
                        info.width in 1..MAX_SOURCE_DIMENSION &&
                        info.height in 1..MAX_SOURCE_DIMENSION &&
                        info.width.toLong() * info.height <= MAX_SOURCE_PIXELS
                    if (valid) {
                        StickerDecodeState.Ready(
                            ImageKodec.decodeScaled(sourceBytes, EDITOR_DECODE_SIZE, EDITOR_DECODE_SIZE, applyOrientation = true),
                        )
                    } else {
                        StickerDecodeState.Failed
                    }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    StickerDecodeState.Failed
                }
            }
        }
    }

    MetoGlassModalBottomSheet(onDismissRequest = { if (!editor.isSaving) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MetoSpacing.lg)
                .padding(bottom = MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            Text(stringResource(Res.string.chat_sticker_editor_title), style = MaterialTheme.typography.titleLarge)
            when (val decoded = decodeState) {
                StickerDecodeState.Loading -> Box(
                    modifier = Modifier.fillMaxWidth().height(280.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
                StickerDecodeState.Failed -> {
                    Text(
                        text = stringResource(Res.string.chat_sticker_editor_load_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = onDismiss) { Text(stringResource(Res.string.chat_sticker_editor_cancel)) }
                }
                is StickerDecodeState.Ready -> StickerEditorContent(
                    editor = editor,
                    source = decoded.bitmap,
                    onSave = onSave,
                    onDismiss = onDismiss,
                )
            }
        }
    }
}

@Composable
private fun StickerEditorContent(
    editor: StickerEditorUi,
    source: KiteBitmap,
    onSave: (packId: String, name: String, pngBytes: ByteArray) -> Unit,
    onDismiss: () -> Unit,
) {
    var tool by remember(source) { mutableStateOf(StickerEditorTool.Cutout) }
    var crop by remember(source) { mutableStateOf(StickerCrop()) }
    var mask by remember(source) { mutableStateOf(ByteArray(source.width * source.height) { 0xFF.toByte() }) }
    var brushSize by remember(source) { mutableStateOf(18f) }
    var name by remember(editor.packId, editor.name) { mutableStateOf(editor.name.take(MAX_STICKER_NAME_LENGTH)) }
    var isEncoding by remember(source) { mutableStateOf(false) }
    var encodeFailed by remember(source) { mutableStateOf(false) }
    val history = remember(source) { mutableStateListOf<StickerEditSnapshot>() }
    val scope = rememberCoroutineScope()
    val hasEdits = !crop.isFull || mask.any { (it.toInt() and 0xFF) != 0xFF }
    val editingLocked = editor.isSaving || isEncoding

    fun rememberUndo() {
        history += StickerEditSnapshot(crop, mask.copyOf())
        if (history.size > MAX_UNDO_STEPS) history.removeAt(0)
    }

    Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        ) {
            StickerEditorTool.entries.forEach { candidate ->
                FilterChip(
                    selected = tool == candidate,
                    enabled = !editingLocked,
                    onClick = { tool = candidate },
                    label = { Text(stringResource(candidate.label)) },
                )
            }
        }
        Text(
            text = stringResource(tool.hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (tool == StickerEditorTool.Erase || tool == StickerEditorTool.Restore) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
                Text("−", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Slider(
                    value = brushSize,
                    onValueChange = { brushSize = it },
                    valueRange = 8f..36f,
                    enabled = !editingLocked,
                    modifier = Modifier.weight(1f),
                )
                Text("+", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        StickerEditorCanvas(
            source = source,
            tool = tool,
            crop = crop,
            mask = mask,
            brushRadiusDp = brushSize,
            enabled = !editingLocked,
            onEditStarted = ::rememberUndo,
            onCropChanged = { crop = it },
            onMaskChanged = { mask = it },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .aspectRatio(1f)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(16.dp)),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
            TextButton(
                onClick = {
                    val previous = history.removeAt(history.lastIndex)
                    crop = previous.crop
                    mask = previous.mask
                    encodeFailed = false
                },
                enabled = history.isNotEmpty() && !editingLocked,
            ) { Text(stringResource(Res.string.chat_sticker_editor_undo)) }
            TextButton(
                onClick = {
                    if (hasEdits) {
                        rememberUndo()
                        crop = StickerCrop()
                        mask = ByteArray(source.width * source.height) { 0xFF.toByte() }
                        encodeFailed = false
                    }
                },
                enabled = hasEdits && !editingLocked,
            ) { Text(stringResource(Res.string.chat_sticker_editor_reset)) }
        }
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(MAX_STICKER_NAME_LENGTH) },
            label = { Text(stringResource(Res.string.chat_sticker_editor_name)) },
            singleLine = true,
            enabled = !editingLocked,
            modifier = Modifier.fillMaxWidth(),
        )
        if (encodeFailed) {
            Text(
                text = stringResource(Res.string.chat_sticker_editor_save_failed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onDismiss, enabled = !editingLocked) {
                Text(stringResource(Res.string.chat_sticker_editor_cancel))
            }
            Spacer(Modifier.size(MetoSpacing.xs))
            FilledTonalButton(
                onClick = {
                    if (name.isBlank() || editingLocked) return@FilledTonalButton
                    scope.launch {
                        isEncoding = true
                        encodeFailed = false
                        val encoded = try {
                            withContext(Dispatchers.Default) { encodeEditedStickerPng(source, crop, mask) }
                        } catch (cancellation: CancellationException) {
                            throw cancellation
                        } catch (_: Exception) {
                            null
                        }
                        isEncoding = false
                        if (encoded == null) {
                            encodeFailed = true
                        } else {
                            onSave(editor.packId, name.trim(), encoded)
                        }
                    }
                },
                enabled = !editingLocked && name.isNotBlank(),
            ) {
                if (editingLocked) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(Res.string.chat_sticker_editor_save))
                }
            }
        }
    }
}

@Composable
private fun StickerEditorCanvas(
    source: KiteBitmap,
    tool: StickerEditorTool,
    crop: StickerCrop,
    mask: ByteArray,
    brushRadiusDp: Float,
    enabled: Boolean,
    onEditStarted: () -> Unit,
    onCropChanged: (StickerCrop) -> Unit,
    onMaskChanged: (ByteArray) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current.density
    val previewRaster by produceState(initialValue = source, key1 = source, key2 = mask) {
        value = withContext(Dispatchers.Default) { source.withStickerMask(mask) }
    }
    val previewImage = remember(previewRaster) { previewRaster.toComposeImageBitmap() }
    val livePoints = remember(source) { mutableStateListOf<Offset>() }
    val checkerOne = MaterialTheme.colorScheme.surface
    val checkerTwo = MaterialTheme.colorScheme.surfaceContainerHigh
    val shadedArea = Color.Black.copy(alpha = 0.46f)
    val lineColor = MaterialTheme.colorScheme.primary
    val brushColor = if (tool == StickerEditorTool.Erase) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary

    Canvas(
        modifier = modifier.pointerInput(source, tool, enabled, brushRadiusDp, crop, mask) {
            if (!enabled) return@pointerInput
            var tracking = false
            detectDragGestures(
                onDragStart = { position ->
                    val rect = fittedImageRect(size.width.toFloat(), size.height.toFloat(), source.width, source.height)
                    val point = pointerToImage(position, rect, source.width, source.height, clamp = false)
                    if (point == null) {
                        tracking = false
                    } else {
                        tracking = true
                        livePoints.clear()
                        livePoints += point
                        if (tool != StickerEditorTool.Crop) onEditStarted()
                    }
                },
                onDrag = { change, _ ->
                    if (tracking) {
                        val rect = fittedImageRect(size.width.toFloat(), size.height.toFloat(), source.width, source.height)
                        pointerToImage(change.position, rect, source.width, source.height, clamp = true)?.let { point ->
                            val previous = livePoints.lastOrNull()
                            val dx = (previous?.x ?: point.x) - point.x
                            val dy = (previous?.y ?: point.y) - point.y
                            if ((previous == null || dx * dx + dy * dy >= MIN_POINT_DISTANCE_SQUARED) && livePoints.size < MAX_GESTURE_POINTS) {
                                livePoints += point
                            }
                        }
                        change.consume()
                    }
                },
                onDragEnd = {
                    if (tracking && livePoints.size > 1) {
                        val points = livePoints.toList()
                        when (tool) {
                            StickerEditorTool.Crop -> {
                                val start = points.first()
                                val end = points.last()
                                val updated = StickerCrop(
                                    left = min(start.x, end.x) / source.width,
                                    top = min(start.y, end.y) / source.height,
                                    right = max(start.x, end.x) / source.width,
                                    bottom = max(start.y, end.y) / source.height,
                                )
                                if (updated.right - updated.left >= MIN_CROP_FRACTION && updated.bottom - updated.top >= MIN_CROP_FRACTION) {
                                    onEditStarted()
                                    onCropChanged(updated)
                                }
                            }
                            StickerEditorTool.Cutout -> {
                                if (points.size >= 3) onMaskChanged(applyStickerLasso(source.width, source.height, mask, points))
                            }
                            StickerEditorTool.Erase, StickerEditorTool.Restore -> {
                                val rect = fittedImageRect(size.width.toFloat(), size.height.toFloat(), source.width, source.height)
                                val radiusPx = brushRadiusDp * density / (rect.width / source.width)
                                onMaskChanged(
                                    paintStickerMask(
                                        source.width,
                                        source.height,
                                        mask,
                                        points,
                                        radiusPx,
                                        restore = tool == StickerEditorTool.Restore,
                                    ),
                                )
                            }
                        }
                    }
                    tracking = false
                    livePoints.clear()
                },
                onDragCancel = {
                    tracking = false
                    livePoints.clear()
                },
            )
        },
    ) {
        val cell = 18.dp.toPx()
        var row = 0
        var y = 0f
        while (y < size.height) {
            var x = 0f
            var column = 0
            while (x < size.width) {
                drawRect(
                    color = if ((row + column) % 2 == 0) checkerOne else checkerTwo,
                    topLeft = Offset(x, y),
                    size = Size(cell, cell),
                )
                x += cell
                column++
            }
            y += cell
            row++
        }

        val imageRect = fittedImageRect(size.width, size.height, source.width, source.height)
        drawImage(
            image = previewImage,
            dstOffset = IntOffset(imageRect.left.roundToInt(), imageRect.top.roundToInt()),
            dstSize = IntSize(imageRect.width.roundToInt().coerceAtLeast(1), imageRect.height.roundToInt().coerceAtLeast(1)),
        )

        if (tool == StickerEditorTool.Crop) {
            val previewCrop = livePoints.takeIf { it.size > 1 }?.let { points ->
                val first = points.first()
                val last = points.last()
                StickerCrop(
                    left = min(first.x, last.x) / source.width,
                    top = min(first.y, last.y) / source.height,
                    right = max(first.x, last.x) / source.width,
                    bottom = max(first.y, last.y) / source.height,
                )
            } ?: crop
            drawCropOverlay(imageRect, previewCrop, shadedArea, lineColor)
        }

        if (tool == StickerEditorTool.Cutout && livePoints.isNotEmpty()) {
            drawEditorStroke(imageRect, source.width, source.height, livePoints, Color.White, 2.dp.toPx(), close = true)
        } else if ((tool == StickerEditorTool.Erase || tool == StickerEditorTool.Restore) && livePoints.isNotEmpty()) {
            val scale = imageRect.width / source.width
            val strokeWidth = (brushRadiusDp * density * 2f).coerceAtLeast(2f)
            drawEditorStroke(imageRect, source.width, source.height, livePoints, brushColor.copy(alpha = 0.55f), strokeWidth, close = false)
            val last = livePoints.last()
            val cursor = Offset(imageRect.left + last.x * scale, imageRect.top + last.y * scale)
            drawCircle(Color.White, radius = strokeWidth / 2f + 2.dp.toPx(), center = cursor, style = Stroke(width = 1.5.dp.toPx()))
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCropOverlay(
    imageRect: Rect,
    crop: StickerCrop,
    shade: Color,
    lineColor: Color,
) {
    val selected = Rect(
        left = imageRect.left + crop.left * imageRect.width,
        top = imageRect.top + crop.top * imageRect.height,
        right = imageRect.left + crop.right * imageRect.width,
        bottom = imageRect.top + crop.bottom * imageRect.height,
    )
    drawRect(shade, topLeft = Offset(imageRect.left, imageRect.top), size = Size(imageRect.width, (selected.top - imageRect.top).coerceAtLeast(0f)))
    drawRect(shade, topLeft = Offset(imageRect.left, selected.bottom), size = Size(imageRect.width, (imageRect.bottom - selected.bottom).coerceAtLeast(0f)))
    drawRect(shade, topLeft = Offset(imageRect.left, selected.top), size = Size((selected.left - imageRect.left).coerceAtLeast(0f), selected.height))
    drawRect(shade, topLeft = Offset(selected.right, selected.top), size = Size((imageRect.right - selected.right).coerceAtLeast(0f), selected.height))
    drawRect(lineColor, topLeft = Offset(selected.left, selected.top), size = Size(selected.width, selected.height), style = Stroke(width = 2.dp.toPx()))
    for (fraction in 1..2) {
        val x = selected.left + selected.width * fraction / 3f
        val y = selected.top + selected.height * fraction / 3f
        drawLine(Color.White.copy(alpha = 0.75f), Offset(x, selected.top), Offset(x, selected.bottom), strokeWidth = 1.dp.toPx())
        drawLine(Color.White.copy(alpha = 0.75f), Offset(selected.left, y), Offset(selected.right, y), strokeWidth = 1.dp.toPx())
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawEditorStroke(
    imageRect: Rect,
    sourceWidth: Int,
    sourceHeight: Int,
    points: List<Offset>,
    color: Color,
    width: Float,
    close: Boolean,
) {
    if (points.isEmpty()) return
    val path = Path()
    fun toCanvas(point: Offset) = Offset(
        imageRect.left + point.x / sourceWidth * imageRect.width,
        imageRect.top + point.y / sourceHeight * imageRect.height,
    )
    path.moveTo(toCanvas(points.first()).x, toCanvas(points.first()).y)
    points.drop(1).forEach { point ->
        val mapped = toCanvas(point)
        path.lineTo(mapped.x, mapped.y)
    }
    if (close && points.size >= 3) path.close()
    drawPath(
        path = path,
        color = color,
        style = Stroke(width = width, cap = StrokeCap.Round),
    )
}

private fun fittedImageRect(canvasWidth: Float, canvasHeight: Float, imageWidth: Int, imageHeight: Int): Rect {
    if (canvasWidth <= 0f || canvasHeight <= 0f || imageWidth <= 0 || imageHeight <= 0) return Rect.Zero
    val scale = min(canvasWidth / imageWidth, canvasHeight / imageHeight)
    val width = imageWidth * scale
    val height = imageHeight * scale
    val left = (canvasWidth - width) / 2f
    val top = (canvasHeight - height) / 2f
    return Rect(left, top, left + width, top + height)
}

private fun pointerToImage(position: Offset, rect: Rect, width: Int, height: Int, clamp: Boolean): Offset? {
    if (rect.width <= 0f || rect.height <= 0f) return null
    if (!clamp && (position.x < rect.left || position.x > rect.right || position.y < rect.top || position.y > rect.bottom)) return null
    return Offset(
        ((position.x - rect.left) / rect.width * width).coerceIn(0f, (width - 1).toFloat()),
        ((position.y - rect.top) / rect.height * height).coerceIn(0f, (height - 1).toFloat()),
    )
}

private fun KiteBitmap.withStickerMask(mask: ByteArray): KiteBitmap {
    if (mask.size != argb.size) return this
    val pixels = argb.copyOf()
    pixels.indices.forEach { index ->
        val sourceAlpha = pixels[index] ushr 24
        val alpha = sourceAlpha * (mask[index].toInt() and 0xFF) / 255
        pixels[index] = (pixels[index] and 0x00FFFFFF) or (alpha shl 24)
    }
    return KiteBitmap(width, height, pixels)
}

private sealed interface StickerDecodeState {
    data object Loading : StickerDecodeState
    data object Failed : StickerDecodeState
    data class Ready(val bitmap: KiteBitmap) : StickerDecodeState
}

private data class StickerEditSnapshot(val crop: StickerCrop, val mask: ByteArray)

private enum class StickerEditorTool(val label: org.jetbrains.compose.resources.StringResource, val hint: org.jetbrains.compose.resources.StringResource) {
    Crop(Res.string.chat_sticker_editor_crop, Res.string.chat_sticker_editor_hint_crop),
    Cutout(Res.string.chat_sticker_editor_cutout, Res.string.chat_sticker_editor_hint_cutout),
    Erase(Res.string.chat_sticker_editor_erase, Res.string.chat_sticker_editor_hint_erase),
    Restore(Res.string.chat_sticker_editor_restore, Res.string.chat_sticker_editor_hint_restore),
}

private const val MIN_CROP_FRACTION = 0.05f
private const val MIN_POINT_DISTANCE_SQUARED = 2.25f
private const val MAX_GESTURE_POINTS = 4_096
private const val MAX_UNDO_STEPS = 16
