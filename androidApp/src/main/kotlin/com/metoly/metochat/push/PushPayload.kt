@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

/**
 * The data of one FCM message, as the `send-push` function builds it
 * (`supabase/functions/_shared/fcm.ts`, `send-push/index.ts`).
 *
 * Every key is optional on the wire: an older function sends fewer of them, and the app then falls
 * back to the plain [title] and [body] it always had. Empty values are never sent (the function
 * leaves them out), so a blank string means "absent" here too.
 */
internal class PushPayload(private val data: Map<String, String>) {

    val type: String? get() = text(KEY_TYPE)
    val title: String get() = text(KEY_TITLE).orEmpty()
    val body: String get() = text(KEY_BODY).orEmpty()
    val conversationId: String? get() = text(KEY_CONVERSATION_ID)
    val messageId: String? get() = text("message_id")
    val deliveryOrder: Long? get() = positiveOrder("delivery_order")
    val readDeliveryOrder: Long? get() = positiveOrder("read_delivery_order")
    val senderId: String? get() = text("sender_id")
    val deepLink: String? get() = text("deep_link")
    val friendshipId: String? get() = text("friendship_id")

    /** Unread messages of the account after this message, for the summary; `null` when unknown. */
    val badge: Int? get() = text("badge")?.toIntOrNull()

    val isGroup: Boolean get() = text("conversation_kind") == "group"

    /** An opaque MLS wire has no server-readable preview and cannot use legacy quick replies. */
    val protocol: String? get() = text("protocol")
    val isMls: Boolean get() = protocol == "mls"
    /** First-release chat alerts cannot interpret an absent/unknown protocol as plaintext. */
    fun mayShowInFirstRelease(): Boolean =
        (type != TYPE_MESSAGE && type != TYPE_MENTION) || isMls
    /** Server-derived target for this installation, used only to scope MLS push state. */
    val mlsRecipientId: String? get() = if (isMls) text("recipient_id")?.takeIf(MLS_UUID::matches) else null

    /**
     * Never render a server-provided MLS title, body, preview, sender, attachment or avatar. A
     * buggy/old push worker (or malicious metadata) must not make a ciphertext-only conversation
     * look like a plaintext notification. Keep only checked routing IDs and a bounded badge; the
     * generic words are supplied by Android resources, not by FCM.
     */
    fun genericMls(appTitle: String, genericBody: String): PushPayload {
        if (!isMls) return this
        val safe = mutableMapOf(
            KEY_TYPE to TYPE_MESSAGE,
            "protocol" to "mls",
            KEY_TITLE to appTitle,
            KEY_BODY to genericBody,
            KEY_PREVIEW to genericBody,
            "conversation_kind" to if (isGroup) "group" else "direct",
        )
        conversationId?.takeIf(MLS_UUID::matches)?.let { id ->
            safe[KEY_CONVERSATION_ID] = id
            safe["deep_link"] = "metochat://chat/$id"
        }
        messageId?.takeIf(MLS_UUID::matches)?.let { safe["message_id"] = it }
        mlsRecipientId?.let { safe["recipient_id"] = it }
        deliveryOrder?.let { safe["delivery_order"] = it.toString() }
        badge?.takeIf { it in 0..MAX_BADGE }?.let { safe["badge"] = it.toString() }
        // If an older worker omitted sent_at, freeze a local timestamp here. The quick post and
        // a later WorkManager re-post must identify the SAME message; two separate calls to
        // System.currentTimeMillis() would fail the active-notification boundary check.
        safe["sent_at"] = (text("sent_at")?.toLongOrNull()?.takeIf { it > 0 }
            ?: System.currentTimeMillis()).toString()
        return PushPayload(safe)
    }

    /** Sanitize provider-controlled MLS fields BEFORE adding locally authenticated text. A
     * provider preview, even one labeled as native, cannot survive this transformation. The
     * caller supplies [openedLocalPreview] only from the exact owner-bound native MLS record. */
    fun forNotification(
        appTitle: String, genericBody: String, ownerId: String?, openedLocalPreview: String?,
    ): PushPayload {
        val safe = genericMls(appTitle, genericBody)
        val local = openedLocalPreview?.takeIf { it.isNotBlank() }
        return if (safe.isMls && ownerId != null && safe.mlsRecipientId == ownerId &&
            safe.conversationId != null && safe.messageId != null && safe.deliveryOrder != null &&
            local != null
        ) safe.withPreview(local) else safe
    }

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
     * copy lives only in memory before the two posts: neither FCM nor Room receives plaintext.
     * With the owner's preview consent, the OS notification itself intentionally shows this text;
     * do not put it in a PendingIntent, shortcut label or cache filename.
     */
    fun withPreview(text: String): PushPayload = PushPayload(data + (KEY_PREVIEW to text))

    /** Called ONLY after [genericMls] removed provider fields and the native MLS title index
     * authenticated this group's title under current preview consent. The title is for the OS
     * notification on this device, never FCM, WorkManager or a quick-reply PendingIntent. */
    fun withLocalGroupTitle(title: String): PushPayload =
        if (isMls && isGroup && title.isNotBlank()) {
            PushPayload(data + ("conversation_title" to title))
        } else this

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

    private fun positiveOrder(key: String): Long? = text(key)?.toLongOrNull()?.takeIf { it > 0 }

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
        private const val MAX_BADGE: Int = 10_000
        private val MLS_UUID = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    }
}
