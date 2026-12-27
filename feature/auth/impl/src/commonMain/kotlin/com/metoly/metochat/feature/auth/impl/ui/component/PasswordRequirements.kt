@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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

/** Live checklist of the password policy, animated as the user types. */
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

/**
 * One requirement: the status icon swaps with a bouncy scale + fade, and the label color tweens.
 * The animated color is supplied to [BasicText] as a `ColorProducer`, so it is read at draw time
 * and the color animation never recomposes the row.
 */
@Composable
private fun RequirementRow(label: String, met: Boolean) {
    val colors = MaterialTheme.colorScheme
    val textColor = animateColorAsState(
        targetValue = if (met) colors.primary else colors.onSurfaceVariant,
        animationSpec = tween(durationMillis = COLOR_ANIMATION_MILLIS),
        label = "requirementColor",
    )
    val status = stringResource(if (met) Res.string.auth_requirement_met else Res.string.auth_requirement_not_met)
    // Resolved here, not inside the semantics lambda below: that lambda is not a composable context.
    val description = stringResource(Res.string.auth_requirement_status, label, status)

    Row(
        modifier = Modifier.clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        AnimatedContent(
            targetState = met,
            transitionSpec = {
                val pop = spring<Float>(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
                (scaleIn(animationSpec = pop, initialScale = 0.4f) + fadeIn()) togetherWith
                    (scaleOut(targetScale = 0.4f) + fadeOut())
            },
            contentAlignment = Alignment.Center,
            label = "requirementIcon",
        ) { isMet ->
            Icon(
                painter = painterResource(if (isMet) MetoIcons.CheckCircle else MetoIcons.RadioUnchecked),
                contentDescription = null,
                tint = if (isMet) colors.primary else colors.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        BasicText(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = { textColor.value },
        )
    }
}

private const val COLOR_ANIMATION_MILLIS = 250
