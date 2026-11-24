@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import android.app.Activity
import android.os.Bundle
import android.util.Log
import com.metoly.metochat.core.data.e2ee.MlsSelfUpdateProbe
import com.metoly.metochat.core.data.e2ee.MlsSelfUpdateProbeResult
import com.metoly.metochat.core.data.e2ee.MlsSelfUpdateProbeSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** Debug-only ADB entry point for the P04-068 two-device self-update verification. */
class MlsSelfUpdateProbeActivity : Activity(), KoinComponent {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val probe: MlsSelfUpdateProbe by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val action = intent.getStringExtra(EXTRA_ACTION)
        val conversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID)
        val runId = intent.getStringExtra(EXTRA_RUN_ID)
        val argumentRefusal = when {
            action !in setOf(ACTION_SNAPSHOT, ACTION_UPDATE, ACTION_SYNC, ACTION_PREPARE, ACTION_NEW_TEST_DEVICE) -> "invalid_action"
            conversationId == null -> "conversation_id_missing"
            !SAFE_CONVERSATION_ID.matches(conversationId) -> "conversation_id_invalid"
            runId == null -> "run_id_missing"
            !SAFE_RUN_ID.matches(runId) -> "run_id_invalid"
            else -> null
        }
        if (argumentRefusal != null) {
            report(runId?.takeIf(SAFE_RUN_ID::matches) ?: "invalid", "ERROR;code=$argumentRefusal")
            finish()
            return
        }
        val validAction = checkNotNull(action)
        val validConversationId = checkNotNull(conversationId)
        val validRunId = checkNotNull(runId)

        scope.launch {
            val result = try {
                when (validAction) {
                    ACTION_SNAPSHOT -> when (val inspected = probe.inspectSnapshot(validConversationId)) {
                        is MlsSelfUpdateProbeResult.Ready -> formatSnapshot("SNAPSHOT", inspected.snapshot)
                        is MlsSelfUpdateProbeResult.Refused -> "REFUSED;code=${inspected.code}"
                    }
                    ACTION_UPDATE -> probe.performSelfUpdate(validConversationId)?.let {
                        formatSnapshot("UPDATED", it)
                    } ?: "REFUSED;code=self_update_or_receipt_rejected"
                    ACTION_SYNC -> probe.synchronizeAndSnapshot(validConversationId)?.let {
                        formatSnapshot("SYNCED", it)
                    } ?: "REFUSED;code=sync_or_commit_rejected"
                    ACTION_PREPARE -> {
                        val ready = probe.prepareConversation(validConversationId)
                        if (ready) {
                            "PREPARE;conversation_ready=true"
                        } else {
                            // The coordinator deliberately exposes a boolean preparation contract. On
                            // refusal, inspect native group state so the device log distinguishes a
                            // missing group from a present-but-unusable one without changing MLS state.
                            val diagnostic = when (val inspected = probe.inspectSnapshot(validConversationId)) {
                                is MlsSelfUpdateProbeResult.Ready -> "local_group_readable"
                                is MlsSelfUpdateProbeResult.Refused -> inspected.code
                            }
                            "PREPARE;conversation_ready=false;diagnostic=$diagnostic"
                        }
                    }
                    ACTION_NEW_TEST_DEVICE -> "NEW_TEST_DEVICE;rotated=${probe.rotateTestInstallationIdentity()}"
                    else -> "ERROR;code=invalid_action"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                "ERROR;code=probe_failed"
            }
            report(validRunId, result)
            finish()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun formatSnapshot(prefix: String, snapshot: MlsSelfUpdateProbeSnapshot): String =
        "$prefix;epoch=${snapshot.epoch};accepted_updates=${snapshot.acceptedUpdateCount};" +
            "epoch_authenticator_sha256=${snapshot.epochAuthenticatorFingerprint}"

    private fun report(runId: String, result: String) {
        // Never include account, device, conversation, raw authenticator, or commit bytes in logs.
        Log.i(LOG_TAG, "run=$runId result=$result")
    }

    private companion object {
        const val LOG_TAG = "MlsSelfUpdateProbe"
        const val EXTRA_ACTION = "mls_self_update_action"
        const val EXTRA_CONVERSATION_ID = "mls_self_update_conversation_id"
        const val EXTRA_RUN_ID = "mls_self_update_run_id"
        const val ACTION_SNAPSHOT = "snapshot"
        const val ACTION_UPDATE = "update"
        const val ACTION_SYNC = "sync"
        const val ACTION_PREPARE = "prepare"
        const val ACTION_NEW_TEST_DEVICE = "new_test_device"
        val SAFE_CONVERSATION_ID = Regex("[A-Za-z0-9_-]{1,128}")
        val SAFE_RUN_ID = Regex("[A-Za-z0-9_-]{1,64}")
    }
}
