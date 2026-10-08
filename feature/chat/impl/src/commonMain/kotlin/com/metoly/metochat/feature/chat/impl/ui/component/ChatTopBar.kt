package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_delete_chat
import com.metoly.metochat.feature.chat.impl.resources.chat_more_options
import com.metoly.metochat.feature.chat.impl.resources.chat_navigate_back
import com.metoly.metochat.feature.chat.impl.resources.chat_status_online
import com.metoly.metochat.feature.chat.impl.resources.chat_status_typing
import com.metoly.metochat.feature.chat.impl.ui.model.ChatPeerUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val AvatarSize = 40.dp
private val TitlePlaceholderWidth = 120.dp
private val TitlePlaceholderHeight = 16.dp

private enum class PeerStatus { Typing, Online, Offline }

/**
 * Back button, avatar, name and a live status line: "typing…", "Online" or the handle. The
 * overflow menu deletes the chat.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatTopBar(
    peer: ChatPeerUi?,
    isPeerOnline: Boolean,
    isPeerTyping: Boolean,
    onBack: () -> Unit,
    onDeleteChat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isMenuOpen by remember { mutableStateOf(false) }
    TopAppBar(
        modifier = modifier,
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    painter = painterResource(MetoIcons.ArrowBack),
                    contentDescription = stringResource(Res.string.chat_navigate_back),
                )
            }
        },
        title = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MetoAvatar(
                    imageUrl = peer?.avatarUrl,
                    contentDescription = null,
                    size = AvatarSize,
                    isOnline = if (peer == null) null else isPeerOnline,
                )
                if (peer == null) {
                    MetoShimmer(
                        modifier = Modifier.size(width = TitlePlaceholderWidth, height = TitlePlaceholderHeight),
                        shape = MaterialTheme.shapes.small,
                    )
                } else {
                    Column {
                        Text(
                            text = peer.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        PeerStatusLine(
                            handle = peer.handle,
                            status = when {
                                isPeerTyping -> PeerStatus.Typing
                                isPeerOnline -> PeerStatus.Online
                                else -> PeerStatus.Offline
                            },
                        )
                    }
                }
            }
        },
        actions = {
            if (peer != null) {
                Box {
                    IconButton(onClick = { isMenuOpen = true }) {
                        Icon(
                            painter = painterResource(MetoIcons.MoreVert),
                            contentDescription = stringResource(Res.string.chat_more_options),
                        )
                    }
                    DropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.chat_delete_chat), color = MaterialTheme.colorScheme.error) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(MetoIcons.Delete),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = {
                                isMenuOpen = false
                                onDeleteChat()
                            },
                        )
                    }
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
    )
}

@Composable
private fun PeerStatusLine(handle: String, status: PeerStatus) {
    AnimatedContent(
        targetState = status,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "PeerStatus",
    ) { current ->
        Text(
            text = when (current) {
                PeerStatus.Typing -> stringResource(Res.string.chat_status_typing)
                PeerStatus.Online -> stringResource(Res.string.chat_status_online)
                PeerStatus.Offline -> handle
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (current == PeerStatus.Offline) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.primary
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
