package com.metoly.metochat.push

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.app.Person
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import com.metoly.metochat.MainActivity

/**
 * The conversation shortcuts behind message notifications (ADR 0023). A notification that names a
 * long-lived shortcut is a *conversation* to Android 11+: it goes to the conversation section of the
 * shade, may be marked as priority by the user, and appears in the share sheet. The shortcut's id is
 * the conversation id, and its intent is the chat's deep link.
 */
internal object ConversationShortcuts {

    /** Pushes (or refreshes) the shortcut of a conversation; the rate limit makes it best effort. */
    fun push(
        context: Context,
        conversationId: String,
        title: String,
        icon: Bitmap?,
        person: Person?,
        deepLink: String?,
    ) {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = (deepLink ?: "metochat://chat/$conversationId").toUri()
        }
        val shortcut = ShortcutInfoCompat.Builder(context, conversationId)
            .setShortLabel(title.ifBlank { " " })
            .setLongLived(true)
            .setIsConversation()
            .setIntent(intent)
            .apply {
                icon?.let { setIcon(IconCompat.createWithBitmap(it)) }
                person?.let { setPerson(it) }
            }
            .build()
        runCatching { ShortcutManagerCompat.pushDynamicShortcut(context, shortcut) }
    }

    /** Forgets one conversation's shortcut (the user left the chat, or it was deleted). */
    fun remove(context: Context, conversationId: String) {
        runCatching { ShortcutManagerCompat.removeLongLivedShortcuts(context, listOf(conversationId)) }
    }

    /** Forgets every shortcut: nothing of an account may outlive its sign-out. */
    fun removeAll(context: Context) {
        runCatching { ShortcutManagerCompat.removeAllDynamicShortcuts(context) }
    }
}
