@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.message.toReplyPreview
import com.metoly.metochat.core.model.message.withOpenedContent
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
 * its complete sealed content ([MessageContent.Encrypted]): an edited row or a changed group
 * signature, epoch, nonce or sender key must be opened again, never reused from cache. A fully
 * opened frame is also remembered by source-list identity and trust state, avoiding a full scan on
 * progress-only emissions; frames with any failures are never reused, so retries remain possible.
 *
 * Both kinds of hit are *the same result*: an opened message. A cache hit is therefore as much of
 * a change as a fresh decryption — returning the sealed timeline when only hits happened used to
 * strip the plaintext of every bubble in the chat (they fell back to "this message needs a newer
 * version") for as long as a send was in flight.
 *
 * A row that cannot be opened (another device's key, a damaged payload, no peer key yet) is left
 * sealed, and [onFailure] is called once per sealed payload rather than once per emission.
 */
public class SealedTimelineOpener(
    private val decryptMessage: suspend (MessageId) -> AppResult<SealedContent.Opened.Content, MessageError>,
    private val onFailure: (messageId: MessageId, error: MessageError) -> Unit = { _, _ -> },
    private val currentKeyState: suspend () -> OpeningKeyState = { OpeningKeyState(null, null, false) },
) {

    private data class CachedOpening(
        val sealedContent: MessageContent.Encrypted,
        val keyState: OpeningKeyState,
        val content: SealedContent.Opened.Content,
    )

    /** One fully opened frame; reused only for the same immutable source list and trust state. */
    private data class CachedFrame(
        val sourceMessages: List<Message>,
        val keyState: OpeningKeyState?,
        val openedMessages: List<Message>,
    )

    /** Message id → complete sealed row, local trust state, and authenticated plaintext. */
    private val opened = mutableMapOf<String, CachedOpening>()

    /** Failures already reported, keyed like [opened], so an emission is not a new alarm. */
    private val reported = mutableSetOf<Pair<String, MessageContent.Encrypted>>()
    /**
     * One frame-level fast path avoids walking every message on an outbox-only emission. A frame that holds
     * sealed rows still pays one read of the local trust state, because that state is what authorises the
     * reuse — one call, where walking the page is one visit per row.
     */
    private var cachedFrame: CachedFrame? = null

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
        cachedFrame = null
    }

    public suspend fun open(timeline: MessageTimeline): MessageTimeline = openWithFailures(timeline).timeline

    /** Returns current failure reasons on every pass, even after the one-time [onFailure] report. */
    public suspend fun openWithFailures(timeline: MessageTimeline): OpenedTimeline = mutex.withLock {
        val previousFrame = cachedFrame?.takeIf { it.sourceMessages === timeline.messages }
        var rereadKeyState: OpeningKeyState? = null
        if (previousFrame != null) {
            val trusted = previousFrame.keyState
            if (trusted == null) {
                return@withLock OpenedTimeline(timeline, emptyMap())
            }
            // Same source rows, same trust state: this is the whole-frame reuse a progress-only emission needs, and
            // it has to be decided above the scan below. That scan is the walk this path exists to skip — one visit
            // per row, on every upload tick — and a frame holding sealed rows is exactly what `trusted == null`
            // never describes, because only the all-plaintext branch stores a null trust state.
            val current = readKeyStateOrNull() ?: return@withLock refuseAfterFailedTrustRead(timeline)
            if (current == trusted) {
                return@withLock OpenedTimeline(timeline.copy(messages = previousFrame.openedMessages), emptyMap())
            }
            // The trust state moved, so rows are judged one by one below — against the state just read, never
            // against a second read of a store that may answer differently.
            rereadKeyState = current
        }
        if (timeline.messages.none { it.content is MessageContent.Encrypted }) {
            cachedFrame = CachedFrame(timeline.messages, keyState = null, openedMessages = timeline.messages)
            return@withLock OpenedTimeline(timeline, emptyMap())
        }
        val keyState = rereadKeyState ?: readKeyStateOrNull() ?: return@withLock refuseAfterFailedTrustRead(timeline)
        // A different source frame or trust state invalidates the whole-frame result. Per-message
        // entries below still provide safe reuse after this point.
        cachedFrame = null
        var anyOpened = false
        val failures = mutableMapOf<MessageId, MessageError>()
        val messages = timeline.messages.map { message ->
            val content = message.content
            if (content !is MessageContent.Encrypted) return@map message

            val remembered = opened[message.id.value]
            if (remembered != null && remembered.sealedContent == content && remembered.keyState == keyState) {
                anyOpened = true
                return@map message.withOpenedContent(remembered.content)
            }

            when (val result = decryptMessage(message.id)) {
                is AppResult.Success -> {
                    anyOpened = true
                    opened[message.id.value] = CachedOpening(content, keyState, result.data)
                    message.withOpenedContent(result.data)
                }
                is AppResult.Failure -> {
                    opened.remove(message.id.value)
                    failures[message.id] = result.error
                    if (reported.add(message.id.value to content)) {
                        onFailure(message.id, result.error)
                    }
                    message
                }
            }
        }
        if (!anyOpened) return@withLock OpenedTimeline(timeline, failures)

        // A quote of a message on this page can show its latest *locally opened* content (for
        // example after an edit). When the quoted row is outside the page, the authenticated
        // snapshot in the reply remains available; the server never has its plaintext.
        //
        // Only a handful of rows quote another row on the same page. Indexing every message with an
        // N-entry map on each E2EE emission was pure cost (F07/F08): collect the quoted ids first,
        // skip the whole rewrite pass when there are none, and index just those targets.
        val quotedIds = HashSet<MessageId>()
        for (message in messages) message.replyTo?.let { quotedIds += it.messageId }
        if (quotedIds.isEmpty()) {
            rememberSuccessfulFrame(timeline.messages, keyState, messages, failures)
            return@withLock OpenedTimeline(timeline.copy(messages = messages), failures)
        }
        val byId = HashMap<MessageId, Message>(quotedIds.size)
        for (message in messages) {
            if (message.id in quotedIds) byId[message.id] = message
        }
        val withQuotes = messages.map { message ->
            val reply = message.replyTo ?: return@map message
            if (reply.kind == MessageKind.Deleted || message.content is MessageContent.Encrypted) return@map message
            val quoted = byId[reply.messageId] ?: return@map message
            if (quoted.conversationId != message.conversationId || quoted.senderId != reply.senderId ||
                quoted.content is MessageContent.Encrypted || quoted.content == MessageContent.Unsupported
            ) return@map message
            message.copy(replyTo = quoted.toReplyPreview())
        }
        rememberSuccessfulFrame(timeline.messages, keyState, withQuotes, failures)
        OpenedTimeline(timeline.copy(messages = withQuotes), failures)
    }

    /**
     * Reads the local trust state, or answers `null` when the read failed. Cancellation is rethrown: a coroutine
     * being torn down is not a reason to tell the user their keys are unavailable.
     */
    private suspend fun readKeyStateOrNull(): OpeningKeyState? = try {
        currentKeyState()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** A failed trust read destroys the frame and reports every sealed row on this page instead of displaying it. */
    private fun refuseAfterFailedTrustRead(timeline: MessageTimeline): OpenedTimeline {
        cachedFrame = null
        val failures = timeline.messages
            .filter { it.content is MessageContent.Encrypted }
            .associate { it.id to MessageError.KeyUnavailable }
        return OpenedTimeline(timeline, failures)
    }

    private fun rememberSuccessfulFrame(
        sourceMessages: List<Message>,
        keyState: OpeningKeyState,
        openedMessages: List<Message>,
        failures: Map<MessageId, MessageError>,
    ) {
        cachedFrame = if (failures.isEmpty()) {
            CachedFrame(sourceMessages, keyState, openedMessages)
        } else {
            null
        }
    }
}
