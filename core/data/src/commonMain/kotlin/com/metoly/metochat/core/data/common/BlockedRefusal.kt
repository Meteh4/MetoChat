@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.common

import co.touchlab.kermit.Logger

private val log = Logger.withTag("BlockedRefusal")

/** Which action the database refused with `MC017`; the label is diagnostic only. */
internal enum class BlockedAction(val label: String) {
    Message("Sending a message"),
    Conversation("A conversation action"),
    Friendship("A friendship action"),
}

/**
 * The database refuses an action with `MC017` while either user has blocked the other (ADR 0029 §3).
 * That reason is private: a block is one-directional and only the blocker may read it. The UI
 * reports such a refusal with exactly the same words as any other unexplained failure, so the
 * sender — who may be the blocked user — cannot tell a block from a broken send.
 *
 * The reason lives here instead, in an English Kermit line without personal data (R-LANG-4, §13):
 * support and diagnostics still read `Blocked` there. The callers are the `Throwable.to…Error()`
 * boundaries — the single point every `MC017` passes through on its way to a typed domain error —
 * so no repository or screen can forget to record it, and no UI surface has to know the reason.
 */
internal fun BlockedAction.diagnosticMessage(): String =
    "$label refused: Blocked (${RemoteErrorCodes.USER_BLOCKED}); " +
        "a generic failure is shown to the sender (ADR 0029 §3)"

/** Emits the [diagnosticMessage] lazily, so the line costs nothing when the severity filters it. */
internal fun logBlockedRefusal(action: BlockedAction) {
    log.i { action.diagnosticMessage() }
}
