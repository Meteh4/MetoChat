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
include(":core:model")
include(":core:domain")
include(":core:network")
include(":core:data")
include(":core:designsystem")
include(":core:navigation")

// Features
include(":feature:auth:api")
include(":feature:auth:impl")
include(":feature:conversations:api")
include(":feature:conversations:impl")
