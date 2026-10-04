package com.metoly.metochat.feature.auth.impl.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.auth.impl.resources.Res
import com.metoly.metochat.feature.auth.impl.resources.auth_brand_name
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun AuthHeader(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    showBrand: Boolean = false,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = MetoSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        if (showBrand) {
            Text(
                text = stringResource(Res.string.auth_brand_name),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = MetoSpacing.lg),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
