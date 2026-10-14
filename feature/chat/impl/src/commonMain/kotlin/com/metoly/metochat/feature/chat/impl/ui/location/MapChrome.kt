package com.metoly.metochat.feature.chat.impl.ui.location

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoIconDisc
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_navigate_back
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The chrome the two map screens share — the location picker and a received location — so a map
 * is one place in the app: floating tinted glass ([MetoGlassDefaults.chromeTint]) over the map,
 * which is the backdrop it blurs, laid out like the media viewer's: a round back button and a
 * pill at the top, a card at the bottom. Nothing here is a Material app bar or bottom sheet.
 */

/**
 * The top row: the round glass back button and, beside it, whatever the screen puts there.
 * [backLabel] names what the button does when that is not leaving the screen (closing a search).
 */
@Composable
internal fun MapTopBar(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backLabel: String = stringResource(Res.string.chat_navigate_back),
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MetoGlassIconButton(onClick = onBack, tint = MetoGlassDefaults.chromeTint) {
            Icon(painter = painterResource(MetoIcons.ArrowBack), contentDescription = backLabel)
        }
        content()
    }
}

/** A title in a tinted glass pill, as tall as the back button, filling the top row's remaining room. */
@Composable
internal fun MapTitlePill(title: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier.padding(horizontal = MetoSpacing.sm)) {
        MetoGlassSurface(shape = CircleShape, tint = MetoGlassDefaults.chromeTint, fullyBlurred = true) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = MetoSpacing.touchTarget)
                    .padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * The card floating at the bottom of a map: tinted glass in the sheet's shape, clear of the
 * navigation bar and never wider than a form, with [content] stacked inside it.
 */
@Composable
internal fun MapCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = MetoSpacing.md, end = MetoSpacing.md, bottom = MetoSpacing.md),
        contentAlignment = Alignment.BottomCenter,
    ) {
        MetoGlassSurface(
            modifier = Modifier.widthIn(max = MetoSpacing.formMaxWidth),
            shape = MaterialTheme.shapes.extraLarge,
            tint = MetoGlassDefaults.chromeTint,
            fullyBlurred = true,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(MetoSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
            ) {
                content()
            }
        }
    }
}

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
