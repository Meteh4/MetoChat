@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification

import com.metoly.metochat.core.domain.message.repository.MlsReadBoundary
import com.metoly.metochat.core.model.message.MessageId
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotificationReadOrderTest {
    @Test
    fun anAuthenticatedReadBoundaryMustHaveAPositiveDeliveryOrder() {
        assertFailsWith<IllegalArgumentException> { MlsReadBoundary.Ready(MessageId("message"), 0) }
        assertFailsWith<IllegalArgumentException> { MlsReadBoundary.Ready(MessageId("message"), -1) }
        MlsReadBoundary.Ready(MessageId("message"), 1)
    }

    @Test
    fun staleOrUnknownMlsReadCannotDismissNewerOrUnnumberedAlerts() {
        assertFalse(NotificationReadOrder.mayDismiss("mls", 12, "mls", 11))
        assertFalse(NotificationReadOrder.mayDismiss("mls", 12, "mls", null))
        assertFalse(NotificationReadOrder.mayDismiss("mls", null, "mls", 12))
        assertFalse(NotificationReadOrder.mayDismiss("mls", 12, null, null))
        assertFalse(NotificationReadOrder.mayDismiss(null, null, "mls", 12))
        assertTrue(NotificationReadOrder.mayDismiss("mls", 12, "mls", 12))
        assertTrue(NotificationReadOrder.mayDismiss("mls", 12, "mls", 13))
    }

    @Test
    fun legacyReadsKeepTheirOwnThreadButCannotCrossTheProtocolBoundary() {
        assertTrue(NotificationReadOrder.mayDismiss(null, null, null, null))
        assertFalse(NotificationReadOrder.mayDismiss("mls", 4, null, null))
        assertFalse(NotificationReadOrder.mayDismiss(null, null, "unknown", 7))
    }

    @Test
    fun delayedOrUnnumberedAlertAfterDurableReadCannotBeReposted() {
        assertTrue(NotificationReadOrder.mayShowAfterRead(null, 3))
        assertTrue(NotificationReadOrder.mayShowAfterRead(null, null))
        assertFalse(NotificationReadOrder.mayShowAfterRead(8, null))
        assertFalse(NotificationReadOrder.mayShowAfterRead(8, 7))
        assertFalse(NotificationReadOrder.mayShowAfterRead(8, 8))
        assertTrue(NotificationReadOrder.mayShowAfterRead(8, 9))
    }

    @Test
    fun outOfOrderMlsAlertsCannotOverwriteAKnownNewerDelivery() {
        assertFalse(NotificationReadOrder.mayReplaceMls(10, 9))
        assertFalse(NotificationReadOrder.mayReplaceMls(10, null))
        assertTrue(NotificationReadOrder.mayReplaceMls(10, 10))
        assertTrue(NotificationReadOrder.mayReplaceMls(null, 10))
    }
}
