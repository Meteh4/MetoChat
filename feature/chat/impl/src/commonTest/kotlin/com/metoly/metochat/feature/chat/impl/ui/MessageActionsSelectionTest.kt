@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The selection a long press starts survives the menu it opens (ADR 0005 §7): only a row chosen
 * from the menu ends it, because only a row was chosen for one message.
 */
class MessageActionsSelectionTest {

    @Test
    fun dismissingTheMenuKeepsTheSelection() {
        assertFalse(ChatAction.DismissMessageActions.endsMessageSelection())
    }

    @Test
    fun openingTheMenuKeepsTheSelectionItStarted() {
        // The long press selects the message and then opens the menu: if opening ended the
        // selection, multi-select would be over before the menu was even on screen.
        assertFalse(ChatAction.OpenMessageActions("key").endsMessageSelection())
    }

    @Test
    fun choosingARowEndsTheSelection() {
        val rows = listOf(
            ChatAction.StartReply("key"),
            ChatAction.RequestForward("key"),
            ChatAction.ToggleReaction("message-id", "\uD83D\uDC4D"),
            ChatAction.ToggleStar("message-id", starred = true),
            ChatAction.StartEdit("message-id"),
            ChatAction.RequestMessageDeletion("key"),
        )
        rows.forEach { action -> assertTrue(action.endsMessageSelection(), action.toString()) }
    }
}
