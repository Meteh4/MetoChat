package com.metoly.metochat.feature.chat.impl.ui.component.location

import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.location_pin_description
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val PinSize = 40.dp

/** A map pin whose tip sits on the centre of its parent (place it centred over a map). */
@Composable
internal fun MapPin(modifier: Modifier = Modifier) {
    Icon(
        painter = painterResource(MetoIcons.LocationOn),
        contentDescription = stringResource(Res.string.location_pin_description),
        tint = MaterialTheme.colorScheme.error,
        // The tip of the pin is at the bottom of the icon (about 1/12 above its edge).
        modifier = modifier.offset(y = -(PinSize / 2 - PinSize / 12)).size(PinSize),
    )
}
