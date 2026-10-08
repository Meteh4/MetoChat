plugins {
    alias(libs.plugins.metochat.kmp.library)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            api(projects.core.domain)
            implementation(projects.core.network)
            implementation(libs.koin.core)
            implementation(libs.kermit)
            // Local files of media messages (reading, compressing photos, cache directories).
            implementation(libs.filekit.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            implementation(libs.koin.android)
            // LocationManagerCompat (one-shot location on every API level).
            implementation(libs.androidx.core.ktx)
            // Native "Sign in with Google" through the Android Credential Manager.
            implementation(libs.androidx.credentials)
            implementation(libs.androidx.credentials.playServicesAuth)
            implementation(libs.googleid)
        }
    }
}
