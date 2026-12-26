@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.friend.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.UserRelationship
import com.metoly.metochat.core.model.user.UserId
import kotlinx.coroutines.flow.Flow

/** Where the signed-in user stands with another user, kept current (ADR 0029). */
public class ObserveUserRelationshipUseCase(private val repository: FriendRepository) {
    public operator fun invoke(userId: UserId): Flow<AppResult<UserRelationship, FriendError>> =
        repository.observeRelationship(userId)
}
