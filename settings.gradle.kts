@file:Suppress("RedundantSuppression", "UnstableApiUsage", "SpellCheckingInspection")

rootProject.name = "MetoChat"

pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

// App shells
include(":androidApp")
include(":desktopApp")
include(":shared")

// Core
include(":core:common")
include(":core:crypto:mls-bindings")
include(":core:crypto")
include(":core:model")
include(":core:domain")
include(":core:network")
include(":core:database")
include(":core:data")
include(":core:designsystem")
include(":core:navigation")
include(":core:ui")

// Features
include(":feature:auth:api")
include(":feature:auth:impl")
include(":feature:conversations:api")
include(":feature:conversations:impl")
include(":feature:home:api")
include(":feature:home:impl")
include(":feature:contacts:api")
include(":feature:contacts:impl")
include(":feature:groups:api")
include(":feature:groups:impl")
include(":feature:profile:api")
include(":feature:profile:impl")
include(":feature:chat:api")
include(":feature:chat:impl")
