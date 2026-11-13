@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

class MlsGroupOperationSerializerTest {

    @Test
    fun sameGroupSerializesConcurrentEncryptProcessAndMergeStyleOperations() = runTest {
        val serializer = MlsGroupOperationSerializer()
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()
        var active = 0
        var maximumActive = 0

        val first = async {
            serializer.withGroup(GROUP) {
                active++
                maximumActive = maxOf(maximumActive, active)
                firstEntered.complete(Unit)
                releaseFirst.await()
                active--
            }
        }
        firstEntered.await()

        val second = async {
            serializer.withGroup(GROUP) {
                secondEntered.complete(Unit)
                active++
                maximumActive = maxOf(maximumActive, active)
                active--
            }
        }
        yield()

        assertFalse(secondEntered.isCompleted, "a second operation for the same group must wait")
        assertEquals(1, maximumActive, "one mutable group snapshot may have one active owner")

        releaseFirst.complete(Unit)
        first.await()
        second.await()
        assertTrue(secondEntered.isCompleted)
        assertEquals(1, maximumActive)
    }

    @Test
    fun differentGroupsDoNotShareTheSameAdmissionLock() = runTest {
        val serializer = MlsGroupOperationSerializer()
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()

        val first = async {
            serializer.withGroup(GROUP) {
                firstEntered.complete(Unit)
                releaseFirst.await()
            }
        }
        firstEntered.await()

        serializer.withGroup(MlsGroupRef("group-b")) {
            secondEntered.complete(Unit)
        }

        assertTrue(secondEntered.isCompleted, "an unrelated group must not wait on group-a")
        releaseFirst.complete(Unit)
        first.await()
    }

    @Test
    fun cancellationReleasesTheGroupForTheNextWorker() = runTest {
        val serializer = MlsGroupOperationSerializer()
        val entered = CompletableDeferred<Unit>()

        val cancelled = async {
            serializer.withGroup(GROUP) {
                entered.complete(Unit)
                awaitCancellation()
            }
        }
        entered.await()
        cancelled.cancelAndJoin()

        var ran = false
        serializer.withGroup(GROUP) { ran = true }
        assertTrue(ran, "cancellation must not strand the group lock")
    }

    @Test
    fun serializedAdapterRoutesMutableGroupCallsThroughOneKeyedLock() = runTest {
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()
        var active = 0
        var maximumActive = 0
        val delegate = RecordingAdapter { operation ->
            active++
            maximumActive = maxOf(maximumActive, active)
            if (operation == "encrypt") {
                firstEntered.complete(Unit)
                releaseFirst.await()
            } else if (operation == "process") {
                secondEntered.complete(Unit)
            }
            active--
        }
        val adapter = SerializedMlsConversationAdapter(delegate, MlsGroupOperationSerializer())

        val first = async {
            adapter.encrypt(
                MlsEncryptRequest(
                    group = GROUP,
                    plaintext = byteArrayOf(1),
                    authenticatedData = byteArrayOf(2),
                ),
            )
        }
        firstEntered.await()
        val second = async {
            adapter.process(MlsProcessRequest(group = GROUP, message = MlsProtocolBytes(byteArrayOf(3))))
        }
        yield()

        assertFalse(secondEntered.isCompleted)
        releaseFirst.complete(Unit)
        first.await()
        second.await()
        assertEquals(1, maximumActive)
    }

    private companion object {
        val GROUP = MlsGroupRef("group-a")
    }
}

private class RecordingAdapter(
    private val record: suspend (String) -> Unit,
) : MlsConversationAdapter {

    override suspend fun createGroup(request: MlsCreateGroupRequest): MlsResult<MlsGroupState> =
        failure("create")

    override suspend fun joinGroup(request: MlsJoinGroupRequest): MlsResult<MlsGroupState> =
        failure("join")

    override suspend fun propose(request: MlsProposeRequest): MlsResult<MlsProposalOutput> =
        failure("propose")

    override suspend fun commit(request: MlsCommitRequest): MlsResult<MlsCommitOutput> =
        failure("commit")

    override suspend fun merge(request: MlsMergeRequest): MlsResult<MlsGroupState> =
        failure("merge")

    override suspend fun encrypt(request: MlsEncryptRequest): MlsResult<MlsEncryptedOutput> =
        failure("encrypt")

    override suspend fun process(request: MlsProcessRequest): MlsResult<MlsProcessedContent> =
        failure("process")

    override suspend fun exportSecret(request: MlsExportRequest): MlsResult<MlsSecretRef> =
        failure("export")

    private suspend fun <T> failure(operation: String): MlsResult<T> {
        record(operation)
        return MlsResult.Failure(MlsAdapterError.InternalFailure)
    }
}
