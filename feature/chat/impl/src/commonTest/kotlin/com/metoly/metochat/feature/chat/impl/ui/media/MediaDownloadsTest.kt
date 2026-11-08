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

    @Test
    fun aRingOnlyMovesWhenItIsWorthRedrawing() {
        val downloads = MediaDownloads()
        downloads.begin(PATH)

        downloads.progress(PATH, 0f)
        assertEquals(MediaDownloadUi.Downloading(0f), downloads.stateOf(Remote))

        downloads.progress(PATH, 0.004f) // Less than a hundredth of the file: the ring would not move.
        assertEquals(MediaDownloadUi.Downloading(0f), downloads.stateOf(Remote))

        downloads.progress(PATH, 0.5f)
        assertEquals(MediaDownloadUi.Downloading(0.5f), downloads.stateOf(Remote))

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
    fun repeatedStoreEmissionsKeepTheSameReadyFileWithoutDisturbingADownload() {
        val downloads = MediaDownloads()

        repeat(3) { downloads.publish(listOf(stored())) }
        assertEquals(MediaDownloadUi.Downloaded(LOCAL), downloads.stateOf(Remote))

        val inFlight = "c/u/1/in-flight.mp4"
        val storedInFlight = stored(localPath = "/other.bin").copy(path = inFlight)
        downloads.begin(inFlight)
        repeat(3) { downloads.publish(listOf(stored(), storedInFlight)) }
        assertEquals(
            MediaDownloadUi.Downloading(null),
            downloads.stateOf(MediaSource.Remote(inFlight)),
        )
    }

    @Test
    fun duplicateStorePathsKeepTheLastLocalPath() {
        val downloads = MediaDownloads()

        downloads.publish(
            listOf(
                stored(localPath = "/files/media/old.mp4"),
                stored(localPath = "/files/media/new.mp4"),
            ),
        )

        assertEquals(MediaDownloadUi.Downloaded("/files/media/new.mp4"), downloads.stateOf(Remote))
    }

    @Test
    fun publishingTheStoreDoesNotEraseAFailedState() {
        val downloads = MediaDownloads()
        downloads.begin(PATH)
        downloads.fail(PATH)

        downloads.publish(emptyList())

        assertEquals(MediaDownloadUi.Failed, downloads.stateOf(Remote))
    }

    @Test
    fun aStoreEmissionStillReplacesAChangedLocalPath() {
        val downloads = MediaDownloads()
        downloads.publish(listOf(stored()))

        downloads.publish(listOf(stored(localPath = "/files/media/moved.mp4")))

        assertEquals(MediaDownloadUi.Downloaded("/files/media/moved.mp4"), downloads.stateOf(Remote))
    }

    @Test
    fun repeatedProgressAndOutcomeReportsKeepTheirLastTransition() {
        val downloads = MediaDownloads()
        downloads.begin(PATH)

        downloads.progress(PATH, null)
        assertEquals(MediaDownloadUi.Downloading(null), downloads.stateOf(Remote))

        downloads.progress(PATH, 0.5f)
        downloads.progress(PATH, 0.5f)
        assertEquals(MediaDownloadUi.Downloading(0.5f), downloads.stateOf(Remote))

        downloads.complete(PATH, LOCAL)
        downloads.complete(PATH, LOCAL)
        assertEquals(MediaDownloadUi.Downloaded(LOCAL), downloads.stateOf(Remote))

        downloads.begin(PATH)
        downloads.fail(PATH)
        downloads.fail(PATH)
        assertEquals(MediaDownloadUi.Failed, downloads.stateOf(Remote))
    }
}
