@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import kotlin.jvm.JvmInline
import kotlinx.serialization.Serializable

/** Server-assigned identifier of a stored message. */
@JvmInline
@Serializable
public value class MessageId(public val value: String)
