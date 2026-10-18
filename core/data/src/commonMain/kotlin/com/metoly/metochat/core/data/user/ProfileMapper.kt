@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import com.metoly.metochat.core.database.entity.ProfileEntity
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.network.user.dto.ProfileDto

internal fun ProfileDto.toDomain(): UserProfile = UserProfile(
    id = UserId(id),
    username = username,
    displayName = displayName,
    avatarUrl = avatarUrl,
    firstName = firstName,
    lastName = lastName,
    bio = bio,
)

internal fun ProfileDto.toEntity(): ProfileEntity = ProfileEntity(
    id = id,
    username = username,
    displayName = displayName,
    avatarUrl = avatarUrl,
    firstName = firstName,
    lastName = lastName,
    bio = bio,
)

internal fun ProfileEntity.toDomain(): UserProfile = UserProfile(
    id = UserId(id),
    username = username,
    displayName = displayName,
    avatarUrl = avatarUrl,
    firstName = firstName,
    lastName = lastName,
    bio = bio,
)
