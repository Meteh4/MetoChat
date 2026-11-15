@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

plugins {
    alias(libs.plugins.metochat.kmp.library)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            api(projects.core.model)
            api(libs.kotlinx.coroutines.core)
            api(libs.kotlinx.serialization.json)

            // The protocol itself (ECDH P-256, HKDF-SHA256, PBKDF2-SHA256, AES-256-GCM) is not
            // implemented here: cryptography-kotlin delegates every operation to the platform's
            // audited implementation — JDK/Conscrypt on Android and Desktop, CryptoKit and
            // CommonCrypto on iOS (ADR 0048).
            implementation(libs.cryptography.core)
            implementation(libs.cryptography.provider.optimal)
        }
        androidMain.dependencies {
            implementation(projects.core.crypto.mlsBindings)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
