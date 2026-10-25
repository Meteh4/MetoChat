@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.friend

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.domain.friend.repository.BlockedUsersRepository
import com.metoly.metochat.core.model.friend.BlockedUser
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.friend.FriendRemoteDataSource

/**
 * The Profile tab's blocked-accounts sheet, backed by `get_blocked_users` (ADR 0029 §3).
 *
 * RLS is the security boundary: the RPC is `security invoker` and `user_blocks` is readable by the
 * blocker only, so this repository can never return somebody else's blocks. Failures are mapped to
 * [FriendError] here — no Supabase/Ktor exception reaches a ViewModel (§8.4).
 */
internal class BlockedUsersRepositoryImpl(
    private val remote: FriendRemoteDataSource,
) : BlockedUsersRepository {

    private val log = Logger.withTag("BlockedUsers")

    override suspend fun loadPage(after: BlockedUser?, limit: Int): AppResult<List<BlockedUser>, FriendError> =
        suspendRunCatching {
            remote.fetchBlockedUsers(
                beforeCreatedAt = after?.blockedAt,
                beforeUserId = after?.userId?.value,
                limit = limit,
            )
        }.fold(
            onSuccess = { rows -> AppResult.Success(rows.map { it.toDomain() }) },
            onFailure = { error ->
                log.w(error) { "Reading the blocked-accounts list failed" }
                AppResult.Failure(error.toFriendError())
            },
        )

    override suspend fun setBlocked(userId: UserId, blocked: Boolean): EmptyResult<FriendError> =
        suspendRunCatching {
            if (blocked) remote.blockUser(userId.value) else remote.unblockUser(userId.value)
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { if (blocked) "Blocking a user failed" else "Unblocking a user failed" }
                AppResult.Failure(error.toFriendError())
            },
        )
}
