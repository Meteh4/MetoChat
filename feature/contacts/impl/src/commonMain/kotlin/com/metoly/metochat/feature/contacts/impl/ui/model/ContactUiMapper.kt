@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.model

import com.metoly.metochat.core.model.user.UserProfile

internal fun UserProfile.toContactUi(): ContactUi = ContactUi(
    id = id.value,
    nickname = "@$username",
    fullName = displayName,
    avatarUrl = avatarUrl,
)
