@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.widget

import android.appwidget.AppWidgetManager
import android.content.Context

/**
 * Tiny per-instance store for [WidgetConfig] (ADR 0049 §7). SharedPreferences is used because both
 * the configuration Activity and the Glance composition run in this app's process and need a
 * synchronous read; no new dependency is needed. Every key is prefixed by the app-widget id, so
 * two instances never share a choice.
 */
internal object WidgetConfigStore {

    private const val PREFS = "metochat_widget_config"
    private const val KEY_SCOPE = "scope"
    private const val KEY_CONVERSATION = "conversation"
    private const val KEY_PREVIEWS = "previews"
    private const val KEY_UNREAD_ONLY = "unread_only"
    private const val KEY_THEME = "theme"

    val invalidId: Int = AppWidgetManager.INVALID_APPWIDGET_ID

    fun read(context: Context, appWidgetId: Int): WidgetConfig {
        if (appWidgetId == invalidId) return WidgetConfig.Default
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val scope = enumValueOrNull<WidgetConfig.Scope>(prefs.get(KEY_SCOPE, appWidgetId))
            ?: WidgetConfig.Default.scope
        val theme = enumValueOrNull<WidgetConfig.Theme>(prefs.get(KEY_THEME, appWidgetId))
            ?: WidgetConfig.Default.theme
        // A selected chat that is gone from the snapshot must not leave the widget permanently
        // empty: fall back to all chats (the widget composable also guards against an empty list).
        val conversationId = prefs.get(KEY_CONVERSATION, appWidgetId)
        val resolvedScope = if (scope == WidgetConfig.Scope.OneChat && conversationId == null) {
            WidgetConfig.Scope.All
        } else {
            scope
        }
        return WidgetConfig(
            scope = resolvedScope,
            conversationId = conversationId,
            showPreviews = prefs.getBoolean("$KEY_PREVIEWS:$appWidgetId", true),
            unreadOnly = prefs.getBoolean("$KEY_UNREAD_ONLY:$appWidgetId", false),
            theme = theme,
        )
    }

    fun write(context: Context, appWidgetId: Int, config: WidgetConfig) {
        if (appWidgetId == invalidId) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("$KEY_SCOPE:$appWidgetId", config.scope.name)
            .putString("$KEY_THEME:$appWidgetId", config.theme.name)
            .putString("$KEY_CONVERSATION:$appWidgetId", config.conversationId)
            .putBoolean("$KEY_PREVIEWS:$appWidgetId", config.showPreviews)
            .putBoolean("$KEY_UNREAD_ONLY:$appWidgetId", config.unreadOnly)
            .apply()
    }

    /** Called when the launcher removes a widget: its choices must never leak into a new id. */
    fun remove(context: Context, appWidgetId: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("$KEY_SCOPE:$appWidgetId")
            .remove("$KEY_THEME:$appWidgetId")
            .remove("$KEY_CONVERSATION:$appWidgetId")
            .remove("$KEY_PREVIEWS:$appWidgetId")
            .remove("$KEY_UNREAD_ONLY:$appWidgetId")
            .apply()
    }

    private fun android.content.SharedPreferences.get(key: String, id: Int): String? =
        getString("$key:$id", null)

    private inline fun <reified T : Enum<T>> enumValueOrNull(raw: String?): T? =
        raw?.let { value -> enumValues<T>().firstOrNull { it.name == value } }
}
