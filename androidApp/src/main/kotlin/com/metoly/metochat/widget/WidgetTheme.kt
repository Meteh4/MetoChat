@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.background
import androidx.glance.appwidget.cornerRadius
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.metoly.metochat.R
import com.metoly.metochat.core.model.widget.WidgetContentKind

/**
 * Day/night colours for the widgets (ADR 0049 §3, ADR 0035). Glance has no `MaterialTheme` in this
 * module, so the palette is resolved once in `provideGlance` from three inputs — the app's theme
 * preference carried by the snapshot, the widget instance's own theme override and the system
 * `uiMode` — and passed down. Both arguments of `background(day, night)` are given the resolved
 * colour, so a forced light/dark widget cannot be switched by the OS behind our back (Y1).
 */
internal class WidgetPalette private constructor(private val isDark: Boolean) {

    val background: Color = if (isDark) Color(0xFF121119.toInt()) else Color(0xFFF6F3FF.toInt())
    val badge: Color = if (isDark) Color(0xFF9C82FF.toInt()) else Color(0xFF6A4CE2.toInt())
    val placeholder: Color = if (isDark) Color(0xFF3A3550.toInt()) else Color(0xFFE3DCF7.toInt())

    val onSurface: ColorProvider = text(0xFF1B1924.toInt(), 0xFFF3F0FB.toInt())
    val onSurfaceVariant: ColorProvider = text(0xFF605B70.toInt(), 0xFFBEB7D0.toInt())
    val primary: ColorProvider = text(0xFF6A4CE2.toInt(), 0xFFB49FFF.toInt())
    val onBadge: ColorProvider = text(0xFFFFFFFF.toInt(), 0xFF14101F.toInt())
    val onPlaceholder: ColorProvider = text(0xFF5B4B8A.toInt(), 0xFFDAD0FF.toInt())

    private fun text(day: Int, night: Int): ColorProvider = ColorProvider(Color(if (isDark) night else day))

    companion object {
        /** Follows the OS only when neither the app nor this widget instance forced a theme. */
        fun of(context: Context, forcedDark: Boolean?): WidgetPalette {
            val mask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            return WidgetPalette(forcedDark ?: (mask == Configuration.UI_MODE_NIGHT_YES))
        }
    }
}

/** The rounded card every widget draws on; a tap on it opens the app (or nothing when [action] is null). */
@Composable
internal fun WidgetSurface(
    palette: WidgetPalette,
    action: Action?,
    content: @Composable () -> Unit,
) {
    val modifier = GlanceModifier
        .fillMaxSize()
        .background(day = palette.background, night = palette.background)
        .cornerRadius(20.dp)
        .padding(12.dp)
        .let { if (action != null) it.clickable(action) else it }
    Box(modifier = modifier) { content() }
}

/** Circular avatar (already cropped in [WidgetSnapshotReader]) or the initials placeholder. */
@Composable
internal fun WidgetAvatar(
    bitmap: Bitmap?,
    initials: String,
    palette: WidgetPalette,
    sizeDp: Int = 40,
) {
    val modifier = GlanceModifier.size(sizeDp.dp).cornerRadius((sizeDp / 2).dp)
    if (bitmap != null) {
        Image(
            provider = ImageProvider(bitmap),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    } else {
        Box(
            modifier = modifier.background(day = palette.placeholder, night = palette.placeholder),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = initials,
                style = TextStyle(
                    color = palette.onPlaceholder,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
        }
    }
}

/** The "how many messages arrived" pill on the right of a chat row. */
@Composable
internal fun UnreadBadge(count: Int, palette: WidgetPalette) {
    if (count <= 0) return
    Box(
        modifier = GlanceModifier
            .height(22.dp)
            .background(day = palette.badge, night = palette.badge)
            .cornerRadius(11.dp)
            .padding(6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            style = TextStyle(
                color = palette.onBadge,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            ),
        )
    }
}

/** Title + optional total-unread chip at the top of a widget. */
@Composable
internal fun WidgetHeader(title: String, palette: WidgetPalette, unreadTotal: Int) {
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title,
            style = TextStyle(color = palette.primary, fontSize = 13.sp, fontWeight = FontWeight.Bold),
            modifier = GlanceModifier.defaultWeight(),
            maxLines = 1,
        )
        if (unreadTotal > 0) {
            Text(
                text = LocalContext.current.getString(R.string.widget_unread_total, unreadTotal),
                style = TextStyle(color = palette.onSurfaceVariant, fontSize = 11.sp),
            )
        }
    }
}

/** Friendly empty state: sign-in needed, or no messages/chats yet. */
@Composable
internal fun WidgetEmptyState(message: String, palette: WidgetPalette, openAction: Action) {
    Column(
        modifier = GlanceModifier.fillMaxSize().clickable(openAction),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(GlanceModifier.defaultWeight())
        Text(
            text = message,
            style = TextStyle(color = palette.onSurfaceVariant, fontSize = 13.sp, textAlign = TextAlign.Center),
        )
        Spacer(GlanceModifier.height(6.dp))
        Text(
            text = LocalContext.current.getString(R.string.widget_open_app),
            style = TextStyle(color = palette.primary, fontSize = 13.sp, fontWeight = FontWeight.Bold),
        )
        Spacer(GlanceModifier.defaultWeight())
    }
}

/** English, localised label for a message with no (or a hidden) text body. */
@Composable
internal fun kindLabel(kind: WidgetContentKind, showPreviews: Boolean): String {
    val context = LocalContext.current
    // An empty chat has no message to preview at all, whatever the preview switch says.
    if (kind == WidgetContentKind.None) return context.getString(R.string.widget_kind_no_messages)
    if (!showPreviews) return context.getString(R.string.widget_kind_new_message)
    val resId = when (kind) {
        WidgetContentKind.None -> R.string.widget_kind_no_messages
        WidgetContentKind.Text -> R.string.widget_kind_new_message
        WidgetContentKind.Photo -> R.string.widget_kind_photo
        WidgetContentKind.Photos -> R.string.widget_kind_photos
        WidgetContentKind.Video -> R.string.widget_kind_video
        WidgetContentKind.Voice -> R.string.widget_kind_voice
        WidgetContentKind.Audio -> R.string.widget_kind_audio
        WidgetContentKind.Document -> R.string.widget_kind_document
        WidgetContentKind.Location -> R.string.widget_kind_location
        WidgetContentKind.Poll -> R.string.widget_kind_poll
        WidgetContentKind.Sticker -> R.string.widget_kind_sticker
        WidgetContentKind.Encrypted -> R.string.widget_kind_encrypted
        WidgetContentKind.Unsupported -> R.string.widget_kind_message
    }
    return context.getString(resId)
}
