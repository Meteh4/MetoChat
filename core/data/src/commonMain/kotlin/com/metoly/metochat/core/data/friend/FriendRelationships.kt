@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.friend

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.ReportReason
import com.metoly.metochat.core.model.friend.UserRelationship
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.friend.FriendRemoteDataSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart

/**
 * Where the signed-in user stands with another user, and the actions that change it (ADR 0029):
 * blocking, unblocking, unfriending and reporting. The relationship is the server's — a request
 * may be answered or a block made on another device — so it is read from the server and read
 * again on every friendship or block change of the signed-in user, and when the connection
 * returns. [com.metoly.metochat.core.domain.friend.repository.FriendRepository] delegates to this.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class FriendRelationships(
    private val remote: FriendRemoteDataSource,
    private val owner: LocalDataOwner,
    private val network: NetworkMonitor,
) {
    private val log = Logger.withTag("FriendRelationships")

    fun observe(userId: UserId): Flow<AppResult<UserRelationship, FriendError>> =
        owner.userId.flatMapLatest { me ->
            if (me == null) {
                flowOf<AppResult<UserRelationship, FriendError>>(AppResult.Failure(FriendError.SessionExpired))
            } else {
                refreshSignals(me).mapLatest { fetch(userId) }
            }
        }.distinctUntilChanged()

    /** Once at the start, on every friendship or block change (and channel join), and when the connection returns. */
    private fun refreshSignals(me: String): Flow<Unit> = merge(
        remote.friendshipChanges(me),
        remote.blockChanges(me),
        network.isOnline.filter { it }.map { },
    ).onStart { emit(Unit) }.conflate()

    private suspend fun fetch(userId: UserId): AppResult<UserRelationship, FriendError> =
        suspendRunCatching { remote.fetchRelationship(userId.value) }.fold(
            onSuccess = { AppResult.Success(it.toDomain()) },
            onFailure = { error ->
                log.w(error) { "Reading a relationship failed" }
                AppResult.Failure(error.toFriendError())
            },
        )

    suspend fun removeFriend(userId: UserId): EmptyResult<FriendError> =
        call("Removing a friend") { remote.removeFriend(userId.value) }

    suspend fun block(userId: UserId): EmptyResult<FriendError> =
        call("Blocking a user") { remote.blockUser(userId.value) }

    suspend fun unblock(userId: UserId): EmptyResult<FriendError> =
        call("Unblocking a user") { remote.unblockUser(userId.value) }

    suspend fun report(
        userId: UserId,
        reason: ReportReason,
        details: String?,
        conversationId: ConversationId?,
    ): EmptyResult<FriendError> = call("Reporting a user") {
        val text = details?.trim()?.take(ReportReason.MAX_DETAILS_LENGTH)?.ifEmpty { null }
        remote.reportUser(userId.value, reason.key, text, conversationId?.value)
    }

    private suspend fun call(what: String, block: suspend () -> Unit): EmptyResult<FriendError> =
        suspendRunCatching { block() }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "$what failed" }
                AppResult.Failure(error.toFriendError())
            },
        )
}
