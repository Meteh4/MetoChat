@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.location

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.component.MetoIconDisc
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.DrawableResource

/**
 * What the two map screens — the location picker and a received location — put inside the shared
 * floating chrome (`FloatingTopBar`, `FloatingTitlePill`, `FloatingCard` in `ui.component`): the
 * place heading of their bottom card.
 */

/**
 * A place introduced the way every subject in the app is: its [icon] in a lit disc, the place's
 * name and, under it, what it is or where ([supportingText]) — with an optional quiet [caption]
 * above the name ("Your location"). While [isLoading] (the name is still being looked up) two
 * shimmer lines stand in for the texts and say so to accessibility ([loadingDescription]).
 */
@Composable
internal fun PlaceHeading(
    icon: DrawableResource,
    tint: Color,
    title: String,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    caption: String? = null,
    isLoading: Boolean = false,
    loadingDescription: String? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MetoIconDisc(icon = icon, tint = tint)
        if (isLoading) {
            PlaceHeadingShimmer(
                modifier = Modifier
                    .weight(1f)
                    .semantics { loadingDescription?.let { contentDescription = it } },
            )
        } else {
            PlaceTexts(
                title = title,
                supportingText = supportingText,
                caption = caption,
                tint = tint,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PlaceTexts(
    title: String,
    supportingText: String?,
    caption: String?,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
        if (caption != null) {
            Text(text = caption, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1)
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (supportingText != null) {
            Text(
                text = supportingText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
