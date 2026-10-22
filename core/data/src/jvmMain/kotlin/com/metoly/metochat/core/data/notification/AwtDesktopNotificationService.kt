@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.domain.notification.DesktopNotification
import com.metoly.metochat.core.domain.notification.DesktopNotificationService
import com.metoly.metochat.core.model.notification.DesktopTrayLabels
import java.awt.AWTException
import java.awt.Color
import java.awt.EventQueue
import java.awt.Frame
import java.awt.Image
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.Window
import java.awt.image.BufferedImage
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine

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
 * Every AWT call runs on the event dispatch thread ([onEventDispatchThread]): the tray is an AWT
 * peer, and adding an icon to it from an arbitrary thread can block or misbehave on X11. AWT also
 * throws when there is no notification area at all (a headless session, a bare window manager, a
 * GNOME without the tray extension); that is logged and the notification is skipped, because the
 * announcement already reached the app and the banner is still there when the window comes back.
 */
internal class AwtDesktopNotificationService : DesktopNotificationService {

    private val log = Logger.withTag("DesktopNotification")

    override val pendingDeepLink: MutableStateFlow<String?> = MutableStateFlow(null)

    /**
     * The announcement a click belongs to; AWT reports the click, not which notification it came
     * from.
     *
     * A click consumes it, so clicking the tray icon later to bring the window forward does not open
     * a chat the user read long ago, and a newer announcement replaces an older one the way banners
     * replace each other. Written and read on the event dispatch thread only.
     */
    private var lastShown: DesktopNotification? = null

    /** Handed in by the shell; read on the event dispatch thread when a menu entry is chosen. */
    @Volatile
    private var labels: DesktopTrayLabels = DesktopTrayLabels(open = "Open", quit = "Quit")

    @Volatile
    private var onQuit: () -> Unit = {}

    /** `true` once the icon exists, so a late [configureTray] can still relabel its menu. */
    @Volatile
    private var isTrayIconCreated: Boolean = false

    private val trayIcon: TrayIcon by lazy {
        TrayIcon(trayIconImage(), APP_NAME).apply {
            isImageAutoSize = true
            // Both a click on the notification and a click on the tray icon arrive here.
            addActionListener {
                val clicked = lastShown
                lastShown = null
                clicked?.deepLink?.let { link -> pendingDeepLink.value = link }
                raiseWindow()
            }
            popupMenu = trayMenu()
            isTrayIconCreated = true
        }
    }

    /**
     * The words arrive from the shell (compose resources live in the UI layer) and the quit action
     * from the window owner. If the icon already exists, its menu is rebuilt with the new words on
     * the event dispatch thread.
     */
    override fun configureTray(labels: DesktopTrayLabels, onQuit: () -> Unit) {
        this.labels = labels
        this.onQuit = onQuit
        if (!isTrayIconCreated) return
        EventQueue.invokeLater { trayIcon.popupMenu = trayMenu() }
    }

    /** The right-click menu: the two entries a user expects of an application that sits in the tray. */
    private fun trayMenu(): PopupMenu = PopupMenu().apply {
        add(MenuItem(labels.open).apply { addActionListener { raiseWindow() } })
        addSeparator()
        add(MenuItem(labels.quit).apply { addActionListener { onQuit() } })
    }

    override suspend fun show(notification: DesktopNotification) {
        if (!SystemTray.isSupported()) {
            log.w { "No system tray on this desktop; the announcement stays in the chat list." }
            return
        }
        try {
            onEventDispatchThread {
                val tray = SystemTray.getSystemTray()
                if (trayIcon !in tray.trayIcons) tray.add(trayIcon)
                trayIcon.displayMessage(notification.title, notification.body, TrayIcon.MessageType.NONE)
                // Only a notification the system accepted owns the next click.
                lastShown = notification
            }
            log.d { "Showed a desktop notification for ${notification.conversationId}." }
        } catch (error: AWTException) {
            log.w(error) { "Could not show a desktop notification: the system tray rejected the icon." }
        } catch (error: RuntimeException) {
            // HeadlessException, or UnsupportedOperationException on a desktop without a tray.
            log.w(error) { "Could not show a desktop notification: this desktop has no notification area." }
        }
    }

    override fun takePendingDeepLink(): String? = pendingDeepLink.value.also { pendingDeepLink.value = null }

    /** Brings the app forward: the user asked for it by clicking the notification. */
    private fun raiseWindow() {
        Window.getWindows()
            .filterIsInstance<Frame>()
            .firstOrNull { frame -> frame.isShowing }
            ?.let { frame ->
                frame.extendedState = frame.extendedState and Frame.ICONIFIED.inv()
                frame.toFront()
                frame.requestFocus()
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

        /**
         * Runs [block] on the AWT event dispatch thread and resumes when it is done. The exception a
         * peer throws is handed back to the caller, which is the only place that can decide what a
         * missing notification area means.
         */
        suspend fun onEventDispatchThread(block: () -> Unit): Unit = suspendCancellableCoroutine { continuation ->
            EventQueue.invokeLater {
                try {
                    block()
                    continuation.resume(Unit)
                } catch (error: Exception) {
                    // Any failure of the peer belongs to the caller, not to the event thread.
                    continuation.resumeWithException(error)
                }
            }
        }
    }
}
