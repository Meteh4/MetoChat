@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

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
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_navigate_back
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The chrome every full-bleed screen of the chat feature shares (the two map screens and the
 * sticker editor) so they are one place in the app. It uses floating tinted glass
 * ([MetoGlassDefaults.chromeTint]) over the content, which is the backdrop it blurs, laid out
 * like the media viewer's: a round back button and a pill at the top, a card at the bottom.
 * Nothing here is a Material app bar or bottom sheet. The content must be a `metoBackdropSource`
 * sibling placed before the chrome, and the chrome must be composed under a
 * `LocalMetoBackdropState` that provides it (see `LocationPickerScreen`).
 */

/**
 * The top row: the round glass back button and, beside it, whatever the screen puts there.
 * [backLabel] names what the button does when that is not leaving the screen (closing a search).
 */
@Composable
internal fun FloatingTopBar(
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
internal fun FloatingTitlePill(title: String, modifier: Modifier = Modifier) {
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
 * The card floating at the bottom of a full-bleed screen: tinted glass in the sheet's shape,
 * clear of the navigation bar and never wider than a form, with [content] stacked inside it.
 */
@Composable
internal fun FloatingCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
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
