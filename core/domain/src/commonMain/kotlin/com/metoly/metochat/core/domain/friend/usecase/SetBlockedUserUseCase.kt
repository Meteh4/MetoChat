@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.friend.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.friend.repository.BlockedUsersRepository
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.user.UserId

/**
 * Lifts a block from the Profile tab's blocked-accounts sheet, or puts it back with `blocked =
 * true` for the sheet's Undo (ADR 0029 §3). Both directions are silent: the other person is never
 * told.
 */
public class SetBlockedUserUseCase(private val repository: BlockedUsersRepository) {

    public suspend operator fun invoke(userId: UserId, blocked: Boolean): EmptyResult<FriendError> =
        repository.setBlocked(userId, blocked)
}
