package com.metoly.metochat.core.data.fake

import com.metoly.metochat.core.network.e2ee.MlsRoutingRemoteDataSource
import kotlinx.coroutines.CompletableDeferred

internal class FakeMlsRoutingRemoteDataSource : MlsRoutingRemoteDataSource {
    val protectedConversations = mutableSetOf<String>()
    val checked = mutableListOf<String>()
    var failure: Exception? = null
    val batchRequests = mutableListOf<List<String>>()
    var incompleteBatch = false
    var batchGate: CompletableDeferred<Unit>? = null

    override suspend fun requiresMlsFor(conversationIds: List<String>): Map<String, Boolean> {
        batchRequests += conversationIds
        batchGate?.await()
        failure?.let { throw it }
        val resolved = if (incompleteBatch) conversationIds.dropLast(1) else conversationIds
        return resolved.associateWith { it in protectedConversations }
    }

    override suspend fun requiresMls(conversationId: String): Boolean {
        checked += conversationId
        failure?.let { throw it }
        return conversationId in protectedConversations
    }
}
