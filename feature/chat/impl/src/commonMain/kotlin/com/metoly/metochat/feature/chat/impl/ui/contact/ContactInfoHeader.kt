@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.contact

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoLabeledIconButton
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.core.ui.time.PresenceStatusLabel
import com.metoly.metochat.core.ui.time.asString
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_action_message
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_action_mute
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_action_search
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_action_unmute
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_avatar_open
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_presence_hidden_friends_only
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_presence_hidden_nobody
import com.metoly.metochat.feature.chat.impl.resources.chat_status_online
import org.jetbrains.compose.resources.stringResource

/**
 * Who the user is: the photo, large as on the Profile tab (a tap opens it full screen), the
 * name, the handle, their presence or last-seen line when allowed by privacy settings (or a calm
 * reciprocity reminder when hidden due to the viewer's own status setting — ADR 0039), and their
 * bio.
 */
@Composable
internal fun ContactHeader(
    profile: ContactProfileUi?,
    isOnline: Boolean,
    onOpenAvatar: () -> Unit,
    modifier: Modifier = Modifier,
    presenceStatus: PresenceStatusLabel? = null,
    ownPresenceRestriction: OwnPresenceRestrictionUi? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        val openLabel = stringResource(Res.string.chat_contact_avatar_open)
        val canOpen = profile?.avatarUrl != null
        val glowColor = MaterialTheme.colorScheme.primary
        Box(
            modifier = Modifier.size(HeaderAvatarSize).drawBehind {
                val radius = size.minDimension * 0.8f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glowColor.copy(alpha = 0.24f), Color.Transparent),
                        center = center,
                        radius = radius,
                    ),
                    radius = radius,
                    center = center,
                )
            },
            contentAlignment = Alignment.Center,
        ) {
            MetoAvatar(
                imageUrl = profile?.avatarUrl,
                userId = profile?.userId,
                contentDescription = null,
                size = HeaderAvatarSize,
                isOnline = if (profile == null) null else isOnline,
                modifier = Modifier.clickable(
                    enabled = canOpen,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = openLabel,
                    role = Role.Button,
                    onClick = onOpenAvatar,
                ),
            )
        }
        Spacer(Modifier.height(MetoSpacing.sm))
        if (profile == null) {
            MetoShimmer(
                modifier = Modifier.width(NamePlaceholderWidth).height(NamePlaceholderHeight),
                shape = MaterialTheme.shapes.small,
            )
        } else {
            ContactIdentity(
                profile = profile,
                isOnline = isOnline,
                presenceStatus = presenceStatus,
                ownPresenceRestriction = ownPresenceRestriction,
            )
        }
    }
}

/** The name, the handle under it when there is a name, "Online" / "Last seen …", and the bio. */
@Composable
private fun ContactIdentity(
    profile: ContactProfileUi,
    isOnline: Boolean,
    presenceStatus: PresenceStatusLabel? = null,
    ownPresenceRestriction: OwnPresenceRestrictionUi? = null,
) {
    Text(
        text = profile.title,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    if (profile.displayName != null) {
        Text(
            text = profile.handle,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    val effectivePresence = presenceStatus ?: if (isOnline) PresenceStatusLabel.Online else null
    when {
        effectivePresence != null -> {
            val isOnlineNow = effectivePresence is PresenceStatusLabel.Online
            val presenceColor = if (isOnlineNow) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            Box(modifier = Modifier.background(presenceColor.copy(alpha = 0.09f), CircleShape)) {
                Text(
                    text = when (effectivePresence) {
                        PresenceStatusLabel.Online -> stringResource(Res.string.chat_status_online)
                        else -> effectivePresence.asString()
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = presenceColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
                )
            }
        }
        ownPresenceRestriction != null -> Text(
            text = when (ownPresenceRestriction) {
                OwnPresenceRestrictionUi.HiddenBecauseNobody ->
                    stringResource(Res.string.chat_contact_presence_hidden_nobody)
                OwnPresenceRestrictionUi.HiddenBecauseFriendsOnly ->
                    stringResource(Res.string.chat_contact_presence_hidden_friends_only)
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = MetoSpacing.md),
        )
    }
    profile.bio?.let { bio ->
        Text(
            text = bio,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = BIO_MAX_LINES,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = MetoSpacing.xs, start = MetoSpacing.md, end = MetoSpacing.md),
        )
    }
}

/**
 * The actions people reach for first, as a row of lit discs (the attachment menu's): message, search
 * the chat and mute it. Only what can be done shows: the chat's actions need a chat, messaging
 * needs a friend or an existing chat.
 */
@Composable
internal fun ContactQuickActions(
    state: ContactInfoUi,
    onAction: (ContactInfoAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasChat = state.conversationId != null
    val canMessage = hasChat || state.relationship == RelationshipUi.Friends
    var isMuteMenuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.Top,
    ) {
        if (canMessage) {
            MetoLabeledIconButton(
                icon = MetoIcons.ChatBubble,
                label = stringResource(Res.string.chat_contact_action_message),
                tint = MaterialTheme.colorScheme.primary,
                onClick = { onAction(ContactInfoAction.Message) },
                enabled = state.busy == null,
                modifier = Modifier.weight(1f),
            )
        }
        if (hasChat) {
            MetoLabeledIconButton(
                icon = MetoIcons.Search,
                label = stringResource(Res.string.chat_contact_action_search),
                tint = MetoAttachmentColors.Document,
                onClick = { onAction(ContactInfoAction.SearchInChat) },
                modifier = Modifier.weight(1f),
            )
            Box(modifier = Modifier.weight(1f)) {
                MetoLabeledIconButton(
                    icon = if (state.isMuted) MetoIcons.NotificationsOff else MetoIcons.Notifications,
                    label = stringResource(
                        if (state.isMuted) Res.string.chat_contact_action_unmute else Res.string.chat_contact_action_mute,
                    ),
                    tint = MetoSettingColors.Notifications,
                    onClick = { if (state.isMuted) onAction(ContactInfoAction.Unmute) else isMuteMenuOpen = true },
                    enabled = state.busy != ContactBusy.Mute,
                    selected = state.isMuted,
                    modifier = Modifier.fillMaxWidth(),
                )
                ContactMuteDurationMenu(
                    expanded = isMuteMenuOpen,
                    onDismiss = { isMuteMenuOpen = false },
                    onSelect = { duration -> onAction(ContactInfoAction.MuteFor(duration)) },
                )
            }
        }
    }
}

/** 1.5 × the 96dp profile header avatar, as the Profile tab's (R-COMP-46). */
private val HeaderAvatarSize = 144.dp
private val NamePlaceholderWidth = 160.dp
private val NamePlaceholderHeight = 24.dp
private const val BIO_MAX_LINES = 4
