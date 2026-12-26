package com.metoly.metochat

import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.media.LocalFile
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.koin.mp.KoinPlatform

/** Files are app-owned copies; never retain the sender's temporary URI or provider URL. */
@Serializable
public data class IncomingFile(val file: LocalFile, val asDocument: Boolean = false)

@Serializable
public data class IncomingShare(
    val text: String = "",
    val files: List<IncomingFile> = emptyList(),
    val rejectedCount: Int = 0,
    val id: String = newShareId(),
) {
    public val isEmpty: Boolean get() = text.isBlank() && files.isEmpty() && rejectedCount == 0
}

@OptIn(ExperimentalUuidApi::class)
private fun newShareId(): String = Uuid.random().toString()

/** FIFO, never overwrite a share with another OS event. Transfers stay pending until the chat acknowledges staging. */
internal class IncomingShareInbox {
    private val queue = MutableStateFlow<List<IncomingShare>>(emptyList())
    private val transferring = MutableStateFlow<Set<String>>(emptySet())
    private val handled = MutableStateFlow<Set<String>>(emptySet())
    val pending = queue.asStateFlow()
    val inTransit = transferring.asStateFlow()

    fun submit(share: IncomingShare) {
        if (share.isEmpty || hasSeen(share.id)) return
        persistNativeShare(share)
        queue.update { current ->
            if (current.any { it.id == share.id } || share.id in handled.value) current else current + share
        }
    }

    fun hasSeen(id: String): Boolean = queue.value.any { it.id == id } || id in handled.value || wasNativeShareHandled(id)

    fun start(id: String) { if (queue.value.any { it.id == id }) transferring.update { it + id } }
    fun cancelTransfer(id: String) { transferring.update { it - id } }
    /** UI handoff only; the native receipt stays until the user actually sends. */
    fun finish(id: String) {
        queue.update { it.filterNot { share -> share.id == id } }
        handled.update { (it + id).toList().takeLast(128).toSet() }
        transferring.update { it - id }
    }

    fun completeReceipt(id: String) { discardNativeShare(id, emptyList(), deleteFiles = false) }

    fun dismiss(id: String) {
        val files = queue.value.firstOrNull { it.id == id }?.files?.map(IncomingFile::file).orEmpty()
        finish(id)
        discardNativeShare(id, files, deleteFiles = true)
    }
}

/** Native entry point. Invalid JSON is not acknowledged: iOS retains the manifest for recovery. */
public fun receiveIncomingShare(json: String): Boolean {
    val share = runCatching { Json.decodeFromString<IncomingShare>(json) }.getOrNull() ?: return false
    if (share.id.isBlank() || share.id.length > 80 || share.id.any { !it.isLetterOrDigit() && it != '-' } ||
        share.files.size > MessageLimits.MAX_IMAGES || share.rejectedCount < 0 || share.text.length > 1_000_000 ||
        share.files.any { it.file.sizeBytes !in 1L..MessageLimits.MAX_FILE_BYTES || it.file.uri.isBlank() }
    ) return false
    val inbox = KoinPlatform.getKoinOrNull()?.getOrNull<IncomingShareInbox>() ?: return false
    val available = share.files.filter { canReadNativeFile(it.file) }
    inbox.submit(share.copy(files = available, rejectedCount = share.rejectedCount + share.files.size - available.size))
    return true
}

/** Android/Desktop native adapters pass app-owned copies and a count of rejected inputs. */
public fun submitIncomingShare(text: String, files: List<LocalFile>, rejectedCount: Int = 0, id: String = newShareId()) {
    KoinPlatform.getKoinOrNull()?.getOrNull<IncomingShareInbox>()
        ?.submit(IncomingShare(text, files.take(MessageLimits.MAX_IMAGES).map(::IncomingFile), rejectedCount, id))
}

/** Avoid recopying a share after Android activity recreation in the same process. */
public fun hasSeenIncomingShare(id: String): Boolean =
    KoinPlatform.getKoinOrNull()?.getOrNull<IncomingShareInbox>()?.hasSeen(id) == true

/** Called once by platform startup, before Compose; unreadable receipts are left for recovery. */
public fun restorePersistedIncomingShares() {
    readNativeShares().forEach(::receiveIncomingShare)
}
