@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

import com.metoly.metochat.buildlogic.applyPlugin
import com.metoly.metochat.buildlogic.kotlinMultiplatform
import com.metoly.metochat.buildlogic.libs
import com.metoly.metochat.buildlogic.library
import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * Convention for `:feature:<name>:api` modules.
 * An api module only exposes `@Serializable` [androidx.navigation3.runtime.NavKey] routes
 * and must never depend on another feature's `impl`.
 */
@Suppress("unused")
class KmpFeatureApiConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("metochat.kmp.library")
            applyPlugin("kotlinSerialization")

            kotlinMultiplatform {
                explicitApi()
                sourceSets.getByName("commonMain").dependencies {
                    api(project(":core:navigation"))
                    api(libs.library("kotlinx-serialization-json"))
                }
            }
        }
    }
}
