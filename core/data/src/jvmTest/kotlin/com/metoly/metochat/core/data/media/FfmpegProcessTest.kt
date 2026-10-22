@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * The half of ADR 0043 that can actually break: a child process, its pipes, its exit code and its
 * cancellation. No `ffmpeg` is needed — the machine's own shell stands in for it — so the runner is
 * covered wherever a POSIX shell exists, and the locator/version rules are pure and covered
 * everywhere.
 */
class FfmpegProcessTest {

    @Test
    fun aSuccessfulRunReportsItsExitCodeAndItsOutput() = runBlocking {
        if (!posixShell) return@runBlocking
        val lines = mutableListOf<String>()

        val result = withContext(Dispatchers.IO) {
            runFfmpegProcess(shell("printf 'out_time_us=500000\\n'; exit 0")) { lines += it }
        }

        assertTrue(result.isSuccess)
        assertEquals(listOf("out_time_us=500000"), lines)
        // What the progress reader makes of it: the half of a second-long output that was written.
        assertEquals(0.5f, FfmpegCommands.progress(lines.single(), totalMillis = 1_000))
        assertTrue(result.stdout.isEmpty())
    }

    @Test
    fun aFailingRunKeepsTheLastThingTheToolSaid() = runBlocking {
        if (!posixShell) return@runBlocking
        val result = withContext(Dispatchers.IO) {
            runFfmpegProcess(shell("echo 'first problem' >&2; echo 'Invalid data found' >&2; exit 1"))
        }

        assertFalse(result.isSuccess)
        assertEquals(1, result.exitCode)
        assertEquals("Invalid data found", result.reason)
    }

    @Test
    fun theEndOfALongComplaintSurvivesAndTheBeginningDoesNot() = runBlocking {
        if (!posixShell) return@runBlocking
        // 12 000 characters pass through a pipe that only keeps its tail: the fatal line is last.
        val result = withContext(Dispatchers.IO) {
            runFfmpegProcess(shell("yes 'padding' | head -n 1500 >&2; echo 'the real reason' >&2; exit 2"))
        }

        assertFalse(result.isSuccess)
        assertEquals("the real reason", result.reason)
        assertTrue(result.stderr.length <= 8 * 1024)
    }

    @Test
    fun stdoutIsAllOfWhatTheToolWroteWhenNobodyReadsIt() = runBlocking {
        if (!posixShell) return@runBlocking
        val result = withContext(Dispatchers.IO) {
            runFfmpegProcess(shell("printf 'a b c'"), onStdoutLine = null)
        }

        assertTrue(result.isSuccess)
        assertEquals("a b c", result.stdout.decodeToString())
    }

    @Test
    fun aCancelledSendTakesItsProcessWithIt() = runBlocking {
        if (!posixShell) return@runBlocking
        val started = System.nanoTime()

        withTimeout(10_000) {
            coroutineScope {
                val job = launch(Dispatchers.IO) {
                    runFfmpegProcess(shell("sleep 30; echo done"))
                }
                delay(300)
                job.cancel()
                job.join()
            }
        }

        // The kill is what lets the blocked read return: a cancel cannot wait for the whole encode.
        val elapsedMillis = (System.nanoTime() - started) / 1_000_000
        assertTrue(elapsedMillis < 8_000, "cancelling took $elapsedMillis ms")
    }

    @Test
    fun aMissingExecutableIsAnErrorNotACrash() = runBlocking {
        val error = runCatching {
            withContext(Dispatchers.IO) {
                runFfmpegProcess(listOf("/nonexistent/ffmpeg", "-version"), onStdoutLine = null)
            }
        }.exceptionOrNull()

        assertNotNull(error)
        assertTrue(error is FfmpegException)
    }

    @Test
    fun theMissingToolsLineNamesWhichOneIsMissingAndWhereItLooked() {
        // Half a pair is the confusing case: ffprobe there, ffmpeg not, and a log line that says
        // "both are missing" sends the user to reinstall what they already have.
        val message = Ffmpeg.missingToolsMessage(
            ffmpeg = null,
            ffprobe = "/usr/bin/ffprobe",
            directories = listOf("/opt/homebrew/bin", "/usr/bin"),
        )

        assertContains(message, "ffmpeg not found")
        assertFalse("ffmpeg and ffprobe not found" in message)
        assertContains(message, "ffprobe at /usr/bin/ffprobe")
        assertContains(message, "/opt/homebrew/bin")
        assertContains(message, "METOCHAT_FFMPEG")
        assertContains(message, "videos are sent as picked")

        val both = Ffmpeg.missingToolsMessage(null, null, listOf("/usr/bin"))
        assertContains(both, "ffmpeg and ffprobe not found")
        assertFalse("(" in both)
    }

    @Test
    fun theLocatorLooksAtThePathFirstThenTheFixedDirectories() {
        assertEquals(
            listOf("/home/me/bin", "/usr/bin", "/opt/homebrew/bin"),
            searchDirectories(
                systemPath = listOf("/home/me/bin", " ", "/usr/bin"),
                fixed = listOf("/opt/homebrew/bin", "/usr/bin"),
            ),
        )
    }

    @Test
    fun offAndNoneSwitchTheToolsOffAndAnythingElseDoesNot() {
        assertTrue(isDisabled("off"))
        assertTrue(isDisabled("OFF"))
        assertTrue(isDisabled(" none "))
        assertFalse(isDisabled("/usr/local/bin/ffmpeg"))
        assertFalse(isDisabled(""))
    }

    @Test
    fun windowsToolsMayCarryTheExeSuffix() {
        assertEquals(listOf("ffmpeg.exe", "ffmpeg"), executableNames("ffmpeg", isWindows = true))
        assertEquals(listOf("ffmpeg"), executableNames("ffmpeg", isWindows = false))
    }

    @Test
    fun theVersionIsReadFromWhatTheToolPrints() {
        assertEquals(6, FfmpegVersion.major("ffmpeg version 6.1.1 Copyright (c) 2000-2023"))
        assertEquals(4, FfmpegVersion.major("ffmpeg version 4.4.2-0ubuntu0.22.04.1"))
        assertEquals(7, FfmpegVersion.major("ffmpeg version n7.0.2"))
        assertNull(FfmpegVersion.major("something else entirely"))
        assertNull(FfmpegVersion.major(null))
    }

    /** A command line that runs [script] through the machine's shell. */
    private fun shell(script: String): List<String> = listOf(SH, "-c", script)

    private companion object {
        const val SH = "/bin/sh"

        /** Windows and a bare JRE have no `/bin/sh`: those cases are Linux and macOS only. */
        val posixShell: Boolean = File(SH).canExecute()
    }
}
