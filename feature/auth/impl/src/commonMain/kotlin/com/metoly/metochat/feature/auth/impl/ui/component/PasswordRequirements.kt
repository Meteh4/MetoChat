package com.metoly.metochat.feature.auth.impl.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.PasswordPolicy
import com.metoly.metochat.core.model.validation.PasswordChecks
import com.metoly.metochat.feature.auth.impl.resources.Res
import com.metoly.metochat.feature.auth.impl.resources.auth_requirement_digit
import com.metoly.metochat.feature.auth.impl.resources.auth_requirement_letter
import com.metoly.metochat.feature.auth.impl.resources.auth_requirement_met
import com.metoly.metochat.feature.auth.impl.resources.auth_requirement_min_length
import com.metoly.metochat.feature.auth.impl.resources.auth_requirement_not_met
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Live checklist of the password policy, updated as the user types. */
@Composable
internal fun PasswordRequirements(
    checks: PasswordChecks,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.padding(start = MetoSpacing.lg), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
        RequirementRow(stringResource(Res.string.auth_requirement_min_length, PasswordPolicy.MIN_LENGTH), checks.hasMinLength)
        RequirementRow(stringResource(Res.string.auth_requirement_letter), checks.hasLetter)
        RequirementRow(stringResource(Res.string.auth_requirement_digit), checks.hasDigit)
    }
}

@Composable
private fun RequirementRow(label: String, met: Boolean) {
    val color = if (met) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val status = stringResource(if (met) Res.string.auth_requirement_met else Res.string.auth_requirement_not_met)
    Row(
        modifier = Modifier.clearAndSetSemantics { contentDescription = "$label: $status" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        Icon(
            painter = painterResource(if (met) MetoIcons.CheckCircle else MetoIcons.RadioUnchecked),
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(16.dp),
        )
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = color)
    }
}
