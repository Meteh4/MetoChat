@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import androidx.navigation3.runtime.NavKey
import com.metoly.metochat.core.domain.invite.UserInviteLink
import com.metoly.metochat.core.domain.widget.PendingMessageJump
import com.metoly.metochat.core.model.widget.WidgetContract
import com.metoly.metochat.feature.chat.api.ChatRoute
import com.metoly.metochat.feature.contacts.api.AddFriendRoute
import com.metoly.metochat.feature.contacts.api.UserInviteRoute
import com.metoly.metochat.feature.home.api.HomeRoute
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Turns the URLs the OS hands to the app into a **synthetic back stack** of the signed-in graph
 * (R-NAV-13) and keeps it until a graph can show it.
 *
 * A notification tap, a widget tap, a QR code scanned by the system camera or a link pasted from a
 * chat arrives while the app is closed, while the session is still being restored or while the user
 * is somewhere else entirely, so the stack cannot be pushed immediately. [pending] holds it until
 * the shell has a back stack of the main graph, which then applies it in one go. The user lands on
 * the target with the app's own stack behind it, and Back leaves the target instead of closing the
 * app.
 *
 * URLs that are not navigation deep links (the auth callbacks, for instance) are ignored here, so
 * the caller can forward every URL to both handlers. A malformed `metochat://user/...` URL *is* a
 * navigation link: it opens the invite sheet with an empty handle, which explains the bad link
 * instead of silently handing it to the auth callback handler.
 */
internal class DeepLinkRoutes(private val pendingJump: PendingMessageJump) {

    private val requested = MutableStateFlow<List<NavKey>?>(null)

    /** The stack of the link that is waiting to be shown, or `null`. */
    val pending: StateFlow<List<NavKey>?> = requested.asStateFlow()

    /** @return `true` when [url] is a navigation deep link of this app. */
    fun route(url: String): Boolean {
        val stack = stackOf(url) ?: return false
        requested.value = stack
        return true
    }

    /**
     * Called by the shell once it showed [stack]. Compare-and-set prevents a newer URL that arrived
     * during navigation from being erased by completion of the older one.
     */
    fun consume(stack: List<NavKey>) {
        requested.compareAndSet(stack, null)
    }

    private fun stackOf(url: String): List<NavKey>? {
        val prefix = "$SCHEME://"
        if (url.length <= prefix.length || !url.substring(0, prefix.length).equals(prefix, ignoreCase = true)) {
            return null
        }
        // Check before extracting the path: an oversized user URL is consumed as Invalid without
        // allocating a second copy of the hostile payload or forwarding it to the auth handler.
        if (UserInviteLink.isUserLink(url)) {
            return listOf(HomeRoute, UserInviteRoute(UserInviteLink.parse(url).orEmpty()))
        }
        val afterScheme = url.substring(prefix.length)
        val query = afterScheme.substringAfter('?', "").substringBefore('#')
        val target = afterScheme
            .substringBefore('?')
            .substringBefore('#')
            .trim('/')
        // Hosts are case-insensitive (RFC 3986); conversation ids after the host keep their case.
        val host = target.substringBefore('/')
        val path = target.substringAfter('/', "")
        return when {
            host.equals(FRIEND_REQUESTS, ignoreCase = true) -> listOf(HomeRoute, AddFriendRoute)
            host.equals(WidgetContract.CHAT_HOST, ignoreCase = true) -> {
                val conversationId = path.trim('/').takeIf { it.isNotEmpty() } ?: return null
                queryParameter(query, WidgetContract.MESSAGE_PARAM)
                    ?.let { pendingJump.request(conversationId, it) }
                listOf(HomeRoute, ChatRoute(conversationId))
            }
            else -> null
        }
    }

    /** The first value of [name] in a `key=value&key=value` query; ids are UUIDs, so no decoding. */
    private fun queryParameter(query: String, name: String): String? =
        query.split('&').firstNotNullOfOrNull { part ->
            val separator = part.indexOf('=')
            if (separator < 0) {
                null
            } else if (part.substring(0, separator).equals(name, ignoreCase = true)) {
                part.substring(separator + 1).takeIf { it.isNotEmpty() }
            } else {
                null
            }
        }

    private companion object {
        /** Must match the scheme in `AndroidManifest.xml` and `Info.plist` (and `AuthDeepLink`). */
        const val SCHEME: String = UserInviteLink.SCHEME

        /** Sent by the `send-push` function for new friend requests. */
        const val FRIEND_REQUESTS: String = "friend-requests"
    }
}
