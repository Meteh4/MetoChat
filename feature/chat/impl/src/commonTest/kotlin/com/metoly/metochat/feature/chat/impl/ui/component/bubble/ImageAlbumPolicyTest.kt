@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloadUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImageAlbumPolicyTest {
    @Test
    fun ownSealedPhotoRequiresADecryptedLocalCopyInsteadOfAStorageImageUrl() {
        val localDraft = MediaSource.Local("/cache/draft.jpg")
        val legacyPhoto = MediaSource.Remote("conversation/sender/client/0.jpg")
        val sealedPhoto = MediaSource.Remote("mls/conversation/sender/client/0.bin")

        assertFalse(photoNeedsLocalCopy(localDraft, autoDownload = false))
        assertFalse(photoNeedsLocalCopy(legacyPhoto, autoDownload = false))
        assertTrue(photoNeedsLocalCopy(sealedPhoto, autoDownload = false))
        assertTrue(photoNeedsLocalCopy(sealedPhoto, autoDownload = true))
        assertTrue(photoNeedsLocalCopy(legacyPhoto, autoDownload = true))
    }

    @Test
    fun videoPosterNeverPassesOpaqueMlsStorageBytesToTheImageLoader() {
        val legacy = MediaSource.Remote("conversation/sender/client/poster.jpg")
        val sealed = MediaSource.Remote("mls/conversation/sender/client/1.bin")
        val opened = MediaSource.Local("/cache/poster.jpg")

        assertNull(posterForDisplay(null, null))
        assertEquals(legacy, posterForDisplay(legacy, MediaDownloadUi.NotDownloaded))
        assertNull(posterForDisplay(sealed, MediaDownloadUi.NotDownloaded))
        assertNull(posterForDisplay(sealed, MediaDownloadUi.Failed))
        assertEquals(opened, posterForDisplay(sealed, MediaDownloadUi.Downloaded(opened.uri)))
    }
}
