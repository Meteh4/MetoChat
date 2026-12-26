@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.local

import com.metoly.metochat.core.database.LocalDatabaseAvailability
import com.metoly.metochat.core.database.LocalDatabaseState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * Why the app cannot be used, if it cannot (P01-037).
 *
 * One value, because the person sees one screen: whether the block came from a database this build cannot read or from an erase that did not finish is a difference in the
 * *message*, not in the fact that nothing may proceed.
 */
public sealed interface BlockedReason {

    /** The file belongs to a newer build (or a schema this one does not migrate). Nothing has been erased, and the history is intact. */
    public data class SchemaIncompatible(val storedVersion: Int, val supportedVersion: Int) : BlockedReason

    /** The file exists but cannot be read. Recovering is the person's decision, never a fallback in code. */
    public data class StorageUnreadable(val detail: String) : BlockedReason

    /**
     * An erase that had to finish before anything else could. *Which* account the device was being handed
     * to is deliberately not carried here: this is the type a screen renders, and after a handover that
     * failed mid-way the person at the screen may already be the account that arrives next -- naming the
     * departing one would tell them who it was (P02-034). The identity stays in
     * [LocalOwnerState.EraseFailed], where the retry needs it, and does not cross into the block.
     */
    public data object EraseUnfinished : BlockedReason
}

/**
 * The gate the screen renders: `null` while the app may be used, a [BlockedReason] while it may not.
 *
 * `null` is also the answer while the database probe has not measured anything yet — the app does not claim "fine" before it knows, and the same `null` covers "still
 * checking" and "verified usable". The difference is deliberate: the screen is a *block*, so the only question it answers is whether to show one.
 */
public class LocalBlockedState internal constructor(
    availability: LocalDatabaseAvailability,
    private val owner: LocalDataOwner,
    scope: CoroutineScope,
) {

    public val reason: StateFlow<BlockedReason?> =
        combine(availability.state, owner.state) { database, ownerState -> blockedBy(database, ownerState) }
            .stateIn(scope = scope, started = SharingStarted.Eagerly, initialValue = null)

    /**
     * The recovery the screen offers. Answers whether the block is gone; a retry that changed nothing must not close the screen.
     */
    public suspend fun retry(): Boolean = owner.retryErase()

    private fun blockedBy(database: LocalDatabaseState?, ownerState: LocalOwnerState): BlockedReason? = when {
        database is LocalDatabaseState.Incompatible ->
            BlockedReason.SchemaIncompatible(storedVersion = database.storedVersion, supportedVersion = database.supportedVersion)
        database is LocalDatabaseState.Corrupt -> BlockedReason.StorageUnreadable(detail = database.detail)
        ownerState is LocalOwnerState.EraseFailed -> BlockedReason.EraseUnfinished
        // `null` (not measured yet) and `Ready` alike: no block. The screen is a block, not a progress indicator.
        else -> null
    }
}
