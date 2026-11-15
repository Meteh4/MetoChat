@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import android.app.Activity
import android.os.Bundle
import android.os.Process
import android.util.Log
import com.metoly.metochat.core.data.e2ee.MlsReceiveProcessDeathProbe
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private fun Throwable.probeFailureCode(): String = when (this) {
    is kotlinx.coroutines.CancellationException -> "cancelled"
    is IllegalArgumentException -> "invalid_input"
    else -> "unexpected_failure"
}

/** Debug-only target-process entry point used by MlsReceiveProcessDeathTest. */
class MlsReceiveProcessDeathProbeActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val runId = intent.getStringExtra(EXTRA_RUN_ID)
        val phase = intent.getStringExtra(EXTRA_PHASE)
        if (runId.isNullOrBlank() || phase.isNullOrBlank()) {
            finish()
            return
        }

        scope.launch {
            val report = runCatching {
                when (phase) {
                    PHASE_STAGE_PRE, PHASE_STAGE_POST ->
                        MlsReceiveProcessDeathProbe.stage(runId, phase.removePrefix("stage-"))
                    PHASE_RECOVER, PHASE_RECOVER_AND_KILL ->
                        MlsReceiveProcessDeathProbe.recover(runId)
                    else -> error("unknown process-death probe phase")
                }
            }.getOrElse { failure ->
                "ERROR;code=${failure.probeFailureCode()}"
            }
            val durableReport = "$report;pid=${Process.myPid()}"
            writeReport(runId, phase, durableReport)
            Log.i(LOG_TAG, "run=$runId phase=$phase report=$durableReport")

            if (phase == PHASE_STAGE_PRE || phase == PHASE_STAGE_POST || phase == PHASE_RECOVER_AND_KILL) {
                // Deliberately terminate the target application process, not the instrumentation
                // process. The next probe launch must recover the same Room/protected-store rows.
                Process.killProcess(Process.myPid())
            } else {
                finish()
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun writeReport(runId: String, phase: String, report: String) {
        // The activity is debug-only but exported for the instrumentation driver; keep malformed
        // external extras from escaping the app's private report directory.
        val safeRunId = runId.replace(UNSAFE_REPORT_COMPONENT, "_").take(MAX_REPORT_COMPONENT_LENGTH)
        val safePhase = phase.replace(UNSAFE_REPORT_COMPONENT, "_").take(MAX_REPORT_COMPONENT_LENGTH)
        val reportFile = File(filesDir, "$safeRunId-$safePhase.txt")
        FileOutputStream(reportFile).use { output ->
            output.write(report.toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
    }

    private companion object {
        const val LOG_TAG = "MlsProcessDeathProbe"
        const val EXTRA_RUN_ID = "mls_process_death_run_id"
        const val EXTRA_PHASE = "mls_process_death_phase"
        const val PHASE_STAGE_PRE = "stage-pre"
        const val PHASE_STAGE_POST = "stage-post"
        const val PHASE_RECOVER = "recover"
        const val PHASE_RECOVER_AND_KILL = "recover-kill"
        const val MAX_REPORT_COMPONENT_LENGTH = 64
        val UNSAFE_REPORT_COMPONENT = Regex("[^A-Za-z0-9_-]")
    }
}
