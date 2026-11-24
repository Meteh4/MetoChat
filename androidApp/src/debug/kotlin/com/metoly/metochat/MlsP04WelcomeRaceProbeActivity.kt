@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import android.app.Activity
import android.os.Bundle
import android.util.Log
import com.metoly.metochat.core.data.e2ee.MlsP04WelcomeRaceProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Debug-only ADB entry point for the disposable P04-063 superseded-Welcome race fixture. */
class MlsP04WelcomeRaceProbeActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val action = intent.getStringExtra(EXTRA_ACTION)
        val conversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID)
        val sequence = intent.getLongExtra(EXTRA_SEQUENCE, 0L)
        val recipientDeviceId = intent.getStringExtra(EXTRA_RECIPIENT_DEVICE_ID)
        val runId = intent.getStringExtra(EXTRA_RUN_ID)
        val invalid = when {
            action !in ACTIONS -> "invalid_action"
            conversationId == null || !SAFE_COMPONENT.matches(conversationId) -> "invalid_conversation_id"
            runId == null || !SAFE_RUN_ID.matches(runId) -> "invalid_run_id"
            action == ACTION_CREATE_LOSER &&
                (recipientDeviceId == null || !SAFE_COMPONENT.matches(recipientDeviceId)) -> "invalid_recipient_device_id"
            action != ACTION_CREATE_LOSER && sequence <= 0L -> "invalid_sequence"
            else -> null
        }
        if (invalid != null) {
            report(runId?.takeIf(SAFE_RUN_ID::matches) ?: "invalid", "ERROR;code=$invalid")
            finish()
            return
        }

        val safeRunId = checkNotNull(runId)
        val safeConversationId = checkNotNull(conversationId)
        scope.launch {
            val result = try {
                when (action) {
                    ACTION_CREATE_LOSER -> MlsP04WelcomeRaceProbe.createLosingWelcome(
                        safeConversationId,
                        checkNotNull(recipientDeviceId),
                    )
                    ACTION_SUPERSEDE -> MlsP04WelcomeRaceProbe.supersedeLosingWelcome(
                        safeConversationId,
                        sequence,
                    )
                    ACTION_RECIPIENT_CHECK -> MlsP04WelcomeRaceProbe.verifyRecipientDoesNotJoin(
                        safeConversationId,
                        sequence,
                    )
                    else -> "ERROR;code=invalid_action"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                "ERROR;code=probe_failed"
            }
            report(safeRunId, result)
            finish()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun report(runId: String, result: String) {
        Log.i(LOG_TAG, "run=$runId result=$result")
    }

    private companion object {
        const val LOG_TAG = "MlsP04WelcomeRaceProbe"
        const val EXTRA_ACTION = "p04_welcome_action"
        const val EXTRA_CONVERSATION_ID = "p04_welcome_conversation_id"
        const val EXTRA_SEQUENCE = "p04_welcome_sequence"
        const val EXTRA_RECIPIENT_DEVICE_ID = "p04_welcome_recipient_device_id"
        const val EXTRA_RUN_ID = "p04_welcome_run_id"
        const val ACTION_CREATE_LOSER = "create-loser"
        const val ACTION_SUPERSEDE = "supersede"
        const val ACTION_RECIPIENT_CHECK = "recipient-check"
        val ACTIONS = setOf(ACTION_CREATE_LOSER, ACTION_SUPERSEDE, ACTION_RECIPIENT_CHECK)
        val SAFE_COMPONENT = Regex("[A-Za-z0-9_-]{1,128}")
        val SAFE_RUN_ID = Regex("[A-Za-z0-9_-]{1,64}")
    }
}
