@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.message.previewText
import com.metoly.metochat.core.domain.notification.MlsPushPreview
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.user.UserId
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Authenticated current member's server metadata, never FCM's untrusted kind/mute fields. */
internal data class MlsPushConversationPolicy(val isGroup: Boolean, val mutedUntil: Instant?)

/** Final local step before posting an MLS push: nothing is decrypted by the relay. Fresh owner,
 * preference and conversation policy must allow it; failure keeps the generic notification. */
internal class NativeMlsPushPreview(
    private val owner: LocalDataOwner,
    private val preferences: NotificationRepository,
    private val network: NetworkMonitor,
    private val conversationPolicy: suspend (String) -> MlsPushConversationPolicy?,
    private val authenticatedMessage: suspend (String, String, String, Long, Boolean) -> Message?,
) : MlsPushPreview {
    private val log = Logger.withTag("MlsPushPreview")

    override suspend fun open(
        conversationId: ConversationId, messageId: MessageId,
        recipientId: UserId, deliveryOrder: Long,
    ): MlsPushPreview.Preview? {
        return try {
            val userId = recipientId.value
            if (userId.isBlank() || owner.userId.value != userId || deliveryOrder <= 0) return null
            // Never treat the repository's startup defaults as the user's current screen policy.
            val current = withTimeoutOrNull(PREFERENCES_TIMEOUT) {
                preferences.confirmedPreferences()
            } ?: return null
            if (!current.previewEnabled || owner.userId.value != userId) return null
            val policy = withTimeoutOrNull(POLICY_TIMEOUT) {
                conversationPolicy(conversationId.value)
            } ?: return null
            if (owner.userId.value != userId ||
                (if (policy.isGroup) !current.groupsEnabled else !current.messagesEnabled) ||
                policy.mutedUntil?.let { it > Clock.System.now() } == true
            ) return null
            val message = authenticatedMessage(conversationId.value, messageId.value, userId,
                deliveryOrder, network.isOnline.value) ?: return null
            if (owner.userId.value != userId || !message.isNativeMls ||
                message.mlsDeliveryOrder != deliveryOrder || message.id != messageId ||
                message.conversationId != conversationId || message.senderId.value == userId
            ) return null
            val text = message.content.previewText().replace(WHITESPACE, " ").trim()
            val limited = if (text.length <= MAX_PREVIEW_LENGTH) text
                else text.take(MAX_PREVIEW_LENGTH - 1).trimEnd() + ELLIPSIS
            val caption = limited.takeIf(String::isNotBlank)
            // Only validated native v2 media references reach this point. A caption must not hide
            // its photo: the OS can show both, using the first image of an album or a video poster.
            val preview = when (val content = message.content) {
                is MessageContent.Image -> MlsPushPreview.Preview.Media(
                    MlsPushPreview.MediaKind.Photo, caption, content.image.source as? MediaSource.Remote,
                )
                is MessageContent.MultiImage -> MlsPushPreview.Preview.Media(
                    MlsPushPreview.MediaKind.Photos, caption,
                    content.images.firstOrNull()?.source as? MediaSource.Remote,
                )
                is MessageContent.Video -> MlsPushPreview.Preview.Media(
                    MlsPushPreview.MediaKind.Video, caption, content.video.thumbnail as? MediaSource.Remote,
                )
                is MessageContent.Audio -> MlsPushPreview.Preview.Media(MlsPushPreview.MediaKind.Voice)
                is MessageContent.AudioFile -> MlsPushPreview.Preview.Media(MlsPushPreview.MediaKind.Audio, caption)
                is MessageContent.Document -> MlsPushPreview.Preview.Media(MlsPushPreview.MediaKind.Document, caption)
                is MessageContent.Sticker -> when (val art = content.art) {
                    is StickerArt.Uploaded -> MlsPushPreview.Preview.Media(
                        MlsPushPreview.MediaKind.Sticker, picture = art.image.source as? MediaSource.Remote,
                    )
                    is StickerArt.Bundled -> MlsPushPreview.Preview.Media(
                        MlsPushPreview.MediaKind.Sticker, bundledStickerId = art.id,
                    )
                }
                else -> caption?.let(MlsPushPreview.Preview::Text) ?: return null
            }
            log.i { "An MLS push was opened from authenticated local history." }
            preview
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Native and provider errors may contain sensitive data. Never log them or the text.
            log.w { "An MLS push could not be opened; generic wording stays." }
            null
        }
    }

    private companion object {
        val PREFERENCES_TIMEOUT = 1_500.milliseconds
        val POLICY_TIMEOUT = 1_500.milliseconds
        const val MAX_PREVIEW_LENGTH = 140
        const val ELLIPSIS = "…"
        val WHITESPACE = Regex("\\s+")
    }
}
