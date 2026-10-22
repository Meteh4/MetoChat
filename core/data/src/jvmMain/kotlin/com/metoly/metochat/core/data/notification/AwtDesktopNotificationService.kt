@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.domain.notification.DesktopNotification
import com.metoly.metochat.core.domain.notification.DesktopNotificationService
import java.awt.Color
import java.awt.Frame
import java.awt.Image
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.Window
import java.awt.image.BufferedImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 * Desktop (JVM) [DesktopNotificationService], built on the JDK's own [SystemTray] and [TrayIcon].
 *
 * No extra dependency is needed: the tray icon is also the app's presence in the desktop's
 * notification area, and [TrayIcon.displayMessage] posts the native OS notification. The system
 * decides how that notification looks (a banner on Windows, a notification on macOS and on the
 * GNOME/KDE shells) and keeps it in its own notification centre, so it reaches the user while the
 * window is in the background — which is exactly the case the in-app banner cannot cover.
 *
 * A tap on the notification (or on the tray icon) raises the window and leaves the deep link of the
 * message for the shell to open ([takePendingDeepLink]), so the tap lands in the chat with the
 * app's own back stack behind it, like a push notification does (R-NAV-13).
 *
 * A desktop without a notification area (a headless session, a bare window manager) throws when the
 * tray icon is added; that is logged and the notification is skipped, because the announcement
 * already reached the app and the banner is still there when the window comes back.
 */
internal class AwtDesktopNotificationService : DesktopNotificationService {

    private val log = Logger.withTag("DesktopNotification")

    override val pendingDeepLink: MutableStateFlow<String?> = MutableStateFlow(null)

    /**
     * The notification a tap belongs to; the tray delivers taps, not notification handles.
     *
     * A tap consumes it, so tapping the tray icon later to bring the window forward does not open a
     * chat the user read long ago. A newer notification replaces an older one, the same way banners
     * replace each other, so a tap always belongs to the newest message.
     */
    private var lastShown: DesktopNotification? = null

    private val trayIcon: TrayIcon by lazy {
        TrayIcon(trayIconImage(), APP_NAME).apply {
            isImageAutoSize = true
            // Both a tap on the notification and a tap on the tray icon arrive here.
            addActionListener {
                val tapped = lastShown
                lastShown = null
                tapped?.deepLink?.let { link -> pendingDeepLink.value = link }
                raiseWindow()
            }
        }
    }

    override suspend fun show(notification: DesktopNotification) {
        lastShown = notification
        withContext(Dispatchers.IO) {
            try {
                val tray = SystemTray.getSystemTray()
                if (trayIcon !in tray.trayIcons) tray.add(trayIcon)
                trayIcon.displayMessage(notification.title, notification.body, TrayIcon.MessageType.NONE)
                log.d { "Showed a desktop notification for ${notification.conversationId}." }
            } catch (error: Exception) {
                // AWT throws HeadlessException / UnsupportedOperationException without a tray area.
                log.w(error) { "Could not show a desktop notification: this desktop has no notification area." }
            }
        }
    }

    override fun takePendingDeepLink(): String? = pendingDeepLink.value.also { pendingDeepLink.value = null }

    /** Brings the app forward: the user asked for it by tapping the notification. */
    private fun raiseWindow() {
        Window.getWindows()
            .filterIsInstance<Frame>()
            .firstOrNull()
            ?.let { frame ->
                if (!frame.isVisible) frame.isVisible = true
                frame.extendedState = frame.extendedState and Frame.ICONIFIED.inv()
                frame.toFront()
            }
    }

    /**
     * The tray icon, drawn in code: a small rounded mark in the app's accent colour, so the feature
     * needs no image asset in every distribution (dmg, msi, deb).
     */
    private fun trayIconImage(): Image = BufferedImage(ICON_SIZE, ICON_SIZE, BufferedImage.TYPE_INT_ARGB).apply {
        val graphics = createGraphics()
        graphics.color = ACCENT
        graphics.fillRoundRect(1, 1, ICON_SIZE - 2, ICON_SIZE - 2, 5, 5)
        graphics.color = Color.WHITE
        graphics.fillOval(ICON_SIZE / 4, ICON_SIZE / 4, ICON_SIZE / 2, ICON_SIZE / 2)
        graphics.dispose()
    }

    private companion object {
        const val APP_NAME: String = "MetoChat"
        const val ICON_SIZE: Int = 16

        /** The brand accent, matching the in-app surfaces. */
        val ACCENT: Color = Color(0x4C56AF)
    }
}
