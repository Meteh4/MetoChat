@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import android.content.Intent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.metoly.metochat.core.domain.settings.repository.ThemePreferencesRepository
import com.metoly.metochat.core.model.settings.ThemePreference
import com.metoly.metochat.push.PushHousekeeping
import org.koin.android.ext.android.inject

private const val LIGHT_WINDOW_BACKGROUND = 0xFFFBF8FF.toInt()
private const val DARK_WINDOW_BACKGROUND = 0xFF131318.toInt()
private const val SHARE_ID_EXTRA = "com.metoly.metochat.SHARE_ID"

class MainActivity : ComponentActivity() {

    private val themePreferences: ThemePreferencesRepository by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        applyInitialWindowAppearance(themePreferences.themePreference.value)
        super.onCreate(savedInstanceState)
        // The panel follows the app from here on: an opened chat drops its notification (ADR 0023).
        PushHousekeeping.start(this)
        // Only on a fresh launch: after recreation the same intent was already handled.
        // Re-read a share after process death; the inbox deduplicates activity recreations.
        if (savedInstanceState == null || intent?.action == Intent.ACTION_SEND || intent?.action == Intent.ACTION_SEND_MULTIPLE) {
            handleLaunchIntent(intent)
        }
        setContent {
            App()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(incoming: Intent?) {
        incoming ?: return
        if (incoming.action == Intent.ACTION_SEND || incoming.action == Intent.ACTION_SEND_MULTIPLE) {
            val id = incoming.getStringExtra(SHARE_ID_EXTRA) ?: UUID.randomUUID().toString().also {
                incoming.putExtra(SHARE_ID_EXTRA, it)
            }
            if (hasSeenIncomingShare(id)) return
            lifecycleScope.launch {
                val share = readAndroidShare(incoming)
                if (share.text.isBlank() && share.files.isEmpty()) {
                    Toast.makeText(this@MainActivity, getString(R.string.share_unreadable), Toast.LENGTH_SHORT).show()
                } else withContext(Dispatchers.IO) {
                    submitIncomingShare(share.text, share.files, share.rejectedCount, id)
                }
            }
        } else incoming.dataString?.let(::handleDeepLink)
    }

    /**
     * Aligns system bar styles and the underlying `DecorView` fill with the persisted
     * [ThemePreference] before Compose draws its first frame, preventing cold-start, process-death,
     * and `adjustResize` keyboard flashes (ADR 0035).
     */
    private fun applyInitialWindowAppearance(preference: ThemePreference) {
        val barStyle = when (preference) {
            ThemePreference.System -> SystemBarStyle.auto(
                lightScrim = Color.TRANSPARENT,
                darkScrim = Color.TRANSPARENT,
            )
            ThemePreference.Light -> SystemBarStyle.light(
                scrim = Color.TRANSPARENT,
                darkScrim = Color.TRANSPARENT,
            )
            ThemePreference.Dark -> SystemBarStyle.dark(scrim = Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)

        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val isDark = when (preference) {
            ThemePreference.System -> systemDark
            ThemePreference.Light -> false
            ThemePreference.Dark -> true
        }
        window.decorView.setBackgroundColor(
            if (isDark) DARK_WINDOW_BACKGROUND else LIGHT_WINDOW_BACKGROUND,
        )
    }
}
