@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.StoredMediaFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val PATH = "c/u/1/0.mp4"
private const val LOCAL = "/files/media/c_u_1_0.mp4"
private val Remote = MediaSource.Remote(PATH)

private fun stored(localPath: String = LOCAL) = StoredMediaFile(
    path = PATH,
    localPath = localPath,
    fileName = "clip.mp4",
    kind = MediaFileKind.Video,
    mimeType = "video/mp4",
    sizeBytes = 1_024,
    downloadedAtMicros = 1_700_000_000_000_000,
    savedToDevice = false,
)

class MediaDownloadsTest {

    @Test
    fun aFileTheUserPickedIsReadyAsItIs() {
        val downloads = MediaDownloads()

        assertEquals(MediaDownloadUi.Downloaded("/picked/clip.mp4"), downloads.stateOf(MediaSource.Local("/picked/clip.mp4")))
    }

    @Test
    fun aFileNobodyFetchedIsNotHere() {
        assertEquals(MediaDownloadUi.NotDownloaded, MediaDownloads().stateOf(Remote))
    }

    @Test
    fun aDownloadIsBusyFromTheMomentItBegins() {
        val downloads = MediaDownloads()

        downloads.begin(Remote)!!

        assertTrue(downloads.isBusy(Remote))
        assertEquals(MediaDownloadUi.Downloading(null), downloads.stateOf(Remote))
    }

    @Test
    fun aRingOnlyMovesWhenItIsWorthRedrawing() {
        val downloads = MediaDownloads()
        val ticket = downloads.begin(Remote)!!

        downloads.progress(Remote, 0f, ticket)
        assertEquals(MediaDownloadUi.Downloading(0f), downloads.stateOf(Remote))

        downloads.progress(Remote, 0.004f, ticket) // Less than a hundredth of the file: the ring would not move.
        assertEquals(MediaDownloadUi.Downloading(0f), downloads.stateOf(Remote))

        downloads.progress(Remote, 0.5f, ticket)
        assertEquals(MediaDownloadUi.Downloading(0.5f), downloads.stateOf(Remote))

        downloads.progress(Remote, 1f, ticket) // The last tick always lands.
        assertEquals(MediaDownloadUi.Downloading(1f), downloads.stateOf(Remote))
    }

    @Test
    fun aDownloadOfUnknownSizeKeepsTurning() {
        val downloads = MediaDownloads()
        val ticket = downloads.begin(Remote)!!

        downloads.progress(Remote, null, ticket)

        assertEquals(MediaDownloadUi.Downloading(null), downloads.stateOf(Remote))
    }

    @Test
    fun aReportForAFileNobodyIsFetchingIsIgnored() {
        val downloads = MediaDownloads()
        val ticket = MediaDownloadTicket("preview", 0, 1)

        downloads.progress(Remote, 0.5f, ticket)

        assertEquals(MediaDownloadUi.NotDownloaded, downloads.stateOf(Remote))
    }

    @Test
    fun aLateReportCannotUndoAFinishedDownload() {
        val downloads = MediaDownloads()
        val ticket = downloads.begin(Remote)!!
        downloads.complete(Remote, LOCAL, ticket)

        downloads.progress(Remote, 0.5f, ticket)

        assertEquals(MediaDownloadUi.Downloaded(LOCAL), downloads.stateOf(Remote))
    }

    @Test
    fun aRefusedDownloadIsOfferedAgain() {
        val downloads = MediaDownloads()
        val ticket = downloads.begin(Remote)!!

        downloads.fail(Remote, ticket)

        assertEquals(MediaDownloadUi.Failed, downloads.stateOf(Remote))
        assertFalse(downloads.isBusy(Remote))
    }

    @Test
    fun theStoreSaysWhatIsAlreadyHere() {
        val downloads = MediaDownloads()

        downloads.publish(listOf(stored()))

        assertEquals(MediaDownloadUi.Downloaded(LOCAL), downloads.stateOf(Remote))
    }

    @Test
    fun aFileTheStoreLostIsOfferedAgain() {
        val downloads = MediaDownloads()
        downloads.publish(listOf(stored()))

        downloads.publish(emptyList())

        assertEquals(MediaDownloadUi.NotDownloaded, downloads.stateOf(Remote))
    }

    @Test
    fun aDownloadInFlightIsLeftToReportItself() {
        val downloads = MediaDownloads()
        downloads.begin(Remote)!!

        downloads.publish(listOf(stored(localPath = "/somewhere/else.mp4")))

        assertEquals(MediaDownloadUi.Downloading(null), downloads.stateOf(Remote))
    }

    @Test
    fun mlsBubbleNeedsTheExactAuthenticatedReferenceNotAPathOnlyRoomRecord() {
        val downloads = MediaDownloads(currentUserId = { "alice" })
        val source = MediaSource.Remote(
            path = "mls/11111111-1111-1111-1111-111111111111/22222222-2222-2222-2222-222222222222/" +
                "33333333-3333-3333-3333-333333333333/0.bin",
            key = FileKey("key-A", "nonce-A", 65_536), sizeBytes = 64, fileExtension = "jpg",
        )
        val copy = "/private/cache/0.jpg"
        downloads.publish(listOf(stored().copy(path = source.path, localPath = "/untrusted/path-only")))
        assertEquals(MediaDownloadUi.NotDownloaded, downloads.stateOf(source))
        downloads.refreshCachedMls(source, copy, "bob")
        assertEquals(MediaDownloadUi.NotDownloaded, downloads.stateOf(source))
        downloads.refreshCachedMls(source, copy, "alice")
        assertEquals(MediaDownloadUi.Downloaded(copy), downloads.stateOf(source))
        downloads.publish(emptyList()) // The legacy Room index cannot erase MLS cache state.
        assertEquals(MediaDownloadUi.Downloaded(copy), downloads.stateOf(source))
        for (other in listOf(
            source.copy(key = FileKey("key-B", "nonce-A", 65_536)),
            source.copy(key = FileKey("key-A", "nonce-B", 65_536)),
            source.copy(sizeBytes = 65),
            source.copy(fileExtension = "png"),
        )) assertEquals(MediaDownloadUi.NotDownloaded, downloads.stateOf(other))
        downloads.refreshCachedMls(source, null, "alice") // OS evicted the cache copy.
        assertEquals(MediaDownloadUi.NotDownloaded, downloads.stateOf(source))
        val differentKey = source.copy(key = FileKey("key-B", "nonce-A", 65_536))
        val first = downloads.begin(source)!!
        downloads.begin(differentKey)!!
        downloads.complete(source, copy, first)
        assertEquals(MediaDownloadUi.Downloaded(copy), downloads.stateOf(source))
        assertEquals(MediaDownloadUi.Downloading(null), downloads.stateOf(differentKey))
    }

    @Test
    fun accountChangeAndRetryRejectLateCompletionAndProgress() {
        var owner: String? = "alice"
        val downloads = MediaDownloads(currentUserId = { owner })
        val first = downloads.begin(Remote)!!
        downloads.fail(Remote, first)
        val retry = downloads.begin(Remote)!!
        downloads.complete(Remote, "/old/late.mp4", first)
        assertEquals(MediaDownloadUi.Downloading(null), downloads.stateOf(Remote))
        owner = null
        downloads.refreshOwner() // App scope observes sign-out without a mounted chat.
        owner = "bob"
        downloads.complete(Remote, "/old/late.mp4", retry)
        assertEquals(MediaDownloadUi.NotDownloaded, downloads.stateOf(Remote))
        val bob = downloads.begin(Remote)!!
        downloads.complete(Remote, "/bob/clip.mp4", bob)
        assertEquals(MediaDownloadUi.Downloaded("/bob/clip.mp4"), downloads.stateOf(Remote))
        owner = null
        downloads.refreshOwner()
        owner = "bob" // Even signing back into the same account clears the prior session state.
        assertEquals(MediaDownloadUi.NotDownloaded, downloads.stateOf(Remote))
    }
}
