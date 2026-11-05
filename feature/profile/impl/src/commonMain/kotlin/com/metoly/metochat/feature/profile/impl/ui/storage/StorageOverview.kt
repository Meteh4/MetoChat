@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.storage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.storage_file_count
import com.metoly.metochat.feature.profile.impl.resources.storage_hint
import com.metoly.metochat.feature.profile.impl.resources.storage_types_section
import com.metoly.metochat.feature.profile.impl.resources.storage_used_label
import com.metoly.metochat.feature.profile.impl.ui.ProfileSectionColors
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** A local-only total, a proportional breakdown, and a legend with exact category sizes. */
@Composable
internal fun StorageOverview(total: String, fileCount: Int, breakdown: List<StorageKindSummary>) {
    val colors = MaterialTheme.colorScheme
    MetoGlassSurface(modifier = Modifier.fillMaxWidth(), tint = ProfileSectionColors.App.copy(alpha = 0.07f)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
                Box(
                    modifier = Modifier.size(MetoSpacing.xxl).background(ProfileSectionColors.App.copy(alpha = 0.15f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(MetoIcons.Storage), contentDescription = null, tint = ProfileSectionColors.App,
                        modifier = Modifier.size(MetoSpacing.lg))
                }
                Text(stringResource(Res.string.storage_used_label), style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant)
            }
            Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
                Text(total, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold)
                Text(pluralStringResource(Res.plurals.storage_file_count, fileCount, fileCount),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            val totalBytes = breakdown.sumOf { it.bytes }
            Row(
                modifier = Modifier.fillMaxWidth().height(MetoSpacing.sm).clip(CircleShape)
                    .background(colors.surfaceContainerHighest),
            ) {
                if (totalBytes > 0) {
                    // Each proportion uses a different shade of App blue; the legend uses the same shade.
                    breakdown.filter { it.bytes > 0 }.forEach { category ->
                        Box(Modifier.weight(category.bytes.toFloat() / totalBytes.toFloat()).height(MetoSpacing.sm)
                            .background(category.kind.storageColor(colors.onSurface)))
                    }
                }
            }
            Text(stringResource(Res.string.storage_hint), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
        }
    }
    if (breakdown.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
            MetoSectionCaption(stringResource(Res.string.storage_types_section))
            breakdown.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm), modifier = Modifier.fillMaxWidth()) {
                    pair.forEach { category ->
                        MetoGlassSurface(modifier = Modifier.weight(1f)) {
                            Column(Modifier.fillMaxWidth().padding(MetoSpacing.md), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
                                    Icon(painterResource(category.kind.storageIcon()), contentDescription = null,
                                        tint = ProfileSectionColors.App, modifier = Modifier.size(MetoSpacing.lg))
                                    Box(Modifier.size(MetoSpacing.sm).background(category.kind.storageColor(colors.onSurface), CircleShape))
                                    Text(stringResource(category.kind.storageLabel()), style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1)
                                }
                                Text(MediaFormatter.fileSize(category.bytes), style = MaterialTheme.typography.titleSmall)
                                Text(pluralStringResource(Res.plurals.storage_file_count, category.count, category.count),
                                    style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                    if (pair.size == 1) Box(Modifier.weight(1f))
                }
            }
        }
    }
}
