@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.storage

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.storage_filter_audio
import com.metoly.metochat.feature.profile.impl.resources.storage_filter_documents
import com.metoly.metochat.feature.profile.impl.resources.storage_filter_photos
import com.metoly.metochat.feature.profile.impl.resources.storage_filter_videos
import com.metoly.metochat.feature.profile.impl.ui.ProfileSectionColors
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource

internal data class StorageKindSummary(val kind: MediaFileKind, val count: Int, val bytes: Long)

/** Use actual bytes rather than parsing formatted labels; omit types the store does not contain. */
internal fun storageBreakdown(files: List<StoredFileUi>): List<StorageKindSummary> =
    MediaFileKind.entries.mapNotNull { kind ->
        val matching = files.filter { it.kind == kind }
        if (matching.isEmpty()) null else StorageKindSummary(kind, matching.size, matching.sumOf { it.sizeBytes.coerceAtLeast(0L) })
    }

internal fun MediaFileKind.storageLabel(): StringResource = when (this) {
    MediaFileKind.Image -> Res.string.storage_filter_photos
    MediaFileKind.Video -> Res.string.storage_filter_videos
    MediaFileKind.Audio -> Res.string.storage_filter_audio
    MediaFileKind.Document -> Res.string.storage_filter_documents
}

internal fun MediaFileKind.storageIcon(): DrawableResource = when (this) {
    MediaFileKind.Image -> MetoIcons.Image
    MediaFileKind.Video -> MetoIcons.Videocam
    MediaFileKind.Audio -> MetoIcons.Audiotrack
    MediaFileKind.Document -> MetoIcons.Description
}

/**
 * One blue family for the usage bar and its legend. Four shades still show the proportions;
 * the category names and byte counts identify each shade without relying on color alone.
 * Mixing toward the theme's onSurface adapts those shades to light and dark backgrounds.
 */
internal fun MediaFileKind.storageColor(onSurface: Color): Color = when (this) {
    MediaFileKind.Image -> ProfileSectionColors.App
    MediaFileKind.Video -> lerp(ProfileSectionColors.App, onSurface, VIDEO_SHADE)
    MediaFileKind.Audio -> lerp(ProfileSectionColors.App, onSurface, AUDIO_SHADE)
    MediaFileKind.Document -> lerp(ProfileSectionColors.App, onSurface, DOCUMENT_SHADE)
}

private const val VIDEO_SHADE = 0.16f
private const val AUDIO_SHADE = 0.32f
private const val DOCUMENT_SHADE = 0.48f
