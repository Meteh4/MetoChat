@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

plugins {
    alias(libs.plugins.metochat.kmp.compose)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    listOf(iosArm64(), iosSimulatorArm64()).forEach { iosTarget ->
        val rustTarget = if (iosTarget.name == "iosArm64") "aarch64-apple-ios" else "aarch64-apple-ios-sim"
        iosTarget.binaries.framework {
            baseName = "Shared"
            isStatic = true
            // The product must use the same isolated SQLCipher archive as core:data tests;
            // Room's ordinary SQLite must never satisfy the MLS crypto backend's symbols.
            linkerOpts(
                "-L${rootProject.file("core/mls-native/target/$rustTarget/release").absolutePath}",
                "-lmetochat_mls_native_namespaced",
                "-framework", "Security",
            )
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(projects.core.common)
            implementation(projects.core.model)
            implementation(projects.core.domain)
            implementation(projects.core.data)
            implementation(projects.core.designsystem)
            implementation(projects.core.navigation)
            // The foreground notification banner lives here (`core.ui.notification`).
            implementation(projects.core.ui)

            implementation(projects.feature.auth.api)
            implementation(projects.feature.auth.impl)
            implementation(projects.feature.home.api)
            implementation(projects.feature.home.impl)
            implementation(projects.feature.conversations.api)
            implementation(projects.feature.conversations.impl)
            implementation(projects.feature.contacts.api)
            implementation(projects.feature.contacts.impl)
            implementation(projects.feature.groups.api)
            implementation(projects.feature.groups.impl)
            implementation(projects.feature.profile.api)
            implementation(projects.feature.profile.impl)
            implementation(projects.feature.chat.api)
            implementation(projects.feature.chat.impl)

            implementation(libs.androidx.lifecycle.viewmodel)
            implementation(libs.androidx.lifecycle.viewmodelCompose)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            implementation(libs.androidx.lifecycle.viewmodelNavigation3)
            implementation(libs.androidx.navigation3.ui)

            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.koin.core)
            implementation(libs.koin.compose)
            implementation(libs.koin.compose.viewmodel)
            implementation(libs.kermit)
            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor3)
            implementation(libs.filekit.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

compose.resources {
    publicResClass = false
    packageOfResClass = "com.metoly.metochat.shared.generated.resources"
    generateResClass = always
}
