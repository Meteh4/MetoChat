package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_giphy_sticker_unavailable
import com.metoly.metochat.feature.chat.impl.resources.chat_message_unsupported
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_giphy_attribution
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_uploaded
import com.metoly.metochat.feature.chat.impl.ui.model.GiphyStickerAssetUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.AnimatedGiphyStickerImage
import com.metoly.metochat.feature.chat.impl.ui.sticker.BundledStickers
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val StickerSize = MetoSpacing.messageStickerSize

/** A sticker: its image without a bubble, then time and state below it. [overlay] shows the upload progress. */
@Composable
internal fun StickerBody(
    message: MessageItemUi,
    sticker: StickerUi,
    contentColor: Color,
    overlay: (@Composable () -> Unit)?,
    giphyAsset: GiphyStickerAssetUi?,
    isScreenVisible: Boolean,
    onLoadGiphyStickerAsset: (messageKey: String, id: String) -> Unit,
    onFallbackGiphyStickerAsset: (messageKey: String, id: String) -> Unit,
    onUnloadGiphyStickerAsset: (messageKey: String) -> Unit,
) {
    if (sticker is StickerUi.Giphy) {
        DisposableEffect(message.key, sticker.id, isScreenVisible) {
            if (isScreenVisible) onLoadGiphyStickerAsset(message.key, sticker.id)
            onDispose {
                if (isScreenVisible) onUnloadGiphyStickerAsset(message.key)
            }
        }
    }

    Column(modifier = Modifier.padding(horizontal = MetoSpacing.xs)) {
        Box(modifier = Modifier.size(StickerSize), contentAlignment = Alignment.Center) {
            when (sticker) {
                is StickerUi.Uploaded -> AsyncImage(
                    model = sticker.image.source,
                    contentDescription = stringResource(Res.string.chat_sticker_uploaded),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
                is StickerUi.Bundled -> BundledStickerImage(sticker.id)
                is StickerUi.Giphy -> GiphyStickerImage(
                    sticker = sticker,
                    asset = giphyAsset?.takeIf { it.id == sticker.id },
                    onDecodeFailed = { onFallbackGiphyStickerAsset(message.key, sticker.id) },
                    onRetry = { onLoadGiphyStickerAsset(message.key, sticker.id) },
                )
            }
            overlay?.invoke()
        }
        if (sticker is StickerUi.Giphy) {
            Text(
                text = stringResource(Res.string.chat_sticker_giphy_attribution),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = MetoSpacing.xs, top = MetoSpacing.xxs),
            )
            giphyAsset?.attributionName?.takeIf { it.isNotBlank() }?.let { attribution ->
                Text(
                    text = attribution,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = MetoSpacing.xs),
                )
            }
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

@Composable
private fun GiphyStickerImage(
    sticker: StickerUi.Giphy,
    asset: GiphyStickerAssetUi?,
    onDecodeFailed: () -> Unit,
    onRetry: () -> Unit,
) {
    when {
        asset?.mediaBytes != null -> AnimatedGiphyStickerImage(
            mediaBytes = asset.mediaBytes,
            contentDescription = asset.title.ifBlank { sticker.id },
            modifier = Modifier.fillMaxSize(),
            onDecodeFailed = onDecodeFailed,
            fallback = { isLoading ->
                if (isLoading) {
                    MetoShimmer(modifier = Modifier.fillMaxSize(), shape = MaterialTheme.shapes.medium)
                } else {
                    UnavailableGiphySticker()
                }
            },
        )
        asset?.isLoading == true || asset == null ->
            MetoShimmer(modifier = Modifier.fillMaxSize(), shape = MaterialTheme.shapes.medium)
        else -> UnavailableGiphySticker(onClick = onRetry)
    }
}

@Composable
private fun UnavailableGiphySticker(onClick: (() -> Unit)? = null) {
    Text(
        text = stringResource(Res.string.chat_giphy_sticker_unavailable),
        style = MaterialTheme.typography.bodySmall,
        fontStyle = FontStyle.Italic,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick),
    )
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
