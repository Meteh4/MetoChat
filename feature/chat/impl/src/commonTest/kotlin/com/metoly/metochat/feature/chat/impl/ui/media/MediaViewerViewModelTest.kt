package com.metoly.metochat.feature.chat.impl.ui.media

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.usecase.GetPlayableUrlUseCase
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.feature.chat.api.MediaViewerItem
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeMediaRepository
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class MediaViewerViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val media = FakeMediaRepository()

    private val photo = MediaViewerItem.Image(MediaSource.Remote("c/u/1/0.jpg"))
    private val video = MediaViewerItem.Video(MediaSource.Remote("c/u/2/0.mp4"), thumbnail = MediaSource.Remote("c/u/2/thumb.jpg"))

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(items: List<MediaViewerItem>, startIndex: Int = 0) =
        MediaViewerViewModel(items, startIndex, GetPlayableUrlUseCase(media))

    @Test
    fun photosAreShownAtOnceAndVideosOnceTheirUrlIsKnown() = runTest(dispatcher) {
        val viewModel = viewModel(listOf(photo, video), startIndex = 1)
        assertEquals(MediaPageUi.Video(thumbnail = video.thumbnail), viewModel.state.value.pages[1])

        runCurrent()

        val state = viewModel.state.value
        assertEquals(1, state.startIndex)
        assertEquals(MediaPageUi.Image(photo.source), state.pages[0])
        assertEquals(MediaPageUi.Video(thumbnail = video.thumbnail, playableUri = "https://storage.test/signed"), state.pages[1])
    }

    @Test
    fun videoWithoutUrlIsMarkedUnavailable() = runTest(dispatcher) {
        media.playbackResult = AppResult.Failure(MediaError.NotFound)

        val viewModel = viewModel(listOf(video))
        runCurrent()

        assertEquals(MediaPageUi.Video(thumbnail = video.thumbnail, isUnavailable = true), viewModel.state.value.pages.single())
    }

    @Test
    fun startIndexIsKeptInsideThePages() {
        assertEquals(0, viewModel(listOf(photo), startIndex = 5).state.value.startIndex)
        assertEquals(0, viewModel(emptyList(), startIndex = 3).state.value.startIndex)
    }
}
