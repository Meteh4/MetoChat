@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

import com.codingfeline.buildkonfig.compiler.FieldSpec.Type.STRING
import java.util.Base64
import java.util.Properties

plugins {
    alias(libs.plugins.metochat.kmp.library)
    alias(libs.plugins.buildkonfig)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            api(projects.core.domain)
            // E2EE boundary (ADR 0048); bound once in NetworkModule.
            implementation(projects.core.crypto)
            implementation(libs.ktor.client.core)
            api(libs.supabase.auth)
            api(libs.supabase.postgrest)
            api(libs.supabase.realtime)
            api(libs.supabase.storage)
            implementation(libs.koin.core)
            implementation(libs.kermit)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        jvmMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
    }
}

// Supabase credentials are read from `local.properties` (git-ignored) or environment variables (CI).
// Only the publishable (anon) key may ever be used in the client. NEVER the service_role / secret key.
val localProperties = Properties().apply {
    providers.fileContents(rootProject.layout.projectDirectory.file("local.properties"))
        .asText
        .orNull
        ?.let { load(it.reader()) }
}

/** `KEY=value`, `KEY="value"` and `KEY='value'` are all accepted. */
fun String.cleanValue(): String = trim().removeSurrounding("\"").removeSurrounding("'").trim()

fun secret(name: String): String =
    localProperties.getProperty(name)?.cleanValue()?.takeIf { it.isNotEmpty() }
        ?: providers.environmentVariable(name).orNull?.cleanValue()?.takeIf { it.isNotEmpty() }
        ?: ""

/** Accepts the project URL in any common form, e.g. with a trailing `/` or `/rest/v1` copied from the dashboard. */
fun normalizeSupabaseUrl(url: String): String {
    var result = url.trimEnd('/')
    listOf("/rest/v1", "/auth/v1", "/storage/v1", "/realtime/v1", "/functions/v1").forEach { suffix ->
        result = result.removeSuffix(suffix).trimEnd('/')
    }
    return result
}

/** True for `sb_secret_...` keys and legacy JWT keys whose role is `service_role`. */
fun isSecretKey(key: String): Boolean {
    if (key.startsWith("sb_secret_")) return true
    val payload = key.split('.').getOrNull(1) ?: return false
    val json = runCatching { String(Base64.getUrlDecoder().decode(payload)) }.getOrNull() ?: return false
    return json.replace(" ", "").contains("\"role\":\"service_role\"")
}

val supabaseUrl = normalizeSupabaseUrl(secret("SUPABASE_URL"))
val supabasePublishableKey = secret("SUPABASE_PUBLISHABLE_KEY")

// Firebase Android configuration (FCM). Public client identifiers, not secrets; empty = Android push
// stays disabled and the app registers no device (iOS uses APNs and needs nothing here).
// Firebase console > Project settings > Your apps > Android app > google-services.json holds these.
val firebaseAppId = secret("FIREBASE_ANDROID_APP_ID")
val firebaseProjectId = secret("FIREBASE_PROJECT_ID")
val firebaseApiKey = secret("FIREBASE_API_KEY")
val firebaseSenderId = secret("FIREBASE_SENDER_ID")
// Half a configuration registers no device at all, so the build names the values that are missing
// instead of leaving the developer to guess which of the four did not land.
val firebaseValues = mapOf(
    "FIREBASE_ANDROID_APP_ID" to firebaseAppId,
    "FIREBASE_PROJECT_ID" to firebaseProjectId,
    "FIREBASE_API_KEY" to firebaseApiKey,
    "FIREBASE_SENDER_ID" to firebaseSenderId,
)
val missingFirebaseValues = firebaseValues.filterValues { it.isEmpty() }.keys
if (missingFirebaseValues.size in 1 until firebaseValues.size) {
    logger.warn(
        "w: Android push is half configured: ${missingFirebaseValues.joinToString()} " +
            (if (missingFirebaseValues.size == 1) "is" else "are") +
            " empty. Set all four values from google-services.json (see local.properties.example); " +
            "without them Android devices are not registered for notifications.",
    )
}

// OAuth client IDs are public identifiers (not secrets). Empty value = native Google sign-in disabled,
// the app falls back to the browser OAuth flow. Must be the *Web application* client ID: Android's
// Credential Manager uses it as `serverClientId`, so it becomes the ID token audience Supabase checks.
val googleWebClientId = secret("GOOGLE_WEB_CLIENT_ID")
check(googleWebClientId.isEmpty() || googleWebClientId.endsWith(".apps.googleusercontent.com")) {
    "GOOGLE_WEB_CLIENT_ID must look like 1234567890-abc.apps.googleusercontent.com " +
        "(Google Cloud Console > APIs & Services > Credentials > OAuth 2.0 Client IDs > Web application)."
}

check(!isSecretKey(supabasePublishableKey)) {
    "SUPABASE_PUBLISHABLE_KEY contains a secret / service_role key. Use the publishable (anon) key instead: " +
        "Supabase Dashboard > Project Settings > API Keys."
}
if (supabaseUrl.isEmpty() || supabasePublishableKey.isEmpty()) {
    val missing = listOfNotNull(
        "SUPABASE_URL".takeIf { supabaseUrl.isEmpty() },
        "SUPABASE_PUBLISHABLE_KEY".takeIf { supabasePublishableKey.isEmpty() },
    )
    logger.warn(
        "w: Supabase credentials missing: ${missing.joinToString()}. Add them to local.properties " +
            "(see local.properties.example). The app will start, but every auth request will fail.",
    )
}

buildkonfig {
    packageName = "com.metoly.metochat.core.network"
    objectName = "SupabaseBuildConfig"

    defaultConfigs {
        buildConfigField(STRING, "SUPABASE_URL", supabaseUrl, const = true)
        buildConfigField(STRING, "SUPABASE_PUBLISHABLE_KEY", supabasePublishableKey, const = true)
        buildConfigField(STRING, "GOOGLE_WEB_CLIENT_ID", googleWebClientId, const = true)
        buildConfigField(STRING, "FIREBASE_ANDROID_APP_ID", firebaseAppId, const = true)
        buildConfigField(STRING, "FIREBASE_PROJECT_ID", firebaseProjectId, const = true)
        buildConfigField(STRING, "FIREBASE_API_KEY", firebaseApiKey, const = true)
        buildConfigField(STRING, "FIREBASE_SENDER_ID", firebaseSenderId, const = true)
    }
}
