@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoIconDisc
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/**
 * The parts the two key sheets share (ADR 0048 §2.9), so the backup and the restore look like the
 * rest of the profile's glass sheets instead of like two forms dropped into a dialog.
 */

/**
 * A sheet header in the profile's language: the disc that names the area, then the title with a
 * line of explanation (`ProfileDataExportSheet` reads the same way). The disc is the privacy one,
 * the same tint the profile's key rows wear, so the sheet visibly opens from them.
 */
@Composable
internal fun KeySheetHeader(
    icon: DrawableResource,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        MetoIconDisc(icon = icon, tint = MetoSettingColors.Privacy)
        ProfileSheetHeader(title = title, subtitle = subtitle, modifier = Modifier.weight(1f))
    }
}

/**
 * A quiet card for the one thing the user must read before acting: what losing the password costs,
 * or that restoring replaces the key this device has now. The same raised container as the
 * profile's other notices, rather than a bare paragraph, so it does not read as part of the field
 * above it.
 */
@Composable
internal fun KeySheetNotice(
    text: String,
    modifier: Modifier = Modifier,
    icon: DrawableResource = MetoIcons.Lock,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(NoticeIconSize),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The glyph size of a [KeySheetNotice]; small enough to read as a hint, not as an alert. */
private val NoticeIconSize = 16.dp
