@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.widget

import com.metoly.metochat.core.model.widget.WidgetChat
import com.metoly.metochat.core.model.widget.WidgetMessage

/**
 * The options of **one** home-screen widget instance (ADR 0049 §7), chosen in
 * [WidgetConfigActivity] and stored per app-widget id. Professional launchers let the same widget
 * be placed more than once with different content, so the scope, preview and theme choices belong
 * to the instance, not to the snapshot the app publishes.
 *
 * This is a pure, native view of the shared snapshot: no Room, no Koin and no network. The
 * filters only ever *hide* rows — they can never invent a chat the app did not publish.
 */
internal data class WidgetConfig(
    val scope: Scope = Scope.All,
    val conversationId: String? = null,
    val showPreviews: Boolean = true,
    val unreadOnly: Boolean = false,
    val theme: Theme = Theme.FollowApp,
) {

    enum class Scope { All, Direct, Groups, OneChat }

    enum class Theme { FollowApp, Light, Dark }

    fun matches(chat: WidgetChat): Boolean = when (scope) {
        Scope.All -> true
        Scope.Direct -> !chat.isGroup
        Scope.Groups -> chat.isGroup
        Scope.OneChat -> chat.conversationId == conversationId
    } && (!unreadOnly || chat.unreadCount > 0)

    fun matches(message: WidgetMessage): Boolean = when (scope) {
        Scope.All -> true
        Scope.Direct -> !message.isGroup
        Scope.Groups -> message.isGroup
        Scope.OneChat -> message.conversationId == conversationId
    } && (!unreadOnly || message.unreadCount > 0)

    /**
     * The theme this instance forces, or `null` when it follows the OS. [snapshotTheme] is the
     * app's own theme preference (ADR 0035), also `null` when the app follows the system.
     */
    fun forcedDark(snapshotTheme: Boolean?): Boolean? = when (theme) {
        Theme.Light -> false
        Theme.Dark -> true
        Theme.FollowApp -> snapshotTheme
    }

    companion object {
        val Default = WidgetConfig()
    }
}
