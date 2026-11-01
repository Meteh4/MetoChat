@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification

/** An optional platform notification hook, invoked only after the server accepts an MLS read
 * receipt for this owner. [deliveryOrder] is the authenticated native receive boundary of the
 * exact message ID sent to the server, never a timestamp or a value from a push payload.
 * An OS may durably suppress older alerts without holding MLS content or keys. This is best
 * effort: throwing here must not cause the already accepted receipt to be resent. */
public fun interface MlsReadCommitListener {
    public fun onReadCommitted(ownerId: String, conversationId: String, deliveryOrder: Long)
}
