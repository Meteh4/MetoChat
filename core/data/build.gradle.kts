@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import org.gradle.api.plugins.ExtensionAware
import org.gradle.api.tasks.Exec
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import org.jetbrains.kotlin.gradle.plugin.mpp.TestExecutable

plugins {
    alias(libs.plugins.metochat.kmp.library)
    alias(libs.plugins.kotlinSerialization)
}

// The disposable simulator test app must carry Keychain entitlements in its Mach-O, not
// its ad-hoc code signature. Only the debug TEST executable gets these linker sections;
// production frameworks and device binaries keep their existing signing/configuration.
val iosMlsTestEntitlements = rootProject.file("scripts/ios-mls-signed-tests.entitlements")
val iosMlsTestEncoder = rootProject.file("scripts/ios_mls_simulator_entitlements.py")
val iosMlsTestDer = layout.buildDirectory.file("ios-mls-signed-tests/MetoChatMlsTests.entitlements.der")
val generateIosMlsTestDer = tasks.register<Exec>("generateIosMlsTestDer") {
    inputs.file(iosMlsTestEntitlements)
    inputs.file(iosMlsTestEncoder)
    outputs.file(iosMlsTestDer)
    commandLine("python3", iosMlsTestEncoder.absolutePath, "write",
        iosMlsTestEntitlements.absolutePath, iosMlsTestDer.get().asFile.absolutePath)
}
tasks.matching { it.name == "linkDebugTestIosSimulatorArm64" }.configureEach {
    dependsOn(generateIosMlsTestDer)
    inputs.file(iosMlsTestEntitlements)
    inputs.file(iosMlsTestDer)
}

kotlin {
    explicitApi()

    // Only core:data runs the MLS Android Keystore + JNI smoke tests on a real device.
    (this as ExtensionAware).extensions.configure<KotlinMultiplatformAndroidLibraryTarget>("android") {
        withDeviceTest { instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    }

    // Both Apple targets use the same SQLCipher-only C ABI as Android. The iOS archive's
    // sqlite3_* symbols are namespaced so they cannot bind to Room's ordinary SQLite.
    // Archives are built manually before linking; no plaintext fallback is linked.
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        val rustTarget = if (target.name == "iosArm64") "aarch64-apple-ios" else "aarch64-apple-ios-sim"
        val archive = rootProject.file(
            "core/mls-native/target/$rustTarget/release/libmetochat_mls_native_namespaced.a",
        )
        target.compilations.getByName("main").cinterops.create("metochatMls") {
            defFile(project.file("src/nativeInterop/cinterop/metochatMls.def"))
            includeDirs(rootProject.file("core/mls-native/include"))
            linkerOpts(
                "-L${archive.parentFile.absolutePath}",
                "-lmetochat_mls_native_namespaced", "-framework", "Security",
            )
        }
        // C interop resolves declarations, but its linkerOpts are not automatically carried
        // into this module's standalone Kotlin/Native test executable. Link the actual archive
        // to that binary too; an absent/mismatched simulator archive must fail the build.
        target.binaries.all {
            linkerOpts(archive.absolutePath, "-framework", "Security")
        }
        if (target.name == "iosSimulatorArm64") {
            target.binaries.withType<TestExecutable>().configureEach {
                if (buildType == NativeBuildType.DEBUG) {
                    // Kotlin/Native sends linkerOpts directly to Apple's ld, not through clang:
                    // -Xlinker is invalid here. Never add these test-only sections to a product
                    // framework or device binary.
                    linkerOpts(
                        "-sectcreate", "__TEXT", "__entitlements", iosMlsTestEntitlements.absolutePath,
                        "-sectcreate", "__TEXT", "__ents_der", iosMlsTestDer.get().asFile.absolutePath,
                    )
                }
            }
        }
    }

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
        val androidDeviceTest by getting {
            dependencies {
                implementation(libs.androidx.test.runner)
                implementation(libs.androidx.test.ext.junit)
                implementation(libs.kotlinx.coroutines.test)
            }
        }
        androidMain.dependencies {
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
