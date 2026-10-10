package com.metoly.metochat.core.model.media

import kotlinx.serialization.Serializable

/**
 * A photo or video in the device's photo library (Android MediaStore, iOS Photos).
 *
 * @property id platform identifier: a `content://` URI on Android, a `PHAsset` local identifier
 *   on iOS. Only meaningful to the device library that produced it.
 * @property durationMillis length of a video, `null` for photos or when unknown.
 */
@Serializable
public data class DeviceMedia(
    val id: String,
    val isVideo: Boolean,
    val durationMillis: Long? = null,
)

/**
 * A small preview of a [DeviceMedia], loaded with Coil (`AsyncImage(model = DeviceMediaThumbnail(id))`):
 * the app's image loader asks the device library for it at the requested size.
 */
@Serializable
public data class DeviceMediaThumbnail(val mediaId: String)

/**
 * The newest photos and videos of the device library.
 *
 * @property isLimited the user shared only some of their photos (Android 14+ "select photos",
 *   iOS limited access); the app can offer to change the selection.
 */
@Serializable
public data class RecentDeviceMedia(
    val items: List<DeviceMedia>,
    val isLimited: Boolean,
)

/** How much of the photo library the app may read. */
@Serializable
public enum class MediaLibraryAccess {
    /** Every photo and video. */
    Full,

    /** Only the photos and videos the user selected. */
    Limited,

    /** Nothing (not asked yet, or refused). */
    Denied,
}
