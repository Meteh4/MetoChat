@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import co.touchlab.kermit.Logger
import com.google.firebase.messaging.FirebaseMessaging
import com.metoly.metochat.core.domain.notification.PushMessaging
import com.metoly.metochat.core.model.notification.PushPermission
import com.metoly.metochat.core.model.notification.PushPlatform
import com.metoly.metochat.core.network.FirebaseAndroidConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Android push through Firebase Cloud Messaging, targeted by the **Firebase Installation ID**
 * (ADR 0013). The app registers the installation with `FirebaseMessaging.register()`; FCM answers
 * through `FirebaseMessagingService.onRegistered`, which the app shell forwards to
 * [AndroidPushTargets].
 *
 * Firebase is configured from [FirebaseAndroidConfig] (the values of `google-services.json`), so the
 * build needs neither the Google Services Gradle plugin nor that file; the default app itself is
 * created by [AndroidFirebaseApp], which the app shell calls when a process starts — a push starts
 * one without any screen. Without a complete configuration, [isSupported] is `false`: the settings
 * screen says notifications are unavailable in this build instead of silently doing nothing.
 */
internal class AndroidPushMessaging(
    private val context: Context,
    private val firebase: FirebaseAndroidConfig,
) : PushMessaging {

    private val log = Logger.withTag("AndroidPushMessaging")

    private val permission = MutableStateFlow(currentPermission())

    override val isSupported: Boolean get() = firebase.isConfigured

    override val platform: PushPlatform get() = PushPlatform.Android

    override fun observePermission(): Flow<PushPermission> = permission.asStateFlow()

    override fun observeTarget(): Flow<String?> = AndroidPushTargets.observe(context)

    override suspend fun requestRegistration() {
        // The user may have changed the permission in the system settings meanwhile.
        permission.value = currentPermission()
        // The shell initializes Firebase when the process starts (see [AndroidFirebaseApp]); this
        // only covers a process that somehow ran without it.
        if (!AndroidFirebaseApp.initialize(context, firebase)) return
        val registration = runCatching { FirebaseMessaging.getInstance().register() }
            .getOrElse { error ->
                log.e(error) { "FCM registration could not even be requested." }
                return
            }
        // `register()` only *asks* FCM; the answer arrives asynchronously, and a device without
        // Google Play services (or without a usable network) fails there — as does a project whose
        // service account does not belong to the app's Firebase project. Both used to be silent,
        // leaving "no push ever arrives" without any explanation.
        registration
            .addOnSuccessListener {
                log.i { "FCM accepted the registration; the installation id follows via onRegistered." }
            }
            .addOnFailureListener { error ->
                log.w(error) { "FCM registration failed; this device does not receive notifications." }
            }
    }

    /**
     * Android 13 asks the user (`POST_NOTIFICATIONS`); older versions have no runtime permission, so
     * the app's notification switch in the system settings decides. Both are reported as
     * [PushPermission.Denied], which is what the registration repository acts on.
     */
    private fun currentPermission(): PushPermission {
        val grantedBySystem = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
        return if (grantedBySystem) PushPermission.Granted else PushPermission.Denied
    }
}
