package com.metoly.metochat.core.data.user

import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.network.user.dto.ProfileDto

internal fun ProfileDto.toDomain(): UserProfile = UserProfile(
    id = UserId(id),
    username = username,
    displayName = displayName,
    avatarUrl = avatarUrl,
)
