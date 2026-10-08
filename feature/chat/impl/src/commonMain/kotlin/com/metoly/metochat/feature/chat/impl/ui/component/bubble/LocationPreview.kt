package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.ui.map.OsmStaticMap
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_location
import com.metoly.metochat.feature.chat.impl.ui.component.location.MapPin
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import org.jetbrains.compose.resources.stringResource

private val MapHeight = 150.dp

/** A small map of a shared location with its name; tapping opens the full map. */
@Composable
internal fun LocationPreview(
    location: MessageBodyUi.Location,
    enabled: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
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
        Text(
            text = location.label ?: stringResource(Res.string.chat_location),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        )
    }
}
