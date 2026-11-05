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
 * Turns the generic OS notification of a sealed message into its text, on this device
 * (ADR 0050, Android).
 *
 * The server still sends the same data-only push; it never learns the plaintext and never receives
 * it back. What changes is the last metre: before the notification is posted, the ciphertext that
 * Room already holds (or that one normal pager refresh brings in) is opened with
 * [com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase] — the same peer-key pin,
 * the same versioned [com.metoly.metochat.core.model.message.SealedContent] envelope and the same
 * conversation/client-id binding the chat timeline uses.
 *
 * Every uncertainty resolves to `null`, i.e. to the server's generic wording: unsigned-in, offline,
 * previews switched off or not yet known, a plaintext row, a row of another conversation, a missing
 * or unopenable ciphertext, or an unsupported kind. Opened text never enters Room, a file, a
 * shortcut, an Intent extra or a log; a validated small image source may be rendered into the
 * Android notification cache only after the same authenticated opening (ADR 0050 §13).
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
        // The caller's timeout or process death is not a decryption failure: let it through.
        throw cancellation
    } catch (error: Exception) {
        // An unexpected Room or crypto error keeps the generic wording and no picture.
        log.w { "Resolving a pushed preview failed (${error::class.simpleName}); the generic wording stays." }
        null
    }

    private suspend fun resolve(conversationId: ConversationId, messageId: MessageId): RichPushContent? {
        // The identity key and the per-account database are unavailable until the session is restored.
        if (owner.userId.value == null) return null

        // Read the row first: a plaintext push already carries its real preview, so it must not pay
        // for a preference request or a sync. A cold-start row that is not here yet is the only
        // case that still needs them.
        val cached = access.stored(messageId)
        if (cached != null && !isPushedSealedRow(cached, conversationId)) return null
        // The server already honours this switch when it builds the push; the device re-checks it,
        // because a locally decrypted preview would otherwise override the user's choice.
        if (!previewsAllowed()) return null

        val stored = cached ?: synced(conversationId, messageId) ?: return null
        if (!isPushedSealedRow(stored, conversationId)) return null

        val opened = access.open(messageId) ?: return null
        if (opened is MessageContent.Encrypted || opened == MessageContent.Deleted) return null
        val text = opened.previewText().asNotificationPreview()
        val picture = opened.notificationPicture()
        // A caption cannot turn an unkeyed, missing-size or oversized photo into a rich push.
        if ((opened is MessageContent.Image || opened is MessageContent.MultiImage) && picture == null) return null
        if (text == null && picture == null) {
            log.i { "A pushed sealed message has no preview to show; its kind wording stays." }
            return null
        }
        log.i { "A pushed sealed message was opened on this device." }
        return RichPushContent(text = text, picture = picture)
    }

    /** Only authenticated, sealed image sources under the in-memory download limit qualify. */
    private fun MessageContent.notificationPicture(): MediaSource.Remote? {
        val image: ImageAttachment = when (this) {
            is MessageContent.Image -> image
            is MessageContent.MultiImage -> images.firstOrNull() ?: return null
            else -> return null
        }
        val source = image.source as? MediaSource.Remote ?: return null
        val size = source.sizeBytes ?: image.sizeBytes ?: return null
        return source.takeIf { it.key != null && it.path.isNotBlank() && size in 1L..MAX_IMAGE_BYTES }
            ?.copy(sizeBytes = size)
    }

    /**
     * A push names its conversation. A row of another chat — however it got here — must not become
     * the text of this notification, even before the envelope binding is checked. Only sealed rows
     * are generic on the server; decrypting a plaintext one would add work without adding anything.
     */
    private fun isPushedSealedRow(stored: Message, conversationId: ConversationId): Boolean =
        stored.conversationId == conversationId && stored.content is MessageContent.Encrypted

    /** Never syncs a push without a connection; the pager would only replay stored rows. */
    private suspend fun synced(conversationId: ConversationId, messageId: MessageId): Message? =
        if (network.isOnline.value) access.sync(conversationId, messageId) else null

    /**
     * Only a **fresh server answer** may allow a locally decrypted preview. In a process a push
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
