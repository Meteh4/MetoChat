@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.model.message.MessageContent
import kotlin.uuid.Uuid

/**
 * One public, content-derived delivery-metadata bit: the reserved UUIDv8 `8e2e` tag (version
 * nibble 8 plus three custom hex digits) marks an MLS action that should not create an alert,
 * unread badge or chat-list bump. Version 4 remains the ordinary visible-message ID. Other UUIDv8
 * values are NOT silently reclassified. The server sees only this distinction, never an action
 * type, target, emoji, replacement text or poll choice. The native MLS inner context already binds
 * the exact client ID; a recipient rejects a tagged ID whose authenticated content is not an action.
 *
 * Older version-4 actions remain readable (and may still alert); rewriting their immutable IDs
 * after a committed ratchet would break the exact-outbox/replay guarantee. Never infer content
 * from an unverified UUID when displaying a message.
 */
internal object MlsSilentEventIds {
    fun newClientId(): String = Uuid.random().toString().replaceRange(14, 18, "8e2e")

    fun isSilent(clientId: String): Boolean = clientId.length == 36 &&
        clientId.substring(14, 18) == "8e2e" &&
        runCatching { Uuid.parse(clientId).toString() == clientId }.getOrDefault(false)

    fun isAction(content: MessageContent): Boolean = content is MessageContent.Reaction ||
        content is MessageContent.Edit || content is MessageContent.Retraction ||
        content is MessageContent.PollVote
}
