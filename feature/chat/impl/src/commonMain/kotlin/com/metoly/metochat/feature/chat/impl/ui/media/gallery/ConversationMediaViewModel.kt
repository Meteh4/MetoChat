@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.usecase.LoadOlderMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveConversationMediaUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ConversationMedia
import com.metoly.metochat.core.model.message.ConversationMediaItem
import com.metoly.metochat.core.model.message.MediaFile
import com.metoly.metochat.core.model.message.isVisual
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.datetime.TimeZone

/**
 * Every photo and video of a conversation, by month (ADR 0029). The items are a live view of
 * the conversation's messages, as the media viewer's items are; nearing the end of the grid loads
 * older messages page by page until new media appear or the conversation's start is reached — a
 * long run of pages without media stops, and the user's next scroll tries again.
 */
internal class ConversationMediaViewModel(
    private val conversationId: ConversationId,
    private val observeConversationMedia: ObserveConversationMediaUseCase,
    private val loadOlderMessages: LoadOlderMessagesUseCase,
    private val timeZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : ViewModel() {

    private val log = Logger.withTag("ConversationMediaViewModel")

    private val media = MutableStateFlow<ConversationMedia?>(null)
    private val loading = MutableStateFlow(LoadingState())
    private var olderJob: Job? = null
    private var fruitlessLoads = 0

    val state: StateFlow<ConversationMediaUi> = combine(media, loading) { current, loading ->
        ConversationMediaUi(
            months = current?.toMonths().orEmpty().toImmutableList(),
            isLoaded = current?.isLoaded == true,
            isLoadingOlder = loading.isRunning,
            canLoadOlder = current?.hasOlderMessages == true && !loading.hasFailed,
            hasFailed = loading.hasFailed,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ConversationMediaUi())

    init {
        viewModelScope.launch {
            observeConversationMedia(conversationId).collect { result ->
                when (result) {
                    is AppResult.Success -> {
                        if (result.data.items.size > (media.value?.items?.size ?: 0)) fruitlessLoads = 0
                        media.value = result.data
                    }
                    is AppResult.Failure -> log.w { "Observing the conversation's media failed: ${result.error}" }
                }
            }
        }
    }

    fun onAction(action: ConversationMediaAction) {
        when (action) {
            ConversationMediaAction.LoadOlder -> loadOlder()
            ConversationMediaAction.Retry -> {
                loading.update { it.copy(hasFailed = false) }
                fruitlessLoads = 0
                loadOlder()
            }
        }
    }

    private fun loadOlder() {
        if (olderJob?.isActive == true) return
        olderJob = viewModelScope.launch {
            loading.update { it.copy(isRunning = true) }
            try {
                while (shouldLoadOlder()) loadOlderPage()
            } finally {
                loading.update { it.copy(isRunning = false) }
            }
        }
    }

    private fun shouldLoadOlder(): Boolean {
        val current = media.value ?: return false
        return current.hasOlderMessages && !loading.value.hasFailed && fruitlessLoads < MAX_FRUITLESS_LOADS
    }

    private suspend fun loadOlderPage() {
        val before = media.value ?: return
        when (val result = loadOlderMessages(conversationId)) {
            is AppResult.Success -> {
                // A page without media changes nothing here: wait briefly for one that does.
                withTimeoutOrNull(OLDER_PAGE_WAIT_MS.milliseconds) { media.first { it !== before } }
                if ((media.value?.items?.size ?: 0) <= before.items.size) fruitlessLoads++
            }
            is AppResult.Failure -> {
                loading.update { it.copy(hasFailed = true) }
                log.w { "Loading older media failed: ${result.error}" }
            }
        }
    }

    private fun ConversationMedia.toMonths(): List<MediaMonthUi> {
        val zone = timeZone()
        return items
            .filter { it.file.isVisual }
            .groupBy { item ->
                val date = MetoDateTimeFormatter.localDate(item.sentAt, zone)
                date.year to date.month
            }
            .map { (_, monthItems) ->
                val first = MetoDateTimeFormatter.localDate(monthItems.first().sentAt, zone)
                MediaMonthUi(
                    label = MetoDateTimeFormatter.monthYear(first),
                    items = monthItems.map { it.toGalleryItem() }.toImmutableList(),
                )
            }
    }

    private fun ConversationMediaItem.toGalleryItem(): GalleryItemUi = when (val file = file) {
        is MediaFile.Photo -> GalleryItemUi(clientId.value, position, file.image.source, isVideo = false, durationLabel = null)
        is MediaFile.Video -> GalleryItemUi(
            clientId = clientId.value,
            position = position,
            source = file.video.thumbnail,
            isVideo = true,
            durationLabel = file.video.durationMillis?.let(MediaFormatter::duration),
        )
        is MediaFile.Voice, is MediaFile.Audio -> GalleryItemUi(clientId.value, position, null, isVideo = false, durationLabel = null)
    }

    private data class LoadingState(val isRunning: Boolean = false, val hasFailed: Boolean = false)

    private companion object {
        /** Pages of messages without media before loading stops until the user scrolls again. */
        const val MAX_FRUITLESS_LOADS = 20
        const val OLDER_PAGE_WAIT_MS = 1_500L
    }
}
