@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/** What the next send does besides sending: nothing, quote a message, or change one. */
@Immutable
@Serializable
internal sealed interface ComposerModeUi {

    @Serializable
    data object Compose : ComposerModeUi

    /** The next message quotes [reply]. */
    @Serializable
    data class Replying(val reply: ReplyUi) : ComposerModeUi

    /**
     * The field holds the text of message [messageId]; sending saves it.
     *
     * @property isCaption a media caption (which can be emptied) rather than a text message.
     * @property original the message as it was, shown above the field.
     */
    @Serializable
    data class Editing(val messageId: String, val isCaption: Boolean, val original: ReplyUi) : ComposerModeUi
}

/**
 * The actions of the single message [key], shown in the menu anchored to its bubble. Everything not
 * offered is hidden.
 *
 * @property reactions one-tap emoji; empty when the message cannot be reacted to.
 * @property recentReactions recently used reactions for the signed-in account.
 * @property selectedReaction the user's current reaction (tapping it again removes it).
 * @property copyText what "Copy" puts on the clipboard, `null` to hide it.
 * @property canOpenInViewer "Open in full screen": voice messages and audio files, which play in
 *   their bubble when tapped, open in the media viewer from here.
 * @property canDelete "Delete" opens [MessageDeletionUi]; for a failed message it discards it.
 */
@Immutable
@Serializable
internal data class MessageActionsUi(
    val key: String,
    val messageId: String?,
    val clientId: String,
    val reactions: ImmutableList<String> = persistentListOf(),
    val recentReactions: ImmutableList<String> = persistentListOf(),
    val selectedReaction: String? = null,
    val canReply: Boolean = false,
    val canForward: Boolean = false,
    val canEdit: Boolean = false,
    val copyText: String? = null,
    val primaryLinkUrl: String? = null,
    val canOpenInViewer: Boolean = false,
    val canDelete: Boolean = false,
    val isStarred: Boolean = false,
)

/** The confirmation of deleting message [messageId]; [canDeleteForEveryone] offers both choices. */
@Immutable
@Serializable
internal data class MessageDeletionUi(val messageId: String, val canDeleteForEveryone: Boolean)
