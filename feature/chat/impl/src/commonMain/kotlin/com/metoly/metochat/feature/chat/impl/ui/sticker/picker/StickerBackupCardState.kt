@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.picker

import com.metoly.metochat.core.model.sticker.StickerBackupDelayReason
import com.metoly.metochat.core.model.sticker.StickerBackupStatus

/**
 * What the picker's backup card shows, decided outside the composable.
 *
 * The card is three states with one rule that is easy to get wrong and expensive to get wrong: a
 * retry is offered **only** when a tap can do something. While the device is offline the
 * synchronizer deliberately ignores the request (a tap would change nothing on screen), so the
 * offline state must not grow a button. Deciding that here — and testing it — keeps the rule out of
 * a `when` buried in a layout, where no test in this repository can reach it (there is still no
 * Compose UI-test harness: see the review's P2-4/B-10).
 */
internal sealed interface StickerBackupCardState {

    /** Nothing is drawn: every local change reached the account. */
    data object Hidden : StickerBackupCardState

    /** A pass is running; [pendingChanges] rows are on their way. */
    data class Progress(val pendingChanges: Int) : StickerBackupCardState

    /**
     * The backup cannot catch up yet: [pendingChanges] rows wait because [reason], and [canRetry]
     * says whether this state offers the action.
     */
    data class Delayed(
        val pendingChanges: Int,
        val reason: StickerBackupDelayReason,
        val canRetry: Boolean,
    ) : StickerBackupCardState
}

/**
 * Maps the synchronizer's status to the card's state.
 *
 * A failed attempt is the only state a tap can improve: it restarts the growing pause. Offline, the
 * backup resumes by itself when the connection returns, so the card only explains and waits.
 */
internal fun stickerBackupCardStateOf(status: StickerBackupStatus): StickerBackupCardState = when (status) {
    StickerBackupStatus.UpToDate -> StickerBackupCardState.Hidden
    is StickerBackupStatus.BackingUp -> StickerBackupCardState.Progress(status.pendingChanges)
    is StickerBackupStatus.Delayed -> StickerBackupCardState.Delayed(
        pendingChanges = status.pendingChanges,
        reason = status.reason,
        canRetry = status.reason == StickerBackupDelayReason.Retrying,
    )
}
