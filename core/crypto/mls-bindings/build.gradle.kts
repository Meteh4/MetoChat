@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

plugins {
    alias(libs.plugins.metochat.kmp.library)
}

kotlin {
    sourceSets {
        androidMain {
            // Keep upstream-generated UniFFI helpers in an isolated module without core:crypto's
            // strict explicitApi() mode; do not rewrite the generated declarations.
            kotlin.srcDir(rootProject.file("native/mls-core/bindings/kotlin"))
            dependencies {
                // The AAR carries JNA's Android jnidispatch binaries for AGP packaging.
                api("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar")
            }
        }
    }
}
