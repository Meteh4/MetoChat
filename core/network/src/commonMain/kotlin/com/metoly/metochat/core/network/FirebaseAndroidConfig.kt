@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network

/**
 * Android Firebase Cloud Messaging configuration (public client identifiers, never secrets).
 *
 * Provided through Koin (see `networkModule`); values come from `local.properties` via
 * [SupabaseBuildConfig] and mirror the `google-services.json` of the Firebase project. When any of
 * them is missing, [isConfigured] is `false` and this installation registers no push target on
 * Android (the setting screen says so instead of pretending notifications work).
 *
 * The app initializes Firebase from these values itself, so a build without the Google Services
 * Gradle plugin (and without `google-services.json`) still works.
 *
 * @property senderId the Firebase project number (`project_number`), the `gcm_defaultSenderId` of FCM.
 */
public class FirebaseAndroidConfig(
    public val appId: String,
    public val projectId: String,
    public val apiKey: String,
    public val senderId: String,
) {
    /** `true` when every value is present, so FCM can be initialized. */
    public val isConfigured: Boolean
        get() = appId.isNotEmpty() && projectId.isNotEmpty() && apiKey.isNotEmpty() && senderId.isNotEmpty()
}

internal fun firebaseAndroidConfigFromBuildConfig(): FirebaseAndroidConfig = FirebaseAndroidConfig(
    appId = SupabaseBuildConfig.FIREBASE_ANDROID_APP_ID.trim(),
    projectId = SupabaseBuildConfig.FIREBASE_PROJECT_ID.trim(),
    apiKey = SupabaseBuildConfig.FIREBASE_API_KEY.trim(),
    senderId = SupabaseBuildConfig.FIREBASE_SENDER_ID.trim(),
)
