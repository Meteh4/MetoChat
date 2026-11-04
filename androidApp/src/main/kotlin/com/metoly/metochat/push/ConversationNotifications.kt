@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.annotation.SuppressLint
import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationCompat.MessagingStyle
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import androidx.core.content.LocusIdCompat
import androidx.core.graphics.drawable.IconCompat
import co.touchlab.kermit.Logger
import com.metoly.metochat.R
import com.metoly.metochat.core.data.notification.AndroidPushSession
import com.metoly.metochat.core.domain.notification.MlsPushPreview
import com.metoly.metochat.core.domain.notification.NotificationReadOrder
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The notification of a conversation (ADR 0023): one per chat, drawn as a conversation — the
 * sender's avatar, the last messages as a thread, the photo or sticker in place of its caption, a
 * "Reply" field and a "Mark as read" button. A newer message of the same chat joins the thread
 * instead of replacing it; a reply typed in the panel joins it as "You".
 *
 * Posting is immediate with a cached/lettered avatar. Legacy media may add a silent second pass;
 * MLS only does so when an owner-bound native image was actually opened. Both posts have the same
 * tag, so the user sees one entry change rather than a duplicate alert.
 */
internal class ConversationNotifications(private val context: Context) {

    private val log = Logger.withTag("PushService")
    private val manager = NotificationManagerCompat.from(context)
    private val media = NotificationMedia(context)
    private val summary = NotificationSummary(context)
    private val readCursors = MlsPushReadCursors(context)

    /** Shows the message; `false` when the user hides this kind of notification. */
    suspend fun show(
        payload: PushPayload, mlsOwnerId: String? = null,
    ): Boolean {
        val thread = ConversationThread.of(payload) ?: return false
        if (thread.isMls && (mlsOwnerId == null || payload.mlsRecipientId != mlsOwnerId)) return false
        if (!NotificationChannels.canNotify(context, thread.channelId)) return false
        val senderName = payload.senderName.ifBlank { payload.title }.ifBlank { thread.title.orEmpty() }
        val quickAvatar = media.cachedAvatar(senderName, payload.senderAvatarUrl) ?: media.placeholderAvatar(senderName)
        if (!post(thread, payload, Parts(senderName, quickAvatar), alert = true, mlsOwnerId = mlsOwnerId)) return false

        if (thread.isMls) {
            // The first line is locally authenticated or honestly generic. Return to FCM after
            // this quick post; it may try an image briefly, then schedule an ID-only WorkManager
            // job if needed. Neither attempt can issue a second alert.
            return true
        }

        val rich = withTimeoutOrNull(ENRICH_TIMEOUT) {
            coroutineScope {
                val avatar = async { media.avatar(senderName, payload.senderAvatarUrl) }
                val hasSession = async { AndroidPushSession.awaitSession(SESSION_TIMEOUT) }
                val picture = async { if (hasSession.await()) media.picture(payload) else null }
                val photo = async {
                    if (thread.isGroup && hasSession.await()) media.groupPhoto(payload.conversationPhotoPath) else null
                }
                Parts(senderName, avatar.await(), picture.await(), photo.await())
            }
        }
        if (rich == null) {
            log.w { "The avatar and the picture were not fetched within $ENRICH_TIMEOUT; the first post stays." }
            return true
        }
        post(thread, payload, rich, alert = false, mlsOwnerId = mlsOwnerId)
        return true
    }

    /** Bounded FCM or WorkManager follow-up after the first MLS post. NEVER post a new alert:
     * that first post must still be active with the exact owner, chat, message, order and timestamp.
     * [post] repeats that check under the same lock after any image download, so a dismissed,
     * cleared, switched or superseded chat cannot be resurrected. Only the native opener may
     * supply [mlsPreview] or [payload]'s local text; neither is stored in WorkManager data. */
    suspend fun enrichPostedMls(
        payload: PushPayload, ownerId: String,
        mlsPreview: MlsPushPreview.Preview.Media?,
    ): Boolean {
        val thread = ConversationThread.of(payload) ?: return false
        if (!thread.isMls || thread.mlsOwnerId != ownerId ||
            AndroidPushSession.currentOwnerIdOrNull() != ownerId
        ) return false
        val image = mlsPreview?.takeIf { it.picture != null || it.bundledStickerId != null }
        var previousTitle: String? = null
        val needsUpdate = synchronized(threadLock) {
            val existing = active(thread.conversationId)?.notification
            if (!NotificationChannels.canNotify(context, thread.channelId) ||
                !mayRepostRich(existing, thread, payload)
            ) return@synchronized false
            val style = existing?.let { MessagingStyle.extractMessagingStyleFromNotification(it) }
            // Read only the OS's already-posted, consented title for this exact owner/message;
            // custom notification extras and shortcut labels never persist an MLS group name.
            previousTitle = if (thread.isGroup) style?.conversationTitle?.toString() else null
            val last = style?.messages?.lastOrNull()
            last?.text?.toString() != payload.preview ||
                payload.conversationTitle?.let { it != previousTitle } == true ||
                image != null && last?.dataUri == null
        }
        if (!needsUpdate) return true // Already updated, or the target was dismissed/replaced.
        // If the native title index is briefly unavailable, do not replace a title previously
        // opened under this SAME owner's exact active notification with the generic app name.
        val display = if (payload.conversationTitle == null) previousTitle
            ?.takeIf { it != context.getString(R.string.app_name) }
            ?.let { payload.withLocalGroupTitle(it) } ?: payload else payload
        val displayThread = ConversationThread.of(display) ?: return false
        var cacheName: String? = null
        val picture = if (image != null) withTimeoutOrNull(DEFERRED_PICTURE_TIMEOUT) {
            media.mlsPicture(image, ownerId, displayThread.conversationId,
                displayThread.lastMessageId ?: return@withTimeoutOrNull null,
                displayThread.deliveryOrder ?: return@withTimeoutOrNull null,
            ).also { cacheName = it?.cacheName }
        } else null
        val senderName = display.senderName.ifBlank { display.title }
            .ifBlank { displayThread.title.orEmpty() }
        val avatar = media.cachedAvatar(senderName, display.senderAvatarUrl) ?: media.placeholderAvatar(senderName)
        val posted = post(displayThread, display, Parts(senderName, avatar, picture?.uri),
            alert = false, mlsOwnerId = ownerId)
        if (!posted) media.discardMlsPicture(cacheName)
        return posted && (image == null || picture != null)
    }

    /** Adds what the user typed in the panel to the thread, as "You"; nothing without a thread. */
    fun appendOwnReply(conversationId: String, text: String) = synchronized(threadLock) {
        val posted = active(conversationId) ?: return@synchronized
        val thread = ConversationThread.from(posted.notification) ?: return@synchronized
        // MLS replies never enter the legacy echo (it would copy text into OS extras after
        // preview consent may have changed). They are shown by the native chat timeline instead.
        if (thread.isMls) return@synchronized
        val existing = MessagingStyle.extractMessagingStyleFromNotification(posted.notification) ?: return@synchronized
        val me = me()
        val reply = MessagingStyle.Message(text, System.currentTimeMillis(), me)
        val style = styleOf(thread, me, history = existing.messages, message = reply)
        val notification = builder(thread, style, alert = false)
            .setContentTitle(posted.notification.extras?.getCharSequence(Notification.EXTRA_TITLE))
            .setContentText("${context.getString(R.string.notification_you)}: $text")
            .setLargeIcon(posted.notification.getLargeIcon())
            .build()
        notify(thread, notification)
        Unit
    }

    /** Posts the thread of [conversationId] again as it is; ends the panel's "sending" spinner. */
    @SuppressLint("MissingPermission") // It is already in the panel: the permission was there.
    fun refresh(conversationId: String, expectedMls: MlsNotificationActionBoundary? = null) = synchronized(threadLock) {
        val posted = active(conversationId) ?: return@synchronized
        val thread = ConversationThread.from(posted.notification) ?: return@synchronized
        if (!NotificationChannels.canNotify(context, thread.channelId)) return@synchronized
        if (thread.isMls) {
            if (expectedMls?.matches(thread, AndroidPushSession.currentOwnerIdOrNull()) != true) return@synchronized
        } else if (expectedMls != null) return@synchronized
        runCatching { manager.notify(conversationId, ID_CONVERSATION, posted.notification) }
    }

    /** The thread of [conversationId] as posted; `null` when there is none in the panel. */
    fun thread(conversationId: String): ConversationThread? =
        active(conversationId)?.let { ConversationThread.from(it.notification) }

    /** Drops the thread of [conversationId]: the user read it here or elsewhere. */
    fun dismiss(conversationId: String) = synchronized(threadLock) {
        val posted = active(conversationId)?.notification
        manager.cancel(conversationId, ID_CONVERSATION)
        // Inline MLS images are ephemeral FileProvider PNGs. An app-initiated read/open must not
        // leave them on disk until the two-day crash/OS-dismissal pruning fallback.
        posted?.let { MessagingStyle.extractMessagingStyleFromNotification(it) }?.messages
            ?.forEach { NotificationImages.deleteReferencedMls(context, it.dataUri) }
        summary.update()
    }

    /**
     * A delayed silent read/clear is scoped to its protocol AND ordered boundary. An older read
     * must not remove a newer MLS alert; a legacy timestamp read cannot dismiss an MLS thread.
     * The user's own inline reply remains visible until they open the chat themselves.
     */
    fun dismissIfUnanswered(conversationId: String, isMlsRead: Boolean, readOrder: Long?, mlsOwnerId: String? = null) = synchronized(threadLock) {
        // Record the committed read even when there is no active thread. An older FCM alert may
        // arrive after this process is killed; the durable boundary then suppresses that alert.
        if (isMlsRead) {
            if (mlsOwnerId == null || AndroidPushSession.currentOwnerIdOrNull() != mlsOwnerId ||
                !readCursors.record(mlsOwnerId, conversationId, readOrder)
            ) return@synchronized
        }
        val posted = active(conversationId) ?: return@synchronized
        val thread = ConversationThread.from(posted.notification) ?: return@synchronized
        if (!NotificationReadOrder.mayDismiss(
                if (thread.isMls) "mls" else null, thread.deliveryOrder,
                if (isMlsRead) "mls" else null, readOrder,
            )
        ) return@synchronized
        val last = MessagingStyle.extractMessagingStyleFromNotification(posted.notification)?.messages?.lastOrNull()
        if (last?.person?.key == KEY_ME) return@synchronized
        dismiss(conversationId)
    }

    /** Account switches are serialized with posts and read commits. Never call cancelAll() for a
     * new signed-in owner: it could erase their newly posted alert and confirmed read boundary. */
    fun reconcileOwner(ownerId: String, ownerChanged: Boolean): Unit = synchronized(threadLock) {
        if (ownerId.isBlank() || AndroidPushSession.currentOwnerIdOrNull()?.let { it != ownerId } == true) {
            return@synchronized
        }
        val observedOwner = readCursors.observedOwner()
        val posted = runCatching { manager.activeNotifications }.getOrDefault(emptyList())
        val current = posted.filter { it.id == ID_CONVERSATION }
        val ownMls = current.filter {
            ConversationThread.from(it.notification)?.let { thread ->
                thread.isMls && thread.mlsOwnerId == ownerId
            } == true
        }
        val foreign = current.filter {
            ConversationThread.from(it.notification)?.let { thread ->
                thread.isMls && thread.mlsOwnerId != ownerId
            } == true
        }
        if (ownerChanged || observedOwner != ownerId || foreign.isNotEmpty()) {
            // A persisted owner mismatch also catches an FCM-only cold start. An absent marker
            // (e.g. an app upgrade) treats all unowned social/legacy alerts as unknown, not safe.
            // Preserve only provably current-owner MLS threads.
            val obsolete = posted.filterNot { item ->
                item.id == ID_CONVERSATION && ConversationThread.from(item.notification)?.let {
                    it.isMls && it.mlsOwnerId == ownerId
                } == true
            }
            obsolete.forEach { old ->
                MessagingStyle.extractMessagingStyleFromNotification(old.notification)?.messages
                    ?.forEach { NotificationImages.deleteReferencedMls(context, it.dataUri) }
                runCatching {
                    if (old.tag == null) manager.cancel(old.id)
                    else manager.cancel(old.tag, old.id)
                }.onFailure { log.w { "Could not remove a prior owner's notification" } }
            }
            // Names are owner-scoped, so even a PNG being written between the quick and rich
            // posts survives. Preserve published images made by an older build without an owner
            // prefix, but remove all other old/unknown cached pictures on a detected switch.
            NotificationImages.retainOwner(context, ownerId, ownMls.flatMap { own ->
                MessagingStyle.extractMessagingStyleFromNotification(own.notification)
                    ?.messages?.map { it.dataUri }.orEmpty()
            })
            ConversationShortcuts.removeAll(context)
            // The retained notifications still name a shortcut. Restore their current-owner
            // conversation entries so Android's conversation section/Reply UX stays intact.
            ownMls.forEach { own ->
                val thread = ConversationThread.from(own.notification) ?: return@forEach
                val sender = MessagingStyle.extractMessagingStyleFromNotification(own.notification)
                    ?.messages?.lastOrNull()?.person
                ConversationShortcuts.push(context, thread.conversationId,
                    context.getString(R.string.app_name), icon = null,
                    person = sender.takeUnless { thread.isGroup },
                    deepLink = thread.deepLink)
            }
            summary.update(ownerId = ownerId)
        }
        readCursors.retainOwner(ownerId)
    }

    /** A delayed sign-out callback cannot clear a new owner's alert or read cursor. */
    fun cancelIfNoOwner() = synchronized(threadLock) {
        if (AndroidPushSession.currentOwnerIdOrNull() == null) cancelAll()
    }

    /** Clears everything of this account (sign-out): the panel, the shortcuts, the cached pictures. */
    fun cancelAll() = synchronized(threadLock) {
        readCursors.clear()
        manager.cancelAll()
        ConversationShortcuts.removeAll(context)
        NotificationImages.clear(context)
    }

    private fun post(thread: ConversationThread, payload: PushPayload, parts: Parts, alert: Boolean, mlsOwnerId: String?): Boolean = synchronized(threadLock) {
        // The user can disable the channel while the raster is being downloaded. A silent rich
        // update must then be refused, and the caller removes its unused local thumbnail.
        if (!NotificationChannels.canNotify(context, thread.channelId)) return@synchronized false
        if (thread.isMls && (mlsOwnerId == null || payload.mlsRecipientId != mlsOwnerId ||
                AndroidPushSession.currentOwnerIdOrNull() != mlsOwnerId ||
                !readCursors.mayShow(mlsOwnerId, thread.conversationId, thread.deliveryOrder)
            )
        ) return@synchronized false
        // FCM may beat the asynchronous auth observer after a cold account switch. Remove an
        // older owner's alert under the same lock BEFORE this owner's first quick post.
        if (alert && thread.isMls && mlsOwnerId != null) {
            reconcileOwner(mlsOwnerId, ownerChanged = false)
        }
        val existing = active(thread.conversationId)?.notification
        val oldPictures = existing?.let { MessagingStyle.extractMessagingStyleFromNotification(it) }
            ?.messages?.mapNotNull { it.dataUri }.orEmpty()
        val previous = existing?.let(ConversationThread::from)
        // FCM may deliver alerts out of order. Once a known MLS delivery is posted, an older or
        // unnumbered MLS push cannot replace the thread (timestamps are not commit order).
        if (alert && thread.isMls && previous?.isMls == true &&
            previous.mlsOwnerId == thread.mlsOwnerId &&
            !NotificationReadOrder.mayReplaceMls(previous.deliveryOrder, thread.deliveryOrder)
        ) return@synchronized false
        // A read, sign-out or newer message may have removed/replaced the quick post while the
        // avatar was loading. Never resurrect a dismissed thread with a late silent re-post.
        if (!alert && !mayRepostRich(existing, thread, payload)) return@synchronized false
        val sender = Person.Builder()
            .setName(parts.senderName)
            .setKey(payload.senderId ?: parts.senderName)
            .apply { parts.avatar?.let { setIcon(IconCompat.createWithBitmap(it)) } }
            .build()
        // A mention says so in the line itself: the sender is already above it, and "Mentioned you"
        // is the one thing that decides whether the notification is read now (ADR 0040).
        val text = if (payload.isMention) {
            context.getString(R.string.notification_mention_line, payload.preview)
        } else {
            payload.preview
        }
        val message = MessagingStyle.Message(text, payload.sentAtMillis, sender).apply {
            parts.picture?.let { setData(PICTURE_MIME_TYPE, it) }
            payload.messageId?.let { extras.putString(EXTRA_MESSAGE_ID, it) }
        }
        val history = existing
            ?.takeIf {
                val previousThread = ConversationThread.from(it)
                previousThread?.isMls == thread.isMls &&
                    (!thread.isMls || previousThread?.mlsOwnerId == thread.mlsOwnerId)
            }
            ?.let { MessagingStyle.extractMessagingStyleFromNotification(it) }
            ?.messages
            .orEmpty()
        val style = styleOf(thread, me(), history, message)
        val icon = parts.groupPhoto ?: parts.avatar.takeUnless { thread.isGroup }
        val notification = builder(thread, style, alert)
            .setContentTitle(thread.title ?: parts.senderName)
            .setContentText(
                when {
                    payload.isMention -> payload.body
                    thread.isGroup -> "${parts.senderName}: ${payload.preview}"
                    else -> payload.preview
                },
            )
            .setLargeIcon(icon)
            .addPerson(sender)
            .build()
        // The shortcut first: Android files the notification under its conversation only if the
        // shortcut it names already exists when it is posted.
        ConversationShortcuts.push(
            context,
            conversationId = thread.conversationId,
            // An OS shortcut can outlive notification preview consent; its label stays generic.
            title = if (thread.isMls) context.getString(R.string.app_name)
                else thread.title ?: parts.senderName,
            icon = icon,
            person = sender.takeUnless { thread.isGroup },
            deepLink = thread.deepLink,
        )
        if (!notify(thread, notification)) return@synchronized false
        if (thread.isMls) {
            val keptPictures = style.messages.mapNotNull { it.dataUri }.toSet()
            oldPictures.filterNot { it in keptPictures }
                .forEach { NotificationImages.deleteReferencedMls(context, it) }
        }
        summary.update(payload.badge, ownerId = mlsOwnerId.takeIf { thread.isMls })
        true
    }

    private fun mayRepostRich(existing: Notification?, thread: ConversationThread, payload: PushPayload): Boolean {
        val posted = existing ?: return false
        val current = ConversationThread.from(posted) ?: return false
        if (current.conversationId != thread.conversationId || current.isMls != thread.isMls ||
            current.lastMessageId != payload.messageId ||
            thread.isMls && (current.mlsOwnerId != thread.mlsOwnerId ||
                current.deliveryOrder != thread.deliveryOrder)
        ) return false
        val last = MessagingStyle.extractMessagingStyleFromNotification(posted)?.messages?.lastOrNull() ?: return false
        return last.person?.key != KEY_ME && last.timestamp == payload.sentAtMillis &&
            (payload.messageId == null || last.extras.getString(EXTRA_MESSAGE_ID) == payload.messageId)
    }

    /**
     * The thread with [message] last. A line already there for the same message — the first pass
     * of this very message, or a push FCM delivered twice — is replaced, not doubled: by the
     * message id the line remembers, or by sender, time and text for lines without one.
     */
    private fun styleOf(
        thread: ConversationThread,
        me: Person,
        history: List<MessagingStyle.Message>,
        message: MessagingStyle.Message,
    ): MessagingStyle {
        val style = MessagingStyle(me)
            .setGroupConversation(thread.isGroup)
            .setConversationTitle(thread.title)
        history
            .filterNot { it.isSameAs(message) }
            .takeLast(MAX_HISTORY - 1)
            .forEach { style.addMessage(it) }
        style.addMessage(message)
        return style
    }

    private fun builder(thread: ConversationThread, style: MessagingStyle, alert: Boolean): NotificationCompat.Builder =
        NotificationCompat.Builder(context, thread.channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.notification_accent))
            .setStyle(style)
            .setWhen(style.messages.lastOrNull()?.timestamp ?: System.currentTimeMillis())
            .setShowWhen(true)
            .setContentIntent(NotificationIntents.open(context, thread.deepLink, thread.conversationId))
            .apply {
                // The MLS receiver uses a dedicated native-only sender and exact confirmed read;
                // never offer an action without the owner/message/order boundary it needs.
                if (!thread.isMls || thread.mlsOwnerId != null &&
                    thread.lastMessageId != null && thread.deliveryOrder != null
                ) {
                    addAction(NotificationIntents.replyAction(context, thread))
                    addAction(NotificationIntents.markReadAction(context, thread))
                }
            }
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setOnlyAlertOnce(!alert)
            .setGroup(NotificationSummary.GROUP_KEY)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setShortcutId(thread.conversationId)
            .setLocusId(LocusIdCompat(thread.conversationId))
            .addExtras(thread.toBundle())

    @SuppressLint("MissingPermission") // Guarded by canNotify: the user may hide notifications any moment.
    private fun notify(thread: ConversationThread, notification: Notification): Boolean =
        runCatching { manager.notify(thread.conversationId, ID_CONVERSATION, notification) }
            .onFailure { log.w { "A conversation notification could not be posted" } }
            .isSuccess

    private fun active(conversationId: String): StatusBarNotification? =
        runCatching { manager.activeNotifications }.getOrDefault(emptyList())
            .firstOrNull { it.id == ID_CONVERSATION && it.tag == conversationId }

    private fun me(): Person =
        Person.Builder().setName(context.getString(R.string.notification_you)).setKey(KEY_ME).build()

    private fun MessagingStyle.Message.isSameAs(other: MessagingStyle.Message): Boolean {
        val messageId = extras.getString(EXTRA_MESSAGE_ID)
        if (messageId != null && messageId == other.extras.getString(EXTRA_MESSAGE_ID)) return true
        return timestamp == other.timestamp &&
            person?.key == other.person?.key &&
            text?.toString() == other.text?.toString()
    }

    private class Parts(
        val senderName: String,
        val avatar: Bitmap?,
        val picture: Uri? = null,
        val groupPhoto: Bitmap? = null,
    )

    companion object {
        /** Shared by every short-lived notification helper in this process. */
        private val threadLock = Any()

        /** The id of every conversation notification; the tag tells them apart. */
        const val ID_CONVERSATION: Int = 1

        /** The key of the user in a thread; what "Mark as read" and reads elsewhere look at. */
        const val KEY_ME: String = "me"

        private const val MAX_HISTORY = 10

        /** The id of the message a thread line stands for, kept in the line's extras. */
        private const val EXTRA_MESSAGE_ID = "com.metoly.metochat.push.message_id"

        /** Cache files are PNG whatever the message carried (NotificationImages.write). */
        private const val PICTURE_MIME_TYPE = "image/png"

        private val ENRICH_TIMEOUT = 8.seconds
        private val DEFERRED_PICTURE_TIMEOUT = 20.seconds
        private val SESSION_TIMEOUT = 4.seconds
    }
}
