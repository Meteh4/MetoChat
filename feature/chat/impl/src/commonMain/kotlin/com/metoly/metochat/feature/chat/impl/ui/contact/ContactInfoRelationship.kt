@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.contact

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_accept_request
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_accept_request_description
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_add_friend
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_add_friend_description
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_block
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_block_description
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_decline_request
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_delete_chat
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_delete_chat_description
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_friends
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_friends_description
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_friendship_caption
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_privacy_caption
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_remove_friend
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_report
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_report_description
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_request_sent
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_request_sent_description
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_unblock
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_unblock_description
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.stringResource

/**
 * The friendship between the two, as a tile that says where it stands and offers the next step:
 * add, accept or decline, or — for friends — part ways. Nothing shows until the server has said.
 */
@Composable
internal fun ContactFriendshipSection(
    state: ContactInfoUi,
    onAction: (ContactInfoAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.relationship == RelationshipUi.Unknown) return
    val enabled = state.busy == null
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
        MetoSectionCaption(stringResource(Res.string.chat_contact_friendship_caption))
        when (state.relationship) {
            RelationshipUi.Friends -> {
                MetoSettingTile(
                    title = stringResource(Res.string.chat_contact_friends),
                    icon = MetoIcons.CheckCircle,
                    tint = MetoSettingColors.Members,
                    supportingText = stringResource(Res.string.chat_contact_friends_description),
                )
                DestructiveTile(
                    title = stringResource(Res.string.chat_contact_remove_friend),
                    icon = MetoIcons.Remove,
                    enabled = enabled,
                    onClick = { onAction(ContactInfoAction.RemoveFriend) },
                )
            }
            RelationshipUi.None -> MetoSettingTile(
                title = stringResource(Res.string.chat_contact_add_friend),
                onClick = { onAction(ContactInfoAction.AddFriend) },
                icon = MetoIcons.PersonAdd,
                tint = MetoSettingColors.Profile,
                supportingText = stringResource(Res.string.chat_contact_add_friend_description),
                enabled = enabled,
            )
            RelationshipUi.RequestSent -> MetoSettingTile(
                title = stringResource(Res.string.chat_contact_request_sent),
                icon = MetoIcons.Schedule,
                tint = MetoSettingColors.Profile,
                supportingText = stringResource(Res.string.chat_contact_request_sent_description),
            )
            RelationshipUi.RequestReceived -> {
                MetoSettingTile(
                    title = stringResource(Res.string.chat_contact_accept_request),
                    onClick = { onAction(ContactInfoAction.AnswerRequest(accept = true)) },
                    icon = MetoIcons.PersonAdd,
                    tint = MetoSettingColors.Members,
                    supportingText = stringResource(Res.string.chat_contact_accept_request_description),
                    enabled = enabled,
                )
                DestructiveTile(
                    title = stringResource(Res.string.chat_contact_decline_request),
                    icon = MetoIcons.Close,
                    enabled = enabled,
                    onClick = { onAction(ContactInfoAction.AnswerRequest(accept = false)) },
                )
            }
            RelationshipUi.Unknown -> Unit
        }
    }
}

/**
 * What keeps the user at arm's length: block (or unblock), report, and — with a chat — delete
 * it. Each asks before it acts, except the report, which opens its sheet.
 */
@Composable
internal fun ContactPrivacySection(
    state: ContactInfoUi,
    onAction: (ContactInfoAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val handle = state.profile?.handle.orEmpty()
    val enabled = state.busy == null
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
        MetoSectionCaption(stringResource(Res.string.chat_contact_privacy_caption))
        if (state.isBlockedByMe) {
            MetoSettingTile(
                title = stringResource(Res.string.chat_contact_unblock, handle),
                onClick = { onAction(ContactInfoAction.Unblock) },
                icon = MetoIcons.Block,
                tint = MetoSettingColors.Profile,
                supportingText = stringResource(Res.string.chat_contact_unblock_description),
                enabled = enabled,
            )
        } else {
            DestructiveTile(
                title = stringResource(Res.string.chat_contact_block, handle),
                icon = MetoIcons.Block,
                supportingText = stringResource(Res.string.chat_contact_block_description),
                enabled = enabled,
                onClick = { onAction(ContactInfoAction.Block) },
            )
        }
        DestructiveTile(
            title = stringResource(Res.string.chat_contact_report, handle),
            icon = MetoIcons.Error,
            supportingText = stringResource(Res.string.chat_contact_report_description),
            enabled = enabled,
            onClick = { onAction(ContactInfoAction.Report) },
        )
        if (state.conversationId != null) {
            DestructiveTile(
                title = stringResource(Res.string.chat_contact_delete_chat),
                icon = MetoIcons.Delete,
                supportingText = stringResource(Res.string.chat_contact_delete_chat_description),
                enabled = enabled,
                onClick = { onAction(ContactInfoAction.DeleteChat) },
            )
        }
    }
}

/** A tile for an action that takes something away: named and lit in the error colour. */
@Composable
private fun DestructiveTile(
    title: String,
    icon: DrawableResource,
    enabled: Boolean,
    onClick: () -> Unit,
    supportingText: String? = null,
) {
    MetoSettingTile(
        title = title,
        onClick = onClick,
        icon = icon,
        tint = MaterialTheme.colorScheme.error,
        titleColor = MaterialTheme.colorScheme.error,
        supportingText = supportingText,
        enabled = enabled,
    )
}
