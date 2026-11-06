@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.location

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoIconDisc
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.location.Place
import com.metoly.metochat.core.designsystem.keyboard.dismissKeyboardOnDrag
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.location_picker_no_results
import com.metoly.metochat.feature.chat.impl.resources.location_picker_no_results_hint
import com.metoly.metochat.feature.chat.impl.resources.location_picker_results
import com.metoly.metochat.feature.chat.impl.resources.location_picker_search_hint
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.stringResource

private const val SEARCHING_PLACEHOLDERS = 3
private val PlaceholderTileHeight = 72.dp
private val MessageDiscSize = 56.dp

/**
 * What the picker shows instead of the map while a place is being searched. It is an opaque panel
 * in the surface color under the search pill, with the results as the app's tiles (the place's
 * name, its address under it, the location disc), or a word about the state of the search: a hint
 * before the first search, placeholders while it runs, or "no places" after an empty one. The
 * panel is opaque, so the tiles are the flat ones of a sheet, not glass over the hidden map.
 */
@Composable
internal fun PlaceSearchPanel(
    results: ImmutableList<Place>,
    panelState: SearchPanelState,
    onSelect: (Place) -> Unit,
    modifier: Modifier = Modifier,
) {
    CompositionLocalProvider(LocalMetoBackdropState provides null) {
        // A Surface, so touches on the panel never reach the map under it.
        Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(modifier = Modifier.fillMaxSize().imePadding()) {
                when (panelState) {
                    SearchPanelState.Hint -> PanelMessage(
                        icon = MetoIcons.Search,
                        title = null,
                        text = stringResource(Res.string.location_picker_search_hint),
                    )
                    SearchPanelState.Searching -> SearchingPlaceholders()
                    SearchPanelState.Empty -> PanelMessage(
                        icon = MetoIcons.LocationOn,
                        title = stringResource(Res.string.location_picker_no_results),
                        text = stringResource(Res.string.location_picker_no_results_hint),
                    )
                    SearchPanelState.Results -> ResultTiles(results = results, onSelect = onSelect)
                }
            }
        }
    }
}

@Composable
private fun ResultTiles(results: ImmutableList<Place>, onSelect: (Place) -> Unit) {
    // Dragging the results puts the place search keyboard away (iOS, the platform's own gesture).
    LazyColumn(
        modifier = Modifier.fillMaxSize().dismissKeyboardOnDrag(),
        contentPadding = PaddingValues(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        item(key = "caption") {
            MetoSectionCaption(
                title = stringResource(Res.string.location_picker_results),
                badge = results.size.toString(),
                modifier = Modifier.padding(horizontal = MetoSpacing.xs),
            )
        }
        items(results, key = { "${it.point.latitude},${it.point.longitude},${it.name}" }) { place ->
            MetoSettingTile(
                title = place.name,
                supportingText = place.address,
                icon = MetoIcons.LocationOn,
                tint = MetoAttachmentColors.Location,
                onClick = { onSelect(place) },
            )
        }
    }
}

/** Tile-shaped shimmer blocks where the results will appear (R-COMP-30). */
@Composable
private fun SearchingPlaceholders() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        repeat(SEARCHING_PLACEHOLDERS) {
            MetoShimmer(
                modifier = Modifier.fillMaxWidth().height(PlaceholderTileHeight),
                shape = MaterialTheme.shapes.large,
            )
        }
    }
}

/** A disc and a line or two, centered in the panel: the search has nothing else to show yet. */
@Composable
private fun PanelMessage(icon: DrawableResource, title: String?, text: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.xl, vertical = MetoSpacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        MetoIconDisc(icon = icon, tint = MetoAttachmentColors.Location, size = MessageDiscSize)
        if (title != null) {
            Text(text = title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
