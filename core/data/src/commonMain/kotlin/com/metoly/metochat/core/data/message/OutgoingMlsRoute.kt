@file:Suppress("RedundantSuppression")

package com.metoly.metochat.core.data.message

/**
 * The route one outbox row may take out of the group/MLS boundary (P03-048).
 *
 * A row that already carries a durable MLS envelope is **MLS-bound**: its canonical id, epoch and
 * ciphertext belong to one MLS group state. Such a row may be sent by the MLS route or not at all —
 * resending it through the legacy group cipher would put a *different* message under a client id the
 * MLS ledger has already used, and resending it as plaintext would send content the conversation was
 * never meant to hold. Both are refused here, in one place, so the two callers of the gate
 * (`runDelivery` before any file work and `commit` before the RPC) cannot drift apart.
 *
 * [Blocked] is a security refusal, not a network state: the row stays pending in the protected outbox
 * with its typed reason, and an operator retry after the group resolves is what sends it.
 */
internal enum class OutgoingMlsRoute {
    /** Send through the MLS route: the exact serialized envelope, nothing else. */
    Mls,

    /** No MLS route for a row that needs one. Block visibly; never downgrade. */
    Blocked,

    /** A sealed group this device still serves with the deployed group cipher (ADR 0057). */
    LegacyGroup,

    /** A direct conversation: its own pinned-key path decides, with no group cipher involved. */
    Direct,
}

/**
 * Decides [OutgoingMlsRoute] from three facts, each already known at the gate: whether the row is
 * MLS-bound, whether the MLS route is available on this installation, and whether the conversation is
 * a sealed group at all.
 */
internal fun outgoingMlsRoute(
    mlsBound: Boolean,
    mlsAvailable: Boolean,
    groupSealed: Boolean,
): OutgoingMlsRoute = when {
    mlsBound && mlsAvailable -> OutgoingMlsRoute.Mls
    mlsBound && !mlsAvailable -> OutgoingMlsRoute.Blocked
    groupSealed && mlsAvailable -> OutgoingMlsRoute.Mls
    groupSealed -> OutgoingMlsRoute.LegacyGroup
    else -> OutgoingMlsRoute.Direct
}
