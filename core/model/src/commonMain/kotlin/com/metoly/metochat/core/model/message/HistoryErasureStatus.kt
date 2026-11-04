@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import kotlinx.serialization.Serializable

/** Status of this installation's locally hidden MLS history in the CURRENT account backup.
 * Never evidence about an old replayed backup snapshot or another device's local copies. */
@Serializable
public enum class HistoryErasureStatus {
    /** No authenticated local hidden records (or this installation has no local MLS group). */
    NotApplicable,
    /** At least one local hide lacks a verified server tombstone, or the server is unreachable. */
    Pending,
    /** Every local hide has a server tombstone and no current archive record on this server. */
    ServerConfirmed,
    /** The local vault or account could not be read; no claim about erasure can be made. */
    Unavailable,
}
