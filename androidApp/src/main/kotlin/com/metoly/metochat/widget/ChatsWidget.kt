@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.metoly.metochat.R
import com.metoly.metochat.core.model.widget.WidgetChat
import com.metoly.metochat.core.model.widget.WidgetSnapshot

/**
 * The "Chats" home-screen widget (ADR 0049 §3): a compact chat list with a profile photo, the name
 * and, on the right, how many messages arrived. Tapping a row opens that conversation directly.
 * It is a pure, offline view of the snapshot the app published — no network, no database, no Koin.
 */
internal class ChatsWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = WidgetSnapshotReader.read(context)
        val palette = WidgetPalette.of(context)
        provideContent {
            ChatsContent(context = context, snapshot = snapshot, palette = palette)
        }
    }
}

@Composable
private fun ChatsContent(context: Context, snapshot: WidgetSnapshot?, palette: WidgetPalette) {
    WidgetSurface(palette = palette, action = null) {
        when {
            snapshot == null || !snapshot.signedIn -> WidgetEmptyState(
                message = context.getString(R.string.widget_sign_in),
                palette = palette,
                openAction = WidgetActions.openApp(context),
            )
            snapshot.chats.isEmpty() -> WidgetEmptyState(
                message = context.getString(R.string.widget_no_chats),
                palette = palette,
                openAction = WidgetActions.openApp(context),
            )
            else -> ChatList(context = context, snapshot = snapshot, palette = palette)
        }
    }
}

@Composable
private fun ChatList(context: Context, snapshot: WidgetSnapshot, palette: WidgetPalette) {
    val maxRows = when {
        LocalSize.current.height >= 220.dp -> 6
        LocalSize.current.height >= 150.dp -> 4
        else -> 2
    }
    Column(modifier = GlanceModifier.fillMaxSize()) {
        WidgetHeader(
            title = context.getString(R.string.widget_chats_title),
            palette = palette,
            unreadTotal = snapshot.unreadTotal,
        )
        Spacer(GlanceModifier.height(10.dp))
        snapshot.chats.take(maxRows).forEachIndexed { index, chat ->
            if (index > 0) Spacer(GlanceModifier.height(8.dp))
            ChatRow(context = context, chat = chat, snapshot = snapshot, palette = palette)
        }
    }
}

@Composable
private fun ChatRow(context: Context, chat: WidgetChat, snapshot: WidgetSnapshot, palette: WidgetPalette) {
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .clickable(WidgetActions.openChat(context, chat.conversationId)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WidgetAvatar(
            bitmap = WidgetSnapshotReader.avatar(context, chat.avatarFileName),
            initials = chat.initials,
            palette = palette,
            sizeDp = 38,
        )
        Spacer(GlanceModifier.width(10.dp))
        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
                text = chat.title,
                style = TextStyle(color = palette.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
            Text(
                text = chat.subtitle ?: kindLabel(chat.subtitleKind, snapshot.showPreviews),
                style = TextStyle(color = palette.onSurfaceVariant, fontSize = 12.sp),
                maxLines = 1,
            )
        }
        Spacer(GlanceModifier.width(8.dp))
        UnreadBadge(count = chat.unreadCount, palette = palette)
    }
}
