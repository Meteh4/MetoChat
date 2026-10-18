@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/**
 * A wait that owns the whole screen: the morphing [MetoLoadingIndicator] centred on
 * [MetoLoadingIndicatorColors.containerColor] — restoring the session at start-up, or opening a
 * screen whose content is not there yet.
 *
 * The indicator sits directly on a surface, so it wears no container of its own: Material 3 asks
 * for one only when an indicator is placed over other content. For a wait that veils content
 * instead of replacing it, pass a translucent container colour.
 *
 * @param label An optional line under the shape, saying what is loading.
 * @param colors The colour set; override only through [MetoLoadingIndicatorDefaults.colors].
 */
@Composable
public fun MetoLoadingScreen(
    modifier: Modifier = Modifier,
    label: String? = null,
    colors: MetoLoadingIndicatorColors = MetoLoadingIndicatorDefaults.colors(),
) {
    Surface(modifier = modifier.fillMaxSize(), color = colors.containerColor) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            MetoLoadingIndicator(label = label, colors = colors)
        }
    }
}
