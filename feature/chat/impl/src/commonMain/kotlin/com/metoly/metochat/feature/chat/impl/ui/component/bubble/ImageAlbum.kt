package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_more
import com.metoly.metochat.feature.chat.impl.resources.chat_media_photo
import com.metoly.metochat.feature.chat.impl.ui.model.ImageUi
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.stringResource

private val Gap = MetoSpacing.xxs
private val TallCell = MetoSpacing.messageAlbumTallTileHeight
private val ShortCell = MetoSpacing.messageAlbumShortTileHeight
private const val MIN_SINGLE_RATIO = 0.75f
private const val MAX_SINGLE_RATIO = 1.9f
private const val MAX_TILES = 4
private const val MORE_SCRIM_ALPHA = 0.5f

/**
 * Photos of a message, [MediaBubbleWidth] wide: one photo in its own shape (within limits), two
 * side by side, three as one large and two small, four or more as a grid whose last tile shows
 * how many are left. Tapping a photo calls [onOpen] with its index.
 */
@Composable
internal fun ImageAlbum(
    images: ImmutableList<ImageUi>,
    enabled: Boolean,
    onOpen: (index: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.width(MediaBubbleWidth), verticalArrangement = Arrangement.spacedBy(Gap)) {
        when (images.size) {
            0 -> Unit
            1 -> {
                val ratio = (images[0].aspectRatio ?: 1f).coerceIn(MIN_SINGLE_RATIO, MAX_SINGLE_RATIO)
                AlbumTile(images[0], enabled, { onOpen(0) }, Modifier.fillMaxWidth().aspectRatio(ratio))
            }
            2 -> TileRow(images, indices = 0..1, height = TallCell, enabled = enabled, onOpen = onOpen)
            3 -> {
                AlbumTile(images[0], enabled, { onOpen(0) }, Modifier.fillMaxWidth().height(TallCell))
                TileRow(images, indices = 1..2, height = ShortCell, enabled = enabled, onOpen = onOpen)
            }
            else -> {
                TileRow(images, indices = 0..1, height = ShortCell, enabled = enabled, onOpen = onOpen)
                TileRow(
                    images,
                    indices = 2..3,
                    height = ShortCell,
                    enabled = enabled,
                    onOpen = onOpen,
                    hiddenCount = images.size - MAX_TILES,
                )
            }
        }
    }
}

@Composable
private fun TileRow(
    images: ImmutableList<ImageUi>,
    indices: IntRange,
    height: Dp,
    enabled: Boolean,
    onOpen: (index: Int) -> Unit,
    hiddenCount: Int = 0,
) {
    Row(modifier = Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(Gap)) {
        for (index in indices) {
            Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                AlbumTile(images[index], enabled, { onOpen(index) }, Modifier.fillMaxSize())
                if (index == indices.last && hiddenCount > 0) {
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = MORE_SCRIM_ALPHA)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(Res.string.chat_media_more, hiddenCount),
                            style = MaterialTheme.typography.headlineSmall,
                            color = Color.White,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumTile(image: ImageUi, enabled: Boolean, onClick: () -> Unit, modifier: Modifier) {
    AsyncImage(
        model = image.source,
        contentDescription = stringResource(Res.string.chat_media_photo),
        contentScale = ContentScale.Crop,
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(enabled = enabled, onClick = onClick),
    )
}
