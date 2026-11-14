package com.metoly.metochat

import android.content.ComponentName
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the real Android target process, Room journal, protected provider fence, and startup
 * recovery boundary. The debug activity stages a prepared receive in the target process and kills
 * that process with Process.killProcess; this test only drives the boundary and reads the durable
 * report after the next target-process launch.
 *
 * The test intentionally requires an already authenticated owner. It must not manufacture an
 * owner id or replace the production Koin graph: doing so would bypass the owner/device binding
 * this evidence is meant to exercise.
 */
@RunWith(AndroidJUnit4::class)
class MlsReceiveProcessDeathTest {

    @Test
    fun preparedPreStateRollsBackAndRemainsSafeAcrossASecondRecovery() {
        val runId = newRunId("pre")

        killProbeProcess()
        val staged = runPhase(runId, PHASE_STAGE_PRE)
        assertTrue("stage did not complete: $staged", staged.startsWith("STAGED;mode=pre;"))

        val firstRecovery = runPhase(runId, PHASE_RECOVER_AND_KILL)
        assertRecovery(
            report = firstRecovery,
            expectedProvider = "pre",
            expectedRepaired = "0",
            expectedRolledBack = "1",
            expectedPending = "0",
            expectedEvents = "0",
            expectedDedupe = "0",
        )

        // A second probe-process start must not reprocess or release the prepared receive.
        val secondRecovery = runPhase(runId, PHASE_RECOVER_AND_KILL)
        assertRecovery(
            report = secondRecovery,
            expectedProvider = "pre",
            expectedRepaired = "0",
            expectedRolledBack = "0",
            expectedPending = "0",
            expectedEvents = "0",
            expectedDedupe = "0",
        )
    }

    @Test
    fun preparedPostStateRepairsApplicationRowsExactlyOnceAcrossASecondRecovery() {
        val runId = newRunId("post")

        killProbeProcess()
        val staged = runPhase(runId, PHASE_STAGE_POST)
        assertTrue("stage did not complete: $staged", staged.startsWith("STAGED;mode=post;"))

        val firstRecovery = runPhase(runId, PHASE_RECOVER_AND_KILL)
        assertRecovery(
            report = firstRecovery,
            expectedProvider = "post",
            expectedRepaired = "1",
            expectedRolledBack = "0",
            expectedPending = "0",
            expectedEvents = "1",
            expectedDedupe = "1",
        )

        // Reopening the probe process must see the same committed event and marker, not duplicate either.
        val secondRecovery = runPhase(runId, PHASE_RECOVER_AND_KILL)
        assertRecovery(
            report = secondRecovery,
            expectedProvider = "post",
            expectedRepaired = "0",
            expectedRolledBack = "0",
            expectedPending = "0",
            expectedEvents = "1",
            expectedDedupe = "1",
        )
    }

    private fun assertRecovery(
        report: String,
        expectedProvider: String,
        expectedRepaired: String,
        expectedRolledBack: String,
        expectedPending: String,
        expectedEvents: String,
        expectedDedupe: String,
    ) {
        assertFalse("target process reported a probe failure: $report", report.startsWith("ERROR;"))
        val fields = report.split(';').drop(1).mapNotNull { field ->
            val separator = field.indexOf('=')
            if (separator <= 0) null else field.substring(0, separator) to field.substring(separator + 1)
        }.toMap()
        assertEquals("Ready", fields["state"])
        assertEquals(expectedProvider, fields["provider"])
        assertEquals(expectedRepaired, fields["repaired"])
        assertEquals(expectedRolledBack, fields["rolledBack"])
        assertEquals(expectedPending, fields["pending"])
        assertEquals(expectedEvents, fields["events"])
        assertEquals(expectedDedupe, fields["dedupe"])
    }

    private fun runPhase(runId: String, phase: String): String {
        val reportName = "$runId-$phase.txt"
        clearReport(reportName)

        val intent = Intent().apply {
            component = ComponentName(targetContext.packageName, PROBE_ACTIVITY)
            putExtra(EXTRA_RUN_ID, runId)
            putExtra(EXTRA_PHASE, phase)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        targetContext.startActivity(intent)

        val deadline = SystemClock.elapsedRealtime() + REPORT_TIMEOUT_MILLIS
        var report: String? = null
        while (SystemClock.elapsedRealtime() < deadline) {
            report = readReport(reportName)
            if (report != null) break
            SystemClock.sleep(REPORT_POLL_MILLIS)
        }
        assertTrue("timed out waiting for $reportName", report != null)
        val completed = report.orEmpty()
        if (
            phase == PHASE_STAGE_PRE ||
            phase == PHASE_STAGE_POST ||
            phase == PHASE_RECOVER_AND_KILL
        ) {
            awaitProcessGone(completed)
        }
        return completed
    }

    private fun awaitProcessGone(report: String) {
        val pid = report
            .split(';')
            .firstOrNull { it.startsWith("pid=") }
            ?.removePrefix("pid=")
            ?.toIntOrNull()
            ?: error("process-death report did not include the target pid: $report")
        val deadline = SystemClock.elapsedRealtime() + PROCESS_DEATH_TIMEOUT_MILLIS
        while (SystemClock.elapsedRealtime() < deadline) {
            val pids = shell("pidof ${targetContext.packageName}")
                .trim()
                .split(Regex("\\s+"))
                .filter { it.isNotBlank() }
                .mapNotNull { it.toIntOrNull() }
            if (pid !in pids) return
            SystemClock.sleep(REPORT_POLL_MILLIS)
        }
        assertTrue("target pid $pid survived the deliberate process kill", false)
    }

    private fun clearReport(reportName: String) {
        File(targetContext.filesDir, reportName).delete()
        shell("run-as ${targetContext.packageName} rm -f files/$reportName")
    }

    private fun readReport(reportName: String): String? {
        val direct = File(targetContext.filesDir, reportName)
        if (direct.isFile && direct.length() > 0L) {
            return direct.readText(Charsets.UTF_8)
        }
        return shell("run-as ${targetContext.packageName} cat files/$reportName")
            .takeIf { it.isNotEmpty() }
    }

    private fun shell(command: String): String {
        val descriptor = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
            String(input.readBytes(), Charsets.UTF_8)
        }
    }

    private fun killProbeProcess() {
        val pids = shell("pidof $PROBE_PROCESS").trim()
        if (pids.isNotEmpty()) {
            shell("kill -9 $pids")
            SystemClock.sleep(PROCESS_SETTLE_MILLIS)
        }
    }

    private fun newRunId(prefix: String): String =
        "$prefix-${UUID.randomUUID()}".lowercase()

    private companion object {
        const val PROBE_ACTIVITY = "com.metoly.metochat.MlsReceiveProcessDeathProbeActivity"
        const val PROBE_PROCESS = "com.metoly.metochat:mls_process_death_probe"
        const val EXTRA_RUN_ID = "mls_process_death_run_id"
        const val EXTRA_PHASE = "mls_process_death_phase"
        const val PHASE_STAGE_PRE = "stage-pre"
        const val PHASE_STAGE_POST = "stage-post"
        const val PHASE_RECOVER_AND_KILL = "recover-kill"
        const val REPORT_TIMEOUT_MILLIS = 45_000L
        const val PROCESS_DEATH_TIMEOUT_MILLIS = 10_000L
        const val REPORT_POLL_MILLIS = 100L
        const val PROCESS_SETTLE_MILLIS = 300L

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val targetContext = instrumentation.targetContext
    }
}
