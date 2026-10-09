package com.metoly.metochat.feature.chat.impl.ui.component.composer

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_recent_access_allow
import com.metoly.metochat.feature.chat.impl.resources.chat_recent_access_body
import com.metoly.metochat.feature.chat.impl.resources.chat_recent_access_denied_body
import com.metoly.metochat.feature.chat.impl.resources.chat_recent_access_settings
import com.metoly.metochat.feature.chat.impl.resources.chat_recent_access_title
import com.metoly.metochat.feature.chat.impl.resources.chat_recent_empty
import com.metoly.metochat.feature.chat.impl.resources.chat_recent_limited
import com.metoly.metochat.feature.chat.impl.resources.chat_recent_limited_manage
import com.metoly.metochat.feature.chat.impl.resources.chat_recent_more
import com.metoly.metochat.feature.chat.impl.resources.chat_recent_photo
import com.metoly.metochat.feature.chat.impl.resources.chat_recent_selected
import com.metoly.metochat.feature.chat.impl.resources.chat_recent_video
import com.metoly.metochat.feature.chat.impl.resources.chat_recent_video_no_duration
import com.metoly.metochat.feature.chat.impl.ui.attachment.PhotoLibraryAccess
import com.metoly.metochat.feature.chat.impl.ui.model.RecentMediaItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.RecentMediaUi
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Minimum cell width: four columns on phones, more on wide windows. */
internal val RecentMediaCellMinSize = 88.dp
internal val RecentMediaCellSpacing = 4.dp
private val SelectionBadgeSize = 22.dp
private val SelectionBadgeBorder = 1.5.dp
private val VideoIconSize = 14.dp
private val ProgressSize = 24.dp
private val ProgressStroke = 2.dp
private val BadgeRowSpacing = 2.dp
private val AccessIconSize = 48.dp
private const val PLACEHOLDER_COUNT = 8

/** A selected photo shrinks a little inside its cell, like in the system photo pickers. */
private const val SELECTED_SCALE = 0.88f
private const val SELECTED_TINT_ALPHA = 0.18f
private const val BADGE_ENTER_SCALE = 0.4f
private const val IMPORTING_SCRIM_ALPHA = 0.35f
private const val BADGE_FILL_ALPHA = 0.2f
private const val VIDEO_SCRIM_ALPHA = 0.55f

/**
 * The recent photos of the attachment panel, newest first. Tapping one stages it as an
 * attachment (the panel stays open for more); tapping it again removes it. Access to the photos
 * is only asked for when the user taps "Allow access".
 */
internal fun LazyGridScope.recentMediaItems(
    recent: RecentMediaUi,
    selected: ImmutableList<String>,
    importing: ImmutableList<String>,
    access: PhotoLibraryAccess,
    onToggle: (id: String) -> Unit,
    onShowAll: () -> Unit,
) {
    when (recent) {
        RecentMediaUi.Hidden -> Unit
        RecentMediaUi.Loading -> items(PLACEHOLDER_COUNT, key = { "placeholder:$it" }, contentType = { "placeholder" }) {
            MetoShimmer(modifier = Modifier.animateItem().aspectRatio(1f).clip(MaterialTheme.shapes.small))
        }
        is RecentMediaUi.NeedsAccess -> item(key = "access", span = { GridItemSpan(maxLineSpan) }, contentType = "access") {
            RecentMediaAccess(isDenied = recent.isDenied, access = access, modifier = Modifier.animateItem())
        }
        is RecentMediaUi.Loaded -> {
            val editSelection = access.editSelection
            if (recent.isLimited && editSelection != null) {
                item(key = "limited", span = { GridItemSpan(maxLineSpan) }, contentType = "limited") {
                    LimitedAccessBanner(onManage = editSelection, modifier = Modifier.animateItem())
                }
            }
            if (recent.items.isEmpty()) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }, contentType = "empty") {
                    Text(
                        text = stringResource(Res.string.chat_recent_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.animateItem().fillMaxWidth().padding(MetoSpacing.xl),
                    )
                }
            } else {
                items(recent.items, key = { it.id }, contentType = { "media" }) { item ->
                    RecentMediaCell(
                        item = item,
                        number = selected.indexOf(item.id) + 1,
                        isImporting = item.id in importing,
                        onToggle = onToggle,
                        modifier = Modifier.animateItem(),
                    )
                }
                item(key = "all", contentType = "all") {
                    ShowAllTile(onClick = onShowAll, modifier = Modifier.animateItem())
                }
            }
        }
    }
}

/**
 * @param number position among the selected photos (shown in the badge), `0` when not selected.
 */
@Composable
private fun RecentMediaCell(
    item: RecentMediaItemUi,
    number: Int,
    isImporting: Boolean,
    onToggle: (id: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isSelected = number > 0
    val motion = MaterialTheme.motionScheme
    val scale by animateFloatAsState(if (isSelected) SELECTED_SCALE else 1f, motion.fastSpatialSpec(), label = "selectionScale")
    val tint by animateFloatAsState(if (isSelected) SELECTED_TINT_ALPHA else 0f, motion.fastEffectsSpec(), label = "selectionTint")
    val tintColor = MaterialTheme.colorScheme.primary
    val description = when {
        !item.isVideo -> stringResource(Res.string.chat_recent_photo)
        item.duration != null -> stringResource(Res.string.chat_recent_video, item.duration)
        else -> stringResource(Res.string.chat_recent_video_no_duration)
    }
    val selectedDescription = if (isSelected) stringResource(Res.string.chat_recent_selected, number) else ""

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .toggleable(value = isSelected, enabled = !isImporting, role = Role.Checkbox, onValueChange = { onToggle(item.id) })
            .semantics {
                contentDescription = description
                if (selectedDescription.isNotEmpty()) stateDescription = selectedDescription
            },
    ) {
        // Animated values are read in the layer / draw phase only: no recomposition per frame.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
        ) {
            AsyncImage(
                model = item.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = tint }
                    .background(tintColor),
            )
            if (item.isVideo) VideoBadge(duration = item.duration, modifier = Modifier.align(Alignment.BottomStart))
        }
        SelectionBadge(number = number, modifier = Modifier.align(Alignment.TopEnd).padding(MetoSpacing.xs))
        AnimatedVisibility(
            visible = isImporting,
            enter = fadeIn(motion.fastEffectsSpec()),
            exit = fadeOut(motion.fastEffectsSpec()),
            modifier = Modifier.matchParentSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = IMPORTING_SCRIM_ALPHA)), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White, strokeWidth = ProgressStroke, modifier = Modifier.size(ProgressSize))
            }
        }
    }
}

/** An empty ring, or the selection number popping in (and out) of it. */
@Composable
private fun SelectionBadge(number: Int, modifier: Modifier = Modifier) {
    val spatial = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val effects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    AnimatedContent(
        targetState = number,
        transitionSpec = {
            (scaleIn(spatial, initialScale = BADGE_ENTER_SCALE) + fadeIn(effects))
                .togetherWith(scaleOut(spatial, targetScale = BADGE_ENTER_SCALE) + fadeOut(effects))
                .using(SizeTransform(clip = false))
        },
        contentAlignment = Alignment.Center,
        label = "selectionBadge",
        modifier = modifier,
    ) { shown ->
        if (shown > 0) {
            Box(
                modifier = Modifier
                    .size(SelectionBadgeSize)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
                    .border(SelectionBadgeBorder, Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = shown.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary)
            }
        } else {
            Box(
                modifier = Modifier
                    .size(SelectionBadgeSize)
                    .background(Color.Black.copy(alpha = BADGE_FILL_ALPHA), CircleShape)
                    .border(SelectionBadgeBorder, Color.White, CircleShape),
            )
        }
    }
}

@Composable
private fun VideoBadge(duration: String?, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = VIDEO_SCRIM_ALPHA))))
            .padding(horizontal = MetoSpacing.xs, vertical = MetoSpacing.xxs),
        horizontalArrangement = Arrangement.spacedBy(BadgeRowSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painter = painterResource(MetoIcons.Videocam), contentDescription = null, tint = Color.White, modifier = Modifier.size(VideoIconSize))
        if (duration != null) Text(text = duration, style = MaterialTheme.typography.labelSmall, color = Color.White)
    }
}

/** Opens the system picker: every photo, also when access was refused or is limited. */
@Composable
private fun ShowAllTile(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .aspectRatio(1f)
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(MetoSpacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs, Alignment.CenterVertically),
    ) {
        Icon(painter = painterResource(MetoIcons.PhotoLibrary), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(
            text = stringResource(Res.string.chat_recent_more),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun RecentMediaAccess(isDenied: Boolean, access: PhotoLibraryAccess, modifier: Modifier = Modifier) {
    // After a refusal only the system settings can grant access (where the platform has them).
    val action: (() -> Unit)? = if (isDenied) access.openSettings else access.request
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = MetoSpacing.xl, vertical = MetoSpacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
            Box(modifier = Modifier.size(AccessIconSize), contentAlignment = Alignment.Center) {
                Icon(painter = painterResource(MetoIcons.PhotoLibrary), contentDescription = null)
            }
        }
        Text(text = stringResource(Res.string.chat_recent_access_title), style = MaterialTheme.typography.titleSmall)
        Text(
            text = stringResource(if (isDenied) Res.string.chat_recent_access_denied_body else Res.string.chat_recent_access_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (action != null) {
            FilledTonalButton(onClick = action) {
                Text(stringResource(if (isDenied) Res.string.chat_recent_access_settings else Res.string.chat_recent_access_allow))
            }
        }
    }
}

@Composable
private fun LimitedAccessBanner(onManage: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(start = MetoSpacing.lg, end = MetoSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(Res.string.chat_recent_limited),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onManage) { Text(stringResource(Res.string.chat_recent_limited_manage)) }
    }
}
