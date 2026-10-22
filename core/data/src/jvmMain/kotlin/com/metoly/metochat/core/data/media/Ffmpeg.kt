@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel

/**
 * The `ffmpeg` and `ffprobe` of this machine (ADR 0043). Nothing is bundled with the app: the
 * executables are looked up in `METOCHAT_FFMPEG` / `METOCHAT_FFPROBE` (set them to `off` to keep
 * the app from using them), then on `PATH` and in the usual install directories, once per run.
 *
 * A machine counts as having the tools when both executables are there, the build is new enough
 * for the arguments used ([MINIMUM_MAJOR]), and — for reducing a video — it can write H.264
 * ([canEncode]). Without them the Desktop sends videos as they were picked, with the editor and
 * the sender limit saying so, never silently.
 *
 * Every function here runs **on the caller's dispatcher**: the callers already sit in an IO
 * context, and nothing in this file hard-codes one (PROJECT_RULES §13).
 */
internal object Ffmpeg {

    private val log = Logger.withTag("Ffmpeg")

    private class Tools(val ffmpeg: String?, val ffprobe: String?, val version: String?)

    @Volatile
    private var detected: Tools? = null

    @Volatile
    private var lastLookNanos: Long = 0L

    /** Both tools are here: a video can be read, trimmed and muted on this machine. */
    val isAvailable: Boolean
        get() {
            val found = tools()
            return found.ffmpeg != null && found.ffprobe != null
        }

    /** Where the tools were found, for the log — and for the settings row of a later decision. */
    val executable: String? get() = tools().ffmpeg

    /** What that `ffmpeg` said its version is, as its first line; `null` when it could not be read. */
    val version: String? get() = tools().version

    /** Written by the first capability probe; `null` until something asks. */
    @Volatile
    private var encoder: Boolean? = null

    /**
     * Whether the found `ffmpeg` can write H.264 at all. A distro build without `libx264`
     * (Fedora's `ffmpeg-free`) can remux but not reduce, and the app must say so instead of
     * failing a send with "unreadable". Probed once, on the first encode; runs a process, so it
     * is called from IO only.
     */
    fun canEncode(): Boolean {
        encoder?.let { return it }
        val executable = tools().ffmpeg ?: return false
        val found = probeText(listOf(executable, "-hide_banner", "-encoders"))?.contains(LIBX264) == true
        encoder = found
        if (found) {
            log.i { "H.264 encoding is available" }
        } else {
            log.w { "This ffmpeg has no $LIBX264: videos are sent as picked, never silently" }
        }
        return found
    }

    /**
     * Runs an `ffmpeg` [command] (without the executable). [onStdoutLine] sees its stdout as it
     * comes (its progress reports); the returned result carries the rest.
     */
    suspend fun runFfmpeg(command: List<String>, onStdoutLine: ((String) -> Unit)? = null): FfmpegResult {
        val executable = requireNotNull(tools().ffmpeg) { NO_FFMPEG }
        return runFfmpegProcess(listOf(executable) + command, onStdoutLine)
    }

    /** Runs an `ffprobe` [command] (without the executable). */
    suspend fun runFfprobe(command: List<String>): FfmpegResult {
        val executable = requireNotNull(tools().ffprobe) { NO_FFPROBE }
        return runFfmpegProcess(listOf(executable) + command, null)
    }

    /** What ffprobe reads of the video at [input]; never throws, and unknown facts stay `null`. */
    suspend fun probe(input: String): ProbedVideo {
        if (!isAvailable) return ProbedVideo()
        val result = suspendRunCatching { runFfprobe(FfmpegCommands.probe(input)) }
            .onFailure { log.w(it) { "ffprobe could not be run" } }
            .getOrNull()
            ?: return ProbedVideo()
        if (!result.isSuccess) {
            log.w { "ffprobe could not read a video: ${result.reason}" }
            return ProbedVideo()
        }
        return FfmpegCommands.parseProbe(result.stdout.decodeToString())
    }

    /**
     * The file a picked [uri] names. Desktop pickers hand out plain paths; a `file:` URI is
     * accepted too, as are the URIs the platform reports for its own files.
     */
    fun inputFile(uri: String): File = when {
        uri.startsWith("file:") -> File(java.net.URI(uri))
        else -> File(uri)
    }

    /**
     * What was found, looking again now and then while nothing is: a user who installs `ffmpeg`
     * while the app runs gets the video tools without restarting it (ADR 0043 §1). Looking is only
     * a few file checks; a process is spawned only once both executables exist.
     */
    private fun tools(): Tools {
        val current = detected
        if (current != null && (current.ffmpeg != null || !mayLookAgain())) return current
        return synchronized(this) {
            val found = detected
            if (found != null && (found.ffmpeg != null || !mayLookAgain())) {
                found
            } else {
                lastLookNanos = System.nanoTime()
                detect().also { detected = it }
            }
        }
    }

    private fun mayLookAgain(): Boolean = System.nanoTime() - lastLookNanos > MISS_RETRY_NANOS

    /** Locates both tools, reads the version once and logs where they are (ADR 0043 §1). */
    private fun detect(): Tools {
        // A new binary may be a different build: whatever the last one could encode says nothing.
        encoder = null
        val ffmpeg = locate(ENV_FFMPEG, FFMPEG)
        val ffprobe = locate(ENV_FFPROBE, FFPROBE)
        if (ffmpeg == null || ffprobe == null) {
            log.i { missingToolsMessage(ffmpeg, ffprobe, SYSTEM_DIRECTORIES) }
            return Tools(ffmpeg = null, ffprobe = null, version = null)
        }
        val version = probeText(listOf(ffmpeg, "-hide_banner", "-version"))
            ?.lineSequence()
            ?.firstOrNull { it.isNotBlank() }
            ?.trim()
            ?.take(VERSION_LENGTH)
        val major = FfmpegVersion.major(version)
        if (major != null && major < MINIMUM_MAJOR) {
            // An older build does not understand the arguments this app sends: treat it as absent.
            log.w { "$ffmpeg is version $major; the video tools need $MINIMUM_MAJOR or newer" }
            return Tools(ffmpeg = null, ffprobe = null, version = version)
        }
        log.i { "Video tools: ${version ?: "version unknown"} at $ffmpeg" }
        return Tools(ffmpeg = ffmpeg, ffprobe = ffprobe, version = version)
    }

    /**
     * Why the video tools are off, in one line: which of the two was not found, which one was, and
     * where the look happened. The log is the only place a sender can learn this, and saying that
     * "both are missing" when one of them is found sends them looking in the wrong place
     * (ADR 0043 §1).
     */
    fun missingToolsMessage(ffmpeg: String?, ffprobe: String?, directories: List<String>): String {
        val missing = listOf(FFMPEG to ffmpeg, FFPROBE to ffprobe).filter { it.second == null }.map { it.first }
        val found = listOf(FFMPEG to ffmpeg, FFPROBE to ffprobe)
            .filter { it.second != null }
            .joinToString(", ") { "${it.first} at ${it.second}" }
        return "Video tools off: ${missing.joinToString(" and ")} not found" +
            (if (found.isEmpty()) "" else " ($found)") +
            ". Searched PATH and ${directories.joinToString(", ")}; " +
            "set $ENV_FFMPEG and $ENV_FFPROBE to point at a build, or install one. " +
            "Until then videos are sent as picked."
    }

    private fun locate(environmentVariable: String, executable: String): String? {
        val configured = System.getenv(environmentVariable)?.trim()?.takeIf { it.isNotEmpty() }
        if (configured != null) {
            if (isDisabled(configured)) return null
            val file = File(configured)
            if (isExecutable(file)) return file.absolutePath
            log.w { "$environmentVariable does not name an executable file: not using it" }
            return null
        }
        for (directory in searchDirectories(systemPath = systemPath(), fixed = SYSTEM_DIRECTORIES)) {
            for (name in executableNames(executable, isWindows)) {
                val file = File(directory, name)
                if (isExecutable(file)) return file.absolutePath
            }
        }
        return null
    }

    private fun systemPath(): List<String> =
        System.getenv(PATH)?.split(File.pathSeparatorChar).orEmpty()

    private fun isExecutable(file: File): Boolean = file.isFile && (isWindows || file.canExecute())

    private val isWindows: Boolean by lazy {
        System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
    }

    /**
     * Runs a short `ffmpeg` query (`-version`, `-encoders`) and returns everything it wrote to
     * stdout and stderr together; `null` when it could not be started or did not finish in time.
     * Only used while locating and probing, twice per run at most.
     */
    private fun probeText(command: List<String>): String? {
        val process = try {
            ProcessBuilder(command).redirectErrorStream(true).start()
        } catch (error: IOException) {
            log.w(error) { "${command.firstOrNull()} could not be started for a version check" }
            return null
        }
        val text = AtomicReference(NO_TEXT)
        val reader = thread(name = "ffmpeg-probe", isDaemon = true) {
            runCatching { text.set(process.inputStream.readBytes().decodeToString()) }
        }
        val finished = runCatching { process.waitFor(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS) }.getOrDefault(false)
        if (!finished) {
            log.w { "${command.firstOrNull()} did not answer within ${PROBE_TIMEOUT_SECONDS}s" }
            process.destroyForcibly()
        }
        reader.join(PROBE_JOIN_MILLIS)
        return if (finished) text.get() else null
    }

    private const val ENV_FFMPEG = "METOCHAT_FFMPEG"
    private const val ENV_FFPROBE = "METOCHAT_FFPROBE"
    private const val FFMPEG = "ffmpeg"
    private const val FFPROBE = "ffprobe"
    private const val LIBX264 = "libx264"
    private const val PATH = "PATH"
    private const val NO_FFMPEG = "No ffmpeg on this machine"
    private const val NO_FFPROBE = "No ffprobe on this machine"
    private const val VERSION_LENGTH = 120
    private const val PROBE_TIMEOUT_SECONDS = 2L
    private const val MISS_RETRY_NANOS = 30_000_000_000L
    private const val PROBE_JOIN_MILLIS = 200L

    /** The oldest `ffmpeg` whose arguments this app uses (`stream_side_data`, 2018). */
    private const val MINIMUM_MAJOR = 4

    /** Where the tools usually are when the desktop session was started without a shell profile. */
    private val SYSTEM_DIRECTORIES = listOf("/opt/homebrew/bin", "/usr/local/bin", "/usr/bin", "/opt/local/bin")
}

/** `off` and `none` switch the video tools off, so the as-picked experience can be seen anywhere. */
internal fun isDisabled(setting: String): Boolean =
    setting.equals("off", ignoreCase = true) || setting.equals("none", ignoreCase = true)

/**
 * The directories to look in: what the session's `PATH` says first (the user's own build wins),
 * then the fixed directories, without repeats.
 */
internal fun searchDirectories(systemPath: List<String>, fixed: List<String>): List<String> =
    (systemPath + fixed).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

/** The names a tool can have: Windows builds usually carry `.exe`. */
internal fun executableNames(executable: String, isWindows: Boolean): List<String> =
    if (isWindows) listOf("$executable.exe", executable) else listOf(executable)

/** The major version in `ffmpeg version 6.1.1` (and in the `n6.1` builds), `null` when unreadable. */
internal object FfmpegVersion {

    fun major(version: String?): Int? = version
        ?.substringAfter(VERSION_MARKER, missingDelimiterValue = "")
        ?.trim()
        ?.dropWhile { !it.isDigit() }
        ?.takeWhile { it.isDigit() }
        ?.toIntOrNull()

    private const val VERSION_MARKER = "version "
}

/** What a tool wrote: its exit code, its stdout and what it complained about. */
internal class FfmpegResult(val exitCode: Int, val stdout: ByteArray, val stderr: String) {

    val isSuccess: Boolean get() = exitCode == 0

    /** The last thing the tool said, short enough for a log line and the sender's error. */
    val reason: String
        get() = stderr.lineSequence()
            .map { it.trim() }
            .lastOrNull { it.isNotEmpty() }
            ?.take(REASON_LENGTH)
            ?: "exit code $exitCode"

    private companion object {
        const val REASON_LENGTH = 300
    }
}

/** The local video tools could not read or write a video (ADR 0043). */
internal class FfmpegException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Runs [command] (executable first) and waits for it, **on the caller's dispatcher**. The coroutine
 * cancelling takes the process with it, so a message the user withdraws mid-encode does not keep a
 * core busy.
 *
 * The pipes are read on threads of their own — a `Process` hands out blocking streams, and a pipe
 * left unread would block the tool — but this function never blocks the coroutine on them: stdout
 * arrives through a channel and a deferred, so a cancellation is seen at the suspend point and the
 * child is killed in `finally`. No internal coroutines API is needed for it.
 */
internal suspend fun runFfmpegProcess(
    command: List<String>,
    onStdoutLine: ((String) -> Unit)? = null,
): FfmpegResult {
    val process = try {
        ProcessBuilder(command).start()
    } catch (error: IOException) {
        throw FfmpegException("${command.first()} could not be started", error)
    }
    return try {
        // The error text is handed over atomically: the reading thread and this one never share it.
        val errors = AtomicReference(NO_TEXT)
        val drain = thread(name = "ffmpeg-stderr", isDaemon = true) { errors.set(readTail(process.errorStream)) }
        val output = if (onStdoutLine != null) {
            forwardStdout(process, onStdoutLine)
            NO_BYTES
        } else {
            readStdout(process)
        }
        val exitCode = awaitExit(process)
        // The process is gone, so the drain is at its end: wait for it, but never for long.
        drain.join(DRAIN_TIMEOUT_MILLIS)
        FfmpegResult(exitCode, output, errors.get())
    } finally {
        process.destroyForcibly()
    }
}

/**
 * Everything the tool writes on stdout, read on a thread and answered here; cancelling this
 * coroutine abandons it at once (the caller's `finally` then kills the child).
 */
private suspend fun readStdout(process: Process): ByteArray {
    val output = CompletableDeferred<ByteArray>()
    thread(name = "ffmpeg-stdout", isDaemon = true) {
        output.complete(
            runCatching { process.inputStream.readBytes() }.getOrDefault(NO_BYTES),
        )
    }
    return output.await()
}

/**
 * The tool's stdout as it comes — its `-progress` reports — read on a thread and handed over one
 * line at a time. Cancelling stops the forwarding immediately.
 */
private suspend fun forwardStdout(process: Process, onLine: (String) -> Unit) {
    val lines = Channel<String>(Channel.UNLIMITED)
    thread(name = "ffmpeg-progress", isDaemon = true) {
        runCatching {
            process.inputStream.bufferedReader().use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    lines.trySend(line)
                }
            }
        }
        lines.close()
    }
    while (true) {
        val line = lines.receiveCatching().getOrNull() ?: break
        onLine(line)
    }
}

/** The exit code of [process], waited for on a thread so this coroutine stays cancellable. */
private suspend fun awaitExit(process: Process): Int {
    val exit = CompletableDeferred<Int>()
    thread(name = "ffmpeg-exit", isDaemon = true) {
        exit.complete(
            runCatching { process.waitFor() }.getOrDefault(EXIT_UNKNOWN),
        )
    }
    return exit.await()
}

/**
 * Reads what the tool complained about and keeps its **end**: a pipe left unread would block the
 * tool, and with `-v error` the one line that explains a failure is the last one.
 */
private fun readTail(stream: InputStream): String {
    val text = StringBuilder()
    val buffer = CharArray(BUFFER_CHARS)
    stream.reader().use { reader ->
        while (true) {
            val read = reader.read(buffer)
            if (read < 0) break
            text.append(buffer, 0, read)
            if (text.length > MAX_ERROR_CHARS) text.delete(0, text.length - MAX_ERROR_CHARS)
        }
    }
    return text.toString()
}

private val NO_BYTES = ByteArray(0)
private const val NO_TEXT = ""
private const val BUFFER_CHARS = 1024
private const val MAX_ERROR_CHARS = 8 * 1024
private const val DRAIN_TIMEOUT_MILLIS = 2_000L
private const val EXIT_UNKNOWN = -1
