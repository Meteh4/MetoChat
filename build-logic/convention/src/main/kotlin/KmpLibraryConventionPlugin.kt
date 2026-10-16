import com.metoly.metochat.buildlogic.applyPlugin
import com.metoly.metochat.buildlogic.configureKotlinMultiplatform
import org.gradle.api.Plugin
import org.gradle.api.Project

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
        }
    }
}
