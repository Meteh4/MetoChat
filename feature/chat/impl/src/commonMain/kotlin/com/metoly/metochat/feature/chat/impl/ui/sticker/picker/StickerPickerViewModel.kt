@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.sticker.picker

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.sticker.RecentSticker
import com.metoly.metochat.core.model.sticker.StickerBackupStatus
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import com.metoly.metochat.core.model.sticker.StickerPack
import com.metoly.metochat.core.model.sticker.StickerRef
import com.metoly.metochat.feature.chat.impl.ui.ChatStickerHandoff
import com.metoly.metochat.feature.chat.impl.ui.ChatStickerUseCases
import com.metoly.metochat.feature.chat.impl.ui.model.StickerPackItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerPackUi
import com.metoly.metochat.feature.chat.impl.ui.model.toUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

@Serializable
internal data class StickerPickerUiState(
    val loaded: Boolean = false,
    val packs: ImmutableList<StickerPackUi> = persistentListOf(),
    val recents: ImmutableList<StickerRef> = persistentListOf(),
    val backupStatus: StickerBackupStatus = StickerBackupStatus.UpToDate,
    val activePackId: String? = null,
)

internal sealed interface StickerPickerEffect {
    class LibraryError(val error: StickerLibraryError) : StickerPickerEffect
    class Imported(val count: Int, val skipped: Int) : StickerPickerEffect
    object Removed : StickerPickerEffect
}

internal class StickerPickerViewModel(
    private val conversationId: ConversationId,
    initialPackId: String?,
    private val useCases: ChatStickerUseCases,
    private val handoff: ChatStickerHandoff,
) : ViewModel() {
    private val log = co.touchlab.kermit.Logger.withTag("StickerPickerViewModel")
    private val activePackId = MutableStateFlow(initialPackId)
    private val _state = MutableStateFlow(StickerPickerUiState(activePackId = initialPackId))
    val state = _state.asStateFlow()
    private val effectChannel = Channel<StickerPickerEffect>(Channel.BUFFERED)
    val effects: Flow<StickerPickerEffect> = effectChannel.receiveAsFlow()

    private val packs = useCases.observePacks()
        .map { values -> values.map(StickerPack::toUi).toImmutableList() }
        .catch { error ->
            log.w(error) { "Observing sticker packs failed" }
            emit(persistentListOf())
        }
    private val recents = useCases.observeRecent()
        .catch { error ->
            log.w(error) { "Observing recent stickers failed" }
            emit(emptyList())
        }
    private val backupStatus = useCases.observeBackupStatus()
        .catch { error ->
            log.w(error) { "Observing sticker backup status failed" }
            emit(StickerBackupStatus.UpToDate)
        }

    init {
        viewModelScope.launch {
            combine(packs, recents, backupStatus, activePackId) { currentPacks, recent, backup, active ->
                val visibleRecents = recent.map(RecentSticker::ref).filter { ref ->
                    when (ref) {
                        is StickerRef.Bundled -> true
                        is StickerRef.Library -> currentPacks.any { pack ->
                            pack.id == ref.packId && pack.stickers.any { it.id == ref.stickerId }
                        }
                    }
                }
                StickerPickerUiState(
                    loaded = true,
                    packs = currentPacks,
                    recents = visibleRecents.toImmutableList(),
                    backupStatus = backup,
                    activePackId = active,
                )
            }.collect { _state.value = it }
        }
    }

    fun selectPack(packId: String) {
        activePackId.value = packId
        handoff.selectPack(conversationId, packId)
    }

    fun retryBackup() = useCases.requestBackup()

    fun createPack(name: String) {
        viewModelScope.launch {
            when (val result = useCases.createPack(name)) {
                is AppResult.Success -> selectPack(result.data.id)
                is AppResult.Failure -> effectChannel.send(StickerPickerEffect.LibraryError(result.error))
            }
        }
    }

    fun renamePack(packId: String, name: String) {
        viewModelScope.launch {
            when (val result = useCases.renamePack(packId, name)) {
                is AppResult.Success -> Unit
                is AppResult.Failure -> effectChannel.send(StickerPickerEffect.LibraryError(result.error))
            }
        }
    }

    fun deletePack(packId: String) {
        viewModelScope.launch {
            when (val result = useCases.deletePack(packId)) {
                is AppResult.Success -> if (activePackId.value == packId) {
                    activePackId.value = null
                    handoff.clearPack(conversationId, packId)
                }
                is AppResult.Failure -> effectChannel.send(StickerPickerEffect.LibraryError(result.error))
            }
        }
    }

    fun importStickers(packId: String, files: List<LocalFile>, unreadableCount: Int) {
        if (files.isEmpty()) {
            if (unreadableCount > 0) effectChannel.trySend(
                StickerPickerEffect.LibraryError(StickerLibraryError.FileUnreadable),
            )
            return
        }
        viewModelScope.launch {
            when (val result = useCases.importStickers(packId, files)) {
                is AppResult.Success -> effectChannel.send(StickerPickerEffect.Imported(files.size, unreadableCount))
                is AppResult.Failure -> effectChannel.send(StickerPickerEffect.LibraryError(result.error))
            }
        }
    }

    fun removeSticker(packId: String, stickerId: String) {
        viewModelScope.launch {
            when (val result = useCases.removeSticker(packId, stickerId)) {
                is AppResult.Success -> effectChannel.send(StickerPickerEffect.Removed)
                is AppResult.Failure -> effectChannel.send(StickerPickerEffect.LibraryError(result.error))
            }
        }
    }

    fun sendSticker(item: StickerPackItemUi) {
        handoff.send(
            conversationId,
            MessageDraft.UploadedSticker(item.toLocalFile()),
            StickerRef.Library(item.packId, item.id),
        )
    }

    fun sendBundled(id: String) = handoff.send(
        conversationId,
        MessageDraft.BundledSticker(id),
        StickerRef.Bundled(id),
    )

    fun createStickerFromPhoto(packId: String, file: LocalFile) {
        selectPack(packId)
        handoff.createFromPhoto(conversationId, packId, file)
    }
}
