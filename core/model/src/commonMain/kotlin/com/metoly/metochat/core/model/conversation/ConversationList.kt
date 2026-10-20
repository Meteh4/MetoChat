@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.conversation

import kotlinx.serialization.Serializable

/**
 * The two lists the Chats tab can show, which are disjoint (ADR 0033).
 *
 * A list is a *place a chat is in*, not a filter applied over one: the chats the user has not
 * archived and the ones they have are separate questions with separate paging states, and naming
 * the list makes every call say which question it asks. A third list (groups, ADR 0018) would be
 * another entry here, not another parameter.
 */
@Serializable
public enum class ConversationList {
    /** The chats the user has not archived. */
    Chats,

    /** The chats the user archived: their own list, in the same order. */
    Archive,
}
