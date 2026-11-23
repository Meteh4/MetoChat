@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.domain.device

import kotlinx.serialization.Serializable

/** Aggregate result of an explicit user-requested recovery scan across this device's joined MLS groups. */
@Serializable
public data class MlsCommitRecoverySummary(
    public val available: Boolean = true,
    public val eligibleGroups: Int = 0,
    public val recovered: Int = 0,
    public val noRejectedCommit: Int = 0,
    public val refused: Int = 0,
)
