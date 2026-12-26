@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.location

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassFab
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.map.OsmMapState
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.location_picker_my_location
import com.metoly.metochat.feature.chat.impl.resources.location_zoom_in
import com.metoly.metochat.feature.chat.impl.resources.location_zoom_out
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val ProgressSize = 20.dp

/**
 * The map's floating buttons, stacked at its bottom-end corner: zoom in and out (pinch works too,
 * but not with a mouse or for everyone) and, when [onLocate] is set, the button that brings the
 * map to the device — or, on a received location, back to the pin ([locateIcon] and
 * [locateLabel] say which). All of them are the chat's round glass button ([MetoGlassFab] with
 * `CircleShape`, the scroll-to-bottom button) over the map, which is the backdrop they blur; the
 * locate button is tinted in the primary container, as the map's main action.
 */
@Composable
internal fun MapControls(
    mapState: OsmMapState,
    modifier: Modifier = Modifier,
    isLocating: Boolean = false,
    onLocate: (() -> Unit)? = null,
    locateIcon: DrawableResource = MetoIcons.MyLocation,
    locateLabel: String = stringResource(Res.string.location_picker_my_location),
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        horizontalAlignment = Alignment.End,
    ) {
        if (onLocate != null) {
            MetoGlassFab(
                onClick = { if (!isLocating) onLocate() },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
            ) {
                if (isLocating) {
                    CircularProgressIndicator(modifier = Modifier.size(ProgressSize), strokeWidth = 2.dp)
                } else {
                    Icon(painter = painterResource(locateIcon), contentDescription = locateLabel)
                }
            }
        }
        MetoGlassFab(onClick = mapState::zoomIn, shape = CircleShape) {
            Icon(
                painter = painterResource(MetoIcons.Add),
                contentDescription = stringResource(Res.string.location_zoom_in),
            )
        }
        MetoGlassFab(onClick = mapState::zoomOut, shape = CircleShape) {
            Icon(
                painter = painterResource(MetoIcons.Remove),
                contentDescription = stringResource(Res.string.location_zoom_out),
            )
        }
    }
}
