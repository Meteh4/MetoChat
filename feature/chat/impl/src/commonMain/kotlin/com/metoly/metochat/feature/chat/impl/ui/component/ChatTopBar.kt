@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoDropdownMenu
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.core.ui.time.PresenceStatusLabel
import com.metoly.metochat.core.ui.time.asString
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_open
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_chat
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_encrypted
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_encrypted_label
import com.metoly.metochat.feature.chat.impl.resources.chat_group_member_count_many
import com.metoly.metochat.feature.chat.impl.resources.chat_group_member_count_many_online
import com.metoly.metochat.feature.chat.impl.resources.chat_group_member_count_one
import com.metoly.metochat.feature.chat.impl.resources.chat_group_untitled
import com.metoly.metochat.feature.chat.impl.resources.chat_menu_mute
import com.metoly.metochat.feature.chat.impl.resources.chat_menu_security
import com.metoly.metochat.feature.chat.impl.resources.chat_menu_starred
import com.metoly.metochat.feature.chat.impl.resources.chat_menu_unmute
import com.metoly.metochat.feature.chat.impl.resources.chat_more_options
import com.metoly.metochat.feature.chat.impl.resources.chat_muted
import com.metoly.metochat.feature.chat.impl.resources.chat_navigate_back
import com.metoly.metochat.feature.chat.impl.resources.chat_selection_copy
import com.metoly.metochat.feature.chat.impl.resources.chat_selection_count
import com.metoly.metochat.feature.chat.impl.resources.chat_selection_delete
import com.metoly.metochat.feature.chat.impl.resources.chat_selection_exit
import com.metoly.metochat.feature.chat.impl.resources.chat_selection_more
import com.metoly.metochat.feature.chat.impl.resources.chat_search_menu
import com.metoly.metochat.feature.chat.impl.resources.chat_selection_star
import com.metoly.metochat.feature.chat.impl.resources.chat_selection_unstar
import com.metoly.metochat.feature.chat.impl.resources.chat_status_online
import com.metoly.metochat.feature.chat.impl.resources.chat_status_typing
import com.metoly.metochat.feature.chat.impl.ui.model.ChatPeerUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val AvatarSize = 40.dp
private val TitlePlaceholderWidth = 120.dp
private val TitlePlaceholderHeight = 16.dp
private val MutedIconSize = 14.dp

/** How far the pill shrinks under the finger (R-COMP-24). */
private const val PRESSED_SCALE = 0.96f

/** As tall as the round glass buttons beside it, with the avatar in its start cap. */
private val PeerPillMinHeight = 48.dp
private val PeerPillAvatarInset = (PeerPillMinHeight - AvatarSize) / 2

internal sealed interface PeerStatusState {
    data object Typing : PeerStatusState
    data class ActivePresence(val label: PresenceStatusLabel) : PeerStatusState
    data object HandleFallback : PeerStatusState
}

internal sealed interface GroupSubtitleState {
    data object Typing : GroupSubtitleState
    data object SingleMember : GroupSubtitleState
    data class MembersWithOnline(val memberCount: Int, val onlineCount: Int) : GroupSubtitleState
    data class MembersOnly(val memberCount: Int) : GroupSubtitleState
}

internal fun resolvePeerStatusState(
    isPeerOnline: Boolean,
    peerPresenceStatus: PresenceStatusLabel?,
    isPeerTyping: Boolean,
): PeerStatusState {
    val effectivePresence = peerPresenceStatus ?: if (isPeerOnline) PresenceStatusLabel.Online else null
    return when {
        isPeerTyping -> PeerStatusState.Typing
        effectivePresence != null -> PeerStatusState.ActivePresence(effectivePresence)
        else -> PeerStatusState.HandleFallback
    }
}

internal fun resolveGroupSubtitleState(
    peer: ChatPeerUi,
    isPeerTyping: Boolean,
): GroupSubtitleState = when {
    isPeerTyping -> GroupSubtitleState.Typing
    peer.memberCount == 1 -> GroupSubtitleState.SingleMember
    peer.onlineMemberCount > 0 -> GroupSubtitleState.MembersWithOnline(
        memberCount = peer.memberCount,
        onlineCount = peer.onlineMemberCount,
    )
    else -> GroupSubtitleState.MembersOnly(memberCount = peer.memberCount)
}

/**
 * Floating glass top bar, like iOS. It shows a round back button, the peer in a glass pill
 * (avatar, name and a live status line: "typing…", "Online", "Last seen …", or the handle when
 * hidden; a tap opens the contact info, [onOpenPeer], ADR 0029 & ADR 0039), and a round button
 * for the overflow menu (search the chat, the starred messages, mute or delete). All of it is
 * tinted glass ([MetoGlassDefaults.chromeTint]) that blurs the messages scrolling under it (the
 * nearest `LocalMetoBackdropState`); the bar has no background of its own.
 */
@Composable
internal fun ChatTopBar(
    peer: ChatPeerUi?,
    isPeerOnline: Boolean,
    isPeerTyping: Boolean,
    isMuted: Boolean,
    onBack: () -> Unit,
    onOpenPeer: (() -> Unit)?,
    onOpenSearch: () -> Unit,
    onOpenStarred: () -> Unit,
    onOpenMuteDialog: () -> Unit,
    onUnmute: () -> Unit,
    onDeleteChat: () -> Unit,
    modifier: Modifier = Modifier,
    peerPresenceStatus: PresenceStatusLabel? = null,
    /** This chat uses end-to-end encryption, regardless of optional identity comparison. */
    isEncrypted: Boolean = false,
    /** Opens security details; `null` while the chat is not encrypted. */
    onOpenSecurity: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MetoGlassIconButton(onClick = onBack, tint = MetoGlassDefaults.chromeTint) {
            Icon(
                painter = painterResource(MetoIcons.ArrowBack),
                contentDescription = stringResource(Res.string.chat_navigate_back),
            )
        }
        // Takes the room between the buttons; the pill itself is only as wide as its content.
        Box(
            modifier = Modifier.weight(1f).padding(horizontal = MetoSpacing.sm),
            contentAlignment = Alignment.CenterStart,
        ) {
            PeerPill(
                peer = peer,
                isPeerOnline = isPeerOnline,
                peerPresenceStatus = peerPresenceStatus,
                isPeerTyping = isPeerTyping,
                isMuted = isMuted,
                isEncrypted = isEncrypted,
                onClick = onOpenPeer,
            )
        }
        if (peer != null) {
            ChatOptionsMenu(
                isMuted = isMuted,
                canDeleteChat = !peer.isGroup,
                onOpenSearch = onOpenSearch,
                onOpenStarred = onOpenStarred,
                onOpenMuteDialog = onOpenMuteDialog,
                onUnmute = onUnmute,
                onDeleteChat = onDeleteChat,
                onOpenSecurity = onOpenSecurity,
            )
        }
    }
}

/**
 * The floating glass action bar shown while one or more messages are selected.
 *
 * A single selection is not a batch: the message's own menu already holds copy, star, edit and
 * delete, so the bar only says what is selected and `⋮` points back into that menu. Two or more
 * messages are a batch, and a batch has two buttons — star and delete — with everything that is
 * about the whole batch in the `⋮` menu behind them; today that is Copy selection, and the button
 * is not drawn when nothing in the batch has text to copy. The count is drawn at its own width in
 * whatever the row leaves it, so the pill stays a pill.
 */
@Composable
internal fun MessageSelectionTopBar(
    selectedCount: Int,
    canCopy: Boolean,
    canDelete: Boolean,
    canStar: Boolean,
    areAllStarred: Boolean,
    canOpenActions: Boolean,
    onExit: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onToggleStar: () -> Unit,
    onOpenActions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isBatch = selectedCount > 1
    // Keyed on the kind of selection: leaving the batch closes its menu instead of keeping it
    // ready to pop open the next time two messages are selected.
    var isBatchMenuOpen by remember(isBatch) { mutableStateOf(false) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MetoSpacing.xs, vertical = MetoSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MetoGlassIconButton(onClick = onExit, tint = MetoGlassDefaults.chromeTint) {
            Icon(
                painter = painterResource(MetoIcons.Close),
                contentDescription = stringResource(Res.string.chat_selection_exit),
            )
        }
        // Takes the room between the buttons; the pill itself is only as wide as its content.
        Box(
            modifier = Modifier.weight(1f).padding(horizontal = MetoSpacing.xxs),
            contentAlignment = Alignment.CenterStart,
        ) {
            SelectionCountPill(selectedCount = selectedCount)
        }
        if (isBatch && canStar) {
            MetoGlassIconButton(onClick = onToggleStar, tint = MetoGlassDefaults.chromeTint) {
                Icon(
                    painter = painterResource(MetoIcons.Star),
                    contentDescription = stringResource(
                        if (areAllStarred) Res.string.chat_selection_unstar else Res.string.chat_selection_star,
                    ),
                    tint = if (areAllStarred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        if (isBatch && canDelete) {
            MetoGlassIconButton(onClick = onDelete, tint = MetoGlassDefaults.chromeTint) {
                Icon(
                    painter = painterResource(MetoIcons.Delete),
                    contentDescription = stringResource(Res.string.chat_selection_delete),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
        if (isBatch) {
            // A batch's own menu: what the two buttons beside it would not say. Nothing to copy,
            // nothing to open.
            if (canCopy) {
                Box {
                    MetoGlassIconButton(onClick = { isBatchMenuOpen = true }, tint = MetoGlassDefaults.chromeTint) {
                        Icon(
                            painter = painterResource(MetoIcons.MoreVert),
                            contentDescription = stringResource(Res.string.chat_selection_more),
                        )
                    }
                    MetoDropdownMenu(
                        expanded = isBatchMenuOpen,
                        onDismissRequest = { isBatchMenuOpen = false },
                    ) {
                        item(Res.string.chat_selection_copy, MetoIcons.ContentCopy) { onCopy() }
                    }
                }
            }
        } else if (canOpenActions) {
            MetoGlassIconButton(onClick = onOpenActions, tint = MetoGlassDefaults.chromeTint) {
                Icon(
                    painter = painterResource(MetoIcons.MoreVert),
                    contentDescription = stringResource(Res.string.chat_selection_more),
                )
            }
        }
    }
}

/** "3 selected" in the same tinted glass as the rest of the chat's chrome, never a bare text. */
@Composable
private fun SelectionCountPill(selectedCount: Int) {
    MetoGlassSurface(shape = CircleShape, tint = MetoGlassDefaults.chromeTint, fullyBlurred = true) {
        Box(
            modifier = Modifier
                .heightIn(min = MetoSpacing.touchTarget)
                .padding(horizontal = MetoSpacing.lg),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(Res.string.chat_selection_count, selectedCount),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Avatar, name and status in a tinted glass pill; a shimmer stands in for the name while loading.
 * With [onClick] the pill is a button (the contact info), shrinking under the finger like the
 * app's other glass controls, without a ripple.
 */
@Composable
private fun PeerPill(
    peer: ChatPeerUi?,
    isPeerOnline: Boolean,
    peerPresenceStatus: PresenceStatusLabel?,
    isPeerTyping: Boolean,
    isMuted: Boolean,
    isEncrypted: Boolean,
    onClick: (() -> Unit)?,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) PRESSED_SCALE else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "peerPillPress",
    )
    val openLabel = stringResource(Res.string.chat_contact_open)
    MetoGlassSurface(
        shape = CircleShape,
        tint = MetoGlassDefaults.chromeTint,
        fullyBlurred = true,
        modifier = Modifier
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClickLabel = openLabel,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            ),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = PeerPillMinHeight)
                .padding(start = PeerPillAvatarInset, end = MetoSpacing.lg),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (peer?.isGroup == true) {
                // The group's photo as in the Groups tab; the groups glyph while it has none.
                MetoAvatar(
                    imageUrl = null,
                    contentDescription = null,
                    size = AvatarSize,
                    imageSource = peer.groupPhotoPath?.let(MediaSource::Remote),
                    groupId = peer.groupId,
                    placeholderPainter = painterResource(MetoIcons.Groups),
                )
            } else {
                MetoAvatar(
                    imageUrl = peer?.avatarUrl,
                    userId = peer?.userId,
                    contentDescription = null,
                    size = AvatarSize,
                    isOnline = if (peer == null) null else isPeerOnline,
                )
            }
            if (peer == null) {
                MetoShimmer(
                    modifier = Modifier.size(width = TitlePlaceholderWidth, height = TitlePlaceholderHeight),
                    shape = MaterialTheme.shapes.small,
                )
            } else {
                Column {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (peer.isGroup && peer.title.isBlank()) {
                                stringResource(Res.string.chat_group_untitled)
                            } else {
                                peer.title
                            },
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isEncrypted) {
                            // Encryption is the everyday state; a local comparison record is
                            // available in Security, not a warning or badge in the chat header.
                            Icon(
                                painter = painterResource(MetoIcons.Lock),
                                contentDescription = stringResource(Res.string.chat_e2ee_encrypted),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(MutedIconSize),
                            )
                            Text(
                                text = stringResource(Res.string.chat_e2ee_encrypted_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (isMuted) {
                            Icon(
                                painter = painterResource(MetoIcons.NotificationsOff),
                                contentDescription = stringResource(Res.string.chat_muted),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(MutedIconSize),
                            )
                        }
                    }
                    if (peer.isGroup) {
                        val groupSubtitle = resolveGroupSubtitleState(peer = peer, isPeerTyping = isPeerTyping)
                        Text(
                            text = when (groupSubtitle) {
                                GroupSubtitleState.Typing -> stringResource(Res.string.chat_status_typing)
                                GroupSubtitleState.SingleMember -> stringResource(Res.string.chat_group_member_count_one)
                                is GroupSubtitleState.MembersWithOnline -> stringResource(
                                    Res.string.chat_group_member_count_many_online,
                                    groupSubtitle.memberCount,
                                    groupSubtitle.onlineCount,
                                )
                                is GroupSubtitleState.MembersOnly -> stringResource(
                                    Res.string.chat_group_member_count_many,
                                    groupSubtitle.memberCount,
                                )
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (groupSubtitle is GroupSubtitleState.Typing) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        PeerStatusLine(
                            handle = peer.handle,
                            status = resolvePeerStatusState(
                                isPeerOnline = isPeerOnline,
                                peerPresenceStatus = peerPresenceStatus,
                                isPeerTyping = isPeerTyping,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatOptionsMenu(
    isMuted: Boolean,
    canDeleteChat: Boolean,
    onOpenSearch: () -> Unit,
    onOpenStarred: () -> Unit,
    onOpenMuteDialog: () -> Unit,
    onUnmute: () -> Unit,
    onDeleteChat: () -> Unit,
    onOpenSecurity: (() -> Unit)?,
) {
    var isMenuOpen by remember { mutableStateOf(false) }
    Box {
        MetoGlassIconButton(onClick = { isMenuOpen = true }, tint = MetoGlassDefaults.chromeTint) {
            Icon(
                painter = painterResource(MetoIcons.MoreVert),
                contentDescription = stringResource(Res.string.chat_more_options),
            )
        }
        MetoDropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
            item(Res.string.chat_search_menu, icon = MetoIcons.Search, onClick = onOpenSearch)
            item(Res.string.chat_menu_starred, icon = MetoIcons.Star, onClick = onOpenStarred)
            if (onOpenSecurity != null) {
                item(Res.string.chat_menu_security, icon = MetoIcons.Lock, onClick = onOpenSecurity)
            }
            if (isMuted) {
                item(Res.string.chat_menu_unmute, icon = MetoIcons.Notifications, onClick = onUnmute)
            } else {
                item(Res.string.chat_menu_mute, icon = MetoIcons.NotificationsOff, onClick = onOpenMuteDialog)
            }
            if (canDeleteChat) {
                item(Res.string.chat_delete_chat, icon = MetoIcons.Delete, isDestructive = true, onClick = onDeleteChat)
            }
        }
    }
}

@Composable
private fun PeerStatusLine(handle: String, status: PeerStatusState) {
    AnimatedContent(
        targetState = status,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "PeerStatus",
    ) { current ->
        val isHighlighted = current is PeerStatusState.Typing ||
            (current is PeerStatusState.ActivePresence && current.label is PresenceStatusLabel.Online)
        Text(
            text = when (current) {
                PeerStatusState.Typing -> stringResource(Res.string.chat_status_typing)
                is PeerStatusState.ActivePresence -> when (current.label) {
                    PresenceStatusLabel.Online -> stringResource(Res.string.chat_status_online)
                    else -> current.label.asString()
                }
                PeerStatusState.HandleFallback -> handle
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (isHighlighted) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
