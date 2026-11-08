@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.picker

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.component.MetoLabeledIconButton
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_preview_action
import com.metoly.metochat.feature.chat.impl.ui.model.StickerPackItemUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.AnimatedStickerImage
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.readBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.coroutines.cancellation.CancellationException

/**
 * The stickers of the open section as a grid that fits as many 84dp cells as the width allows.
 * A tap sends, a long press previews; the pack pages put their two action tiles first and an
 * empty page explains itself in place of the cells.
 */
@Composable
internal fun StickerGrid(
    tiles: List<StickerTile>,
    state: LazyGridState,
    onPick: (StickerTile) -> Unit,
    onPreview: (StickerTile) -> Unit,
    modifier: Modifier = Modifier,
    emptyState: (@Composable () -> Unit)? = null,
    actions: LazyGridScope.() -> Unit = {},
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(StickerCellMinSize),
        state = state,
        modifier = modifier,
        contentPadding = PaddingValues(start = MetoSpacing.lg, end = MetoSpacing.lg, bottom = MetoSpacing.xl),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        actions()
        if (tiles.isEmpty() && emptyState != null) {
            item(key = EMPTY_KEY, span = { GridItemSpan(maxLineSpan) }) { emptyState() }
        }
        items(tiles, key = { it.key }) { tile ->
            StickerCell(
                tile = tile,
                isScrolling = state.isScrollInProgress,
                onClick = { onPick(tile) },
                onLongClick = { onPreview(tile) },
                modifier = Modifier.animateItem(),
            )
        }
    }
}

/** A grid cell holding one of the pack's actions as a lit disc with its caption. */
internal fun LazyGridScope.actionTile(key: String, icon: DrawableResource, label: String, onClick: () -> Unit) {
    item(key = key) {
        Box(modifier = Modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
            MetoLabeledIconButton(
                icon = icon,
                label = label,
                tint = MaterialTheme.colorScheme.primary,
                onClick = onClick,
            )
        }
    }
}

/** What an empty section says: a title and a line under it, centered where the cells would be. */
@Composable
internal fun StickerGridEmptyState(title: String, body: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * One sticker: shrinks under the finger as the app's discs do and answers a long press with the
 * same tick as a message. There is no background — stickers float on the glass as they float in
 * the chat.
 */
@Composable
private fun StickerCell(
    tile: StickerTile,
    isScrolling: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = remember { MutableInteractionSource() }
    val isPressed by source.collectIsPressedAsState()
    val haptics = rememberMetoHaptics()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) PRESSED_SCALE else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "stickerCellPress",
    )
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(MaterialTheme.shapes.medium)
            .combinedClickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onLongClickLabel = stringResource(Res.string.chat_sticker_preview_action),
                onLongClick = {
                    haptics.longPress()
                    onLongClick()
                },
                onClick = onClick,
            )
            .padding(MetoSpacing.xs),
        contentAlignment = Alignment.Center,
    ) {
        when (tile) {
            is StickerTile.Bundled -> Image(
                painter = painterResource(tile.sticker.drawable),
                contentDescription = stringResource(tile.sticker.label),
                modifier = Modifier.fillMaxSize(),
            )
            is StickerTile.Library -> LibraryStickerImage(sticker = tile.item, isScrolling = isScrolling)
        }
    }
}

/**
 * A pack sticker: its bytes are read once the grid rests, so a fling does not queue dozens of
 * reads, and the still Coil image stands in until then. Animated stickers play in place.
 */
@Composable
internal fun LibraryStickerImage(sticker: StickerPackItemUi, isScrolling: Boolean) {
    var bytes by remember(sticker.uri) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(sticker.uri, isScrolling) {
        if (isScrolling || bytes != null) return@LaunchedEffect
        bytes = withContext(Dispatchers.IO) {
            try {
                PlatformFile(sticker.uri).readBytes()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                null
            }
        }
    }
    val stickerBytes = bytes
    if (stickerBytes == null) {
        if (isScrolling) StillSticker(sticker) else MetoShimmer(Modifier.fillMaxSize(), MaterialTheme.shapes.small)
        return
    }
    AnimatedStickerImage(
        source = MediaSource.Local(sticker.uri),
        mediaBytes = stickerBytes,
        isScrolling = { isScrolling },
        contentDescription = sticker.name,
        modifier = Modifier.fillMaxSize(),
        onDecodeFailed = {},
        fallback = { isLoading ->
            if (isLoading) MetoShimmer(Modifier.fillMaxSize(), MaterialTheme.shapes.small) else StillSticker(sticker)
        },
    )
}

@Composable
private fun StillSticker(sticker: StickerPackItemUi) {
    AsyncImage(
        model = sticker.uri,
        contentDescription = sticker.name,
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize(),
    )
}

private const val EMPTY_KEY = "empty"
private const val PRESSED_SCALE = 0.9f

/** Cells grow from this to share the row evenly: four across a phone, more on a tablet. */
private val StickerCellMinSize = 84.dp
