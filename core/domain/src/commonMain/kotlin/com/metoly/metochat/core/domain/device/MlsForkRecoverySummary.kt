@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.domain.device

import kotlinx.serialization.Serializable

/** The verdict one explicit user-confirmed fork-recovery request came back with (P04-059). */
@Serializable
public enum class MlsForkRecoveryStatus {
    /** The staged recovery commit matched its DS receipt and was flushed on this device. */
    Recovered,

    /** The attempt ran and failed; the conversation stays blocked and the attempt was spent. */
    Failed,

    /** No recorded suspicion exists for this conversation; nothing was attempted. */
    NotSuspected,

    /** The attempt bound is spent; no further attempt is made until the verdict changes. */
    Stopped,

    /** Recovery could not run safely (no wired helper, unreadable record, or a failed reservation). */
    Unavailable,
}

/**
 * Result of one explicit user-confirmed ADR 0078 §2 fork-recovery request. [attemptsStarted] is
 * the durable attempt count the coordinator reserved for this request (1-based), or 0 when no
 * attempt was spent.
 */
@Serializable
public data class MlsForkRecoverySummary(
    public val status: MlsForkRecoveryStatus = MlsForkRecoveryStatus.Unavailable,
    public val attemptsStarted: Int = 0,
)
