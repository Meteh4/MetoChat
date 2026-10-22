@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.domain.media.video.VideoCompressionPolicy
import com.metoly.metochat.core.model.media.MediaQuality
import com.metoly.metochat.core.model.media.VideoEdits
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * The command lines of [FfmpegCommandsTest] as the machine actually runs them (ADR 0043 §7): a
 * synthetic source is made, then read, trimmed, muted and reduced through the same functions the
 * app calls. Skipped — not failed — where no `ffmpeg` is installed; CI installs one.
 *
 * Every case writes to its own temporary directory, so nothing here touches the user's files.
 */
class FfmpegIntegrationTest {

    @Test
    fun aClipIsReadTrimmedMutedAndReduced() = withTools {
        val directory = createTempDirectory("metochat-ffmpeg").toFile()
        val source = File(directory, "source.mp4")
        assertTrue(makeSource(source), "the synthetic source could not be made")

        // Read: what the editor and the bubble need is there.
        val probed = Ffmpeg.probe(source.absolutePath)
        assertEquals(SOURCE_WIDTH, probed.width)
        assertEquals(SOURCE_HEIGHT, probed.height)
        assertFalse(probed.isHdr)
        val durationMillis = assertNotNull(probed.durationMillis, "no length was read")
        assertTrue(durationMillis > 1_000L, "length read as $durationMillis ms")

        // Trim and mute, copying the picture: no quality is lost and no encoder is needed.
        val cut = File(directory, "cut.mp4")
        val cutResult = Ffmpeg.runFfmpeg(
            FfmpegCommands.transcode(
                input = source.absolutePath,
                output = cut.absolutePath,
                edits = VideoEdits(trimStartMillis = 500L, trimEndMillis = 1_200L, muted = true),
                encoding = VideoEncoding.Copy,
                withProgress = false,
                source = probed,
            ),
        )
        assertTrue(cutResult.isSuccess, "the cut failed: ${cutResult.reason}")
        val cutProbed = Ffmpeg.probe(cut.absolutePath)
        assertNotNull(cutProbed.durationMillis, "the cut has no length")
        assertTrue(cutProbed.durationMillis!! <= 900L, "the cut kept ${cutProbed.durationMillis} ms of 700")

        // Reduce to the chosen level, which needs libx264 and the colour tags written back.
        val reduced = File(directory, "reduced.mp4")
        val reducedResult = Ffmpeg.runFfmpeg(
            FfmpegCommands.transcode(
                input = source.absolutePath,
                output = reduced.absolutePath,
                edits = VideoEdits(quality = MediaQuality.Standard),
                encoding = VideoEncoding.Level,
                withProgress = false,
                source = probed,
            ),
        )
        assertTrue(reducedResult.isSuccess, "the reduction failed: ${reducedResult.reason}")
        val reducedProbed = Ffmpeg.probe(reduced.absolutePath)
        assertTrue(
            (reducedProbed.shortSide ?: Int.MAX_VALUE) <= VideoCompressionPolicy.shortSide(MediaQuality.Standard),
            "the reduction kept ${reducedProbed.shortSide} on the short side",
        )
        assertTrue(reduced.length() > 0L)

        // A frame for the bubble, written by the same function the inspector uses.
        val frame = Ffmpeg.runFfmpeg(
            FfmpegCommands.frame(
                input = source.absolutePath,
                atMillis = 200L,
                maxDimension = 640,
                output = File(directory, "frame.jpg").absolutePath,
            ),
        )
        assertTrue(frame.isSuccess, "the frame failed: ${frame.reason}")
        val jpeg = File(directory, "frame.jpg").readBytes()
        assertTrue(jpeg.size > 2 && jpeg[0] == JPEG_SOI_0 && jpeg[1] == JPEG_SOI_1, "not a JPEG")
    }

    @Test
    fun aVideoThatIsNotAVideoIsARefusalAndNotACrash() = withTools {
        val directory = createTempDirectory("metochat-ffmpeg").toFile()
        val broken = File(directory, "broken.mp4")
        broken.writeText("not a video")

        val probed = Ffmpeg.probe(broken.absolutePath)
        assertEquals(null, probed.width)
        assertEquals(null, probed.durationMillis)

        val result = Ffmpeg.runFfmpeg(
            FfmpegCommands.frame(
                input = broken.absolutePath,
                atMillis = 0L,
                maxDimension = 640,
                output = File(directory, "frame.jpg").absolutePath,
            ),
        )
        assertFalse(result.isSuccess, "a text file was read as a video")
    }

    /** Makes a short silent-picture clip with sound, at a size the standard level must reduce. */
    private suspend fun makeSource(target: File): Boolean {
        val made = Ffmpeg.runFfmpeg(
            listOf(
                "-hide_banner", "-nostdin", "-y", "-v", "error",
                "-f", "lavfi", "-i", "testsrc2=size=${SOURCE_WIDTH}x$SOURCE_HEIGHT:rate=30",
                "-f", "lavfi", "-i", "sine=frequency=440",
                "-t", "2",
                "-c:v", "libx264", "-pix_fmt", "yuv420p",
                "-c:a", "aac",
                target.absolutePath,
            ),
        )
        return made.isSuccess && target.length() > 0L
    }

    /** Runs [body] on IO when the machine has both tools; reports a skip where it does not. */
    private fun withTools(body: suspend () -> Unit) = runBlocking {
        if (!Ffmpeg.isAvailable) return@runBlocking
        if (!Ffmpeg.canEncode()) return@runBlocking
        withContext(Dispatchers.IO) { body() }
    }

    private companion object {
        const val SOURCE_WIDTH = 1920
        const val SOURCE_HEIGHT = 1080
        val JPEG_SOI_0 = 0xFF.toByte()
        val JPEG_SOI_1 = 0xD8.toByte()
    }
}
