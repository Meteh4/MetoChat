@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/** Local trust/identity state that determines whether cached plaintext may still be displayed. */
@Serializable
public data class OpeningKeyState(
    val localIdentityKeyId: String?,
    val pinnedPeerKey: String?,
    val isPinUntrusted: Boolean,
    val localAccountId: String? = null,
    val peerAccountId: String? = null,
)

/** One opening pass: ciphertext stays sealed, and only failure categories (never keys) reach UI. */
@Serializable
public data class OpenedTimeline(
    val timeline: MessageTimeline,
    val failures: Map<MessageId, MessageError>,
)

/**
 * The timeline with every sealed row this device can open replaced by its plaintext (ADR 0048).
 *
 * Two screens need exactly this — the chat and the media gallery — and both need it on *every*
 * emission of the timeline, which happens on each reaction, read cursor and send. Opening an
 * unchanged message again is pure cost, so what was opened once is remembered by message id and
 * ciphertext ([MessageContent.Encrypted.ciphertext]): an edited row has new ciphertext and is
 * opened again, so a replaced message can never show its previous plaintext.
 *
 * Both kinds of hit are *the same result*: an opened message. A cache hit is therefore as much of
 * a change as a fresh decryption — returning the sealed timeline when only hits happened used to
 * strip the plaintext of every bubble in the chat (they fell back to "this message needs a newer
 * version") for as long as a send was in flight.
 *
 * A row that cannot be opened (another device's key, a damaged payload, no peer key yet) is left
 * sealed, and [onFailure] is called once per ciphertext rather than once per emission.
 */
public class SealedTimelineOpener(
    private val decryptMessage: suspend (MessageId) -> AppResult<MessageContent, MessageError>,
    private val onFailure: (messageId: MessageId, error: MessageError) -> Unit = { _, _ -> },
    private val currentKeyState: suspend () -> OpeningKeyState = { OpeningKeyState(null, null, false) },
) {

    @Serializable
    private data class CachedOpening(
        val ciphertext: String,
        val keyState: OpeningKeyState,
        val content: MessageContent,
    )

    /** Message id → ciphertext, local trust state, and authenticated plaintext. */
    private val opened = mutableMapOf<String, CachedOpening>()

    /** Failures already reported, keyed like [opened], so an emission is not a new alarm. */
    private val reported = mutableSetOf<Pair<String, String>>()

    /** One opening at a time: the cache is shared, and two passes over it would duplicate work. */
    private val mutex = Mutex()

    /**
     * Forgets everything that was opened, so the next emission opens every sealed row again. Called
     * when the key a chat decrypts with changes — the peer's key was replaced and the user accepted
     * it — because what failed before can succeed now.
     */
    public suspend fun invalidate(): Unit = mutex.withLock {
        opened.clear()
        reported.clear()
    }

    public suspend fun open(timeline: MessageTimeline): MessageTimeline = openWithFailures(timeline).timeline

    /** Returns current failure reasons on every pass, even after the one-time [onFailure] report. */
    public suspend fun openWithFailures(timeline: MessageTimeline): OpenedTimeline = mutex.withLock {
        if (timeline.messages.none { it.content is MessageContent.Encrypted }) {
            return@withLock OpenedTimeline(timeline, emptyMap())
        }
        val keyState = try {
            currentKeyState()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A failed local trust read must not authorize an earlier cached plaintext result.
            val failures = timeline.messages
                .filter { it.content is MessageContent.Encrypted }
                .associate { it.id to MessageError.KeyUnavailable }
            return@withLock OpenedTimeline(timeline, failures)
        }
        var anyOpened = false
        val failures = mutableMapOf<MessageId, MessageError>()
        val messages = timeline.messages.map { message ->
            val content = message.content
            if (content !is MessageContent.Encrypted) return@map message

            val remembered = opened[message.id.value]
            if (remembered != null && remembered.ciphertext == content.ciphertext && remembered.keyState == keyState) {
                anyOpened = true
                return@map message.copy(content = remembered.content)
            }

            when (val result = decryptMessage(message.id)) {
                is AppResult.Success -> {
                    anyOpened = true
                    opened[message.id.value] = CachedOpening(content.ciphertext, keyState, result.data)
                    message.copy(content = result.data)
                }
                is AppResult.Failure -> {
                    opened.remove(message.id.value)
                    failures[message.id] = result.error
                    if (reported.add(message.id.value to content.ciphertext)) {
                        onFailure(message.id, result.error)
                    }
                    message
                }
            }
        }
        OpenedTimeline(if (anyOpened) timeline.copy(messages = messages) else timeline, failures)
    }
}
