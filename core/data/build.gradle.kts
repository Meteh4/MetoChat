@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

plugins {
    alias(libs.plugins.metochat.kmp.library)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            api(projects.core.domain)
            // E2EE boundary (ADR 0048); the message repository seals outgoing content.
            api(projects.core.crypto)
            implementation(projects.core.network)
            // Offline-first storage (PROJECT_RULES §8.8): every list is read from the device database.
            implementation(projects.core.database)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.koin.core)
            implementation(libs.kermit)
            // Widget avatars: a plain Ktor client fetches public profile-photo URLs (ADR 0049).
            // The per-platform engine comes from core:network at runtime.
            implementation(libs.ktor.client.core)
            // Local files of media messages (reading, compressing photos, cache directories).
            implementation(libs.filekit.core)
            // Pure-Kotlin image codecs: imported animated stickers (GIF, animated WebP) are probed
            // and, when over the sticker budget, thinned and re-encoded in common code (ADR 0022).
            implementation(libs.imagekodec.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            // The Android-only recovery bridge is the one platform layer allowed to touch the
            // generated UniFFI callback/object types. commonMain continues to expose only the
            // provider-reader and receive-gate contracts.
            implementation(projects.core.crypto.mlsBindings)
            implementation(libs.mlkit.segmentation.selfie)
            // QR invites: Play services' scanner UI needs no CAMERA permission (ADR 0047).
            implementation(libs.play.services.code.scanner)
            implementation(libs.koin.android)
            // LocationManagerCompat (one-shot location on every API level).
            implementation(libs.androidx.core.ktx)
            // Native "Sign in with Google" through the Android Credential Manager.
            implementation(libs.androidx.credentials)
            implementation(libs.androidx.credentials.playServicesAuth)
            implementation(libs.googleid)
            // Push notifications: Firebase Cloud Messaging, targeted by the Firebase Installation ID.
            implementation(libs.firebase.messaging)
            // Videos trimmed, muted and compressed before they are sent (ADR 0028).
            implementation(libs.androidx.media3.common)
            implementation(libs.androidx.media3.effect)
            implementation(libs.androidx.media3.transformer)
        }
    }
}
