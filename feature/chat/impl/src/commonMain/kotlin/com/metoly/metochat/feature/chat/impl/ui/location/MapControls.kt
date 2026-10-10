package com.metoly.metochat.feature.chat.impl.ui.location

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.map.OsmMapState
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.location_picker_my_location
import com.metoly.metochat.feature.chat.impl.resources.location_zoom_in
import com.metoly.metochat.feature.chat.impl.resources.location_zoom_out
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val ProgressSize = 20.dp

/**
 * Zoom buttons (pinch works too, but not with a mouse or for everyone) and, when [onLocate] is
 * set, a button that moves to the device location.
 */
@Composable
internal fun MapControls(
    mapState: OsmMapState,
    modifier: Modifier = Modifier,
    isLocating: Boolean = false,
    onLocate: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        horizontalAlignment = Alignment.End,
    ) {
        if (onLocate != null) {
            SmallFloatingActionButton(onClick = { if (!isLocating) onLocate() }) {
                if (isLocating) {
                    CircularProgressIndicator(modifier = Modifier.size(ProgressSize), strokeWidth = 2.dp)
                } else {
                    Icon(
                        painter = painterResource(MetoIcons.MyLocation),
                        contentDescription = stringResource(Res.string.location_picker_my_location),
                    )
                }
            }
        }
        SmallFloatingActionButton(onClick = mapState::zoomIn) {
            Icon(painter = painterResource(MetoIcons.Add), contentDescription = stringResource(Res.string.location_zoom_in))
        }
        SmallFloatingActionButton(onClick = mapState::zoomOut) {
            Icon(painter = painterResource(MetoIcons.Remove), contentDescription = stringResource(Res.string.location_zoom_out))
        }
    }
}
