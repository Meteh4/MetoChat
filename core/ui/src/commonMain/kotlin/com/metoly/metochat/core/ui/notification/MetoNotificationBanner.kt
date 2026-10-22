@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.notification

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.notification.InAppNotification
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.core.ui.resources.Res
import com.metoly.metochat.core.ui.resources.ui_notification_audio
import com.metoly.metochat.core.ui.resources.ui_notification_document
import com.metoly.metochat.core.ui.resources.ui_notification_group_body
import com.metoly.metochat.core.ui.resources.ui_notification_group_untitled
import com.metoly.metochat.core.ui.resources.ui_notification_location
import com.metoly.metochat.core.ui.resources.ui_notification_mention_body
import com.metoly.metochat.core.ui.resources.ui_notification_mention_group_body
import com.metoly.metochat.core.ui.resources.ui_notification_new_message
import com.metoly.metochat.core.ui.resources.ui_notification_photo
import com.metoly.metochat.core.ui.resources.ui_notification_photos
import com.metoly.metochat.core.ui.resources.ui_notification_poll
import com.metoly.metochat.core.ui.resources.ui_notification_sticker
import com.metoly.metochat.core.ui.resources.ui_notification_video
import com.metoly.metochat.core.ui.resources.ui_notification_voice
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** How long a banner stays on screen when nothing replaces it. */
private val BannerDuration: Duration = 5.seconds

/** A shallow shadow, so the banner reads as floating above the screen behind it. */
private val BannerElevation: Dp = 4.dp

/**
 * The banner shown while the app is on screen and a message of somebody else arrives
 * ([InAppNotification]). It is the foreground counterpart of the OS push: while the app is in the
 * background the system notification shows the same message, and the two never appear together
 * (`docs/adr/0013-notifications.md`).
 *
 * A newer announcement replaces the one on screen instead of queueing behind it: a burst of
 * messages should not make the user wait for banners they already read.
 *
 * A mention says so in the body, worded like its push (ADR 0040): the banner is the only channel
 * while the app is on screen (and on desktop, where there is no push at all), so a mention in a
 * muted chat has to reach the user here too.
 */
@Stable
public class MetoNotificationBannerState {

    internal var current: InAppNotification? by mutableStateOf(null)
        private set

    /** Shows [notification] for [duration], unless something newer replaces it before that. */
    public suspend fun show(notification: InAppNotification, duration: Duration = BannerDuration) {
        current = notification
        delay(duration)
        // Identity, not equality: a newer banner of the same conversation must survive.
        if (current === notification) current = null
    }

    /** Removes the banner, e.g. when the user opened the conversation from it. */
    public fun dismiss() {
        current = null
    }
}

@Composable
public fun rememberMetoNotificationBannerState(): MetoNotificationBannerState = remember { MetoNotificationBannerState() }

/**
 * Shows the banners of [state] where the app shell wants them (below the status bar).
 *
 * @param onOpen called when the user taps a banner; the shell opens the conversation (a deep link
 *   under the hood, so the back stack behind it is the app's own, R-NAV-13).
 */
@Composable
public fun MetoNotificationBannerHost(
    state: MetoNotificationBannerState,
    onOpen: (InAppNotification) -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = state.current,
        modifier = modifier,
        transitionSpec = {
            (fadeIn() + slideInVertically { height -> -height }) togetherWith
                (fadeOut() + slideOutVertically { height -> -height })
        },
        contentAlignment = Alignment.TopCenter,
        contentKey = { it?.id },
        label = "MetoNotificationBanner",
    ) { notification ->
        if (notification != null) {
            MetoNotificationBanner(notification = notification, onClick = { onOpen(notification) })
        } else {
            Box(Modifier)
        }
    }
}

/** One announcement: who wrote (avatar), where (title) and what (text or the kind of message). */
@Composable
private fun MetoNotificationBanner(
    notification: InAppNotification,
    onClick: () -> Unit,
) {
    val sender = notification.sender
    val title = if (notification.isGroup) {
        notification.groupTitle?.takeIf { it.isNotBlank() } ?: stringResource(Res.string.ui_notification_group_untitled)
    } else {
        sender.displayNameOrNickname()
    }
    val description = notification.description()
    val senderName = sender.displayNameOrNickname()
    val body = when {
        notification.isMention && notification.isGroup && sender != null -> stringResource(
            Res.string.ui_notification_mention_group_body,
            senderName,
            description,
        )
        notification.isMention -> stringResource(Res.string.ui_notification_mention_body, description)
        notification.isGroup && sender != null -> stringResource(
            Res.string.ui_notification_group_body,
            senderName,
            description,
        )
        else -> description
    }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceBright,
        shadowElevation = BannerElevation,
        modifier = Modifier
            .widthIn(max = MetoSpacing.formMaxWidth)
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MetoAvatar(imageUrl = sender?.avatarUrl, contentDescription = null)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** What the message says, or what it is when it has no text (a photo, a voice message…). */
@Composable
private fun InAppNotification.description(): String =
    text.takeIf { it.isNotBlank() } ?: kindLabel(kind, attachmentCount)

@Composable
private fun kindLabel(kind: MessageKind, attachmentCount: Int): String = when (kind) {
    MessageKind.Text, MessageKind.System, MessageKind.Deleted -> stringResource(Res.string.ui_notification_new_message)
    MessageKind.Image -> stringResource(Res.string.ui_notification_photo)
    MessageKind.MultiImage -> pluralStringResource(
        Res.plurals.ui_notification_photos,
        attachmentCount.coerceAtLeast(1),
        attachmentCount.coerceAtLeast(1),
    )
    MessageKind.Video -> stringResource(Res.string.ui_notification_video)
    MessageKind.Audio -> stringResource(Res.string.ui_notification_voice)
    MessageKind.AudioFile -> stringResource(Res.string.ui_notification_audio)
    MessageKind.Document -> stringResource(Res.string.ui_notification_document)
    MessageKind.Location -> stringResource(Res.string.ui_notification_location)
    MessageKind.Sticker -> stringResource(Res.string.ui_notification_sticker)
    MessageKind.Poll -> stringResource(Res.string.ui_notification_poll)
    MessageKind.Unsupported -> stringResource(Res.string.ui_notification_new_message)
}

private fun UserProfile?.displayNameOrNickname(): String {
    val profile = this ?: return ""
    return profile.displayName?.takeIf { it.isNotBlank() } ?: "@${profile.username}"
}
