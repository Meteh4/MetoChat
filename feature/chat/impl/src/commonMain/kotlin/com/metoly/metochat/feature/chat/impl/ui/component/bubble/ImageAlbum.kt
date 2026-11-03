@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import com.metoly.metochat.core.designsystem.motion.metoSharedElement
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.designsystem.theme.rememberMetoReduceMotion
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.MlsMediaPath
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_more
import com.metoly.metochat.feature.chat.impl.resources.chat_media_photo
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloadUi
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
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

/** A sealed Storage object is never an image-loader URL, including on the sender's device. */
internal fun photoNeedsLocalCopy(source: MediaSource, autoDownload: Boolean): Boolean =
    autoDownload || (source as? MediaSource.Remote)?.path?.startsWith(MlsMediaPath.PREFIX) == true

/**
 * Photos of a message, [MediaBubbleWidth] wide: one photo in its own shape (within limits), two
 * side by side, three as one large and two small, four or more as a grid whose last tile shows
 * how many are left. Tapping a photo calls [onOpen] with its index.
 *
 * A photo of somebody else is fetched onto this device as soon as it is seen ([autoDownload]): its
 * tile keeps the shape the photo will fill, shows the download arriving in it, and then shows the
 * photo from the copy on the device — so it is there again with no connection at all. A photo the
 * user sent from legacy Storage may stream, but even an own confirmed MLS photo must first be
 * downloaded and opened locally; the image loader must never receive its sealed Storage URL.
 *
 * [onDownload] is asked with `isAutomatic = true` when a tile fetches its own photo and with
 * `isAutomatic = false` when the user pressed the button: only the second may complain aloud.
 */
@Composable
internal fun ImageAlbum(
    images: ImmutableList<ImageUi>,
    downloads: MediaDownloads,
    autoDownload: Boolean,
    enabled: Boolean,
    onOpen: (index: Int) -> Unit,
    onDownload: (image: ImageUi, isAutomatic: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * The message's client id: the tiles are then the same elements the media viewer pages, so a
     * photo the user taps grows into the viewer instead of being replaced by it (P5).
     */
    sharedKeyPrefix: String? = null,
) {
    Column(modifier = modifier.width(MediaBubbleWidth), verticalArrangement = Arrangement.spacedBy(Gap)) {
        when (images.size) {
            0 -> Unit
            1 -> {
                val ratio = (images[0].aspectRatio ?: 1f).coerceIn(MIN_SINGLE_RATIO, MAX_SINGLE_RATIO)
                AlbumTile(
                    image = images[0],
                    downloads = downloads,
                    autoDownload = autoDownload,
                    enabled = enabled,
                    onClick = { onOpen(0) },
                    onDownload = { automatic -> onDownload(images[0], automatic) },
                    modifier = Modifier.fillMaxWidth().aspectRatio(ratio),
                    sharedKey = sharedKey(sharedKeyPrefix, 0),
                )
            }
            2 -> AlbumRow(
                images = images,
                indices = 0..1,
                height = TallCell,
                downloads = downloads,
                autoDownload = autoDownload,
                enabled = enabled,
                onOpen = onOpen,
                onDownload = onDownload,
                sharedKeyPrefix = sharedKeyPrefix,
            )
            3 -> {
                AlbumTile(
                    image = images[0],
                    downloads = downloads,
                    autoDownload = autoDownload,
                    enabled = enabled,
                    onClick = { onOpen(0) },
                    onDownload = { automatic -> onDownload(images[0], automatic) },
                    modifier = Modifier.fillMaxWidth().height(TallCell),
                    sharedKey = sharedKey(sharedKeyPrefix, 0),
                )
                AlbumRow(
                    images = images,
                    indices = 1..2,
                    height = ShortCell,
                    downloads = downloads,
                    autoDownload = autoDownload,
                    enabled = enabled,
                    onOpen = onOpen,
                    onDownload = onDownload,
                    sharedKeyPrefix = sharedKeyPrefix,
                )
            }
            else -> {
                AlbumRow(
                    images = images,
                    indices = 0..1,
                    height = ShortCell,
                    downloads = downloads,
                    autoDownload = autoDownload,
                    enabled = enabled,
                    onOpen = onOpen,
                    onDownload = onDownload,
                    sharedKeyPrefix = sharedKeyPrefix,
                )
                AlbumRow(
                    images = images,
                    indices = 2..3,
                    height = ShortCell,
                    downloads = downloads,
                    autoDownload = autoDownload,
                    enabled = enabled,
                    onOpen = onOpen,
                    onDownload = onDownload,
                    sharedKeyPrefix = sharedKeyPrefix,
                    hiddenCount = images.size - MAX_TILES,
                )
            }
        }
    }
}

/**
 * The key the media viewer uses for the same file: the message's client id and the file's position
 * ([onOpen] hands the viewer exactly this index). `null` for a message that is not being shared.
 */
private fun sharedKey(prefix: String?, index: Int): Any? = prefix?.let { "$it:$index" }

@Composable
private fun AlbumRow(
    images: ImmutableList<ImageUi>,
    indices: IntRange,
    height: Dp,
    downloads: MediaDownloads,
    autoDownload: Boolean,
    enabled: Boolean,
    onOpen: (index: Int) -> Unit,
    onDownload: (image: ImageUi, isAutomatic: Boolean) -> Unit,
    sharedKeyPrefix: String? = null,
    hiddenCount: Int = 0,
) {
    Row(modifier = Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(Gap)) {
        for (index in indices) {
            val image = images[index]
            Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                AlbumTile(
                    image = image,
                    downloads = downloads,
                    autoDownload = autoDownload,
                    enabled = enabled,
                    onClick = { onOpen(index) },
                    onDownload = { automatic -> onDownload(image, automatic) },
                    modifier = Modifier.fillMaxSize(),
                    sharedKey = sharedKey(sharedKeyPrefix, index),
                )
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

/**
 * A photo arriving into a tile that already has the photo's shape: it fades into it instead of
 * appearing between two frames. The tile holds the final size from the message's aspect ratio, so
 * nothing moves while the bytes decode — only the pixels arrive (P11). The space underneath is the
 * container colour the tile was given; there is no thumbnail to blur up from in the message model,
 * and inventing one would make the fade a promise the data cannot keep.
 *
 * Reduce motion keeps the fade — it is an alpha effect at rest, not movement (R-MOT-8).
 */
@Composable
private fun ResolvingPhoto(model: MediaSource, contentDescription: String, modifier: Modifier = Modifier) {
    val painter = rememberAsyncImagePainter(model)
    val state by painter.state.collectAsStateWithLifecycle()
    val decoded = state is AsyncImagePainter.State.Success
    val motion = MaterialTheme.motionScheme
    val reduceMotion = rememberMetoReduceMotion()
    // Effects spec either way: a still image never travels (R-MOT-1), and reduce motion only makes
    // the same fade shorter.
    val appear = animateFloatAsState(
        targetValue = if (decoded) 1f else 0f,
        animationSpec = if (reduceMotion) motion.fastEffectsSpec() else motion.defaultEffectsSpec(),
        label = "photoResolve",
    )
    Image(
        painter = painter,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        // Read in the layer phase: the photo is not recomposed on every frame of its own fade.
        modifier = modifier.graphicsLayer { alpha = appear.value },
    )
}

/**
 * One photo: the copy on this device when it holds one, otherwise the space the photo will fill
 * with its download arriving in it. [modifier] sizes the tile; the photo fills whatever shape it is
 * given, so an album keeps its layout whether or not its photos are there yet.
 */
@Composable
private fun AlbumTile(
    image: ImageUi,
    downloads: MediaDownloads,
    autoDownload: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onDownload: (isAutomatic: Boolean) -> Unit,
    modifier: Modifier,
    sharedKey: Any? = null,
) {
    val download = downloads.stateOf(image.source)
    val localPath = (download as? MediaDownloadUi.Downloaded)?.localPath
    val isWaiting = photoNeedsLocalCopy(image.source, autoDownload) && localPath == null
    // One ask per photo: while it arrives, or after a refusal the user has to answer, it is not asked again.
    val needsFetch = isWaiting && download == MediaDownloadUi.NotDownloaded
    LaunchedEffect(needsFetch) {
        if (needsFetch) onDownload(true)
    }
    val model: MediaSource? = when {
        localPath != null -> MediaSource.Local(localPath)
        isWaiting -> null
        else -> image.source
    }

    PictureWithGlassControl(
        hasControl = model == null,
        // The shared element goes on first, so the bounds it hands over are the tile's own.
        modifier = modifier
            .metoSharedElement(sharedKey)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            // A photo that is not here yet has its download button to answer, not the viewer.
            .clickable(enabled = enabled && model != null, onClick = onClick),
        picture = {
            if (model != null) {
                ResolvingPhoto(
                    model = model,
                    contentDescription = stringResource(Res.string.chat_media_photo),
                    modifier = Modifier.fillMaxSize(),
                )
            }
        },
    ) {
        MediaDownloadControl(state = download, enabled = enabled, onDownload = { onDownload(false) })
    }
}
