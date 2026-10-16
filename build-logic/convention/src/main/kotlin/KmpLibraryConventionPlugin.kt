import com.metoly.metochat.buildlogic.applyPlugin
import com.metoly.metochat.buildlogic.configureKotlinMultiplatform
import org.gradle.api.Action
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.file.Directory
import org.gradle.api.provider.Provider

/**
 * Base convention for every Kotlin Multiplatform library module.
 * Targets: Android, iosArm64, iosSimulatorArm64, Desktop (JVM).
 */
@Suppress("unused")
class KmpLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            applyPlugin("kotlinMultiplatform")
            applyPlugin("androidMultiplatformLibrary")
            configureKotlinMultiplatform()

            val kspGeneratedRoot = layout.buildDirectory.dir("generated/ksp")
            tasks.matching { it.name.startsWith("ksp") }.configureEach {
                inputs.property("suppressGeneratedIdeWarnings", 12)
                doLast(PostProcessKspGeneratedSourcesAction(kspGeneratedRoot))
            }
        }
    }
}

/**
 * Rewrites KSP-generated Kotlin files (such as Room `_Impl` classes) to clean up redundant
 * qualifiers, double-underscore private property names, split declarations/assignments, `map.put()`
 * calls, negated `.equals()` calls, unnamed boolean arguments on `performSuspending`, and unmutated
 * `var _index` locals, and ensures a single file-level `@file:Suppress(...)` annotation is present.
 *
 * Implemented as a standalone [Action] class so Gradle's configuration cache never serializes a
 * script or plugin receiver.
 */
private class PostProcessKspGeneratedSourcesAction(
    private val kspGeneratedRoot: Provider<Directory>,
) : Action<Task> {
    override fun execute(task: Task) {
        val doubleUnderscoreRegex = Regex("""\b__([A-Za-z0-9]+)\b""")
        val negatedEqualsRegex = Regex("""!(_[A-Za-z0-9_]+)\.equals\((_[A-Za-z0-9_]+)\)""")
        val putCallRegex = Regex("""^(\s+)([A-Za-z0-9_]+)\.put\(([^,\n]+),\s*([^)\n]+)\)$""", RegexOption.MULTILINE)
        val splitAssignRegex = Regex("""^(\s+)val (_[A-Za-z0-9_]+): ([^\n=]+)\n\1\2 = """, RegexOption.MULTILINE)
        val performSuspendingRegex = Regex("""performSuspending\(_+db,\s*(true|false),\s*(true|false)\)""")
        val stmtBlockRegex = Regex("""var _index: Int = 1\b[\s\S]*?_stmt\.close\(\)""")
        val existingSuppressRegex = Regex("""@file:Suppress\([\s\S]*?\)[ \t]*\r?\n*""")
        val suppression =
            "@file:Suppress(\"unused\", \"UnusedSymbol\", \"CanBeVal\", \"BooleanLiteralArgument\", \"RedundantVisibilityModifier\", \"RemoveRedundantQualifierName\", \"RemoveExplicitTypeArguments\", \"JoinDeclarationAndAssignment\", \"ReplacePutWithAssignment\", \"ReplaceGetOrSet\", \"ReplaceCallWithBinaryOperator\", \"UnnecessaryVariable\", \"RedundantUnitReturnType\", \"RedundantSamConstructor\", \"RedundantLambdaArrow\", \"LocalVariableName\", \"PropertyName\", \"FunctionName\", \"ClassName\", \"ConstPropertyName\", \"PrivatePropertyName\", \"MayBeConstant\", \"ArrayInDataClass\", \"UnusedReceiverParameter\")\n"

        val roots = task.outputs.files.files + listOfNotNull(kspGeneratedRoot.orNull?.asFile)
        roots.filter { it.exists() }.forEach { outputRoot ->
            outputRoot.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { ktFile ->
                    val transformed = ktFile.readText()
                        .replace("com.metoly.metochat.core.database.MetoDatabase", "MetoDatabase")
                        .replace("RoomOpenDelegate.ValidationResult", "ValidationResult")
                        .replace(
                            "val _autoMigrations: MutableList<Migration> = mutableListOf()",
                            "val _autoMigrations: MutableList<Migration> = ArrayList(autoMigrationSpecs.size)",
                        )
                        .let { doubleUnderscoreRegex.replace(it, "_$1") }
                        .let { negatedEqualsRegex.replace(it, "$1 != $2") }
                        .let { performSuspendingRegex.replace(it, "performSuspending(_db, isReadOnly = $1, inTransaction = $2)") }
                        .let { putCallRegex.replace(it, "$1$2[$3] = $4") }
                        .let { splitAssignRegex.replace(it, "$1val $2: $3 = ") }
                        .let { text ->
                            stmtBlockRegex.replace(text) { match ->
                                val block = match.value
                                if ("_index++" in block || "_index +=" in block) {
                                    block
                                } else {
                                    block.replaceFirst("var _index: Int = 1", "val _index: Int = 1")
                                }
                            }
                        }
                    val cleaned = existingSuppressRegex.replace(transformed, "").trimStart('\r', '\n')
                    ktFile.writeText(suppression + cleaned)
                }
        }
    }
}
