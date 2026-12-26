@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.conversation

import kotlin.jvm.JvmInline
import kotlinx.serialization.Serializable

@JvmInline
@Serializable
public value class ConversationId(public val value: String)
