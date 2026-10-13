package com.metoly.metochat.core.ui.permission

import androidx.compose.runtime.Composable

/** Runtime permissions the app asks for, always right before the feature that needs them. */
public enum class AppPermission {
    /** Recording voice messages. */
    Microphone,

    /** Sharing the device's current location. */
    Location,

    /**
     * Reading the photo library (recent photos of the attachment panel). Granted also when the
     * user shares only some photos (Android 14+, iOS limited access).
     */
    PhotoLibrary,

    /**
     * Adding photos and videos to the gallery ("Save" in the media viewer). Only Android 9 and
     * older (storage permission) and iOS (add-only photo access) ask; elsewhere it is granted.
     */
    SaveMedia,

    /**
     * Showing notifications: Android 13+ (`POST_NOTIFICATIONS`) and iOS (alert, badge, sound).
     * Asked from the notification settings, or right after a notification could not be shown.
     * Desktop has no OS notifications: the app announces messages inside its window instead.
     */
    Notifications,
}

/**
 * Returns a function that asks for [permission] (or reports `true` right away when it is already
 * granted, or when the platform needs no runtime prompt). [onResult] receives whether the feature
 * may proceed. Platforms with their own prompt inside the system API (iOS location) report `true`
 * and let that API prompt.
 */
@Composable
public expect fun rememberPermissionRequest(permission: AppPermission, onResult: (granted: Boolean) -> Unit): () -> Unit
