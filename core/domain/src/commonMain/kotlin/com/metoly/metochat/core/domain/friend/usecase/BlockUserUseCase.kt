@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.friend.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.user.UserId

/**
 * Blocks or unblocks a user (ADR 0029). While a block stands, no direct message, friend request
 * or new direct chat passes between the two; the blocked user is not told.
 */
public class BlockUserUseCase(private val repository: FriendRepository) {
    public suspend operator fun invoke(userId: UserId, blocked: Boolean): EmptyResult<FriendError> =
        if (blocked) repository.blockUser(userId) else repository.unblockUser(userId)
}
