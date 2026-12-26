@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.auth

import kotlinx.serialization.Serializable

/** Authenticated user as seen by the domain. Pure Kotlin, no Supabase types. */
@Serializable
public data class AuthUser(
    val id: String,
    val email: String? = null,
    val displayName: String? = null,
    val avatarUrl: String? = null,
)
