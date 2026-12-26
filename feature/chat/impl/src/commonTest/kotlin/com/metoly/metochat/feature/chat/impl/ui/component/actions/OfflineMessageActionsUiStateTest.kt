@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.actions

import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_action_save_edit
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_edit_offline_reason
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_react_offline_reason
import com.metoly.metochat.feature.chat.impl.resources.chat_composer_editing
import com.metoly.metochat.feature.chat.impl.resources.chat_composer_editing_offline
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_message_body
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_message_body_mine
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_message_for_everyone_offline_reason
import com.metoly.metochat.feature.chat.impl.ui.component.composer.canSendFromComposer
import com.metoly.metochat.feature.chat.impl.ui.component.composer.composerEditTitleRes
import com.metoly.metochat.feature.chat.impl.ui.component.composer.composerSaveDescriptionRes
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerModeUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageDeletionUi
import com.metoly.metochat.feature.chat.impl.ui.model.ReplyUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineMessageActionsUiStateTest {

    private val sampleQuote = ReplyUi(
        messageId = "msg-1",
        isFromMe = true,
        kind = MessageKind.Text,
        text = "Original text",
    )

    @Test
    fun `edit row in message actions sheet disables and explains why when offline`() {
        val online = resolveEditActionRowState(isOffline = false)
        assertTrue(online.enabled)
        assertNull(online.supportingTextRes)

        val offline = resolveEditActionRowState(isOffline = true)
        assertFalse(offline.enabled)
        assertEquals(Res.string.chat_actions_edit_offline_reason, offline.supportingTextRes)
    }

    @Test
    fun `reaction bar and emoji picker disable with honest supporting reason when offline`() {
        val online = resolveReactionBarState(isOffline = false)
        assertTrue(online.enabled)
        assertNull(online.supportingTextRes)

        val offline = resolveReactionBarState(isOffline = true)
        assertFalse(offline.enabled)
        assertEquals(Res.string.chat_actions_react_offline_reason, offline.supportingTextRes)
    }

    @Test
    fun `deletion dialog keeps delete-for-everyone in top slot disabled with offline reason when offline`() {
        val withinWindow = MessageDeletionUi(messageId = "msg-1", canDeleteForEveryone = true)

        val onlinePlan = resolveMessageDeletionDialogPlan(deletion = withinWindow, isOffline = false)
        assertEquals(Res.string.chat_delete_message_body_mine, onlinePlan.bodyRes)
        assertNull(onlinePlan.offlineReasonRes)
        assertTrue(onlinePlan.confirmForEveryone)
        assertTrue(onlinePlan.confirmEnabled)
        assertTrue(onlinePlan.hasForMeAlternative)

        val offlinePlan = resolveMessageDeletionDialogPlan(deletion = withinWindow, isOffline = true)
        assertEquals(Res.string.chat_delete_message_body_mine, offlinePlan.bodyRes)
        assertEquals(Res.string.chat_delete_message_for_everyone_offline_reason, offlinePlan.offlineReasonRes)
        assertTrue(offlinePlan.confirmForEveryone, "Primary slot stays Delete for everyone so muscle memory never hits Delete for me")
        assertFalse(offlinePlan.confirmEnabled)
        assertTrue(offlinePlan.hasForMeAlternative)

        // Outside the 48-hour window (or peer message), only Delete for me is shown without the for-everyone reason.
        val outsideWindow = MessageDeletionUi(messageId = "msg-2", canDeleteForEveryone = false)
        val outsideOfflinePlan = resolveMessageDeletionDialogPlan(deletion = outsideWindow, isOffline = true)
        assertEquals(Res.string.chat_delete_message_body, outsideOfflinePlan.bodyRes)
        assertNull(outsideOfflinePlan.offlineReasonRes)
        assertFalse(outsideOfflinePlan.confirmForEveryone)
        assertTrue(outsideOfflinePlan.confirmEnabled)
        assertFalse(outsideOfflinePlan.hasForMeAlternative)
    }

    @Test
    fun `composer allows queuing new messages offline but disables saving an edit offline with clear labels`() {
        val textEdit = ComposerModeUi.Editing(
            messageId = "msg-1",
            isCaption = false,
            original = sampleQuote,
        )
        val captionEdit = textEdit.copy(isCaption = true)

        // New messages and replies can be sent offline (queued in outbox, R-OFF-5).
        assertTrue(
            canSendFromComposer(hasText = true, hasAttachments = false, editing = null, isOffline = true),
        )
        assertTrue(
            canSendFromComposer(hasText = false, hasAttachments = true, editing = null, isOffline = true),
        )

        // Edits can be saved online (including an emptied caption), but never while offline (R-OFF-10).
        assertTrue(
            canSendFromComposer(hasText = true, hasAttachments = false, editing = textEdit, isOffline = false),
        )
        assertTrue(
            canSendFromComposer(hasText = false, hasAttachments = false, editing = captionEdit, isOffline = false),
        )
        assertFalse(
            canSendFromComposer(hasText = true, hasAttachments = false, editing = textEdit, isOffline = true),
        )
        assertFalse(
            canSendFromComposer(hasText = false, hasAttachments = false, editing = captionEdit, isOffline = true),
        )

        // A staged video that is known to be too large holds the send back, with a reason on
        // screen (ADR 0044 §4).
        assertFalse(
            canSendFromComposer(
                hasText = true,
                hasAttachments = true,
                editing = null,
                isOffline = false,
                hasUnsendableVideo = true,
            ),
        )
        assertTrue(
            canSendFromComposer(
                hasText = true,
                hasAttachments = true,
                editing = null,
                isOffline = false,
                hasUnsendableVideo = false,
            ),
        )

        // Header title and Save button accessibility description switch to the offline reason.
        assertEquals(Res.string.chat_composer_editing, composerEditTitleRes(isOffline = false))
        assertEquals(Res.string.chat_composer_editing_offline, composerEditTitleRes(isOffline = true))
        assertEquals(Res.string.chat_action_save_edit, composerSaveDescriptionRes(isOfflineEdit = false))
        assertEquals(Res.string.chat_composer_editing_offline, composerSaveDescriptionRes(isOfflineEdit = true))
    }
}
