package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.api.MediaViewerRoute
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_photo
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_close
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_counter
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f
private const val BAR_ALPHA = 0.4f

@Composable
internal fun MediaViewerDestination(
    route: MediaViewerRoute,
    onClose: () -> Unit,
    viewModel: MediaViewerViewModel = koinViewModel { parametersOf(route.items, route.startIndex) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    MediaViewerScreen(state = state, onClose = onClose)
}

/** Full-screen photos (pinch or double-tap to zoom) and videos of a message; swipe between them. */
@Composable
internal fun MediaViewerScreen(state: MediaViewerUiState, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val pagerState = rememberPagerState(initialPage = state.startIndex) { state.pages.size }
    Box(modifier = modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            // Neighbours are composed only when swiped to: videos never load in the background.
            beyondViewportPageCount = 0,
            key = { it },
        ) { index ->
            when (val page = state.pages[index]) {
                is MediaPageUi.Image -> ZoomableImage(page)
                is MediaPageUi.Video -> VideoPage(page = page, isCurrent = { pagerState.settledPage == index })
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = BAR_ALPHA))
                .safeDrawingPadding()
                .padding(horizontal = MetoSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(
                    painter = painterResource(MetoIcons.Close),
                    contentDescription = stringResource(Res.string.media_viewer_close),
                    tint = Color.White,
                )
            }
            if (state.pages.size > 1) {
                Text(
                    text = stringResource(Res.string.media_viewer_counter, pagerState.currentPage + 1, state.pages.size),
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
            }
        }
    }
}

/**
 * A photo that zooms with a pinch or a double tap. It pans only while zoomed in, so a plain
 * horizontal swipe still moves the pager to the next photo.
 */
@Composable
private fun ZoomableImage(page: MediaPageUi.Image) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }

    fun clamp(value: Offset, zoom: Float): Offset {
        val maxX = size.width * (zoom - 1) / 2
        val maxY = size.height * (zoom - 1) / 2
        return Offset(value.x.coerceIn(-maxX, maxX), value.y.coerceIn(-maxY, maxY))
    }

    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val newScale = (scale * zoomChange).coerceIn(1f, MAX_ZOOM)
        offset = clamp(offset + panChange * newScale, newScale)
        scale = newScale
    }
    AsyncImage(
        model = page.source,
        contentDescription = stringResource(Res.string.chat_media_photo),
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { tap ->
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = DOUBLE_TAP_ZOOM
                            // Zooms towards the tapped point.
                            val center = Offset(size.width / 2f, size.height / 2f)
                            offset = clamp((center - tap) * (DOUBLE_TAP_ZOOM - 1), DOUBLE_TAP_ZOOM)
                        }
                    },
                )
            }
            .transformable(state = transformState, canPan = { scale > 1f })
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
    )
}
