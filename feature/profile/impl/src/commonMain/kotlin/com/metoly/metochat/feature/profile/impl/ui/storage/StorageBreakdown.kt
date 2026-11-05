@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.storage

import androidx.compose.ui.graphics.Color
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.storage_filter_audio
import com.metoly.metochat.feature.profile.impl.resources.storage_filter_documents
import com.metoly.metochat.feature.profile.impl.resources.storage_filter_photos
import com.metoly.metochat.feature.profile.impl.resources.storage_filter_videos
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

internal fun MediaFileKind.storageColor(): Color = when (this) {
    MediaFileKind.Image -> MetoAttachmentColors.Gallery
    MediaFileKind.Video -> MetoAttachmentColors.Camera
    MediaFileKind.Audio -> MetoAttachmentColors.Audio
    MediaFileKind.Document -> MetoAttachmentColors.Document
}
