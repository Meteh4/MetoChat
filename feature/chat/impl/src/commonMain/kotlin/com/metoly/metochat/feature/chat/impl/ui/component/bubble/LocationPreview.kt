@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoIconDisc
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.ui.map.OsmStaticMap
import com.metoly.metochat.feature.chat.impl.platform.displayCoordinates
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_location
import com.metoly.metochat.feature.chat.impl.ui.component.location.MapPin
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val MapHeight = MetoSpacing.messageMapPreviewHeight
private val DiscSize = 40.dp

/**
 * A shared location in a bubble: a still map of the spot with the pin on it and, under the map,
 * the place introduced like every subject in the app — the location disc, the place's name and
 * the rest of its address (or its coordinates) — with a chevron, because the whole card opens
 * the full map. The label a location is sent with is the address the sender saw; its first part
 * names the place and the rest says where it is.
 */
@Composable
internal fun LocationPreview(
    location: MessageBodyUi.Location,
    enabled: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = location.label?.takeIf { it.isNotBlank() }
    val coordinates = remember(location) { displayCoordinates(location.latitude, location.longitude) }
    val name = label?.substringBefore(',')?.trim()
    val rest = label?.substringAfter(',', missingDelimiterValue = "")?.trim()?.ifEmpty { null }
    val contentColor = LocalContentColor.current
    Column(
        modifier = modifier
            .width(MediaBubbleWidth)
            .clickable(enabled = enabled, role = Role.Button, onClick = onOpen),
    ) {
        OsmStaticMap(
            point = GeoPoint(location.latitude, location.longitude),
            modifier = Modifier.fillMaxWidth().height(MapHeight),
            pin = { MapPin() },
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(MetoSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MetoIconDisc(icon = MetoIcons.LocationOn, tint = MetoAttachmentColors.Location, size = DiscSize)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
                Text(
                    text = name ?: stringResource(Res.string.chat_location),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = rest ?: coordinates,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = SECONDARY_CONTENT_ALPHA),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                painter = painterResource(MetoIcons.ChevronRight),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(MetoSpacing.lg),
            )
        }
    }
}
