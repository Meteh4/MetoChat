@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import com.metoly.metochat.feature.chat.api.ChatRoute
import com.metoly.metochat.feature.contacts.api.UserInviteRoute
import com.metoly.metochat.feature.home.api.HomeRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeepLinkRoutesTest {

    @Test
    fun userInviteBuildsASyntheticHomeAndConfirmationStack() {
        val routes = DeepLinkRoutes()

        assertTrue(routes.route("metochat://user/@Jane_Doe"))

        assertEquals(listOf(HomeRoute, UserInviteRoute("jane_doe")), routes.pending.value)
    }

    @Test
    fun malformedUserInviteStillOpensAnExplanation() {
        val routes = DeepLinkRoutes()

        assertTrue(routes.route("metochat://user/not-a-valid-handle"))

        assertEquals(listOf(HomeRoute, UserInviteRoute("")), routes.pending.value)
    }

    @Test
    fun oversizedUserInviteIsConsumedAsInvalid() {
        val routes = DeepLinkRoutes()
        val hostile = "metochat://user/" + "a".repeat(2_000)

        assertTrue(routes.route(hostile))

        assertEquals(listOf(HomeRoute, UserInviteRoute("")), routes.pending.value)
    }

    @Test
    fun chatDeepLinksStillUseTheirExistingStack() {
        val routes = DeepLinkRoutes()

        assertTrue(routes.route("metochat://chat/conversation-42"))

        assertEquals(listOf(HomeRoute, ChatRoute("conversation-42")), routes.pending.value)
    }

    @Test
    fun authCallbacksAreLeftForTheAuthHandler() {
        val routes = DeepLinkRoutes()

        assertFalse(routes.route("metochat://auth-callback#access_token=redacted"))
        assertNull(routes.pending.value)
    }

    @Test
    fun consumingOneLinkMakesTheInboxReadyForTheNext() {
        val routes = DeepLinkRoutes()
        routes.route("metochat://user/jane")

        routes.consume()

        assertNull(routes.pending.value)
    }
}
