@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The one route table behind P03-048: what an outbox row may be sent with, given what it already
 * carries. The point of these cases is the two refusals — a blocked MLS row must not become a legacy
 * group send, and a group nobody resolved must not become a plaintext send.
 */
class OutgoingMlsRouteTest {

    @Test
    fun anMlsBoundRowGoesToTheMlsRouteOnlyWhenThatRouteExists() {
        assertEquals(OutgoingMlsRoute.Mls, outgoingMlsRoute(mlsBound = true, mlsAvailable = true, groupSealed = true))
        // A sealed group whose MLS route vanished is blocked, never handed to the legacy cipher: the
        // canonical client id already names one MLS epoch.
        assertEquals(OutgoingMlsRoute.Blocked, outgoingMlsRoute(mlsBound = true, mlsAvailable = false, groupSealed = true))
        // Same answer for a direct conversation: the envelope decides, not the conversation kind.
        assertEquals(OutgoingMlsRoute.Blocked, outgoingMlsRoute(mlsBound = true, mlsAvailable = false, groupSealed = false))
    }

    @Test
    fun aNewGroupSendUsesMlsWhenItIsAvailableAndTheLegacyCipherOtherwise() {
        assertEquals(OutgoingMlsRoute.Mls, outgoingMlsRoute(mlsBound = false, mlsAvailable = true, groupSealed = true))
        // The deployed rollout state (ADR 0057) still owns groups MLS has not taken over. That is the
        // sealed group path, not plaintext: the gate above refuses an unknown or disabled answer.
        assertEquals(OutgoingMlsRoute.LegacyGroup, outgoingMlsRoute(mlsBound = false, mlsAvailable = false, groupSealed = true))
    }

    @Test
    fun aConversationThatIsNotAGroupStaysOnTheDirectPath() {
        assertEquals(OutgoingMlsRoute.Direct, outgoingMlsRoute(mlsBound = false, mlsAvailable = true, groupSealed = false))
        assertEquals(OutgoingMlsRoute.Direct, outgoingMlsRoute(mlsBound = false, mlsAvailable = false, groupSealed = false))
    }
}
