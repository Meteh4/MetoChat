@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import androidx.navigation3.runtime.NavKey
import com.metoly.metochat.feature.chat.api.ChatRoute
import com.metoly.metochat.feature.contacts.api.AddFriendRoute
import com.metoly.metochat.feature.home.api.HomeRoute
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Turns the URLs the OS hands to the app into a **synthetic back stack** of the signed-in graph
 * (R-NAV-13) and keeps it until a graph can show it.
 *
 * A notification tap is the main caller: it arrives while the app is closed, while the session is
 * still being restored or while the user is somewhere else entirely, so the stack cannot be pushed
 * immediately. [pending] holds it until the shell has a back stack of the main graph, which then
 * applies it in one go — the user lands in the chat with the app's own stack behind it, and Back
 * leaves the chat instead of closing the app.
 *
 * URLs that are not navigation deep links (the auth callbacks, for instance) are ignored here, so
 * the caller can forward every URL to both handlers.
 */
internal class DeepLinkRoutes {

    private val requested = MutableStateFlow<List<NavKey>?>(null)

    /** The stack of the link that is waiting to be shown, or `null`. */
    val pending: StateFlow<List<NavKey>?> = requested.asStateFlow()

    /** @return `true` when [url] is a navigation deep link of this app. */
    fun route(url: String): Boolean {
        val stack = stackOf(url) ?: return false
        requested.value = stack
        return true
    }

    /** Called by the shell once it showed the stack; the next link is handled on its own. */
    fun consume() {
        requested.value = null
    }

    private fun stackOf(url: String): List<NavKey>? {
        val path = url.substringAfter("$SCHEME://", missingDelimiterValue = "").ifEmpty { return null }
        val target = path.substringBefore('?')
        return when {
            target == FRIEND_REQUESTS -> listOf(HomeRoute, AddFriendRoute)
            target.startsWith("$CHAT_HOST/") -> {
                val conversationId = target.removePrefix("$CHAT_HOST/").trim('/')
                conversationId.takeIf { it.isNotEmpty() }?.let { listOf(HomeRoute, ChatRoute(it)) }
            }
            else -> null
        }
    }

    private companion object {
        /** Must match the scheme in `AndroidManifest.xml` and `Info.plist` (and `AuthDeepLink`). */
        const val SCHEME: String = "metochat"

        const val CHAT_HOST: String = "chat"

        /** Sent by the `send-push` function for new friend requests. */
        const val FRIEND_REQUESTS: String = "friend-requests"
    }
}
