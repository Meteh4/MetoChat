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
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.koin.core)
            // Platform directory for the database file (Android, iOS and Desktop).
            implementation(libs.filekit.core)
        }
    }
}

room3 {
    // Exported schemas are committed: they document every version and back migration tests.
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    // Room's code generator runs once per target (KSP2).
    listOf("kspAndroid", "kspJvm", "kspIosArm64", "kspIosSimulatorArm64").forEach { configuration ->
        add(configuration, libs.androidx.room3.compiler)
    }
}

// Room's KSP codegen emits explicit `public`/`protected` modifiers inside `internal` `_Impl`
// classes, split declarations/assignments, `map.put()` calls, and fully-qualified type names,
// which IntelliJ inspections flag when scanning `build/generated/ksp/`.
tasks.matching { it.name.startsWith("ksp") }.configureEach {
    inputs.property("suppressGeneratedIdeWarnings", 6)
    val kspGeneratedRoot = layout.buildDirectory.dir("generated/ksp")
    doLast {
        val suppression =
            "@file:Suppress(\"unused\", \"UnusedSymbol\", \"CanBeVal\", \"RedundantVisibilityModifier\", \"RemoveRedundantQualifierName\", \"RemoveExplicitTypeArguments\", \"JoinDeclarationAndAssignment\", \"ReplacePutWithAssignment\", \"ReplaceGetOrSet\", \"UnnecessaryVariable\", \"RedundantUnitReturnType\", \"LocalVariableName\", \"PropertyName\", \"FunctionName\", \"ClassName\", \"MayBeConstant\")\n"
        val roots = outputs.files.files + listOfNotNull(kspGeneratedRoot.orNull?.asFile)
        roots.filter { it.exists() }.forEach { outputRoot ->
            outputRoot.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { ktFile ->
                    val content = ktFile.readText()
                    if (!content.startsWith(suppression)) {
                        val cleaned = content.lineSequence()
                            .dropWhile { it.startsWith("@file:Suppress(") }
                            .joinToString("\n")
                        ktFile.writeText(suppression + cleaned)
                    }
                }
        }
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
