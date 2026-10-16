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
// classes, split declarations/assignments, `map.put()` calls, and unmutated `var _index` locals;
// rewrite those patterns in generated sources and add file-level suppressions for remaining codegen output.
val kspPutCallRegex = Regex("""^(\s+)([A-Za-z0-9_]+)\.put\(([^,\n]+),\s*([^)\n]+)\)$""", RegexOption.MULTILINE)
val kspSplitAssignRegex = Regex("""^(\s+)val (_[A-Za-z0-9_]+): ([^\n=]+)\n\1\2 = """, RegexOption.MULTILINE)
val kspStmtBlockRegex = Regex("""var _index: Int = 1\b[\s\S]*?_stmt\.close\(\)""")

tasks.matching { it.name.startsWith("ksp") }.configureEach {
    inputs.property("suppressGeneratedIdeWarnings", 8)
    val kspGeneratedRoot = layout.buildDirectory.dir("generated/ksp")
    doLast {
        val suppression =
            "@file:Suppress(\"unused\", \"UnusedSymbol\", \"CanBeVal\", \"RedundantVisibilityModifier\", \"RemoveRedundantQualifierName\", \"RemoveExplicitTypeArguments\", \"JoinDeclarationAndAssignment\", \"ReplacePutWithAssignment\", \"ReplaceGetOrSet\", \"UnnecessaryVariable\", \"RedundantUnitReturnType\", \"LocalVariableName\", \"PropertyName\", \"FunctionName\", \"ClassName\", \"MayBeConstant\")\n"
        val roots = outputs.files.files + listOfNotNull(kspGeneratedRoot.orNull?.asFile)
        roots.filter { it.exists() }.forEach { outputRoot ->
            outputRoot.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { ktFile ->
                    val transformed = ktFile.readText()
                        .replace("com.metoly.metochat.core.database.MetoDatabase", "MetoDatabase")
                        .replace("RoomOpenDelegate.ValidationResult", "ValidationResult")
                        .let { kspPutCallRegex.replace(it, "$1$2[$3] = $4") }
                        .let { kspSplitAssignRegex.replace(it, "$1val $2: $3 = ") }
                        .let { text ->
                            kspStmtBlockRegex.replace(text) { match ->
                                val block = match.value
                                if ("_index++" in block || "_index +=" in block) {
                                    block
                                } else {
                                    block.replaceFirst("var _index: Int = 1", "val _index: Int = 1")
                                }
                            }
                        }
                    if (!transformed.startsWith(suppression)) {
                        val cleaned = transformed.lineSequence()
                            .dropWhile { it.startsWith("@file:Suppress(") }
                            .joinToString("\n")
                        ktFile.writeText(suppression + cleaned)
                    } else {
                        ktFile.writeText(transformed)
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
