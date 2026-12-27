@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.message.previewText
import com.metoly.metochat.core.domain.notification.RichPushContent
import com.metoly.metochat.core.domain.notification.RichPushPreview
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Enriches the OS notification of a pushed message with its text, on this device (Android;
 * ADR 0050 mechanism, plaintext since ADR 0087).
 *
 * Messages are plaintext, so there is nothing to decrypt: the server's data-only push already
 * carries the preview wording when previews are on. Before the notification is posted, the
 * message Room already holds — or that one normal pager refresh brings in — supplies the same
 * preview text and, for a photo, the same stored image source the chat timeline uses.
 *
 * Every uncertainty resolves to `null`, i.e. to the server's wording: unsigned-in, offline,
 * previews switched off or not yet known, a row of another conversation, a missing row, a deleted
 * message, or unsupported content. The preview is only shown in the notification; it is never
 * logged.
 */
internal class OfflineFirstRichPushPreview(
    private val access: PushMessageAccess,
    private val preferences: NotificationRepository,
    private val owner: LocalDataOwner,
    private val network: NetworkMonitor,
) : RichPushPreview {

    private val log = Logger.withTag("RichPushPreview")

    override suspend fun open(conversationId: ConversationId, messageId: MessageId): String? =
        openRich(conversationId, messageId)?.text

    override suspend fun openRich(conversationId: ConversationId, messageId: MessageId): RichPushContent? = try {
        resolve(conversationId, messageId)
    } catch (cancellation: CancellationException) {
        // The caller's timeout or process death is not a resolution failure: let it through.
        throw cancellation
    } catch (error: Exception) {
        // An unexpected Room error keeps the generic wording and no picture.
        log.w { "Resolving a pushed preview failed (${error::class.simpleName}); the generic wording stays." }
        null
    }

    private suspend fun resolve(conversationId: ConversationId, messageId: MessageId): RichPushContent? {
        // Per-account data is unavailable until the session is restored.
        if (owner.userId.value == null) return null

        // A push names its conversation. A row of another chat — however it got here — must not
        // become the text of this notification.
        val cached = access.stored(messageId)
        if (cached != null && cached.conversationId != conversationId) return null
        // The server already honours this switch when it builds the push; the device re-checks it,
        // because a locally built preview would otherwise override the user's choice.
        if (!previewsAllowed()) return null

        val stored = cached ?: synced(conversationId, messageId) ?: return null
        if (stored.conversationId != conversationId) return null

        val opened = stored.content
        if (opened == MessageContent.Deleted) return null
        val text = opened.previewText().asNotificationPreview()
        val picture = opened.notificationPicture()
        // A caption cannot turn a missing-size or oversized photo into a rich push.
        if ((opened is MessageContent.Image || opened is MessageContent.MultiImage) && picture == null) return null
        if (text == null && picture == null) {
            log.i { "A pushed message has no preview to show; its kind wording stays." }
            return null
        }
        log.i { "A pushed message was read on this device." }
        return RichPushContent(text = text, picture = picture)
    }

    /** Only stored image sources under the in-memory download limit qualify. */
    private fun MessageContent.notificationPicture(): MediaSource.Remote? {
        val image: ImageAttachment = when (this) {
            is MessageContent.Image -> image
            is MessageContent.MultiImage -> images.firstOrNull() ?: return null
            else -> return null
        }
        val source = image.source as? MediaSource.Remote ?: return null
        val size = source.sizeBytes ?: image.sizeBytes ?: return null
        return source.takeIf { it.path.isNotBlank() && size in 1L..MAX_IMAGE_BYTES }
            ?.copy(sizeBytes = size)
    }

    /** Never syncs a push without a connection; the pager would only replay stored rows. */
    private suspend fun synced(conversationId: ConversationId, messageId: MessageId): Message? =
        if (network.isOnline.value) access.sync(conversationId, messageId) else null

    /**
     * Only a **fresh server answer** may allow a locally built preview. In a process a push
     * started, `observePreferences()` would otherwise emit the in-memory defaults, and in a
     * long-running one it could hold a value changed on another device hours ago. A failed or
     * timed-out read is treated as off: showing less is always safe.
     */
    private suspend fun previewsAllowed(): Boolean {
        val confirmed = withTimeoutOrNull(PREFERENCES_TIMEOUT) {
            preferences.confirmedPreferences()
        } ?: return false
        return confirmed.previewEnabled
    }

    /** One line, bounded like the server's `messagePreview`, without control whitespace. */
    private fun String.asNotificationPreview(): String? {
        val collapsed = WHITESPACE.replace(this, " ").trim()
        if (collapsed.isEmpty()) return null
        return if (collapsed.length <= MAX_PREVIEW_LENGTH) {
            collapsed
        } else {
            collapsed.take(MAX_PREVIEW_LENGTH - 1).trimEnd() + ELLIPSIS
        }
    }

    private companion object {
        /** A remote confirmation is required: 500ms stranded cold/mobile connections. Fail closed. */
        val PREFERENCES_TIMEOUT = 2.seconds

        /** The same bound as `_shared/content.ts` `MAX_PREVIEW_LENGTH` (ADR 0050 §5). */
        const val MAX_PREVIEW_LENGTH = 140
        /** `MediaRepository.loadImageBytes` refuses images larger than five MiB. */
        const val MAX_IMAGE_BYTES = 5L * 1024 * 1024
        const val ELLIPSIS = "…"
        val WHITESPACE = Regex("\\s+")
    }
}
