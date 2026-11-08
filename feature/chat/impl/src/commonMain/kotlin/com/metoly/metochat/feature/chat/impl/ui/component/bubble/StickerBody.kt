@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_message_unsupported
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_uploaded
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerAssetUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.AnimatedStickerImage
import com.metoly.metochat.feature.chat.impl.ui.sticker.BundledStickers
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val StickerSize = MetoSpacing.messageStickerSize

/** A sticker is media without a bubble; delivery time and upload state remain below the image. */
@Composable
internal fun StickerBody(
    message: MessageItemUi,
    sticker: StickerUi,
    contentColor: Color,
    overlay: (@Composable () -> Unit)?,
    stickerAssets: StateFlow<ImmutableList<StickerAssetUi>>,
    isScreenVisible: Boolean,
    listState: LazyListState,
    onLoadStickerAsset: (messageKey: String, source: MediaSource) -> Unit,
    onUnloadStickerAsset: (messageKey: String) -> Unit,
    enabled: Boolean,
    onOpen: () -> Unit,
) {
    val uploaded = sticker as? StickerUi.Uploaded
    val stickerAsset = if (uploaded != null) {
        val assets by stickerAssets.collectAsStateWithLifecycle()
        assets.firstOrNull { it.messageKey == message.key }
    } else {
        null
    }
    // Read scroll state inside the image leaf so pausing stickers does not recompose message metadata.
    val isScrolling: () -> Boolean = remember(listState) { { listState.isScrollInProgress } }
    LaunchedEffect(message.key, uploaded?.image?.source, isScreenVisible) {
        if (!isScreenVisible || uploaded == null) return@LaunchedEffect
        // Do not start sticker file reads while the list is moving; this effect is canceled if
        // virtualization removes the row before scrolling settles.
        snapshotFlow { listState.isScrollInProgress }.first { scrolling -> !scrolling }
        onLoadStickerAsset(message.key, uploaded.image.source)
    }
    DisposableEffect(message.key, uploaded?.image?.source, isScreenVisible) {
        onDispose {
            if (isScreenVisible && uploaded != null) onUnloadStickerAsset(message.key)
        }
    }
    val currentAsset = stickerAsset?.takeIf { isScreenVisible && it.source == uploaded?.image?.source }

    Column(modifier = Modifier.padding(horizontal = MetoSpacing.xs)) {
        // A tap opens the sticker large with the packs to keep it in; no ripple, as nowhere else.
        Box(
            modifier = Modifier.size(StickerSize).clip(MaterialTheme.shapes.medium).openOnTap(enabled, onOpen),
            contentAlignment = Alignment.Center,
        ) {
            when (sticker) {
                is StickerUi.Uploaded -> StickerImage(
                    source = sticker.image.source,
                    asset = currentAsset,
                    isScrolling = isScrolling,
                    contentDescription = stringResource(Res.string.chat_sticker_uploaded),
                )
                is StickerUi.Bundled -> BundledStickerImage(sticker.id)
            }
            overlay?.invoke()
        }
        MessageMeta(
            time = message.time,
            status = message.status,
            isEdited = false,
            color = contentColor,
            modifier = Modifier.align(Alignment.End),
            isStarred = message.isStarred,
        )
    }
}

private fun Modifier.openOnTap(enabled: Boolean, onOpen: () -> Unit): Modifier =
    clickable(interactionSource = null, indication = null, enabled = enabled, role = Role.Button, onClick = onOpen)

@Composable
private fun StickerImage(
    source: MediaSource,
    asset: StickerAssetUi?,
    isScrolling: () -> Boolean,
    contentDescription: String,
) {
    val mediaBytes = asset?.mediaBytes
    when {
        mediaBytes != null -> AnimatedStickerImage(
            source = source,
            mediaBytes = mediaBytes,
            isScrolling = isScrolling,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(),
            onDecodeFailed = {},
            fallback = { isLoading ->
                if (isLoading) {
                    MetoShimmer(modifier = Modifier.fillMaxSize(), shape = MaterialTheme.shapes.medium)
                } else {
                    AsyncImage(
                        model = source,
                        contentDescription = contentDescription,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            },
        )
        asset?.isLoading == true ->
            MetoShimmer(modifier = Modifier.fillMaxSize(), shape = MaterialTheme.shapes.medium)
        else -> AsyncImage(
            model = source,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun BundledStickerImage(id: String) {
    val sticker = BundledStickers.find(id)
    if (sticker == null) {
        Text(
            text = stringResource(Res.string.chat_message_unsupported),
            style = MaterialTheme.typography.bodyMedium,
            fontStyle = FontStyle.Italic,
        )
    } else {
        Image(
            painter = painterResource(sticker.drawable),
            contentDescription = stringResource(sticker.label),
            modifier = Modifier.fillMaxSize(),
        )
    }
}
