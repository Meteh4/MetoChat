@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import com.metoly.metochat.core.domain.invite.UserInviteLink
import com.metoly.metochat.core.domain.widget.PendingMessageJump
import com.metoly.metochat.core.model.widget.WidgetContract
import com.metoly.metochat.feature.chat.api.ChatRoute
import com.metoly.metochat.feature.contacts.api.AddFriendRoute
import com.metoly.metochat.feature.contacts.api.UserInviteRoute
import com.metoly.metochat.feature.home.api.HomeRoute
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeepLinkRoutesTest {

    @Test
    fun theAppSchemeAndTheWidgetContractNeverDrift() {
        // WidgetContract is used by the native widgets, UserInviteLink by the Kotlin parser.
        assertEquals(UserInviteLink.SCHEME, WidgetContract.SCHEME)
        assertEquals("${WidgetContract.SCHEME}://${WidgetContract.CHAT_HOST}/", WidgetContract.CHAT_DEEP_LINK_PREFIX)
    }

    @Test
    fun userInviteBuildsASyntheticHomeAndConfirmationStack() {
        val routes = deepLinkRoutes()

        assertTrue(routes.first.route("metochat://user/@Jane_Doe"))

        assertEquals(listOf(HomeRoute, UserInviteRoute("jane_doe")), routes.first.pending.value)
        assertTrue(routes.second.requests.isEmpty())
    }

    @Test
    fun malformedUserInviteStillOpensAnExplanation() {
        val routes = deepLinkRoutes()

        assertTrue(routes.first.route("metochat://user/not-a-valid-handle"))

        assertEquals(listOf(HomeRoute, UserInviteRoute("")), routes.first.pending.value)
    }

    @Test
    fun oversizedUserInviteIsConsumedAsInvalid() {
        val routes = deepLinkRoutes()
        val hostile = "metochat://user/" + "a".repeat(2_000)

        assertTrue(routes.first.route(hostile))

        assertEquals(listOf(HomeRoute, UserInviteRoute("")), routes.first.pending.value)
    }

    @Test
    fun chatDeepLinksStillUseTheirExistingStack() {
        val routes = deepLinkRoutes()

        assertTrue(routes.first.route("metochat://chat/conversation-42"))

        assertEquals(listOf(HomeRoute, ChatRoute("conversation-42")), routes.first.pending.value)
        assertTrue(routes.second.requests.isEmpty())
    }

    @Test
    fun widgetMessageDeepLinkUsesAnOrdinaryRouteAndRequestsAJump() {
        val routes = deepLinkRoutes()

        assertTrue(routes.first.route("metochat://chat/conversation-42?message=message-7"))

        // ADR 0049 §5: the message id is an ephemeral hand-off, NOT a saved route argument —
        // restoring the back stack must never replay a stale jump.
        assertEquals(listOf(HomeRoute, ChatRoute("conversation-42")), routes.first.pending.value)
        assertEquals(listOf("conversation-42" to "message-7"), routes.second.requests)
    }

    @Test
    fun messageQueryIsReadAmongOtherParameters() {
        val routes = deepLinkRoutes()

        assertTrue(routes.first.route("metochat://chat/conversation-42?from=widget&message=message-7#ignored"))

        assertEquals(listOf(HomeRoute, ChatRoute("conversation-42")), routes.first.pending.value)
        assertEquals(listOf("conversation-42" to "message-7"), routes.second.requests)
    }

    @Test
    fun emptyMessageQueryKeepsTheOrdinaryChatRoute() {
        val routes = deepLinkRoutes()

        assertTrue(routes.first.route("metochat://chat/conversation-42?message="))

        assertEquals(listOf(HomeRoute, ChatRoute("conversation-42")), routes.first.pending.value)
        assertTrue(routes.second.requests.isEmpty())
    }

    @Test
    fun chatLinkWithoutAConversationNeverRequestsAJump() {
        val routes = deepLinkRoutes()

        assertFalse(routes.first.route("metochat://chat/?message=message-7"))
        assertNull(routes.first.pending.value)
        assertTrue(routes.second.requests.isEmpty())
    }

    @Test
    fun emptyChatAndForeignSchemesDoNotMutatePendingNavigation() {
        val routes = deepLinkRoutes()

        assertFalse(routes.first.route("metochat://chat/"))
        assertFalse(routes.first.route("https://example.com/user/jane"))
        assertNull(routes.first.pending.value)
    }

    @Test
    fun queryCannotChangeTheResolvedConfirmationTarget() {
        val routes = deepLinkRoutes()

        assertTrue(routes.first.route("metochat://user/jane?send=true"))

        assertEquals(listOf(HomeRoute, UserInviteRoute("jane")), routes.first.pending.value)
    }

    @Test
    fun authCallbacksAreLeftForTheAuthHandler() {
        val routes = deepLinkRoutes()

        assertFalse(routes.first.route("metochat://auth-callback#access_token=redacted"))
        assertNull(routes.first.pending.value)
    }

    @Test
    fun friendRequestNotificationBuildsItsExistingSyntheticStack() {
        val routes = deepLinkRoutes()

        assertTrue(routes.first.route("METOCHAT://friend-requests"))

        assertEquals(listOf(HomeRoute, AddFriendRoute), routes.first.pending.value)
    }

    @Test
    fun consumingOneLinkMakesTheInboxReadyForTheNext() {
        val routes = deepLinkRoutes()
        routes.first.route("metochat://user/jane")
        val shown = requireNotNull(routes.first.pending.value)

        routes.first.consume(shown)

        assertNull(routes.first.pending.value)
    }

    @Test
    fun completingAnOlderNavigationNeverDropsANewerWarmLink() {
        val routes = deepLinkRoutes()
        routes.first.route("metochat://user/jane")
        val older = requireNotNull(routes.first.pending.value)
        routes.first.route("metochat://chat/conversation-42")

        routes.first.consume(older)

        assertEquals(listOf(HomeRoute, ChatRoute("conversation-42")), routes.first.pending.value)
    }

    @Test
    fun repeatedWidgetTapsAreRecordedInOrder() {
        val routes = deepLinkRoutes()
        routes.first.route("metochat://chat/conversation-42?message=one")
        routes.first.route("metochat://chat/conversation-42?message=two")

        assertEquals(
            listOf("conversation-42" to "one", "conversation-42" to "two"),
            routes.second.requests,
        )
    }

    private fun deepLinkRoutes(): Pair<DeepLinkRoutes, RecordingJumps> {
        val jumps = RecordingJumps()
        return DeepLinkRoutes(jumps) to jumps
    }

    private class RecordingJumps : PendingMessageJump {
        val requests = mutableListOf<Pair<String, String>>()

        override fun observe(conversationId: String): Flow<String> = emptyFlow()

        override fun request(conversationId: String, messageId: String) {
            requests += conversationId to messageId
        }

        override fun consume(conversationId: String): String? = null
    }
}
