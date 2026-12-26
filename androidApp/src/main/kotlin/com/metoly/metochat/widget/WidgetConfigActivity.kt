@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import com.metoly.metochat.R
import com.metoly.metochat.core.model.widget.WidgetChat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The configuration screen the launcher opens when a widget is placed (or reconfigured): which
 * chats to show, whether this instance may reveal message text, whether to hide read chats, and
 * which colour scheme to use (ADR 0049 §7).
 *
 * It is intentionally built from platform Views instead of Compose: a widget configuration Activity
 * belongs to the launcher's task, has no app theme/CompositionLocals of its own and must never pull
 * the whole shared UI graph into a second window. All copy comes from `strings.xml` (R-LANG-3).
 */
class WidgetConfigActivity : Activity() {

    private var appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
    private lateinit var chatsSpinner: Spinner
    private var chats: List<WidgetChat> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Cancelling (Back) must tell the launcher to remove the half-created widget.
        appWidgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val saved = WidgetConfigStore.read(this, appWidgetId)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            setBackgroundColor(resources.getColor(R.color.widget_initial_background, theme))
        }
        root.addView(title(getString(R.string.widget_config_title)))
        root.addView(section(getString(R.string.widget_config_show)))

        val scopeGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val scopeLabels = listOf(
            WidgetConfig.Scope.All to R.string.widget_config_scope_all,
            WidgetConfig.Scope.Direct to R.string.widget_config_scope_direct,
            WidgetConfig.Scope.Groups to R.string.widget_config_scope_groups,
            WidgetConfig.Scope.OneChat to R.string.widget_config_scope_one,
        )
        scopeLabels.forEach { (scope, label) ->
            scopeGroup.addView(RadioButton(this).apply {
                id = scope.ordinal + 1
                text = getString(label)
                tag = scope
            })
        }
        scopeGroup.check(saved.scope.ordinal + 1)
        root.addView(scopeGroup)

        chatsSpinner = Spinner(this)
        root.addView(section(getString(R.string.widget_config_select_chat)))
        root.addView(chatsSpinner)
        chatsSpinner.isEnabled = saved.scope == WidgetConfig.Scope.OneChat
        scopeGroup.setOnCheckedChangeListener { _, checkedId ->
            chatsSpinner.isEnabled = checkedId == WidgetConfig.Scope.OneChat.ordinal + 1
        }

        root.addView(section(getString(R.string.widget_config_privacy)))
        val previews = Switch(this).apply {
            text = getString(R.string.widget_config_previews)
            isChecked = saved.showPreviews
        }
        root.addView(previews)
        root.addView(hint(getString(R.string.widget_config_previews_hint)))
        val unreadOnly = Switch(this).apply {
            text = getString(R.string.widget_config_unread_only)
            isChecked = saved.unreadOnly
        }
        root.addView(unreadOnly)

        root.addView(section(getString(R.string.widget_config_theme)))
        val themeGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        listOf(
            WidgetConfig.Theme.FollowApp to R.string.widget_config_theme_follow,
            WidgetConfig.Theme.Light to R.string.widget_config_theme_light,
            WidgetConfig.Theme.Dark to R.string.widget_config_theme_dark,
        ).forEach { (option, label) ->
            themeGroup.addView(RadioButton(this).apply {
                id = 100 + option.ordinal
                text = getString(label)
                tag = option
            })
        }
        themeGroup.check(100 + saved.theme.ordinal)
        root.addView(themeGroup)

        val save = Button(this).apply {
            text = getString(R.string.widget_config_save)
            setOnClickListener {
                val scope = selectedTag(scopeGroup) as? WidgetConfig.Scope ?: WidgetConfig.Scope.All
                val theme = selectedTag(themeGroup) as? WidgetConfig.Theme ?: WidgetConfig.Theme.FollowApp
                val selectedChat = chats.getOrNull(chatsSpinner.selectedItemPosition)?.conversationId
                WidgetConfigStore.write(
                    this@WidgetConfigActivity,
                    appWidgetId,
                    WidgetConfig(
                        scope = if (scope == WidgetConfig.Scope.OneChat && selectedChat == null) {
                            WidgetConfig.Scope.All
                        } else {
                            scope
                        },
                        conversationId = selectedChat,
                        showPreviews = previews.isChecked,
                        unreadOnly = unreadOnly.isChecked,
                        theme = theme,
                    ),
                )
                // Reset the page of the message widget: a different scope has a different list.
                WidgetPageIndex.reset(this@WidgetConfigActivity, appWidgetId)
                WidgetActions.refreshWidgets(this@WidgetConfigActivity)
                setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
                finish()
            }
        }
        root.addView(save, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setContentView(ScrollView(this).apply { addView(root) })

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val loaded = WidgetSnapshotReader.read(this@WidgetConfigActivity)?.chats.orEmpty()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                chats = loaded
                val labels = if (loaded.isEmpty()) {
                    listOf(getString(R.string.widget_config_no_chats))
                } else {
                    loaded.map { it.title }
                }
                chatsSpinner.adapter = ArrayAdapter(
                    this@WidgetConfigActivity,
                    android.R.layout.simple_spinner_item,
                    labels,
                ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
                val selected = loaded.indexOfFirst { it.conversationId == saved.conversationId }
                if (selected >= 0) chatsSpinner.setSelection(selected)
            }
        }
    }

    /** Avoids the API 26 generic `findViewById` while the app still supports API 24. */
    private fun selectedTag(group: RadioGroup): Any? {
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            if (child is RadioButton && child.id == group.checkedRadioButtonId) return child.tag
        }
        return null
    }

    private fun title(text: String) = TextView(this).apply {
        this.text = text
        textSize = 20f
        setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.START
        setPadding(0, 0, 0, dp(16))
    }

    private fun section(text: String) = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(16), 0, dp(4))
    }

    private fun hint(text: String) = TextView(this).apply {
        this.text = text
        textSize = 12f
        setPadding(0, 0, 0, dp(8))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
