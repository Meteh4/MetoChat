@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

/**
 * Serializing decorator for an [MlsConversationAdapter].
 *
 * It is intentionally a decorator instead of a second protocol implementation: every public MLS
 * operation is admitted through the same process-shared, per-group serializer before the delegate
 * can read, mutate, or publish a mutable group snapshot. Create and join use the account/device/
 * conversation scope until a stable group reference exists. The delegate remains responsible for
 * OpenMLS calls, vault state, durable transaction composition, and typed protocol errors.
 */
public class SerializedMlsConversationAdapter public constructor(
    private val delegate: MlsConversationAdapter,
    private val serializer: MlsGroupOperationSerializer = MlsGroupOperationSerializer.shared,
) : MlsConversationAdapter {

    override suspend fun createGroup(request: MlsCreateGroupRequest): MlsResult<MlsGroupState> =
        serializer.withConversation(request.localIdentity, request.conversationId) {
            delegate.createGroup(request)
        }

    override suspend fun joinGroup(request: MlsJoinGroupRequest): MlsResult<MlsGroupState> =
        serializer.withConversation(request.localIdentity, request.conversationId) {
            delegate.joinGroup(request)
        }

    override suspend fun propose(request: MlsProposeRequest): MlsResult<MlsProposalOutput> =
        serializer.withGroup(request.group) {
            delegate.propose(request)
        }

    override suspend fun commit(request: MlsCommitRequest): MlsResult<MlsCommitOutput> =
        serializer.withGroup(request.group) {
            delegate.commit(request)
        }

    override suspend fun merge(request: MlsMergeRequest): MlsResult<MlsGroupState> =
        serializer.withGroup(request.group) {
            delegate.merge(request)
        }

    override suspend fun encrypt(request: MlsEncryptRequest): MlsResult<MlsEncryptedOutput> =
        serializer.withGroup(request.group) {
            delegate.encrypt(request)
        }

    override suspend fun process(request: MlsProcessRequest): MlsResult<MlsProcessedContent> =
        serializer.withGroup(request.group) {
            delegate.process(request)
        }

    override suspend fun exportSecret(request: MlsExportRequest): MlsResult<MlsSecretRef> =
        serializer.withGroup(request.group) {
            delegate.exportSecret(request)
        }
}
