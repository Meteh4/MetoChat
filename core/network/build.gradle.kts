@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

import com.codingfeline.buildkonfig.compiler.FieldSpec.Type.STRING
import java.nio.ByteBuffer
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

/**
 * Conservative configuration guard, not JWT signature verification. The backend still validates
 * credentials. Empty configuration remains allowed for local builds without Supabase configured.
 * Legacy tokens require an HS256-shaped header, 32-byte signature and an unescaped, flat
 * payload with a unique `role: anon`. Shape checks do not authenticate the signature.
 * Unsupported but otherwise valid JWTs fail closed; use the project's publishable key instead.
 */
fun isSupportedClientKey(key: String): Boolean {
    if (key.isEmpty()) return true
    if (key.length > 16384) return false
    if (Regex("sb_publishable_[A-Za-z0-9_-]+").matches(key)) return true

    val parts = key.split('.')
    if (parts.size != 3 || parts.any { !Regex("[A-Za-z0-9_-]+").matches(it) }) return false
    val decoded = try {
        val decoder = Base64.getUrlDecoder()
        val header = decoder.decode(parts[0])
        val payload = decoder.decode(parts[1])
        val signature = decoder.decode(parts[2])
        if (header.size > 4096 || payload.size > 8192 || signature.size != 32) return false
        listOf(header, payload).map {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(it)).toString()
        }
    } catch (_: Exception) {
        return false
    }
    val header = parseFlatJwtObject(decoded[0]) ?: return false
    val payload = parseFlatJwtObject(decoded[1]) ?: return false
    // The server, not this shape check, verifies the JWT signature.
    return header["alg"] == "\"HS256\"" &&
        (header["typ"] == null || header["typ"] == "\"JWT\"") &&
        payload["role"] == "\"anon\""
}

/** Reject escapes, nested objects and duplicate claims rather than guessing their meaning. */
fun parseFlatJwtObject(json: String): Map<String, String>? {
    val field = Regex("""[ \t\r\n]*"([^"\\\u0000-\u001F]+)"[ \t\r\n]*:[ \t\r\n]*("[^"\\\u0000-\u001F]*"|-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?|true|false|null)[ \t\r\n]*""")
    var pos = 0
    fun skipWhitespace() {
        while (pos < json.length && json[pos] in " \t\r\n") pos++
    }
    skipWhitespace()
    if (pos >= json.length || json[pos++] != '{') return null
    skipWhitespace()
    val fields = mutableMapOf<String, String>()
    if (pos < json.length && json[pos] == '}') return null
    while (true) {
        val match = field.find(json, pos) ?: return null
        if (match.range.first != pos) return null
        val name = match.groupValues[1]
        if (fields.put(name, match.groupValues[2]) != null) return null
        pos = match.range.last + 1
        if (pos >= json.length) return null
        when (json[pos++]) {
            ',' -> continue
            '}' -> break
            else -> return null
        }
    }
    skipWhitespace()
    return if (pos == json.length) fields else null
}

// Owner-run only; invented strings only. This is not JWT authentication or artifact inspection.
tasks.register("verifySyntheticSupabaseKeyGuard") {
    doLast {
        fun encode(value: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(value)
        fun token(payload: String, header: String = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}", signature: ByteArray = ByteArray(32)): String =
            encode(header.toByteArray(Charsets.UTF_8)) + "." +
                encode(payload.toByteArray(Charsets.UTF_8)) + "." + encode(signature)
        val cases = listOf(
            Triple("missing configuration", "", true),
            Triple("publishable", "sb_publishable_synthetic", true),
            Triple("legacy anon", token("{\"role\":\"anon\",\"iss\":\"supabase\"}"), true),
            Triple("legacy anon whitespace", token("{ \n \"role\" \t: \"anon\" }"), true),
            Triple("secret prefix", "sb_secret_synthetic", false),
            Triple("service role whitespace", token("{\"role\"\n:\t\"service_role\"}"), false),
            Triple("escaped service role", token("{\"role\":\"service_\\u0072ole\"}"), false),
            Triple("escaped role field", token("{\"ro\\u006ce\":\"service_role\"}"), false),
            Triple("duplicate role", token("{\"role\":\"anon\",\"role\":\"service_role\"}"), false),
            Triple("nested JSON", token("{\"role\":\"anon\",\"nested\":{}}"), false),
            Triple("invalid JSON", token("{\"role\":\"anon\",}"), false),
            Triple("malformed JWT", "e30.!.c2ln", false),
            Triple("empty header", token("{\"role\":\"anon\"}", "{}"), false),
            Triple("duplicate header", token("{\"role\":\"anon\"}", "{\"alg\":\"HS256\",\"alg\":\"none\"}"), false),
            Triple("unsupported algorithm", token("{\"role\":\"anon\"}", "{\"alg\":\"none\"}"), false),
            Triple("short signature", token("{\"role\":\"anon\"}", signature = ByteArray(4)), false),
            Triple("unknown key", "unknown_synthetic", false),
        )
        cases.forEach { (label, value, expected) ->
            check(isSupportedClientKey(value) == expected) { "Synthetic key guard case failed: $label" }
        }
        println("Synthetic Supabase key guard cases: PASS (${cases.size})")
    }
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

check(isSupportedClientKey(supabasePublishableKey)) {
    "SUPABASE_PUBLISHABLE_KEY has a secret, malformed or unsupported format. Use the publishable key instead: " +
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
