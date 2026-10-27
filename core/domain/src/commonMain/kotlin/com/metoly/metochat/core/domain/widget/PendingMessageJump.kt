@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.widget

import kotlinx.coroutines.flow.Flow

/**
 * One-shot hand-off of "open this conversation at this exact message" (ADR 0049 §5).
 *
 * A home-screen widget deep link is parsed in `:shared` but consumed by `feature:chat:impl`; the two
 * modules may not depend on each other. This port in `core:domain` is the narrow boundary between
 * them. It is deliberately **ephemeral and in-memory**: unlike a route argument it is never written
 * to the saved back stack, so restoring a killed app cannot replay a stale jump. Active
 * conversations each have their own slot (the implementation bounds the number of waiting slots),
 * and every request carries a sequence number, so two taps on the same message are two distinct
 * events and a busy chat cannot swallow another chat's request.
 */
public interface PendingMessageJump {

    /** Emits the newest pending message id for [conversationId], and again on every new request. */
    public fun observe(conversationId: String): Flow<String>

    /** Records a jump request, replacing an older one for the same conversation. */
    public fun request(conversationId: String, messageId: String)

    /** Takes and clears the pending id for [conversationId], or `null` when there is none. */
    public fun consume(conversationId: String): String?
}
