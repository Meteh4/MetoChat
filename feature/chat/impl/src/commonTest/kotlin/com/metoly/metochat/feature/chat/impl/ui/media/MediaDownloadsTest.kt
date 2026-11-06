@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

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

        downloads.begin(PATH)

        assertTrue(downloads.isBusy(PATH))
        assertEquals(MediaDownloadUi.Downloading(null), downloads.stateOf(Remote))
    }

    /**
     * The moment the user taps Download: nothing has arrived, so there is no fraction to draw. The
     * ring must keep turning — a zero-degree arc is the empty track, which is the "the button did
     * not react" the user reported (ADR 0065).
     */
    @Test
    fun aRingTurnsUntilItHasAFractionToDraw() {
        val downloads = MediaDownloads()
        downloads.begin(PATH)

        downloads.progress(PATH, 0f)
        assertEquals(MediaDownloadUi.Downloading(null), downloads.stateOf(Remote))
        assertTrue(downloads.isBusy(PATH))

        downloads.progress(PATH, 0.004f) // Less than a hundredth of the file: an arc nobody can see.
        assertEquals(MediaDownloadUi.Downloading(null), downloads.stateOf(Remote))

        downloads.progress(PATH, 0.02f) // The first fraction worth drawing takes over from the turning.
        assertEquals(MediaDownloadUi.Downloading(0.02f), downloads.stateOf(Remote))
    }

    @Test
    fun aRingOnlyMovesWhenItIsWorthRedrawing() {
        val downloads = MediaDownloads()
        downloads.begin(PATH)
        downloads.progress(PATH, 0.5f)

        downloads.progress(PATH, 0.504f) // Under a hundredth: no redraw.
        assertEquals(MediaDownloadUi.Downloading(0.5f), downloads.stateOf(Remote))

        downloads.progress(PATH, 0.51f)
        assertEquals(MediaDownloadUi.Downloading(0.51f), downloads.stateOf(Remote))

        downloads.progress(PATH, 1f) // The last tick always lands.
        assertEquals(MediaDownloadUi.Downloading(1f), downloads.stateOf(Remote))
    }

    @Test
    fun aDownloadOfUnknownSizeKeepsTurning() {
        val downloads = MediaDownloads()
        downloads.begin(PATH)

        downloads.progress(PATH, null)

        assertEquals(MediaDownloadUi.Downloading(null), downloads.stateOf(Remote))
    }

    @Test
    fun aReportForAFileNobodyIsFetchingIsIgnored() {
        val downloads = MediaDownloads()

        downloads.progress(PATH, 0.5f)

        assertEquals(MediaDownloadUi.NotDownloaded, downloads.stateOf(Remote))
    }

    @Test
    fun aLateReportCannotUndoAFinishedDownload() {
        val downloads = MediaDownloads()
        downloads.begin(PATH)
        downloads.complete(PATH, LOCAL)

        downloads.progress(PATH, 0.5f)

        assertEquals(MediaDownloadUi.Downloaded(LOCAL), downloads.stateOf(Remote))
    }

    @Test
    fun aRefusedDownloadIsOfferedAgain() {
        val downloads = MediaDownloads()
        downloads.begin(PATH)

        downloads.fail(PATH)

        assertEquals(MediaDownloadUi.Failed, downloads.stateOf(Remote))
        assertFalse(downloads.isBusy(PATH))
    }

    /**
     * A bubble opens before the store has been read: "not downloaded" then only means "nobody
     * said", and a photo the user can see must not be offered as a download (ADR 0064).
     */
    @Test
    fun theStoreHasNotAnsweredUntilItIsRead() {
        val downloads = MediaDownloads()

        assertFalse(downloads.hasAnswered)

        downloads.publish(emptyList())

        assertTrue(downloads.hasAnswered)
    }

    @Test
    fun aFailedDownloadIsNotTheStoreAnswering() {
        val downloads = MediaDownloads()

        downloads.fail(PATH)

        assertFalse(downloads.hasAnswered)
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
        downloads.begin(PATH)

        downloads.publish(listOf(stored(localPath = "/somewhere/else.mp4")))

        assertEquals(MediaDownloadUi.Downloading(null), downloads.stateOf(Remote))
    }

    @Test
    fun `a downloaded file is shown from the copy on this device`() {
        val downloads = MediaDownloads()

        downloads.complete(PATH, LOCAL)

        assertEquals(MediaSource.Local(LOCAL), downloads.displayed(Remote))
    }

    @Test
    fun `a file that is not on this device is shown from its own source`() {
        val downloads = MediaDownloads()

        assertEquals(Remote, downloads.displayed(Remote))
    }

    @Test
    fun `a local file is its own copy`() {
        val downloads = MediaDownloads()
        val local = MediaSource.Local(LOCAL)

        assertEquals(local, downloads.displayed(local))
    }

    @Test
    fun `a download in flight keeps the message's source until it lands`() {
        val downloads = MediaDownloads()
        downloads.begin(PATH)

        assertEquals(Remote, downloads.displayed(Remote))

        downloads.complete(PATH, LOCAL)

        assertEquals(MediaSource.Local(LOCAL), downloads.displayed(Remote))
    }

    @Test
    fun `a refused download falls back to the message's source`() {
        val downloads = MediaDownloads()
        downloads.begin(PATH)
        downloads.fail(PATH)

        assertEquals(Remote, downloads.displayed(Remote))
    }

    /**
     * The user stops a download. It is not a failure (no red disc, nothing to explain): the file is
     * offered again, and an automatic fetch that comes back does not start it over (ADR 0065 §4).
     */
    @Test
    fun aStoppedDownloadIsOfferedAgain() {
        val downloads = MediaDownloads()
        downloads.begin(PATH)
        downloads.progress(PATH, 0.4f)

        downloads.cancel(PATH)

        assertEquals(MediaDownloadUi.NotDownloaded, downloads.stateOf(Remote))
        assertFalse(downloads.isBusy(PATH))
        assertTrue(downloads.wasCancelled(Remote))
    }

    /** Asking again is how a stop is undone: the user changed their mind, not the app. */
    @Test
    fun askingAgainUndoesTheStop() {
        val downloads = MediaDownloads()
        downloads.cancel(PATH)

        downloads.begin(PATH)

        assertFalse(downloads.wasCancelled(Remote))
    }

    /** A tick that was already on its way when the user stopped cannot bring the ring back. */
    @Test
    fun aStoppedDownloadReportsNothingFurther() {
        val downloads = MediaDownloads()
        downloads.begin(PATH)
        downloads.cancel(PATH)

        downloads.progress(PATH, 0.5f)

        assertEquals(MediaDownloadUi.NotDownloaded, downloads.stateOf(Remote))
    }

    @Test
    fun aFileOnTheDeviceIsNeverAStoppedDownload() {
        val downloads = MediaDownloads()

        downloads.cancel(PATH)

        assertFalse(downloads.wasCancelled(MediaSource.Local("/picked/clip.mp4")))
    }
}
