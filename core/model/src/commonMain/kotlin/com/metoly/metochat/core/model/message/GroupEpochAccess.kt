@file:Suppress("RedundantSuppression")

package com.metoly.metochat.core.model.message

/**
 * Whether this installation's MLS leaf could have opened one group epoch at all (P03-047).
 *
 * The four-way answer exists so a device added after a message was sent is reported as what it is —
 * history that was never addressed to it — rather than as a version problem, a damaged ciphertext, or
 * a message somebody quietly re-encrypted for the new device. Only local group state decides it: the
 * Delivery Service records which group ciphertext it accepted and never which leaf received it
 * (ADR 0077), so no server answer may be read as one of these values.
 *
 * Reaching the past is a recovery/history decision of its own (P08, ADR 0079). A new leaf gets future
 * epochs; nothing here re-sends or re-encrypts an old message for it.
 */
public enum class GroupEpochAccess {
    /** This leaf's group state covers the epoch, so an open attempt is possible — not that it happened. */
    Openable,

    /** The epoch predates this leaf's join: the message was never addressed to this device. */
    BeforeThisDevice,

    /** The epoch is older than the retained past-epoch window, so this leaf's message keys are gone. */
    OutsideRetainedEpochs,

    /** No local record: nothing may be claimed in either direction, and the message stays sealed. */
    Unknown,
}
