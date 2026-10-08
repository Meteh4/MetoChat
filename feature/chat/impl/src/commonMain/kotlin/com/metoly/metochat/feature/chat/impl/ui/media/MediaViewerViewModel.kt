package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.usecase.GetPlayableUrlUseCase
import com.metoly.metochat.feature.chat.api.MediaViewerItem
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Photos and videos of one message. Photos load through the image loader directly; videos need a
 * temporary streaming URL (media players cannot send authorization headers), fetched up front.
 */
internal class MediaViewerViewModel(
    items: List<MediaViewerItem>,
    startIndex: Int,
    private val getPlayableUrl: GetPlayableUrlUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(
        MediaViewerUiState(
            pages = items.map { item ->
                when (item) {
                    is MediaViewerItem.Image -> MediaPageUi.Image(item.source)
                    is MediaViewerItem.Video -> MediaPageUi.Video(thumbnail = item.thumbnail)
                }
            }.toImmutableList(),
            startIndex = startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)),
        ),
    )
    val state: StateFlow<MediaViewerUiState> = _state.asStateFlow()

    init {
        items.forEachIndexed { index, item ->
            if (item is MediaViewerItem.Video) resolveVideo(index, item)
        }
    }

    private fun resolveVideo(index: Int, item: MediaViewerItem.Video) {
        viewModelScope.launch {
            val page = when (val result = getPlayableUrl(item.source)) {
                is AppResult.Success -> MediaPageUi.Video(thumbnail = item.thumbnail, playableUri = result.data)
                is AppResult.Failure -> MediaPageUi.Video(thumbnail = item.thumbnail, isUnavailable = true)
            }
            _state.update { state ->
                state.copy(pages = state.pages.toMutableList().also { it[index] = page }.toImmutableList())
            }
        }
    }
}
