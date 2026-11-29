@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MlsObservedForkBarrierTest {
    @Test
    fun blocksOnlyTheRecordedOwnerDeviceAndConversationUntilOverflow() {
        val barrier = MlsObservedForkBarrier(capacity = 2)
        barrier.remember("owner", "device", "conversation")
        barrier.remember("owner", "device", "conversation") // repeats do not consume capacity
        assertTrue(barrier.blocks("owner", "device", "conversation"))
        assertFalse(barrier.blocks("other", "device", "conversation"))
        assertFalse(barrier.blocks("owner", "other", "conversation"))
        assertFalse(barrier.blocks("owner", "device", "other"))
        barrier.remember("owner", "device", "second")
        assertFalse(barrier.blocks("owner", "device", "third"))
        barrier.remember("owner", "device", "third")
        assertTrue(barrier.blocks("owner", "device", "third"))
        assertTrue(barrier.blocks("other", "other", "other")) // overflow fails closed globally
    }
    @Test
    fun uncertainCommitQuarantineReleasesOnlyTheNamedKnownReceiptAndFailsClosedOnOverflow() {
        val barrier = MlsUncertainCommitBarrier(capacity = 2)
        assertTrue(barrier.begin("owner", "device", "first"))
        assertTrue(barrier.blocks("owner", "device", "first"))
        assertFalse(barrier.begin("owner", "device", "first"))
        assertFalse(barrier.blocks("owner", "device", "other"))
        barrier.finishKnownReceipt("owner", "other-device", "first")
        assertTrue(barrier.blocks("owner", "device", "first"))
        barrier.finishKnownReceipt("owner", "device", "first")
        assertFalse(barrier.blocks("owner", "device", "first"))
        assertTrue(barrier.begin("owner", "device", "first"))
        assertTrue(barrier.begin("owner", "device", "second"))
        assertFalse(barrier.begin("owner", "device", "third"))
        assertTrue(barrier.blocks("other", "device", "other"))
        barrier.finishKnownReceipt("owner", "device", "first")
        assertTrue(barrier.blocks("owner", "device", "first")) // overflow remains fail-closed
    }

}
