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
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_unverified
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_unverified_label
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verified
import com.metoly.metochat.feature.chat.impl.resources.chat_group_member_count_many
import com.metoly.metochat.feature.chat.impl.resources.chat_group_member_count_many_online
import com.metoly.metochat.feature.chat.impl.resources.chat_group_member_count_one
import com.metoly.metochat.feature.chat.impl.resources.chat_group_untitled
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_session_not_ready
import com.metoly.metochat.feature.chat.impl.resources.chat_menu_export_local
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
    /** This chat is end-to-end encrypted: the pill says so and the menu opens its number. */
    isEncrypted: Boolean = false,
    /** The user compared the safety number with the peer's: the lock reads as verified. */
    isVerified: Boolean = false,
    /** MLS directs and groups show the unverified label until every other signer is compared. */
    isNativeMls: Boolean = false,
    /** Only a native MLS chat can offer a local, user-consented plaintext transcript. */
    onExportLocal: (() -> Unit)? = null,
    /** Opens the safety-number dialog; `null` while the chat is not encrypted. */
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
                isVerified = isVerified,
                isNativeMls = isNativeMls,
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
                onExportLocal = onExportLocal,
                onOpenSecurity = onOpenSecurity,
            )
        }
    }
}

/** The floating glass action bar shown while one or more messages are selected. */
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
        Text(
            text = stringResource(Res.string.chat_selection_count, selectedCount),
            modifier = Modifier.weight(1f).padding(horizontal = MetoSpacing.xxs),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (canStar) {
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
        if (canCopy) {
            MetoGlassIconButton(onClick = onCopy, tint = MetoGlassDefaults.chromeTint) {
                Icon(
                    painter = painterResource(MetoIcons.ContentCopy),
                    contentDescription = stringResource(Res.string.chat_selection_copy),
                )
            }
        }
        if (canDelete) {
            MetoGlassIconButton(onClick = onDelete, tint = MetoGlassDefaults.chromeTint) {
                Icon(
                    painter = painterResource(MetoIcons.Delete),
                    contentDescription = stringResource(Res.string.chat_selection_delete),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
        if (canOpenActions) {
            MetoGlassIconButton(onClick = onOpenActions, tint = MetoGlassDefaults.chromeTint) {
                Icon(
                    painter = painterResource(MetoIcons.MoreVert),
                    contentDescription = stringResource(Res.string.chat_selection_more),
                )
            }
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
    isVerified: Boolean,
    isNativeMls: Boolean,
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
                    imageUrl = peer.groupPhotoInline,
                    contentDescription = null,
                    size = AvatarSize,
                    imageSource = peer.groupPhotoPath?.takeIf { peer.groupPhotoInline == null }
                        ?.let(MediaSource::Remote),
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
                            // What the messages are sealed with, and whether the user checked it
                            // (ADR 0048 §2.2): a verified lock is drawn in the accent colour.
                            Icon(
                                painter = painterResource(MetoIcons.Lock),
                                contentDescription = stringResource(
                                    if (isVerified) Res.string.chat_e2ee_verified else Res.string.chat_e2ee_unverified,
                                ),
                                tint = if (isVerified) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(MutedIconSize),
                            )
                            if (!isVerified && (!peer.isGroup || isNativeMls)) {
                                // Colour alone is not a warning: first-use keys need an explicit
                                // visible label until the safety numbers are compared out of band.
                                Text(
                                    text = stringResource(Res.string.chat_e2ee_unverified_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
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
                    if (isNativeMls && !isEncrypted) {
                        // A server-only MLS birth is never an encryption badge. Give the user a
                        // visible reason for the missing lock without implying a network outage.
                        Text(
                            text = stringResource(Res.string.chat_mls_session_not_ready),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else if (peer.isGroup) {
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
    onExportLocal: (() -> Unit)?,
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
            if (onExportLocal != null) {
                item(Res.string.chat_menu_export_local, icon = MetoIcons.Download, onClick = onExportLocal)
            }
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
