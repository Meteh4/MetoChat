@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

plugins {
    alias(libs.plugins.metochat.kmp.library)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidxRoom3)
    idea
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            // DAOs and entities are part of this module's API (used by core:data).
            api(libs.androidx.room3.runtime)
            implementation(libs.androidx.sqlite.bundled)
            // Room's Callback exposes the common SQLiteConnection; the async extension is the
            // portable way to execute per-connection PRAGMA statements on every KMP target.
            implementation(libs.androidx.sqlite.async)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.koin.core)
            // The schema probe logs why the file did not open (P01-037); a corrupt database should leave a trace before any screen exists.
            implementation(libs.kermit)
            // Platform directory for the database file (Android, iOS and Desktop).
            implementation(libs.filekit.core)
        }
        commonTest.dependencies {
            // Room's `Migration.migrate` is suspend; the migration tests drive it directly.
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

room3 {
    // Exported schemas are committed: they document every version and back migration tests. The
    // directory is populated by the first build that runs Room's processor (see schemas/README.md);
    // `MetoDatabaseMigrationTest` guards the chain until those files are in place.
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    // Room's code generator runs once per target (KSP2).
    listOf("kspAndroid", "kspJvm", "kspIosArm64", "kspIosSimulatorArm64").forEach { configuration ->
        add(configuration, libs.androidx.room3.compiler)
    }
}

idea {
    module {
        generatedSourceDirs.addAll(
            listOf(
                file("build/generated/ksp/android/androidMain/kotlin"),
                file("build/generated/ksp/jvm/jvmMain/kotlin"),
                file("build/generated/ksp/iosArm64/iosArm64Main/kotlin"),
                file("build/generated/ksp/iosSimulatorArm64/iosSimulatorArm64Main/kotlin"),
            ),
        )
    }
}
