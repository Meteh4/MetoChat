@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.metoly.metochat.core.designsystem.component.MetoGlassFab
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_add_more
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_item_position
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_remove_item
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_reorder_hint
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoFrameUi
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The strip of small thumbnails above the caption: the pager's indicator and its remote. A tap
 * goes to that item; the current one wears the primary ring and the bin, and a tap on it removes
 * the item. A long press lifts a thumbnail so it can be dragged to a new place. The leading
 * tile adds more.
 */
@Composable
internal fun MediaEditorStrip(
    items: ImmutableList<StagedAttachmentUi>,
    posterOf: (StagedAttachmentUi) -> VideoFrameUi?,
    currentIndex: Int,
    onSelect: (index: Int) -> Unit,
    onRemove: (key: String) -> Unit,
    onMove: (key: String, toIndex: Int) -> Unit,
    onAddMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val drag = remember(listState) { StripDragState(listState, onMove) }
    val haptics = rememberMetoHaptics()
    LazyRow(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = MetoSpacing.md),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = ADD_TILE_KEY) { AddMoreTile(onClick = onAddMore) }
        itemsIndexed(items = items, key = { _, item -> item.key }) { index, attachment ->
            val isDragged = drag.draggingKey == attachment.key
            StripTile(
                attachment = attachment,
                poster = posterOf(attachment),
                position = index + 1,
                count = items.size,
                selected = index == currentIndex,
                onClick = { if (index == currentIndex) onRemove(attachment.key) else onSelect(index) },
                modifier = Modifier
                    .then(if (isDragged) Modifier.zIndex(1f) else Modifier.animateItem())
                    .graphicsLayer {
                        // Read in the draw phase only: the lifted tile follows the finger without recomposing.
                        if (drag.draggingKey == attachment.key) {
                            translationX = drag.translationOf(attachment.key)
                            scaleX = DRAGGED_SCALE
                            scaleY = DRAGGED_SCALE
                        }
                    }
                    .pointerInput(attachment.key, drag) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                haptics.longPress()
                                drag.start(attachment.key)
                            },
                            onDragEnd = drag::end,
                            onDragCancel = drag::end,
                            onDrag = { change, delta ->
                                change.consume()
                                if (drag.drag(delta.x)) haptics.selectionChanged()
                            },
                        )
                    },
            )
        }
    }
}

@Composable
private fun StripTile(
    attachment: StagedAttachmentUi,
    poster: VideoFrameUi?,
    position: Int,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ring = MaterialTheme.colorScheme.primary
    val shape = MaterialTheme.shapes.small
    val positionLabel = stringResource(Res.string.chat_media_editor_item_position, position, count)
    val removeLabel = stringResource(Res.string.chat_media_editor_remove_item)
    val reorderHint = stringResource(Res.string.chat_media_editor_reorder_hint)
    val description = "${if (selected) removeLabel else positionLabel}. $reorderHint"
    Box(
        modifier = modifier
            .size(TileSize)
            .clip(shape)
            .then(if (selected) Modifier.border(RingWidth, ring, shape) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
    ) {
        MediaThumbnail(attachment = attachment, poster = poster, modifier = Modifier.fillMaxSize())
        AnimatedVisibility(
            visible = selected,
            enter = fadeIn() + scaleIn(initialScale = BIN_ENTER_SCALE),
            exit = fadeOut() + scaleOut(targetScale = BIN_ENTER_SCALE),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Box(
                modifier = Modifier
                    .size(BinDiscSize)
                    .background(Color.Black.copy(alpha = BIN_DISC_ALPHA), shape = shape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(MetoIcons.Delete),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(BinIconSize),
                )
            }
        }
    }
}

/** The "+" tile at the start of the strip: the same glass as the chrome, so it reads as a control. */
@Composable
private fun AddMoreTile(onClick: () -> Unit) {
    MetoGlassFab(onClick = onClick, shape = MaterialTheme.shapes.small, size = TileSize) {
        Icon(
            painter = painterResource(MetoIcons.Add),
            contentDescription = stringResource(Res.string.chat_media_editor_add_more),
        )
    }
}

private val TileSize = 56.dp
private val RingWidth = 2.dp
private val BinDiscSize = 32.dp
private val BinIconSize = 18.dp
private const val BIN_DISC_ALPHA = 0.55f
private const val BIN_ENTER_SCALE = 0.6f
private const val DRAGGED_SCALE = 1.08f
