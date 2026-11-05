@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import com.metoly.metochat.core.domain.notification.RichPushContent
import com.metoly.metochat.core.model.media.MediaSource

/**
 * The data of one FCM message, as the `send-push` function builds it
 * (`supabase/functions/_shared/fcm.ts`, `send-push/index.ts`).
 *
 * Every key is optional on the wire: an older function sends fewer of them, and the app then falls
 * back to the plain [title] and [body] it always had. Empty values are never sent (the function
 * leaves them out), so a blank string means "absent" here too.
 */
internal class PushPayload(
    private val data: Map<String, String>,
    /** Set only after opening authenticated ciphertext on this device; never supplied by FCM. */
    val locallyOpened: Boolean = false,
    /** A sealed file source and key from authenticated content, never from FCM metadata. */
    val sealedPicture: MediaSource.Remote? = null,
) {

    val type: String? get() = text(KEY_TYPE)
    val title: String get() = text(KEY_TITLE).orEmpty()
    val body: String get() = text(KEY_BODY).orEmpty()
    val conversationId: String? get() = text(KEY_CONVERSATION_ID)
    val messageId: String? get() = text("message_id")
    val senderId: String? get() = text("sender_id")
    val deepLink: String? get() = text("deep_link")
    val friendshipId: String? get() = text("friendship_id")

    /** Unread messages of the account after this message, for the summary; `null` when unknown. */
    val badge: Int? get() = text("badge")?.toIntOrNull()

    val isGroup: Boolean get() = text("conversation_kind") == "group"

    /** The message calls this account by name, so it gets its own channel and wording (ADR 0040). */
    val isMention: Boolean get() = type == TYPE_MENTION

    /** The group's name; `null` for a direct chat (and for an older function). */
    val conversationTitle: String? get() = text("conversation_title")

    /** Object path of the group photo in the private message-media bucket. */
    val conversationPhotoPath: String? get() = text("conversation_photo_path")

    /** Who wrote; falls back to the title, which is the sender in a direct chat. */
    val senderName: String get() = text("sender_name") ?: if (isGroup) "" else title

    /** Public URL of the sender's profile photo. */
    val senderAvatarUrl: String? get() = text("sender_avatar_url")

    val messageKind: String? get() = text("message_kind")

    /**
     * What the message says — or what kind of message it is while the user hides previews. An
     * older function only sends the body, which in a group starts with the sender's name.
     */
    val preview: String
        get() = text(KEY_PREVIEW) ?: body.removePrefix("$senderName: ").ifEmpty { body }

    /**
     * A copy whose preview is [text], opened from the ciphertext on this device (ADR 0050). The
     * copy lives only in memory for the two posts of this notification: neither the FCM map nor the
     * database, the shortcut or the notification extras are written with plaintext.
     */
    fun withPreview(text: String): PushPayload = withLocalContent(RichPushContent(text = text))

    /** No decrypted bytes or file key are written into the provider's data map. */
    fun withLocalContent(content: RichPushContent): PushPayload = PushPayload(
        data = content.text?.let { data + (KEY_PREVIEW to it) } ?: data,
        locallyOpened = !content.text.isNullOrBlank(),
        sealedPicture = content.picture,
    )

    /**
     * When the message was sent, in epoch milliseconds; now, when the function did not say — read
     * once, so the two posts of one notification carry the same time and the thread sees one line.
     */
    val sentAtMillis: Long by lazy { text("sent_at")?.toLongOrNull() ?: System.currentTimeMillis() }

    /** The picture of the message (photo, video poster, uploaded sticker) in the private bucket. */
    val attachmentPath: String? get() = text("attachment_path")

    /** The id of a sticker shipped with the app. */
    val stickerId: String? get() = text("sticker_id")

    private fun text(key: String): String? = data[key]?.takeIf { it.isNotBlank() }

    companion object {
        const val TYPE_MESSAGE: String = "message"

        /** A group message that mentions this account; `send-push` sends it instead of `message`. */
        const val TYPE_MENTION: String = "mention"
        const val TYPE_FRIEND_REQUEST: String = "friend_request"
        const val TYPE_GROUP_MEMBER_ADDED: String = "group_member_added"

        /** A silent push: the account read this conversation on some device. Nothing is shown. */
        const val TYPE_CONVERSATION_READ: String = "conversation_read"

        private const val KEY_TYPE: String = "type"
        private const val KEY_TITLE: String = "title"
        private const val KEY_BODY: String = "body"
        private const val KEY_CONVERSATION_ID: String = "conversation_id"
        private const val KEY_PREVIEW: String = "preview"
    }
}
