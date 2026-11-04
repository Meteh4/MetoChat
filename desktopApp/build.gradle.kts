@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

import org.gradle.api.tasks.JavaExec
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.security.MessageDigest

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":core:model"))

    implementation(compose.desktop.currentOs)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutinesSwing)
    implementation(libs.kotlinx.serialization.json)

}

tasks.withType<JavaExec>().configureEach {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

// macOS codesign does not expand Xcode's $(AppIdentifierPrefix). Require an explicit,
// team-matched entitlement for the same synchronized Keychain item as the signed iOS app.
// No certificate, Apple credential or archive secret is placed in this repository.
val macTeamId = providers.gradleProperty("meto.appleTeamId")
    .orElse(providers.environmentVariable("METO_APPLE_TEAM_ID"))
val macSigningIdentity = providers.gradleProperty("meto.mac.signingIdentity")
    .orElse(providers.environmentVariable("METO_MAC_SIGNING_IDENTITY"))
val macHistoryEntitlements = layout.buildDirectory.file("generated/mls-history/MetoChat.entitlements")
val generateMacHistoryEntitlements = tasks.register("generateMacHistoryEntitlements") {
    inputs.file(file("MlsHistory.entitlements.plist.in"))
    inputs.property("appleTeamId", macTeamId.orElse(""))
    outputs.file(macHistoryEntitlements)
    doLast {
        val team = macTeamId.orNull
        check(team != null && team.matches(Regex("[A-Z0-9]{10}"))) {
            "A ten-character Apple signing team ID is required for macOS MLS history sharing"
        }
        val output = macHistoryEntitlements.get().asFile
        output.parentFile.mkdirs()
        output.writeText(file("MlsHistory.entitlements.plist.in").readText()
            .replace("@APPLE_TEAM_ID@", team))
    }
}

// A distributable must never silently omit the SQLCipher/JNI pair and leave users with a
// nonfunctional MLS-only chat. Build and audit the matching host artifacts manually first;
// ordinary :desktopApp:run still starts but missing MLS binaries fail closed at runtime.
val verifyDesktopMlsNativePackaging = tasks.register("verifyDesktopMlsNativePackaging") {
    doLast {
        val os = System.getProperty("os.name").lowercase()
        val arch = when (System.getProperty("os.arch").lowercase()) {
            "aarch64", "arm64" -> "arm64"
            "amd64", "x86_64" -> "x64"
            else -> error("Unsupported MLS desktop CPU")
        }
        val (platform, suffix) = when {
            os.startsWith("mac") -> "macos-$arch" to ".dylib"
            os.startsWith("windows") && arch == "x64" -> "windows-$arch" to ".dll"
            os.startsWith("linux") -> "linux-$arch" to ".so"
            else -> error("Unsupported MLS desktop OS")
        }
        val names = if (platform.startsWith("windows"))
            listOf("metochat_mls_native$suffix", "metochat_mls_jni$suffix") else
            listOf("libmetochat_mls_native$suffix", "libmetochat_mls_jni$suffix")
        val directory = rootProject.file("core/data/src/jvmMain/resources/metochat/mls-native/$platform")
        val manifest = directory.resolve("sha256.txt")
        check(manifest.isFile && names.all { directory.resolve(it).isFile }) {
            "Missing MLS desktop SQLCipher/JNI resources; run scripts/build-desktop-mls-native.sh " +
                "(or .ps1 on Windows) before packaging. No plaintext fallback is permitted."
        }
        val entries = manifest.readLines().filter { it.isNotBlank() }.associate { line ->
            val parts = line.trim().split(Regex("\\s+"))
            check(parts.size == 2 && parts[0].matches(Regex("[0-9a-f]{64}")) &&
                parts[1] in names) { "Invalid MLS desktop artifact manifest" }
            parts[1] to parts[0]
        }
        check(entries.size == 2 && entries.keys == names.toSet()) { "Incomplete MLS native manifest" }
        names.forEach { name ->
            val digest = MessageDigest.getInstance("SHA-256")
            directory.resolve(name).inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            check(digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == entries[name]) {
                "MLS desktop native artifact hash mismatch"
            }
        }
    }
}
tasks.matching { task ->
    task.name == "createDistributable" || task.name == "createReleaseDistributable" ||
        (task.name.startsWith("package") && listOf("Dmg", "Msi", "Deb").any { task.name.endsWith(it) })
}.configureEach {
    dependsOn(verifyDesktopMlsNativePackaging)
    if (System.getProperty("os.name").lowercase().startsWith("mac")) {
        dependsOn(generateMacHistoryEntitlements)
    }
}

compose.desktop {
    application {
        mainClass = "com.metoly.metochat.MainKt"
        jvmArgs += "--enable-native-access=ALL-UNNAMED"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "com.metoly.metochat"
            packageVersion = "1.0.0"
            macOS {
                bundleID = "com.metoly.metochat"
                entitlementsFile.set(macHistoryEntitlements)
                signing {
                    sign.set(true)
                    identity.set(macSigningIdentity)
                }
            }
        }
    }
}