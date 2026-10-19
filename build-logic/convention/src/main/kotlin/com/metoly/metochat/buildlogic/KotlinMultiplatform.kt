@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.buildlogic

import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import org.gradle.api.Action
import org.gradle.api.Project
import org.gradle.api.plugins.ExtensionAware
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/** Applies the shared target matrix (Android, iOS, Desktop JVM) used by every library module. */
internal fun Project.configureKotlinMultiplatform() {
    extensions.configure<KotlinMultiplatformExtension> {
        androidLibrary {
            namespace = derivedNamespace
            compileSdk = libs.version("android-compileSdk").toInt()
            minSdk = libs.version("android-minSdk").toInt()
            compilerOptions {
                jvmTarget.set(JvmTarget.JVM_11)
            }
            withHostTest {
                isIncludeAndroidResources = true
            }
        }

        jvm()
        iosArm64()
        iosSimulatorArm64()

        compilerOptions {
            freeCompilerArgs.add("-Xexpect-actual-classes")
        }

        // kotlin.time.Instant (R-DC-10) and kotlin.uuid.Uuid are used project-wide.
        sourceSets.configureEach {
            languageSettings.optIn("kotlin.time.ExperimentalTime")
            languageSettings.optIn("kotlin.uuid.ExperimentalUuidApi")
        }

        sourceSets.getByName("commonTest").dependencies {
            implementation(libs.library("kotlin-test"))
        }
    }
}

/** Typed access to the `kotlin { android { } }` block contributed by the AGP KMP library plugin. */
internal fun KotlinMultiplatformExtension.androidLibrary(
    configure: Action<KotlinMultiplatformAndroidLibraryTarget>,
) {
    (this as ExtensionAware).extensions.configure("android", configure)
}

internal fun Project.kotlinMultiplatform(configure: KotlinMultiplatformExtension.() -> Unit) {
    extensions.configure<KotlinMultiplatformExtension>(configure)
}
