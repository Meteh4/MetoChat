package com.metoly.metochat.core.data.fake

import com.metoly.metochat.core.network.e2ee.MlsRoutingRemoteDataSource

internal class FakeMlsRoutingRemoteDataSource : MlsRoutingRemoteDataSource {
    val protectedConversations = mutableSetOf<String>()
    val checked = mutableListOf<String>()
    var failure: Exception? = null

    override suspend fun requiresMls(conversationId: String): Boolean {
        checked += conversationId
        failure?.let { throw it }
        return conversationId in protectedConversations
    }
}
