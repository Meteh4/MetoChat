@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.user

import kotlin.jvm.JvmInline
import kotlinx.serialization.Serializable

/** Identifier of a MetoChat user (the Supabase auth user id). */
@JvmInline
@Serializable
public value class UserId(public val value: String)
