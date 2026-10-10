package com.metoly.metochat.feature.chat.impl.ui.location

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.ui.map.OsmMap
import com.metoly.metochat.core.ui.map.OsmMapMarker
import com.metoly.metochat.core.ui.map.OsmMapState
import com.metoly.metochat.core.ui.map.rememberOsmMapState
import com.metoly.metochat.feature.chat.api.LocationViewerRoute
import com.metoly.metochat.feature.chat.impl.platform.coordinate
import com.metoly.metochat.feature.chat.impl.platform.externalMapUri
import com.metoly.metochat.feature.chat.impl.platform.openStreetMapUrl
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_navigate_back
import com.metoly.metochat.feature.chat.impl.resources.location_viewer_open_in_maps
import com.metoly.metochat.feature.chat.impl.resources.location_viewer_title
import com.metoly.metochat.feature.chat.impl.ui.component.location.MapPin
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * A shared location on an interactive map (the pin stays on the location while panning), with a button that
 * opens it in the device's maps app for directions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocationViewerScreen(route: LocationViewerRoute, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val point = GeoPoint(route.latitude, route.longitude)
    val mapState = rememberOsmMapState(initialCenter = point, initialZoom = OsmMapState.STREET_ZOOM)
    val uriHandler = LocalUriHandler.current

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.location_viewer_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(painter = painterResource(MetoIcons.ArrowBack), contentDescription = stringResource(Res.string.chat_navigate_back))
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                OsmMap(state = mapState, modifier = Modifier.fillMaxSize()) {
                    OsmMapMarker(state = mapState, point = point) { MapPin() }
                    MapControls(
                        mapState = mapState,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = MetoSpacing.md, bottom = MetoSpacing.xxl),
                    )
                }
            }
            Surface(tonalElevation = MetoSpacing.xxs) {
                Column(
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(MetoSpacing.lg),
                    verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                ) {
                    Text(
                        text = route.label ?: "${coordinate(route.latitude)}, ${coordinate(route.longitude)}",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    FilledTonalButton(
                        onClick = { uriHandler.openMap(route) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            painter = painterResource(MetoIcons.OpenInNew),
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize),
                        )
                        Text(
                            text = stringResource(Res.string.location_viewer_open_in_maps),
                            modifier = Modifier.padding(start = ButtonDefaults.IconSpacing),
                        )
                    }
                }
            }
        }
    }
}

/** The platform maps app, or openstreetmap.org when none takes the link. */
private fun UriHandler.openMap(route: LocationViewerRoute) {
    try {
        openUri(externalMapUri(route.latitude, route.longitude, route.label))
    } catch (e: Exception) {
        Logger.withTag("LocationViewer").i(e) { "No maps app; opening the web map" }
        openUri(openStreetMapUrl(route.latitude, route.longitude))
    }
}
