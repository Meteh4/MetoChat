@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group

/** Maximum size accepted for a source image selected as a group photo. */
public const val MAX_GROUP_PHOTO_SOURCE_BYTES: Long = 50L * 1024 * 1024

/** Only picker-owned copies under this app-cache folder may be deleted after a photo send. */
public const val PICKED_GROUP_PHOTO_CACHE_DIRECTORY: String = "picked-group-photos"

/** The picker owns exactly one file inside a random child folder, never a person's original
 * path, an arbitrary `content://` URI, a parent folder or a path with traversal components. */
public fun isPickedGroupPhotoCopy(path: String, pickerCacheRoot: String): Boolean {
    val root = pickerCacheRoot.trimEnd('/', '\\')
    if (root.isBlank()) return false
    val prefix = root + if ('\\' in root) "\\" else "/"
    if (!path.startsWith(prefix)) return false
    val segments = path.removePrefix(prefix).split('/', '\\')
    return segments.size == 2 && segments.all { it.isNotBlank() && it != "." && it != ".." }
}
