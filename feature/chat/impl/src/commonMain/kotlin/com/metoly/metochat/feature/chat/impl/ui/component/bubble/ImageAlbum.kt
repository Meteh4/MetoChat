@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.motion.LocalMetoSharedElements
import com.metoly.metochat.core.designsystem.motion.metoSharedElement
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.designsystem.theme.rememberMetoReduceMotion
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_more
import com.metoly.metochat.feature.chat.impl.resources.chat_media_photo
import com.metoly.metochat.feature.chat.impl.ui.component.BubbleCornerRadius
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloadUi
import com.metoly.metochat.feature.chat.impl.ui.image.pixels
import com.metoly.metochat.feature.chat.impl.ui.image.rememberThumbnail
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
import com.metoly.metochat.feature.chat.impl.ui.model.ImageUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

private val Gap = MetoSpacing.xxs
private val TallCell = MetoSpacing.messageAlbumTallTileHeight
private val ShortCell = MetoSpacing.messageAlbumShortTileHeight
private const val MIN_SINGLE_RATIO = 0.75f
private const val MAX_SINGLE_RATIO = 1.9f
private const val MAX_TILES = 4
private const val MORE_SCRIM_ALPHA = 0.5f

/** A photo that arrives faster than this is drawn without a fade: there is nothing to hide. */
private const val REVEAL_AFTER_MS = 120L

// The outer corners belong to the album, not each interior edge. During a shared-element pop the
// tile leaves its parent clip, so its overlay must carry exactly the corners it had in the album.
private val WholeTileShape = RoundedCornerShape(BubbleCornerRadius)
private val TopTileShape = RoundedCornerShape(topStart = BubbleCornerRadius, topEnd = BubbleCornerRadius)
private val StartTileShape = RoundedCornerShape(topStart = BubbleCornerRadius, bottomStart = BubbleCornerRadius)
private val EndTileShape = RoundedCornerShape(topEnd = BubbleCornerRadius, bottomEnd = BubbleCornerRadius)
private val TopStartTileShape = RoundedCornerShape(topStart = BubbleCornerRadius)
private val TopEndTileShape = RoundedCornerShape(topEnd = BubbleCornerRadius)
private val BottomStartTileShape = RoundedCornerShape(bottomStart = BubbleCornerRadius)
private val BottomEndTileShape = RoundedCornerShape(bottomEnd = BubbleCornerRadius)

/**
 * Photos of a message, [MediaBubbleWidth] wide: one photo in its own shape (within limits), two
 * side by side, three as one large and two small, four or more as a grid whose last tile shows
 * how many are left. Tapping a photo calls [onOpen] with its index.
 *
 * A photo of somebody else is fetched onto this device as soon as it is seen ([autoDownload]): its
 * tile keeps the shape the photo will fill, shows the download arriving in it, and then shows the
 * photo from the copy on the device — so it is there again with no connection at all. A photo the
 * user sent is left to the image loader as it always was: it is theirs, and it is on its way out.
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
    onCancelDownload: (image: ImageUi) -> Unit,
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
                    onCancelDownload = { onCancelDownload(images[0]) },
                    modifier = Modifier.fillMaxWidth().aspectRatio(ratio),
                    sharedKey = sharedKey(sharedKeyPrefix, 0),
                    clipShape = albumTileShape(images.size, 0),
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
                onCancelDownload = onCancelDownload,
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
                    onCancelDownload = { onCancelDownload(images[0]) },
                    modifier = Modifier.fillMaxWidth().height(TallCell),
                    sharedKey = sharedKey(sharedKeyPrefix, 0),
                    clipShape = albumTileShape(images.size, 0),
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
                    onCancelDownload = onCancelDownload,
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
                    onCancelDownload = onCancelDownload,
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
                    onCancelDownload = onCancelDownload,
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

/** Match the album's outer corners on the moving tile; never round an internal grid edge. */
internal fun albumTileShape(count: Int, index: Int): RoundedCornerShape = when (count) {
    1 -> WholeTileShape
    2 -> if (index == 0) StartTileShape else EndTileShape
    3 -> when (index) {
        0 -> TopTileShape
        1 -> BottomStartTileShape
        else -> BottomEndTileShape
    }
    else -> when (index) {
        0 -> TopStartTileShape
        1 -> TopEndTileShape
        2 -> BottomStartTileShape
        else -> BottomEndTileShape
    }
}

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
    onCancelDownload: (image: ImageUi) -> Unit,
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
                    onCancelDownload = { onCancelDownload(image) },
                    modifier = Modifier.fillMaxSize(),
                    sharedKey = sharedKey(sharedKeyPrefix, index),
                    clipShape = albumTileShape(images.size, index),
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
 * Two things keep this from reading as "loading" every time the list scrolls:
 *
 * - the photo is decoded at **the size of the tile** ([rememberThumbnail]) instead of the file's
 *   own 2048 px, which is up to ~24× the pixels the screen can show and what used to empty the
 *   loader's memory cache between two scrolls (R-IMG-4, ADR 0064);
 * - the fade is only for a photo that took a while: one that is in memory, or decodes at once, is
 *   drawn at once ([REVEAL_AFTER_MS]).
 *
 * Reduce motion keeps the fade — it is an alpha effect at rest, not movement (R-MOT-8).
 */
@Composable
private fun ResolvingPhoto(
    model: MediaSource,
    contentDescription: String,
    modifier: Modifier = Modifier,
    revealImmediatelyDuringShare: Boolean = false,
) {
    BoxWithConstraints(modifier = modifier) {
        val request = rememberThumbnail(model = model, widthPx = maxWidth.pixels(), heightPx = maxHeight.pixels())
        var decoded by remember(model) { mutableStateOf(false) }
        // Set once the photo has taken longer than a couple of frames to arrive: only then is there
        // something a fade could hide.
        var arrivedSlowly by remember(model) { mutableStateOf(false) }
        val reveal = remember(model) { Animatable(0f) }
        val motion = MaterialTheme.motionScheme
        val reduceMotion = rememberMetoReduceMotion()
        LaunchedEffect(model) {
            delay(REVEAL_AFTER_MS)
            arrivedSlowly = true
        }
        // Effects spec either way: a still image never travels (R-MOT-1), and reduce motion only
        // makes the same fade shorter.
        LaunchedEffect(decoded, arrivedSlowly) {
            if (!decoded) return@LaunchedEffect
            if (arrivedSlowly) {
                reveal.animateTo(1f, if (reduceMotion) motion.fastEffectsSpec() else motion.defaultEffectsSpec())
            } else {
                reveal.snapTo(1f)
            }
        }
        AsyncImage(
            model = request,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            onSuccess = { decoded = true },
            onError = { decoded = false },
            // Read in the layer phase: the photo is not recomposed on every frame of its own fade.
            // A returning shared element must not fade its already-decoded pixels in *again* while
            // shrinking: the viewer's copy is hidden as soon as the target bubble begins drawing.
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = if (revealImmediatelyDuringShare && decoded) 1f else reveal.value },
        )
    }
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
    onCancelDownload: () -> Unit,
    modifier: Modifier,
    sharedKey: Any? = null,
    clipShape: RoundedCornerShape,
) {
    val download = downloads.stateOf(image.source)
    val localPath = (download as? MediaDownloadUi.Downloaded)?.localPath
    // What the device holds is answered by the store a few frames after a chat opens. Until it has
    // answered, a tile draws the photo it was given and offers no download for a file this device
    // may already hold — a ring over a photo that is right there is the same lie as a black page.
    val isWaiting = autoDownload && localPath == null && downloads.hasAnswered
    // One ask per photo: while it arrives, or after a refusal the user has to answer, it is not asked again.
    // A download the user stopped is theirs to restart: a tile that scrolls back into view does
    // not start it again over their head (ADR 0065 §4).
    val needsFetch = isWaiting && download == MediaDownloadUi.NotDownloaded && !downloads.wasCancelled(image.source)
    LaunchedEffect(needsFetch) {
        if (needsFetch) onDownload(true)
    }
    val model: MediaSource? = when {
        localPath != null -> MediaSource.Local(localPath)
        isWaiting -> null
        else -> image.source
    }

    val revealImmediatelyDuringShare = sharedKey != null &&
        LocalMetoSharedElements.current?.transition?.isTransitionActive == true

    PictureWithGlassControl(
        hasControl = model == null,
        // The shared element goes on first, so the bounds it hands over are the tile's own.
        modifier = modifier
            .metoSharedElement(sharedKey, clipShape = clipShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            // A photo that is not here yet has its download button to answer, not the viewer.
            .clickable(enabled = enabled && model != null, onClick = onClick),
        picture = {
            if (model != null) {
                ResolvingPhoto(
                    model = model,
                    contentDescription = stringResource(Res.string.chat_media_photo),
                    modifier = Modifier.fillMaxSize(),
                    revealImmediatelyDuringShare = revealImmediatelyDuringShare,
                )
            }
        },
    ) {
        MediaDownloadControl(
            state = download,
            enabled = enabled,
            onDownload = { onDownload(false) },
            // A ring that is running can be stopped, the way every other download in the app can.
            onCancel = onCancelDownload.takeIf { download is MediaDownloadUi.Downloading },
        )
    }
}
