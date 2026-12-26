@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.forward

import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_forward_success
import com.metoly.metochat.feature.chat.impl.ui.chatErrorResource
import com.metoly.metochat.feature.chat.impl.ui.messageErrorText
import org.jetbrains.compose.resources.getString

/**
 * What the picker says about an effect (R-LANG-3): the confirmation names the chat the message
 * reached, and a refusal is worded by the same mappers the chat screen uses (ADR 0029 §3).
 */
internal suspend fun ForwardEffect.message(): String = when (this) {
    is ForwardEffect.Forwarded -> getString(Res.string.chat_forward_success, targetTitle)
    is ForwardEffect.ShowMessageError -> messageErrorText(error)
    is ForwardEffect.ShowListError -> getString(error.chatErrorResource())
}
