@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.buildlogic

import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.getByType

internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun VersionCatalog.version(alias: String): String =
    findVersion(alias).orElseThrow { IllegalStateException("Missing version '$alias' in libs.versions.toml") }
        .requiredVersion

internal fun VersionCatalog.library(alias: String): Provider<MinimalExternalModuleDependency> =
    findLibrary(alias).orElseThrow { IllegalStateException("Missing library '$alias' in libs.versions.toml") }

internal fun VersionCatalog.pluginId(alias: String): String =
    findPlugin(alias).orElseThrow { IllegalStateException("Missing plugin '$alias' in libs.versions.toml") }
        .get()
        .pluginId

internal fun Project.applyPlugin(alias: String) {
    pluginManager.apply(libs.pluginId(alias))
}

/**
 * Derives a unique Android namespace from the Gradle project path,
 * e.g. `:feature:auth:impl` -> `com.metoly.metochat.feature.auth.impl`.
 */
internal val Project.derivedNamespace: String
    get() = "com.metoly.metochat." + path.removePrefix(":").replace(':', '.').replace('-', '_')
