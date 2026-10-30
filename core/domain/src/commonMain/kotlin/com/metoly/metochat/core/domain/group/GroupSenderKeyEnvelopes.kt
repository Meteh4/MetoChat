@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group

import com.metoly.metochat.core.crypto.EncryptedMessage

/**
 * Seals and opens one sender's group key for one recipient (ADR 0057).
 *
 * This is a seam, not a second protocol: [GroupSenderKeyEnvelopeCodec] is the only production
 * implementation. It exists so distribution logic can be exercised without a platform crypto
 * provider, and so no caller can seal a peer envelope that carries the sender's signing private
 * key — the codec refuses that itself.
 */
public interface GroupSenderKeyEnvelopes {

    public fun seal(
        context: GroupSenderKeyContext,
        material: GroupSenderKeyMaterial,
        recipientPublicKey: String,
    ): EncryptedMessage?

    public fun open(
        envelope: EncryptedMessage,
        context: GroupSenderKeyContext,
        expectedSenderKey: String,
    ): GroupSenderKeyMaterial?
}
