@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.composer

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_link_preview_dismiss
import com.metoly.metochat.feature.chat.impl.resources.chat_link_preview_loading
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerLinkPreviewUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val AccentBarWidth = MetoSpacing.xxs
private val DomainGlyphSize = MetoSpacing.md
private val ShimmerLineHeight = MetoSpacing.md

/**
 * Live server-unfurled link preview bar above [ChatComposer] with a dismiss button allowing the
 * sender to suppress preview attachment before sending (ADR 0045).
 */
@Composable
internal fun ComposerLinkPreviewBar(
    preview: ComposerLinkPreviewUi?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lastPreview = remember { arrayOfNulls<ComposerLinkPreviewUi>(1) }
    if (preview != null) lastPreview[0] = preview
    val motion = MaterialTheme.motionScheme

    AnimatedVisibility(
        visible = preview != null,
        enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
        exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
        modifier = modifier,
    ) {
        val current = lastPreview[0] ?: return@AnimatedVisibility
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = MetoSpacing.md, end = MetoSpacing.xs, top = MetoSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedContent(
                targetState = current,
                contentKey = { item -> "${item::class.simpleName}:${item.url}" },
                transitionSpec = {
                    (fadeIn(motion.fastEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()))
                        .using(SizeTransform(clip = true) { _, _ -> motion.fastSpatialSpec() })
                },
                modifier = Modifier.weight(1f),
                label = "composerLinkPreview",
            ) { state ->
                ComposerLinkPreviewContent(state = state)
            }
            IconButton(onClick = onDismiss) {
                Icon(
                    painter = painterResource(MetoIcons.Close),
                    contentDescription = stringResource(Res.string.chat_link_preview_dismiss),
                )
            }
        }
    }
}

@Composable
private fun ComposerLinkPreviewContent(state: ComposerLinkPreviewUi) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .clip(MaterialTheme.shapes.medium)
            .background(colors.surfaceContainerHigh)
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(AccentBarWidth)
                .fillMaxHeight()
                .background(colors.primary),
        )
        when (state) {
            is ComposerLinkPreviewUi.Loading -> Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
                ) {
                    Icon(
                        painter = painterResource(MetoIcons.Link),
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(DomainGlyphSize),
                    )
                    Text(
                        text = stringResource(Res.string.chat_link_preview_loading, state.domain),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                MetoShimmer(
                    modifier = Modifier.fillMaxWidth(0.72f).height(ShimmerLineHeight),
                    shape = MaterialTheme.shapes.extraSmall,
                )
            }

            is ComposerLinkPreviewUi.Loaded -> {
                val card = state.preview
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
                    ) {
                        Icon(
                            painter = painterResource(MetoIcons.Link),
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(DomainGlyphSize),
                        )
                        Text(
                            text = card.domain,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    card.title?.takeIf { it.isNotBlank() }?.let { title ->
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    card.description?.takeIf { it.isNotBlank() }?.let { description ->
                        Text(
                            text = description,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                card.imageUrl?.takeIf { it.isNotBlank() }?.let { imageUrl ->
                    AsyncImage(
                        model = imageUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(MetoSpacing.composerLinkPreviewThumbSize),
                    )
                }
            }
        }
    }
}
