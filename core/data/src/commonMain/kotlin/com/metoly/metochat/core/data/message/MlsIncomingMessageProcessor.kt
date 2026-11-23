@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.crypto.MlsTransportEnvelope
import com.metoly.metochat.core.crypto.MlsTransportEnvelopeException
import com.metoly.metochat.core.crypto.MlsTransportEnvelopeFailure
import com.metoly.metochat.core.data.e2ee.MlsForkHold
import com.metoly.metochat.core.data.e2ee.MlsIncomingLifecycle
import com.metoly.metochat.core.data.e2ee.MlsIncomingReceiveResult
import com.metoly.metochat.core.data.e2ee.MlsLeafEpochReach
import com.metoly.metochat.core.data.e2ee.MlsLeafProcessingEvent
import com.metoly.metochat.core.data.e2ee.MlsLeafProcessingStore
import com.metoly.metochat.core.data.e2ee.MlsLeafRefusalReason
import com.metoly.metochat.core.data.e2ee.MlsNativeApplicationReceiver
import com.metoly.metochat.core.data.e2ee.UnavailableMlsIncomingLifecycle
import com.metoly.metochat.core.data.e2ee.UnavailableMlsLeafProcessingStore
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.message.withOpenedContent
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.message.dto.MessageDto
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val MLS_DIGEST_PATTERN = Regex("^[A-Za-z0-9_-]{43}$")

/**
 * The concrete incoming caller used by message-page, realtime-refresh, and change-sync reads.
 *
 * The server row carries one Base64url [MlsTransportEnvelope]. This boundary authenticates the
 * account/conversation/client routing in that envelope, obtains this installation's device id,
 * and passes the opaque GroupId and serialized OpenMLS bytes to the staged receive path. A row that
 * advertises MLS transport is never retried through the legacy application-ciphertext opener.
 */
internal interface MlsIncomingMessageProcessor {
    suspend fun process(row: MessageDto, existing: Message?): Message
}

/**
 * Safe default for tests/targets that do not install the native OpenMLS receive path.
 *
 * This is the one place [MessageContent.Unsupported] is the right answer: the target has no leaf and no
 * receive path at all, so the row genuinely needs a build that speaks the format. A refusal *inside* the
 * installed path is a different fact and stays sealed (P03-047).
 */
internal object UnavailableMlsIncomingMessageProcessor : MlsIncomingMessageProcessor {
    override suspend fun process(row: MessageDto, existing: Message?): Message {
        val base = row.toDomain()
        return if (row.mlsTransport.isNullOrBlank()) {
            base
        } else {
            base.copy(content = MessageContent.Unsupported)
        }
    }
}

internal class DefaultMlsIncomingMessageProcessor(
    private val receiver: MlsNativeApplicationReceiver,
    private val owner: LocalDataOwner,
    private val identity: DeviceIdentity,
    private val identityDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val lifecycle: MlsIncomingLifecycle = UnavailableMlsIncomingLifecycle,
    /**
     * Local per-leaf processing report (P03-046). Fed only after the row authenticated against this
     * leaf, because that is when a leaf-side fact exists at all; it never decides the outcome, and
     * the store's own failures are dropped rather than turning a receive into a refusal.
     */
    private val leafProcessing: MlsLeafProcessingStore = UnavailableMlsLeafProcessingStore,
) : MlsIncomingMessageProcessor {

    private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

    override suspend fun process(row: MessageDto, existing: Message?): Message {
        val base = row.toDomain()
        val transport = row.mlsTransport?.takeIf { it.isNotBlank() }
            ?: return base
        if (row.deletedAt != null || !row.isEncrypted) return keepSealed(base, existing)

        // A version-2 MLS row is not complete unless the server returned the explicit attempt
        // projection as well as the opaque transport. A historical/unbound row is never guessed
        // into this receive path: it cannot prove the same GroupId and epoch that the sender bound.
        if (owner.userId.value?.isNullOrBlank() != false) return keepSealed(base, existing)
        val rowGroupId = row.mlsGroupId?.takeIf { it.isNotBlank() }
            ?: return keepSealed(base, existing)
        val rowEpoch = row.mlsEpoch ?: return keepSealed(base, existing)
        if (row.mlsMessageDigest?.matches(MLS_DIGEST_PATTERN) != true) {
            return keepSealed(base, existing)
        }
        // Membership events are ordered and authenticated separately from application rows. Catch
        // them up before asking native to decrypt, otherwise a valid message can be evaluated
        // against a stale group epoch after a process restart.
        if (!lifecycle.synchronizeAcceptedEvents(row.conversationId)) {
            // Membership catch-up is usually transient: refusing the row durably over it would strand
            // a message that is this leaf's to read as soon as the events line up. A recorded fork is
            // not transient, so it is reported under its own reason instead of looking merely late.
            recordForkHold(row.conversationId, rowEpoch)
            return keepSealed(base, existing)
        }
        val encoded = runCatching { base64.decode(transport) }.getOrNull()
            ?: return keepSealed(base, existing)
        val envelope = try {
            MlsTransportEnvelope.parse(
                encoded = encoded,
                // The sender account is not repeated in the opaque envelope. The authenticated
                // server row supplies it; using the receiver's own account here would make every
                // cross-account MLS message fail its sender-AAD check.
                authenticatedAccountId = UserId(row.senderId),
                expectedConversationId = ConversationId(row.conversationId),
                expectedEpoch = rowEpoch,
            )
        } catch (failure: MlsTransportEnvelopeException) {
            encoded.fill(0)
            // Only a format this build cannot parse at all is an upgrade need; everything else about
            // the row stays a sealed message rather than a wrong promise about the app version.
            return when (failure.failure) {
                MlsTransportEnvelopeFailure.UnsupportedVersion,
                MlsTransportEnvelopeFailure.UnsupportedCiphersuite,
                -> preserveOrRefuse(base, existing)

                else -> keepSealed(base, existing)
            }
        } catch (_: Exception) {
            encoded.fill(0)
            return keepSealed(base, existing)
        }
        encoded.fill(0)

        // The server-visible row and the authenticated envelope must name the same message. The
        // envelope's client id is part of the MLS AAD, while the canonical journal id is the
        // immutable server message id from this row.
        val envelopeGroupId = envelope.context.copyGroupId()
        val encodedEnvelopeGroupId = try {
            base64.encode(envelopeGroupId)
        } finally {
            envelopeGroupId.fill(0)
        }
        val envelopeMessageDigest = envelope.copySerializedMessageDigest()
        val encodedEnvelopeMessageDigest = try {
            base64.encode(envelopeMessageDigest)
        } finally {
            envelopeMessageDigest.fill(0)
        }
        val routeMatches = envelope.context.clientMessageId == row.clientId &&
            envelope.context.epoch == rowEpoch &&
            rowGroupId == encodedEnvelopeGroupId &&
            row.mlsMessageDigest == encodedEnvelopeMessageDigest
        if (!routeMatches) {
            return keepSealed(base, existing)
        }

        val localDeviceId = withContext(identityDispatcher) { identity.deviceInfo().deviceId }
        val groupId = envelope.context.copyGroupId()
        val serializedMessage = envelope.copyMessage().copyBytes()
        val expectedAuthenticatedData = envelope.authenticatedData()
        // What this leaf did with the row, decided by the receive itself and reported once after it
        // settled. A replay is deliberately absent: its first release already counted.
        var observation: MlsLeafProcessingEvent? = null
        return try {
            when (
                val received = receiver.processNativeApplication(
                    localDeviceId = localDeviceId,
                    groupId = groupId,
                    conversationId = row.conversationId,
                    canonicalId = row.id,
                    eventKind = row.kind,
                    serializedMessage = serializedMessage,
                    expectedEpoch = envelope.context.epoch,
                    expectedAuthenticatedData = expectedAuthenticatedData,
                    release = { plaintext ->
                        try {
                            when (val opened = SealedContent.open(
                                plaintext,
                                SealedContent.Context(
                                    conversationId = row.conversationId,
                                    clientId = row.clientId,
                                ),
                            )) {
                                is SealedContent.Opened.Content -> {
                                    observation = processed(localDeviceId, row.conversationId, rowEpoch)
                                    base.withOpenedContent(opened)
                                }

                                is SealedContent.Opened.RawText -> {
                                    observation = processed(localDeviceId, row.conversationId, rowEpoch)
                                    base.copy(content = MessageContent.Text(opened.text))
                                }

                                is SealedContent.Opened.Refused -> {
                                    observation = refused(
                                        localDeviceId,
                                        row.conversationId,
                                        rowEpoch,
                                        reasonForRefusal(row.conversationId, rowEpoch),
                                    )
                                    keepSealed(base, existing)
                                }
                            }
                        } catch (_: Exception) {
                            observation = refused(
                                localDeviceId,
                                row.conversationId,
                                rowEpoch,
                                reasonForRefusal(row.conversationId, rowEpoch),
                            )
                            keepSealed(base, existing)
                        } finally {
                            plaintext.fill(0)
                        }
                    },
                )
            ) {
                is MlsIncomingReceiveResult.Released -> {
                    record(observation)
                    received.value
                }

                // A replay has no plaintext release by design. Keep an already released local row;
                // on a cold replay the encrypted event remains hidden until a safe re-fetch path is
                // available rather than advancing the UI from unauthenticated bytes.
                is MlsIncomingReceiveResult.Replayed -> keepSealed(base, existing)

                is MlsIncomingReceiveResult.Refused,
                MlsIncomingReceiveResult.RecoveryNotReady,
                -> {
                    // Native or the durable fence refused: report the leaf-side fact, never a verdict
                    // about other devices, and keep the row exactly as it was kept before.
                    record(refused(localDeviceId, row.conversationId, rowEpoch, reasonForRefusal(row.conversationId, rowEpoch)))
                    keepSealed(base, existing)
                }
            }
        } finally {
            groupId.fill(0)
            serializedMessage.fill(0)
            expectedAuthenticatedData.fill(0)
        }
    }

    /**
     * Refuses a row by calling it an upgrade need. Only a transport format this build cannot parse at
     * all may say that, and only for a row nothing local has already released.
     */
    private fun preserveOrRefuse(base: Message, existing: Message?): Message =
        if (existing != null) {
            preserved(base, existing)
        } else {
            base.copy(content = MessageContent.Unsupported)
        }

    /**
     * Keeps a row this leaf could not open exactly as sealed as it arrived (P03-047).
     *
     * Rewriting it to [MessageContent.Unsupported] would do two untrue things at once: claim the app
     * version is the problem, and persist that claim so a later join can never open the row again. A
     * device added after a send receives future epochs, and reaching the past stays the separate
     * recovery/history decision of P08 — never a silent re-encryption here.
     */
    private fun keepSealed(base: Message, existing: Message?): Message =
        if (existing != null) preserved(base, existing) else base

    /** Both callers have already established that a locally released row exists. */
    private fun preserved(base: Message, existing: Message): Message =
        if (base.content is MessageContent.Deleted) {
            base
        } else {
            // Server-side reactions/edit/deletion metadata still wins; only retain the last
            // locally released content when this receive is a replay or is temporarily fenced.
            base.copy(
                content = existing.content,
                replyTo = existing.replyTo,
                linkPreview = existing.linkPreview,
            )
        }

    /**
     * P04-060: labels a row held by the fork record. The row itself stays sealed and unchanged; only
     * the leaf report names the cause, and a transient catch-up failure records nothing.
     */
    private suspend fun recordForkHold(conversationId: String, epoch: Long) {
        val reason = when (suspendRunCatching { lifecycle.forkHold(conversationId) }.getOrNull()) {
            MlsForkHold.Suspected -> MlsLeafRefusalReason.ForkSuspected
            MlsForkHold.Unreadable -> MlsLeafRefusalReason.GroupStateUnavailable
            MlsForkHold.None, null -> return
        }
        val deviceId = suspendRunCatching { withContext(identityDispatcher) { identity.deviceInfo().deviceId } }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: return
        record(refused(deviceId, conversationId, epoch, reason))
    }

    /** Reports the reason this leaf did not open [epoch], from its own ledger where one exists. */
    private suspend fun reasonForRefusal(conversationId: String, epoch: Long): MlsLeafRefusalReason =
        when (suspendRunCatching { leafProcessing.reachFor(conversationId, epoch) }.getOrNull()) {
            MlsLeafEpochReach.BeforeThisLeafJoined -> MlsLeafRefusalReason.BeforeThisLeafJoined
            MlsLeafEpochReach.OutsideRetainedEpochs -> MlsLeafRefusalReason.OutsideRetainedEpochs
            else -> MlsLeafRefusalReason.GroupStateUnavailable
        }

    private suspend fun record(event: MlsLeafProcessingEvent?) {
        if (event == null) return
        // Reporting must never change a receive: a store refusal is not a security refusal, and the
        // cancellation the surrounding scope raises is rethrown by `suspendRunCatching`.
        suspendRunCatching { leafProcessing.record(event) }
    }

    private companion object {
        fun processed(deviceId: String, conversationId: String, epoch: Long): MlsLeafProcessingEvent =
            MlsLeafProcessingEvent.Processed(deviceId = deviceId, conversationId = conversationId, epoch = epoch)

        fun refused(
            deviceId: String,
            conversationId: String,
            epoch: Long,
            reason: MlsLeafRefusalReason,
        ): MlsLeafProcessingEvent = MlsLeafProcessingEvent.Refused(
            deviceId = deviceId,
            conversationId = conversationId,
            epoch = epoch,
            reason = reason,
        )
    }
}
