@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.friend.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.friend.repository.BlockedUsersRepository
import com.metoly.metochat.core.model.friend.BlockedUser
import com.metoly.metochat.core.model.friend.FriendError

/** One keyset page of the accounts the signed-in user blocked (ADR 0029 §3). */
public class LoadBlockedUsersPageUseCase(private val repository: BlockedUsersRepository) {

    public suspend operator fun invoke(
        after: BlockedUser?,
        limit: Int = PAGE_SIZE,
    ): AppResult<List<BlockedUser>, FriendError> = repository.loadPage(after, limit)

    public companion object {
        /** Page size of user-facing lists (R-PAGE-2); the server clamps the value to 1–100. */
        public const val PAGE_SIZE: Int = 50
    }
}
