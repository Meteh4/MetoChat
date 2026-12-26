@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.library

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.media.MediaSaveError

/**
 * The device's gallery, written to when the user saves a photo or video of a chat: Photos on iOS,
 * the shared Pictures / Movies collections on Android, the Pictures / Videos folder on desktop.
 * Asking for access is UI work (`core:ui` `AppPermission.SaveMedia`), done right before.
 */
public interface DeviceMediaSaver {

    /**
     * Copies the photo or video at [uri] (a local path or platform URI) into the gallery as
     * [fileName] (including the extension).
     */
    public suspend fun save(uri: String, fileName: String, isVideo: Boolean): EmptyResult<MediaSaveError>
}
