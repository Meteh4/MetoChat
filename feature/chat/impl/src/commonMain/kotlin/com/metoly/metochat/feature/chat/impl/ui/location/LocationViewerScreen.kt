@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.location

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.ui.clipboard.plainTextClipEntry
import com.metoly.metochat.core.ui.clipboard.showsSystemCopyConfirmation
import com.metoly.metochat.core.ui.map.OsmMap
import com.metoly.metochat.core.ui.map.OsmMapMarker
import com.metoly.metochat.core.ui.map.OsmMapState
import com.metoly.metochat.core.ui.map.rememberOsmMapState
import com.metoly.metochat.feature.chat.api.LocationViewerRoute
import com.metoly.metochat.feature.chat.impl.platform.displayCoordinates
import com.metoly.metochat.feature.chat.impl.platform.externalMapUri
import com.metoly.metochat.feature.chat.impl.platform.openStreetMapUrl
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.location_viewer_coordinates_copied
import com.metoly.metochat.feature.chat.impl.resources.location_viewer_copy_coordinates
import com.metoly.metochat.feature.chat.impl.resources.location_viewer_open_in_maps
import com.metoly.metochat.feature.chat.impl.resources.location_viewer_recenter
import com.metoly.metochat.feature.chat.impl.resources.location_viewer_title
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingCard
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingTitlePill
import com.metoly.metochat.feature.chat.impl.ui.component.FloatingTopBar
import com.metoly.metochat.feature.chat.impl.ui.component.location.MapPin
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * A received location: the picker's map and chrome again — a full-bleed map with the pin on the
 * spot, the glass back button and a title pill at the top, the zoom buttons and a button that
 * glides back to the pin, and the card at the bottom naming the place (the label it was sent
 * with, split into a name and the rest of the address, or the coordinates) with "Open in maps",
 * which hands it to the platform's maps app for directions, and a button that copies the
 * coordinates.
 */
@Composable
internal fun LocationViewerScreen(route: LocationViewerRoute, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val point = remember(route) { GeoPoint(route.latitude, route.longitude) }
    val mapState = rememberOsmMapState(initialCenter = point, initialZoom = OsmMapState.STREET_ZOOM)
    val backdrop = rememberMetoBackdropState()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()
    var cardHeightPx by remember { mutableIntStateOf(0) }
    val cardHeight = with(LocalDensity.current) { cardHeightPx.toDp() }

    Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Box(modifier = Modifier.fillMaxSize().metoBackdropSource(backdrop)) {
            OsmMap(
                state = mapState,
                modifier = Modifier.fillMaxSize(),
                attributionInsets = PaddingValues(bottom = cardHeight),
            ) {
                OsmMapMarker(state = mapState, point = point) { MapPin() }
            }
        }
        CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
            FloatingTopBar(onBack = onClose) {
                FloatingTitlePill(title = stringResource(Res.string.location_viewer_title), modifier = Modifier.weight(1f))
            }
            Column(modifier = Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.End) {
                MapControls(
                    mapState = mapState,
                    onLocate = { scope.launch { mapState.animateTo(point, OsmMapState.STREET_ZOOM) } },
                    locateIcon = MetoIcons.LocationOn,
                    locateLabel = stringResource(Res.string.location_viewer_recenter),
                    modifier = Modifier.padding(end = MetoSpacing.md, bottom = MetoSpacing.md),
                )
                SharedPlaceCard(
                    route = route,
                    toastState = toastState,
                    modifier = Modifier.onSizeChanged { cardHeightPx = it.height },
                )
            }
            MetoToastHost(
                state = toastState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = cardHeight + MetoSpacing.md),
            )
        }
    }
}

/** The card: the place, "Open in maps" and the copy button side by side under it. */
@Composable
private fun SharedPlaceCard(
    route: LocationViewerRoute,
    toastState: MetoToastState,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboard.current
    val haptics = rememberMetoHaptics()
    val scope = rememberCoroutineScope()
    val coordinates = remember(route) { displayCoordinates(route.latitude, route.longitude) }
    // The label is the address the sender saw: its first part names the place, the rest says where.
    val label = route.label?.takeIf { it.isNotBlank() }
    val name = label?.substringBefore(',')?.trim()
    val rest = label?.substringAfter(',', missingDelimiterValue = "")?.trim()?.ifEmpty { null }
    FloatingCard(modifier = modifier) {
        PlaceHeading(
            icon = MetoIcons.LocationOn,
            tint = MetoAttachmentColors.Location,
            title = name ?: coordinates,
            supportingText = rest ?: coordinates.takeIf { name != null },
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MetoPrimaryButton(
                text = stringResource(Res.string.location_viewer_open_in_maps),
                onClick = { uriHandler.openMap(route) },
                modifier = Modifier.weight(1f),
                icon = { Icon(painter = painterResource(MetoIcons.OpenInNew), contentDescription = null) },
            )
            MetoGlassIconButton(
                tint = MetoGlassDefaults.chromeTint,
                onClick = {
                    scope.launch {
                        clipboard.setClipEntry(plainTextClipEntry(coordinates))
                        if (showsSystemCopyConfirmation) {
                            haptics.success()
                        } else {
                            val copied = getString(Res.string.location_viewer_coordinates_copied)
                            toastState.show(copied, MetoToastKind.Success)
                        }
                    }
                },
            ) {
                Icon(
                    painter = painterResource(MetoIcons.ContentCopy),
                    contentDescription = stringResource(Res.string.location_viewer_copy_coordinates),
                )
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
