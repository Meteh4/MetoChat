@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.domain.media.video.VideoCompressionPolicy
import com.metoly.metochat.core.model.media.VideoEdits
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What `ffprobe` read of a video (ADR 0043); unknown facts stay `null`. */
internal data class ProbedVideo(
    val width: Int? = null,
    val height: Int? = null,
    val durationMillis: Long? = null,
    val pixelFormat: String? = null,
    val colorTransfer: String? = null,
    val colorPrimaries: String? = null,
    val colorSpace: String? = null,
) {
    /** The shorter side of the picture; `null` when the size is unknown. */
    val shortSide: Int? get() = if (width != null && height != null) minOf(width, height) else null

    /**
     * A picture an 8-bit H.264 encode would flatten: 10 bits or more per channel, or an HDR
     * transfer. Such a video is copied rather than re-encoded (ADR 0043 §3), because the tools
     * have no tone map and a washed-out picture is worse than a large one.
     */
    val isHdr: Boolean
        get() = colorTransfer?.trim()?.lowercase() in HDR_TRANSFERS ||
            BIT_DEPTHS.any { depth -> pixelFormat?.contains(depth, ignoreCase = true) == true }

    private companion object {
        val HDR_TRANSFERS = setOf("smpte2084", "arib-std-b67", "smpte428", "bt2020-10", "bt2020-12")
        val BIT_DEPTHS = listOf("10le", "10be", "12le", "12be", "16le", "p010", "p016")
    }
}

/** How the picture of the outgoing video is written. */
internal enum class VideoEncoding {

    /** The streams are copied where they are: no quality is lost and no time is spent. */
    Copy,

    /** H.264 at the quality level's short side and bit rate (`VideoCompressionPolicy`). */
    Level,

    /**
     * H.264 at the source's own picture size and quality: the fallback when MP4 cannot hold the
     * source streams (VP9, Opus, an MPEG-TS container) although the video needed no reduction.
     */
    Original,
}

/**
 * The argument lists of the local `ffmpeg` and `ffprobe` (ADR 0043), kept apart from the process
 * that runs them so every command line can be read — and tested — without a video in reach.
 *
 * The executable itself is not part of what the builders return: [Ffmpeg] puts the path it found
 * in front.
 */
internal object FfmpegCommands {

    /** JPEG quality of a frame (2 is the best ffmpeg offers, 31 the worst). */
    const val FRAME_QUALITY: Int = 4

    /** The most frames one reading extracts (the trim strip shows ten). */
    const val MAX_FRAMES: Int = 20

    /** Writes the output to stdout, for a frame read into memory. */
    const val PIPE: String = "-"

    /**
     * `-vf` that scales the picture to [shortSide] px on its shorter side, with an even size and
     * never larger than the source. ffmpeg turns the frames as recorded before a filter sees
     * them, so a portrait video keeps its orientation and is not squashed.
     */
    fun scaleToShortSide(shortSide: Int): String =
        "scale=w='if(gt(iw,ih),-2,min(iw,$shortSide))':h='if(gt(iw,ih),min(ih,$shortSide),-2)'"

    /** `-vf` that keeps the picture within [maxDimension] px on its longer side. */
    fun scaleWithin(maxDimension: Int): String =
        "scale=w='if(gt(iw,ih),min(iw,$maxDimension),-2)':h='if(gt(iw,ih),-2,min(ih,$maxDimension))'"

    /**
     * What ffprobe is asked about [input]: the picture size, how far it is turned and the length,
     * as JSON. The rotation is asked for because a phone video is recorded landscape and stored
     * turned: its displayed size is the opposite one (ADR 0028 reports what is displayed).
     */
    fun probe(input: String): List<String> = listOf(
        "-hide_banner",
        "-v", "error",
        "-select_streams", "v:0",
        "-show_entries",
        "stream=width,height,pix_fmt,color_transfer,color_primaries,color_space" +
            ":stream_tags=rotate:stream_side_data=rotation:format=duration",
        "-of", "json",
        input,
    )

    /**
     * Writes [input] to [output] with [edits] applied. With [withProgress] ffmpeg reports what it
     * has written on stdout (`-progress pipe:1`), which [progress] reads.
     *
     * Seeking happens before the input, so a long video is not read from its start; with copied
     * streams the cut lands on the keyframe before the chosen start (re-encoding cuts exactly).
     */
    fun transcode(
        input: String,
        output: String,
        edits: VideoEdits,
        encoding: VideoEncoding,
        withProgress: Boolean = true,
        preset: String = PRESET,
        source: ProbedVideo? = null,
    ): List<String> = buildList {
        add("-hide_banner")
        add("-nostdin")
        add("-y")
        add("-v")
        add("error")
        if (withProgress) {
            add("-progress")
            add("pipe:1")
            add("-nostats")
        }
        if (edits.trimStartMillis > 0L) {
            add("-ss")
            add(seconds(edits.trimStartMillis))
        }
        add("-i")
        add(input)
        trimDurationMillis(edits)?.takeIf { it > 0L }?.let { kept ->
            add("-t")
            add(seconds(kept))
        }
        add("-map")
        add("0:v:0")
        if (edits.muted) {
            add("-an")
        } else {
            add("-map")
            add("0:a:0?")
        }
        when (encoding) {
            VideoEncoding.Copy -> {
                add("-c:v")
                add("copy")
                if (!edits.muted) {
                    add("-c:a")
                    add("copy")
                }
            }
            VideoEncoding.Level -> {
                val bitrate = VideoCompressionPolicy.bitrate(edits.quality)
                add("-c:v")
                add(VIDEO_CODEC)
                add("-preset")
                add(preset)
                add("-pix_fmt")
                add(PIXEL_FORMAT)
                add("-b:v")
                add(bitrate.toString())
                add("-maxrate")
                add(bitrate.toString())
                add("-bufsize")
                add((bitrate * BUFFER_SECONDS).toString())
                add("-vf")
                add(scaleToShortSide(VideoCompressionPolicy.shortSide(edits.quality)))
                if (!edits.muted) addAll(audioArguments())
            }
            VideoEncoding.Original -> {
                add("-c:v")
                add(VIDEO_CODEC)
                add("-preset")
                add(preset)
                add("-pix_fmt")
                add(PIXEL_FORMAT)
                add("-crf")
                add(ORIGINAL_CRF.toString())
                // H.264 in 4:2:0 needs even sides; the source may be odd.
                add("-vf")
                add(EVEN_SIZE)
                if (!edits.muted) addAll(audioArguments())
            }
        }
        // The recording location, camera and time of the original do not travel with the copy.
        add("-map_metadata")
        add("-1")
        add("-map_chapters")
        add("-1")
        // The metadata is gone; the colour of the picture is said again explicitly, or a player
        // would guess (and guess Rec.601 for an HD video).
        source?.let { addColour(it) }
        // A player can start before the whole file is downloaded, which the bubbles do.
        add("-movflags")
        add("+faststart")
        add(output)
    }

    /** One JPEG frame of [input] at [atMillis], written to [output] (stdout by default). */
    fun frame(input: String, atMillis: Long, maxDimension: Int, output: String = PIPE): List<String> = listOf(
        "-hide_banner",
        "-nostdin",
        "-y",
        "-v", "error",
        "-ss", seconds(atMillis),
        "-i", input,
        "-map", "0:v:0",
        "-an",
        "-frames:v", "1",
        "-vf", scaleWithin(maxDimension),
        "-q:v", FRAME_QUALITY.toString(),
        "-f", "mjpeg",
        output,
    )

    /**
     * The length the outgoing video has from the edits alone: the end minus the start, `null`
     * while the end is open (the video runs to the end of the source).
     */
    fun trimDurationMillis(edits: VideoEdits): Long? =
        edits.trimEndMillis?.let { (it - edits.trimStartMillis).coerceAtLeast(0L) }

    /**
     * [count] moments spread over [durationMillis], the first at the start and the last at the
     * end; a single frame of an unknown length sits at the start.
     */
    fun frameTimes(durationMillis: Long?, count: Int): List<Long> {
        val frames = count.coerceIn(1, MAX_FRAMES)
        val duration = durationMillis?.takeIf { it > 0L } ?: return listOf(0L)
        if (frames == 1) return listOf(0L)
        // The end itself is one frame past the last decodable one.
        val last = (duration - 1L).coerceAtLeast(0L)
        return (0 until frames).map { index -> index * last / (frames - 1) }
    }

    /**
     * The progress a `-progress` line of ffmpeg reports, of [totalMillis] of output; `null` for
     * every other line. ffmpeg writes microseconds under both `out_time_us` and `out_time_ms`.
     */
    fun progress(line: String, totalMillis: Long): Float? {
        if (totalMillis <= 0L) return null
        val micros = when {
            line.startsWith(OUT_TIME_MICROS) -> line.removePrefix(OUT_TIME_MICROS).trim().toLongOrNull()
            line.startsWith(OUT_TIME_MILLIS) -> line.removePrefix(OUT_TIME_MILLIS).trim().toLongOrNull()
            else -> null
        } ?: return null
        return (micros.toFloat() / (totalMillis * MICROS_PER_MILLI)).coerceIn(0f, LAST_PROGRESS)
    }

    /**
     * Reads ffprobe's JSON for [probe]. A container without a length and a stream without a size
     * simply leave those facts out.
     */
    fun parseProbe(json: String): ProbedVideo {
        val root = runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonObject ?: return ProbedVideo()
        val stream = (root[SECTION_STREAMS] as? JsonArray)?.firstOrNull() as? JsonObject
        val format = root[SECTION_FORMAT] as? JsonObject
        val width = stream?.int(FIELD_WIDTH)
        val height = stream?.int(FIELD_HEIGHT)
        // A quarter turn puts the stored width on the screen's upright side.
        val turned = (stream?.rotation() ?: 0) % QUARTER_TURN != 0
        return ProbedVideo(
            width = if (turned) height else width,
            height = if (turned) width else height,
            durationMillis = format?.seconds(FIELD_DURATION),
            pixelFormat = stream?.string(FIELD_PIXEL_FORMAT),
            colorTransfer = stream?.string(FIELD_COLOR_TRANSFER),
            colorPrimaries = stream?.string(FIELD_COLOR_PRIMARIES),
            colorSpace = stream?.string(FIELD_COLOR_SPACE),
        )
    }

    /** How far a stream is turned for display: `side_data` first, the older `rotate` tag else. */
    private fun JsonObject.rotation(): Int? {
        val sideData = (this[SECTION_SIDE_DATA] as? JsonArray)?.firstOrNull() as? JsonObject
        return sideData?.int(FIELD_ROTATION) ?: (this[SECTION_TAGS] as? JsonObject)?.int(FIELD_ROTATE)
    }

    private fun JsonObject.int(key: String): Int? = primitive(key)?.content?.toIntOrNull()

    private fun JsonObject.string(key: String): String? =
        primitive(key)?.content?.takeIf { it.isNotBlank() && it != UNKNOWN_VALUE }

    private fun JsonObject.seconds(key: String): Long? =
        primitive(key)?.content?.toDoubleOrNull()?.times(MILLIS_PER_SECOND)?.toLong()

    private fun JsonObject.primitive(key: String): JsonPrimitive? = this[key] as? JsonPrimitive

    /** `12.345` seconds from milliseconds, without the locale of the machine (a comma would break it). */
    private fun seconds(millis: Long): String =
        "${millis / MILLIS_PER_SECOND}.${(millis % MILLIS_PER_SECOND).toString().padStart(3, '0')}"

    /**
     * AAC at the rate `VideoCompressionPolicy` counts in its estimate: one constant, so the number
     * the editor promises cannot drift from the number ffmpeg is given (ADR 0028).
     */
    private fun audioArguments(): List<String> =
        listOf("-c:a", AUDIO_CODEC, "-b:a", "${VideoCompressionPolicy.AUDIO_BITRATE / KILOBIT}k")

    /** What the source picture is, said again after `-map_metadata -1`. */
    private fun MutableList<String>.addColour(source: ProbedVideo) {
        source.colorPrimaries?.takeIf { it.isNotBlank() }?.let { primaries ->
            add("-color_primaries")
            add(primaries)
        }
        source.colorTransfer?.takeIf { it.isNotBlank() }?.let { transfer ->
            add("-color_trc")
            add(transfer)
        }
        source.colorSpace?.takeIf { it.isNotBlank() }?.let { space ->
            add("-colorspace")
            add(space)
        }
    }

    /**
     * The encoder preset for a source: `ultrafast` for a long or large one, where the CPU time is
     * the difference between a background task and a hot laptop, `veryfast` otherwise. The rate is
     * capped at the level either way, so the size barely moves (ADR 0043 §3).
     */
    fun presetFor(durationMillis: Long?, sourceBytes: Long): String =
        if ((durationMillis ?: 0L) > LONG_SOURCE_MILLIS || sourceBytes > LARGE_SOURCE_BYTES) FAST_PRESET else PRESET

    /** The preset [`transcode`] uses unless [`presetFor`] says otherwise. */
    const val PRESET: String = "veryfast"

    /** The preset for a long or large source. */
    const val FAST_PRESET: String = "ultrafast"

    private const val VIDEO_CODEC = "libx264"
    private const val AUDIO_CODEC = "aac"
    private const val PIXEL_FORMAT = "yuv420p"
    private const val KILOBIT = 1_000L
    private const val LONG_SOURCE_MILLIS = 5L * 60L * 1_000L
    private const val LARGE_SOURCE_BYTES = 500L * 1024L * 1024L

    /** Keeps the requested rate on average and at peak, so the estimate holds. */
    private const val BUFFER_SECONDS = 2
    private const val ORIGINAL_CRF = 20
    private const val EVEN_SIZE = "scale=trunc(iw/2)*2:trunc(ih/2)*2"

    private const val OUT_TIME_MICROS = "out_time_us="
    private const val OUT_TIME_MILLIS = "out_time_ms="
    private const val LAST_PROGRESS = 0.99f
    private const val MICROS_PER_MILLI = 1000f
    private const val MILLIS_PER_SECOND = 1000
    private const val SECTION_STREAMS = "streams"
    private const val SECTION_FORMAT = "format"
    private const val FIELD_WIDTH = "width"
    private const val FIELD_HEIGHT = "height"
    private const val FIELD_DURATION = "duration"
    private const val FIELD_PIXEL_FORMAT = "pix_fmt"
    private const val FIELD_COLOR_TRANSFER = "color_transfer"
    private const val FIELD_COLOR_PRIMARIES = "color_primaries"
    private const val FIELD_COLOR_SPACE = "color_space"
    /** What ffprobe writes for a fact the container does not carry. */
    private const val UNKNOWN_VALUE = "unknown"
    private const val SECTION_SIDE_DATA = "side_data_list"
    private const val SECTION_TAGS = "tags"
    private const val FIELD_ROTATION = "rotation"
    private const val FIELD_ROTATE = "rotate"
    private const val QUARTER_TURN = 180
}
