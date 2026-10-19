@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicator
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_gallery_empty
import com.metoly.metochat.feature.chat.impl.resources.chat_gallery_item
import com.metoly.metochat.feature.chat.impl.resources.chat_gallery_retry
import com.metoly.metochat.feature.chat.impl.resources.chat_gallery_title
import com.metoly.metochat.feature.chat.impl.resources.chat_navigate_back
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
internal fun ConversationMediaDestination(
    conversationId: String,
    onBack: () -> Unit,
    onOpenItem: (clientId: String, position: Int) -> Unit,
    viewModel: ConversationMediaViewModel = koinViewModel { parametersOf(conversationId) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ConversationMediaScreen(state = state, onAction = viewModel::onAction, onBack = onBack, onOpenItem = onOpenItem)
}

/**
 * The gallery of a conversation (ADR 0029): a three-wide grid of its photos and videos, newest
 * first, with a heading per month. A tap opens the media viewer on that item, and nearing the
 * end fetches older messages for more.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationMediaScreen(
    state: ConversationMediaUi,
    onAction: (ConversationMediaAction) -> Unit,
    onBack: () -> Unit,
    onOpenItem: (clientId: String, position: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.chat_gallery_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(MetoIcons.ArrowBack),
                            contentDescription = stringResource(Res.string.chat_navigate_back),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when {
                state.months.isNotEmpty() -> MediaGrid(state, onAction, onOpenItem)
                !state.isLoaded -> MetoLoadingIndicator(modifier = Modifier.align(Alignment.Center))
                state.canLoadOlder || state.isLoadingOlder -> {
                    // Nothing visual among the newest messages yet: older ones are being looked through.
                    LaunchedEffect(Unit) { onAction(ConversationMediaAction.LoadOlder) }
                    MetoLoadingIndicator(modifier = Modifier.align(Alignment.Center))
                }
                else -> Text(
                    text = stringResource(Res.string.chat_gallery_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(MetoSpacing.xl),
                )
            }
        }
    }
}

@Composable
private fun MediaGrid(
    state: ConversationMediaUi,
    onAction: (ConversationMediaAction) -> Unit,
    onOpenItem: (clientId: String, position: Int) -> Unit,
) {
    val gridState = rememberLazyGridState()
    val total = state.months.sumOf { it.items.size + 1 }
    // Asks for older media a few rows before the end, so scrolling never stops at a gap.
    val nearEnd by remember(total) {
        derivedStateOf { (gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= total - PREFETCH_ITEMS }
    }
    LaunchedEffect(nearEnd, state.canLoadOlder, state.isLoadingOlder) {
        if (nearEnd && state.canLoadOlder && !state.isLoadingOlder) onAction(ConversationMediaAction.LoadOlder)
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(COLUMNS),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = MetoSpacing.xl),
        horizontalArrangement = Arrangement.spacedBy(TileGap),
        verticalArrangement = Arrangement.spacedBy(TileGap),
    ) {
        state.months.forEach { month ->
            item(key = "month:${month.label}", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = month.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.sm),
                )
            }
            items(month.items, key = { it.key }) { item ->
                GalleryTile(item = item, onClick = { onOpenItem(item.clientId, item.position) })
            }
        }
        if (state.hasFailed) {
            item(key = "failed", span = { GridItemSpan(maxLineSpan) }) {
                Box(modifier = Modifier.fillMaxWidth().padding(MetoSpacing.md), contentAlignment = Alignment.Center) {
                    TextButton(onClick = { onAction(ConversationMediaAction.Retry) }) {
                        Text(stringResource(Res.string.chat_gallery_retry))
                    }
                }
            }
        } else if (state.isLoadingOlder) {
            item(key = "loading", span = { GridItemSpan(maxLineSpan) }) {
                Box(modifier = Modifier.fillMaxWidth().padding(MetoSpacing.md), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }
    }
}

/** One square of the grid: the picture, and for a video the play glyph with its length. */
@Composable
private fun GalleryTile(item: GalleryItemUi, onClick: () -> Unit) {
    val description = stringResource(Res.string.chat_gallery_item)
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClickLabel = description, onClick = onClick),
    ) {
        item.source?.let { source ->
            AsyncImage(
                model = source,
                contentDescription = description,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (item.isVideo) {
            Icon(
                painter = painterResource(MetoIcons.PlayArrow),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.align(Alignment.Center).size(VideoGlyphSize),
            )
            item.durationLabel?.let { duration ->
                Text(
                    text = duration,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(MetoSpacing.xs)
                        .background(Color.Black.copy(alpha = BADGE_ALPHA), MaterialTheme.shapes.extraSmall)
                        .padding(horizontal = MetoSpacing.xs, vertical = MetoSpacing.xxs),
                )
            }
        }
    }
}

private const val COLUMNS = 3
private const val PREFETCH_ITEMS = 9
private const val BADGE_ALPHA = 0.6f
private val TileGap = 2.dp
private val VideoGlyphSize = 28.dp
