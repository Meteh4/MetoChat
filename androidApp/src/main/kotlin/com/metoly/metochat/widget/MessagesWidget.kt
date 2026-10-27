@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.widget

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import com.metoly.metochat.R
import com.metoly.metochat.core.model.widget.WidgetMessage
import com.metoly.metochat.core.model.widget.WidgetSnapshot
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The "Latest message" home-screen widget (ADR 0049 §4): it shows the most recent incoming message
 * with the sender and the chat it belongs to — one message at a time — and up/down controls walk
 * through the previous and next messages. Tapping the card opens that chat scrolled to that exact
 * message. It works for direct chats and groups alike because the snapshot already resolved the
 * sender, and each instance can be configured to follow all chats, only direct chats, only groups
 * or one selected conversation.
 */
internal class MessagesWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = WidgetPageIndex.idOf(context, id)
        val config = WidgetConfigStore.read(context, appWidgetId)
        val state = withContext(Dispatchers.IO) {
            val current = WidgetSnapshotReader.read(context)
            val visible = current?.messages.orEmpty().filter { config.matches(it) }
            val page = WidgetPageIndex.get(context, appWidgetId)
                .coerceIn(0, (visible.size - 1).coerceAtLeast(0))
            // Decode only the avatar that is actually drawn: the widget shows one message at a
            // time, so a 40-message snapshot must not decode 40 images for one card (R-PERF).
            val shown = if (current?.signedIn == true) visible.getOrNull(page)?.avatarFileName else null
            MessagesGlanceState(
                snapshot = current,
                palette = WidgetPalette.of(context, config.forcedDark(current?.darkTheme)),
                bitmaps = WidgetSnapshotReader.avatarsFor(context, listOf(shown), 32),
                messages = visible,
                index = page,
            )
        }
        provideContent {
            MessagesContent(
                context = context,
                snapshot = state.snapshot,
                messages = state.messages,
                palette = state.palette,
                config = config,
                bitmaps = state.bitmaps,
                index = state.index,
                unreadTotal = state.messages.distinctBy { it.conversationId }
                    .sumOf { it.unreadCount.coerceAtLeast(0) },
            )
        }
    }
}

/** Everything the composition needs, resolved on IO before Glance composes on the main thread. */
private data class MessagesGlanceState(
    val snapshot: WidgetSnapshot?,
    val palette: WidgetPalette,
    val bitmaps: Map<String, Bitmap>,
    val messages: List<WidgetMessage>,
    val index: Int,
)

@Composable
private fun MessagesContent(
    context: Context,
    snapshot: WidgetSnapshot?,
    messages: List<WidgetMessage>,
    palette: WidgetPalette,
    config: WidgetConfig,
    bitmaps: Map<String, Bitmap>,
    index: Int,
    unreadTotal: Int,
) {
    WidgetSurface(palette = palette, action = null) {
        when {
            snapshot == null -> WidgetEmptyState(
                message = context.getString(R.string.widget_setup),
                palette = palette,
                openAction = WidgetActions.openApp(context),
            )
            !snapshot.signedIn -> WidgetEmptyState(
                message = context.getString(R.string.widget_sign_in),
                palette = palette,
                openAction = WidgetActions.openApp(context),
            )
            messages.isEmpty() -> WidgetEmptyState(
                message = context.getString(R.string.widget_no_messages),
                palette = palette,
                openAction = WidgetActions.openApp(context),
            )
            else -> MessagePage(
                context = context,
                snapshot = snapshot,
                message = messages[index],
                palette = palette,
                config = config,
                bitmaps = bitmaps,
                index = index,
                count = messages.size,
                unreadTotal = unreadTotal,
            )
        }
    }
}

@Composable
private fun MessagePage(
    context: Context,
    snapshot: WidgetSnapshot,
    message: WidgetMessage,
    palette: WidgetPalette,
    config: WidgetConfig,
    bitmaps: Map<String, Bitmap>,
    index: Int,
    count: Int,
    unreadTotal: Int,
) {
    val showPreviews = snapshot.showPreviews && config.showPreviews
    Column(modifier = GlanceModifier.fillMaxSize()) {
        WidgetHeader(
            title = context.getString(R.string.widget_messages_title),
            palette = palette,
            unreadTotal = unreadTotal,
        )
        Spacer(GlanceModifier.height(8.dp))

        // The card itself is the tap target: it opens the chat at this message.
        Column(
            modifier = GlanceModifier
                .fillMaxWidth()
                .defaultWeight()
                .clickable(WidgetActions.openMessage(context, message)),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WidgetAvatar(
                    bitmap = message.avatarFileName?.let(bitmaps::get),
                    initials = message.senderInitials,
                    palette = palette,
                    sizeDp = 32,
                )
                Spacer(GlanceModifier.width(8.dp))
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = message.senderName,
                        style = TextStyle(color = palette.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Bold),
                        maxLines = 1,
                    )
                    Text(
                        text = if (message.isGroup) message.chatTitle else formatTime(message.sentAtEpochMillis),
                        style = TextStyle(color = palette.onSurfaceVariant, fontSize = 11.sp),
                        maxLines = 1,
                    )
                }
                UnreadBadge(count = message.unreadCount, palette = palette)
            }
            Spacer(GlanceModifier.height(8.dp))
            if (LocalSize.current.height >= 110.dp) {
                Text(
                    text = message.text?.takeIf { showPreviews } ?: kindLabel(message.contentKind, showPreviews),
                    style = TextStyle(color = palette.onSurface, fontSize = 14.sp),
                    maxLines = if (LocalSize.current.height >= 160.dp) 4 else 2,
                )
            }
        }

        Spacer(GlanceModifier.height(6.dp))
        PageControls(context = context, palette = palette, index = index, count = count)
    }
}

/** Up = previous (older), down = next (newer); one message is shown at a time (ADR 0049 §4). */
@Composable
private fun PageControls(context: Context, palette: WidgetPalette, index: Int, count: Int) {
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PageButton(
            resId = R.drawable.widget_arrow_up,
            description = context.getString(R.string.widget_previous_message),
            action = WidgetActions.page(direction = -1, count = count),
            enabled = index > 0,
        )
        Spacer(GlanceModifier.width(10.dp))
        Text(
            text = context.getString(R.string.widget_message_position, index + 1, count),
            style = TextStyle(color = palette.onSurfaceVariant, fontSize = 11.sp, textAlign = TextAlign.Center),
        )
        Spacer(GlanceModifier.width(10.dp))
        PageButton(
            resId = R.drawable.widget_arrow_down,
            description = context.getString(R.string.widget_next_message),
            action = WidgetActions.page(direction = 1, count = count),
            enabled = index < count - 1,
        )
    }
}

@Composable
private fun PageButton(
    resId: Int,
    description: String,
    action: Action,
    enabled: Boolean,
) {
    // A disabled edge still has a target: the callback clamps the index, so nothing jumps.
    val modifier = GlanceModifier
        .size(28.dp)
        .let { if (enabled) it.clickable(action) else it }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Image(
            provider = ImageProvider(resId),
            contentDescription = description,
            modifier = GlanceModifier.size(16.dp),
        )
    }
}

private fun formatTime(epochMillis: Long): String =
    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(epochMillis))
