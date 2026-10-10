package com.metoly.metochat.feature.chat.impl.ui.sticker

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_giphy_sticker_unavailable
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_bundled_title
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_giphy_attribution
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_giphy_empty
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_giphy_not_configured
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_giphy_rate_limited
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_giphy_search_label
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_giphy_unavailable
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_picker_title
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_upload
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_uploaded
import com.metoly.metochat.feature.chat.impl.ui.model.GiphyStickerPickerErrorUi
import com.metoly.metochat.feature.chat.impl.ui.model.GiphyStickerPickerUiState
import com.metoly.metochat.feature.chat.impl.ui.model.GiphyStickerUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val StickerCellSize = 96.dp
private const val STICKERS_PER_ROW = 3
private const val MAX_QUERY_LENGTH = 50

/** Bundled/uploaded stickers and live GIPHY results; provider URLs and bytes live only in chat state. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StickerPickerSheet(
    giphyState: GiphyStickerPickerUiState,
    isScreenVisible: Boolean,
    onQueryChange: (String) -> Unit,
    onPickBundled: (id: String) -> Unit,
    onPickGiphy: (GiphyStickerUi) -> Unit,
    onLoadGiphyPreview: (id: String, url: String) -> Unit,
    onFallbackGiphyPreview: (id: String) -> Unit,
    onUnloadGiphyPreview: (id: String, url: String) -> Unit,
    onUpload: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 720.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MetoSpacing.lg)
                .padding(bottom = MetoSpacing.lg),
        ) {
            Text(
                text = stringResource(Res.string.chat_sticker_picker_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(MetoSpacing.md))
            OutlinedTextField(
                value = giphyState.query,
                onValueChange = { onQueryChange(it.take(MAX_QUERY_LENGTH)) },
                label = { Text(stringResource(Res.string.chat_sticker_giphy_search_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(MetoSpacing.sm))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(Res.string.chat_sticker_giphy_attribution),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                )
                if (giphyState.isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(MetoSpacing.md),
                        strokeWidth = 2.dp,
                    )
                }
            }
            giphyState.error?.let { error ->
                Spacer(modifier = Modifier.height(MetoSpacing.xs))
                Text(
                    text = when (error) {
                        GiphyStickerPickerErrorUi.NotConfigured -> stringResource(Res.string.chat_sticker_giphy_not_configured)
                        GiphyStickerPickerErrorUi.RateLimited -> stringResource(Res.string.chat_sticker_giphy_rate_limited)
                        GiphyStickerPickerErrorUi.Unavailable -> stringResource(Res.string.chat_sticker_giphy_unavailable)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (giphyState.stickers.isEmpty() && !giphyState.isLoading && giphyState.error == null) {
                Spacer(modifier = Modifier.height(MetoSpacing.sm))
                Text(
                    text = stringResource(Res.string.chat_sticker_giphy_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(STICKERS_PER_ROW),
                modifier = Modifier.fillMaxWidth().height(270.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = MetoSpacing.sm),
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            ) {
                items(giphyState.stickers, key = { it.id }) { sticker ->
                    GiphyStickerCell(
                        sticker = sticker,
                        isScreenVisible = isScreenVisible,
                        onPick = { onPickGiphy(sticker) },
                        onLoad = onLoadGiphyPreview,
                        onFallback = onFallbackGiphyPreview,
                        onUnload = onUnloadGiphyPreview,
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(MetoSpacing.md))
            Text(
                text = stringResource(Res.string.chat_sticker_bundled_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(modifier = Modifier.height(MetoSpacing.sm))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                maxItemsInEachRow = STICKERS_PER_ROW,
                modifier = Modifier.fillMaxWidth(),
            ) {
                BundledStickers.all.forEach { sticker ->
                    Box(
                        modifier = Modifier
                            .size(StickerCellSize)
                            .clickable(role = Role.Button) { onPickBundled(sticker.id) }
                            .padding(MetoSpacing.sm),
                    ) {
                        Image(
                            painter = painterResource(sticker.drawable),
                            contentDescription = stringResource(sticker.label),
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(MetoSpacing.md))
            FilledTonalButton(onClick = onUpload, modifier = Modifier.fillMaxWidth()) {
                Icon(painter = painterResource(MetoIcons.Image), contentDescription = null)
                Spacer(modifier = Modifier.size(MetoSpacing.sm))
                Text(text = stringResource(Res.string.chat_sticker_upload))
            }
        }
    }
}

@Composable
private fun GiphyStickerCell(
    sticker: GiphyStickerUi,
    isScreenVisible: Boolean,
    onPick: () -> Unit,
    onLoad: (id: String, url: String) -> Unit,
    onFallback: (id: String) -> Unit,
    onUnload: (id: String, url: String) -> Unit,
) {
    val url = sticker.previewUrl
    if (url != null) {
        DisposableEffect(sticker.id, url, isScreenVisible) {
            if (isScreenVisible) onLoad(sticker.id, url)
            onDispose {
                if (isScreenVisible) onUnload(sticker.id, url)
            }
        }
    }

    Box(
        modifier = Modifier
            .size(StickerCellSize)
            .clickable(
                role = Role.Button,
                enabled = sticker.previewUrl != null && !sticker.isUnavailable,
            ) { onPick() }
            .padding(MetoSpacing.xs),
        contentAlignment = Alignment.Center,
    ) {
        when {
            sticker.mediaBytes != null -> AnimatedGiphyStickerImage(
                mediaBytes = sticker.mediaBytes,
                contentDescription = sticker.title.ifBlank { stringResource(Res.string.chat_sticker_uploaded) },
                modifier = Modifier.fillMaxSize(),
                onDecodeFailed = { onFallback(sticker.id) },
                fallback = { isLoading ->
                    if (isLoading) {
                        MetoShimmer(modifier = Modifier.fillMaxSize(), shape = MaterialTheme.shapes.small)
                    } else {
                        UnavailablePreview(onRetry = url?.let { previewUrl -> { onLoad(sticker.id, previewUrl) } })
                    }
                },
            )
            sticker.isUnavailable -> UnavailablePreview(
                onRetry = url?.let { previewUrl -> { onLoad(sticker.id, previewUrl) } },
            )
            else -> MetoShimmer(modifier = Modifier.fillMaxSize(), shape = MaterialTheme.shapes.small)
        }
    }
}

@Composable
private fun UnavailablePreview(onRetry: (() -> Unit)? = null) {
    Text(
        text = stringResource(Res.string.chat_giphy_sticker_unavailable),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = if (onRetry == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onRetry),
    )
}
