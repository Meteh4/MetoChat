@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

plugins {
    alias(libs.plugins.metochat.kmp.feature.impl)
}

kotlin {
    applyDefaultHierarchyTemplate()

    sourceSets {
        val skikoMain by creating {
            dependsOn(commonMain.get())
        }
        getByName("jvmMain").dependsOn(skikoMain)
        getByName("iosMain").dependsOn(skikoMain)

        commonMain.dependencies {
            implementation(projects.feature.chat.api)
            // The group chat's header opens the group's info screen (ADR 0029); the api holds the route only.
            implementation(projects.feature.groups.api)
            // Chat recovery navigates only to the device-list route, not profile implementation.
            implementation(projects.feature.profile.api)
            // Safety-number verification dialog (ADR 0048).
            implementation(projects.core.crypto)
            implementation(libs.imagekodec.core)
            // Photos and video thumbnails in bubbles and the viewer.
            implementation(libs.coil.compose)
            // Photo, video and document pickers, the camera, opening files in other apps.
            implementation(libs.filekit.dialogs.compose)
            // Pinch, double-tap and pan zoom of photos in the media viewer.
            implementation(libs.telephoto.zoomable)
            // Video playback (viewer) and voice message playback.
            implementation(libs.composeMediaPlayer)
            implementation(libs.composeMediaPlayer.audio)
            // Back closes the attachment panel before it leaves the chat.
            implementation(libs.androidx.navigationevent.compose)
        }
    }
}

compose.resources {
    publicResClass = false
    packageOfResClass = "com.metoly.metochat.feature.chat.impl.resources"
    generateResClass = always
}
