@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.notification

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.widget.WidgetContract

/**
 * The scheme and host of every navigation deep link the app opens (R-NAV-13). They must match
 * `AndroidManifest.xml`, `Info.plist` and the parser in `:shared` (`DeepLinkRoutes`), which is why the
 * builder lives in one place instead of being spelled out at each call site.
 *
 * The Android notification module (`androidApp/push`) still builds the same URL from a plain
 * `String` id when a push payload carries no link of its own; it cannot use this builder without
 * depending on `core:ui`, and its values are the same prefix. Changing the format means changing
 * both.
 */
public const val CHAT_DEEP_LINK_PREFIX: String = "metochat://chat/"

/**
 * The link that opens one conversation: what a push carries, what the in-app banner opens on a tap
 * and what a native desktop notification opens on a click (ADR 0013, ADR 0042). A chat that arrives
 * through any of the three therefore gets the same synthetic back stack behind it.
 */
public fun ConversationId.toChatDeepLink(): String = "$CHAT_DEEP_LINK_PREFIX$value"

/**
 * The link a home-screen widget opens when its message is tapped (ADR 0049 §5): the conversation
 * plus the id of the exact message to scroll to and highlight. `[messageId]` and a conversation id
 * are server UUIDs (only `[A-Za-z0-9-]`), so they need no percent-encoding. The parser in
 * `DeepLinkRoutes` reads the query parameter and the chat screen honours it through
 * `ChatOpenIntents.requestJumpToMessage`.
 */
public fun chatMessageDeepLink(conversationId: String, messageId: String): String =
    "$CHAT_DEEP_LINK_PREFIX$conversationId?${WidgetContract.MESSAGE_PARAM}=$messageId"
