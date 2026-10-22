@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.domain.media.video.VideoCompressionPolicy
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.media.MediaQuality
import com.metoly.metochat.core.model.media.VideoEdits
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The command lines ADR 0043 sends to the machine's ffmpeg, and the three readings that surround
 * them (what ffprobe said, how far the encode got, which moments the strip shows). No video and no
 * ffmpeg is needed for any of it.
 */
class FfmpegCommandsTest {

    @Test
    fun aTrimWithCopiedStreamsCutsBySeekingAndTakesTheFirstAudioTrack() {
        val command = FfmpegCommands.transcode(
            input = "in.mov",
            output = "out.mp4",
            edits = VideoEdits(trimStartMillis = 2_000, trimEndMillis = 5_000),
            encoding = VideoEncoding.Copy,
        )

        assertEquals(
            listOf(
                "-hide_banner", "-nostdin", "-y", "-v", "error",
                "-progress", "pipe:1", "-nostats",
                "-ss", "2.000", "-i", "in.mov", "-t", "3.000",
                "-map", "0:v:0", "-map", "0:a:0?",
                "-c:v", "copy", "-c:a", "copy",
                "-map_metadata", "-1", "-map_chapters", "-1",
                "-movflags", "+faststart",
                "out.mp4",
            ),
            command,
        )
    }

    @Test
    fun aVideoWithNothingToDoKeepsItsWholeLengthAndItsSound() {
        val command = FfmpegCommands.transcode("in.mp4", "out.mp4", VideoEdits(), VideoEncoding.Copy)

        assertFalse(command.contains("-ss"))
        assertFalse(command.contains("-t"))
        assertFalse(command.contains("-an"))
        assertEquals("out.mp4", command.last())
    }

    @Test
    fun mutingLeavesTheAudioTrackOutOfTheFileEntirely() {
        val command = FfmpegCommands.transcode("in.mp4", "out.mp4", VideoEdits(muted = true), VideoEncoding.Copy)

        assertTrue(command.contains("-an"))
        // No audio stream is mapped and none is written: the sound does not reach the file at all.
        assertFalse(command.contains("0:a:0?"))
        assertFalse(command.contains("-c:a"))
    }

    @Test
    fun aReducedVideoTakesTheLevelsShortSideAndBitRate() {
        val edits = VideoEdits(quality = MediaQuality.Standard)
        val command = FfmpegCommands.transcode("in.mp4", "out.mp4", edits, VideoEncoding.Level)

        assertContains(command, "libx264")
        assertContains(command, "yuv420p")
        assertContains(command, FfmpegCommands.scaleToShortSide(MessageLimits.VIDEO_STANDARD_SHORT_SIDE))
        assertContains(command, VideoCompressionPolicy.bitrate(MediaQuality.Standard).toString())
        assertContains(command, "aac")
        // The rate the estimate promises is the rate ffmpeg is given (one constant, ADR 0028).
        assertContains(command, "${VideoCompressionPolicy.AUDIO_BITRATE / 1_000}k")
        assertTrue(command.indexOf("-vf") < command.indexOf("out.mp4"))
    }

    @Test
    fun theFallbackEncodingKeepsThePictureSizeAndTheSound() {
        val command = FfmpegCommands.transcode("in.mp4", "out.mp4", VideoEdits(), VideoEncoding.Original)

        assertContains(command, "scale=trunc(iw/2)*2:trunc(ih/2)*2")
        assertContains(command, "-crf")
        assertContains(command, "aac")
        assertFalse(command.contains("copy"))
    }

    @Test
    fun withoutProgressNothingIsWrittenToStdout() {
        val command = FfmpegCommands.transcode(
            input = "in.mp4",
            output = "out.mp4",
            edits = VideoEdits(),
            encoding = VideoEncoding.Level,
            withProgress = false,
        )

        assertFalse(command.contains("-progress"))
        assertFalse(command.contains("pipe:1"))
    }

    @Test
    fun theShortSideScalerNeverEnlargesAndKeepsTheOrientation() {
        val scaler = FfmpegCommands.scaleToShortSide(MessageLimits.VIDEO_STANDARD_SHORT_SIDE)

        // Landscape: the height follows the short side, the width stays even and proportional.
        assertTrue(scaler.contains("w='if(gt(iw,ih),-2,min(iw,720))'"))
        assertTrue(scaler.contains("h='if(gt(iw,ih),min(ih,720),-2)'"))
    }

    @Test
    fun aFrameIsOneJpegOnStdout() {
        val command = FfmpegCommands.frame(input = "in.mov", atMillis = 1_500, maxDimension = 160)

        assertContains(command, "-ss")
        assertContains(command, "1.500")
        assertContains(command, "-frames:v")
        assertContains(command, FfmpegCommands.scaleWithin(160))
        // One named video stream: a cover art or an audio-first container cannot hijack the frame.
        assertContains(command, "0:v:0")
        assertContains(command, "-an")
        assertContains(command, "mjpeg")
        assertEquals(FfmpegCommands.PIPE, command.last())
    }

    @Test
    fun theFramesOfTheStripRunFromTheStartToTheEndOfTheVideo() {
        assertEquals(
            listOf(0L, 1_111L, 2_222L, 3_333L, 4_444L, 5_555L, 6_666L, 7_777L, 8_888L, 9_999L),
            FfmpegCommands.frameTimes(durationMillis = 10_000, count = 10),
        )
        assertEquals(listOf(0L), FfmpegCommands.frameTimes(durationMillis = 10_000, count = 1))
        assertEquals(listOf(0L), FfmpegCommands.frameTimes(durationMillis = null, count = 10))
        assertEquals(listOf(0L, 0L, 0L), FfmpegCommands.frameTimes(durationMillis = 1, count = 3))
        assertEquals(FfmpegCommands.MAX_FRAMES, FfmpegCommands.frameTimes(10_000, count = 900).size)
    }

    @Test
    fun theOutputLengthOfATrimIsWhatIsKept() {
        assertEquals(3_000L, FfmpegCommands.trimDurationMillis(VideoEdits(trimStartMillis = 1_000, trimEndMillis = 4_000)))
        assertNull(FfmpegCommands.trimDurationMillis(VideoEdits(trimStartMillis = 1_000)))
    }

    @Test
    fun ffmpegsMicrosecondsBecomeProgressOfTheKeptPart() {
        assertEquals(0.5f, FfmpegCommands.progress("out_time_us=500000", totalMillis = 1_000))
        assertEquals(0.25f, FfmpegCommands.progress("out_time_ms=500000", totalMillis = 2_000))
        assertEquals(0.99f, FfmpegCommands.progress("out_time_us=5000000", totalMillis = 1_000))
        assertNull(FfmpegCommands.progress("progress=continue", totalMillis = 1_000))
        assertNull(FfmpegCommands.progress("out_time_us=500000", totalMillis = 0))
    }

    @Test
    fun ffprobesJsonBecomesTheVideoFacts() {
        val probed = FfmpegCommands.parseProbe(
            """{"streams":[{"width":1920,"height":1080}],"format":{"duration":"12.345678"}}""",
        )

        assertEquals(1920, probed.width)
        assertEquals(1080, probed.height)
        assertEquals(12_345L, probed.durationMillis)
        assertEquals(1080, probed.shortSide)
    }

    @Test
    fun aTurnedVideoReportsTheSizeItIsShownAt() {
        // A phone records landscape and stores the frame turned: the screen is portrait.
        val turned = FfmpegCommands.parseProbe(
            """{"streams":[{"width":1920,"height":1080,"side_data_list":[{"side_data_type":"Display Matrix","rotation":-90}]}],"format":{"duration":"12.0"}}""",
        )
        assertEquals(1080, turned.width)
        assertEquals(1920, turned.height)

        // The older tag says the same thing as a string.
        val tagged = FfmpegCommands.parseProbe(
            """{"streams":[{"width":1920,"height":1080,"tags":{"rotate":"90"}}],"format":{"duration":"12.0"}}""",
        )
        assertEquals(1080, tagged.width)
        assertEquals(1920, tagged.height)

        // Half a turn keeps the size.
        val upsideDown = FfmpegCommands.parseProbe(
            """{"streams":[{"width":1920,"height":1080,"side_data_list":[{"rotation":180}]}]}""",
        )
        assertEquals(1920, upsideDown.width)
        assertEquals(1080, upsideDown.height)
    }

    @Test
    fun aLongSourceIsEncodedWithTheFastPresetAndAShortOneWithTheDefault() {
        assertEquals(FfmpegCommands.FAST_PRESET, FfmpegCommands.presetFor(durationMillis = 20 * 60 * 1_000, sourceBytes = 10))
        assertEquals(FfmpegCommands.FAST_PRESET, FfmpegCommands.presetFor(durationMillis = 10_000, sourceBytes = 900L * 1024 * 1024))
        assertEquals(FfmpegCommands.PRESET, FfmpegCommands.presetFor(durationMillis = 10_000, sourceBytes = 10L * 1024 * 1024))
        assertEquals(FfmpegCommands.PRESET, FfmpegCommands.presetFor(durationMillis = null, sourceBytes = 1))

        val command = FfmpegCommands.transcode(
            input = "in.mp4",
            output = "out.mp4",
            edits = VideoEdits(),
            encoding = VideoEncoding.Level,
            preset = FfmpegCommands.FAST_PRESET,
        )
        assertContains(command, FfmpegCommands.FAST_PRESET)
    }

    @Test
    fun theColourOfTheSourceIsWrittenBackAfterTheMetadataIsDropped() {
        val hdr = ProbedVideo(
            width = 3840,
            height = 2160,
            pixelFormat = "yuv420p10le",
            colorTransfer = "smpte2084",
            colorPrimaries = "bt2020",
            colorSpace = "bt2020nc",
        )

        val command = FfmpegCommands.transcode("in.mp4", "out.mp4", VideoEdits(), VideoEncoding.Level, source = hdr)

        assertTrue(hdr.isHdr)
        assertContains(command, "-color_primaries")
        assertContains(command, "bt2020")
        assertContains(command, "-color_trc")
        assertContains(command, "smpte2084")
        assertContains(command, "-colorspace")
        assertTrue(command.indexOf("-map_metadata") < command.indexOf("-color_primaries"))
    }

    @Test
    fun anEightBitSdrPictureIsNotHdr() {
        assertEquals(false, ProbedVideo(pixelFormat = "yuv420p", colorTransfer = "bt709").isHdr)
        assertEquals(false, ProbedVideo().isHdr)
        assertEquals(true, ProbedVideo(colorTransfer = "arib-std-b67").isHdr)
        assertEquals(true, ProbedVideo(pixelFormat = "yuv444p12le").isHdr)
    }

    @Test
    fun ffprobesJsonCarriesTheColourOfThePicture() {
        val probed = FfmpegCommands.parseProbe(
            """{"streams":[{"width":3840,"height":2160,"pix_fmt":"yuv420p10le","color_transfer":"smpte2084","color_primaries":"bt2020","color_space":"bt2020nc"}],"format":{"duration":"3.0"}}""",
        )

        assertEquals("yuv420p10le", probed.pixelFormat)
        assertEquals("smpte2084", probed.colorTransfer)
        assertEquals("bt2020", probed.colorPrimaries)
        assertEquals("bt2020nc", probed.colorSpace)
        assertTrue(probed.isHdr)

        // "unknown" is what ffprobe writes when the container does not say: no colour, no claim.
        val unlabelled = FfmpegCommands.parseProbe(
            """{"streams":[{"width":640,"height":480,"color_transfer":"unknown","pix_fmt":"yuv420p"}]}""",
        )
        assertNull(unlabelled.colorTransfer)
        assertEquals(false, unlabelled.isHdr)
    }

    @Test
    fun whatFfprobeCouldNotReadStaysUnknown() {
        assertEquals(ProbedVideo(), FfmpegCommands.parseProbe("not json at all"))

        val withoutDuration = FfmpegCommands.parseProbe("""{"streams":[{"width":640,"height":480}]}""")
        assertEquals(640, withoutDuration.width)
        assertNull(withoutDuration.durationMillis)

        // Some containers report "N/A", which is not a length.
        val unreadable = FfmpegCommands.parseProbe(
            """{"streams":[{"width":640,"height":480}],"format":{"duration":"N/A"}}""",
        )
        assertNull(unreadable.durationMillis)
    }

    @Test
    fun aProbeAsksForThePictureAndTheLength() {
        val command = FfmpegCommands.probe("in.mkv")

        assertContains(command, "-show_entries")
        assertContains(
            command,
            "stream=width,height,pix_fmt,color_transfer,color_primaries,color_space" +
                ":stream_tags=rotate:stream_side_data=rotation:format=duration",
        )
        assertContains(command, "json")
        assertEquals("in.mkv", command.last())
    }
}
