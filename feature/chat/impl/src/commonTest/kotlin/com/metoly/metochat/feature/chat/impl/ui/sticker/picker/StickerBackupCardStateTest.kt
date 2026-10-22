@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.picker

import com.metoly.metochat.core.model.sticker.StickerBackupDelayReason
import com.metoly.metochat.core.model.sticker.StickerBackupStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The card's decisions, tested without Compose.
 *
 * The repository still has no `runComposeUiTest` harness (see the review's P2-4/B-10), so what can
 * be pinned here is not the pixels but the rule that costs the user something when it is wrong: the
 * card draws nothing while the library is safe, and it offers the retry only where a tap can help.
 */
class StickerBackupCardStateTest {

    @Test
    fun aSafeLibraryDrawsNothing() {
        assertEquals(
            StickerBackupCardState.Hidden,
            stickerBackupCardStateOf(StickerBackupStatus.UpToDate),
            "no card is a feature: nothing to read, nothing to dismiss",
        )
    }

    @Test
    fun aRunningPassShowsTheCountWithoutAnAction() {
        val card = assertIs<StickerBackupCardState.Progress>(
            stickerBackupCardStateOf(StickerBackupStatus.BackingUp(pendingChanges = 3)),
        )

        assertEquals(3, card.pendingChanges)
    }

    @Test
    fun aFailedAttemptOffersTheRetry() {
        val card = assertIs<StickerBackupCardState.Delayed>(
            stickerBackupCardStateOf(
                StickerBackupStatus.Delayed(
                    pendingChanges = 2,
                    reason = StickerBackupDelayReason.Retrying,
                ),
            ),
        )

        assertEquals(2, card.pendingChanges)
        assertEquals(StickerBackupDelayReason.Retrying, card.reason)
        assertTrue(card.canRetry, "the tap restarts the pause; the card must offer it")
    }

    @Test
    fun anOfflineDeviceExplainsAndWaitsInsteadOfOfferingADeadButton() {
        val card = assertIs<StickerBackupCardState.Delayed>(
            stickerBackupCardStateOf(
                StickerBackupStatus.Delayed(
                    pendingChanges = 4,
                    reason = StickerBackupDelayReason.Offline,
                ),
            ),
        )

        assertEquals(4, card.pendingChanges)
        assertEquals(StickerBackupDelayReason.Offline, card.reason)
        assertFalse(
            card.canRetry,
            "offline the synchronizer ignores the request; a button here would be a silent no-op",
        )
    }
}
