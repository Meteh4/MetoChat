@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_safety_number_a11y
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_safety_number_a11y
import org.jetbrains.compose.resources.stringResource

/** How many characters of a safety number are read together, as the number is shown. */
internal const val SAFETY_NUMBER_GROUP: Int = 4

/**
 * A safety number as both dialogs draw it (ADR 0048 §2.2): grouped the way it is read aloud, on the
 * theme's own raised surface, centred.
 *
 * One block in two places rather than two blocks that could drift: the number a user compares must
 * look the same whether they opened it from the menu or because the peer's key changed.
 */
@Composable
internal fun SafetyNumberBlock(safetyNumber: String, groupSize: Int = SAFETY_NUMBER_GROUP) {
    val grouped = safetyNumber.groupedForReading(groupSize)
    val spoken = stringResource(
        if (groupSize == 5) Res.string.chat_mls_safety_number_a11y else Res.string.chat_e2ee_safety_number_a11y,
        grouped,
    )
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = grouped,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            // Keep the spoken grouping aligned with the displayed protocol-specific width; a long
            // token announced character by character is hard to compare accurately.
            modifier = Modifier
                .semantics { contentDescription = spoken }
                .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.md),
        )
    }
}

/**
 * [this] safety number as the user reads it: fixed-width groups separated by spaces, so the same
 * string on both screens can be compared group by group instead of character by character.
 */
internal fun String.groupedForReading(groupSize: Int = SAFETY_NUMBER_GROUP): String =
    filter { it.isLetterOrDigit() }.uppercase().chunked(groupSize).joinToString(" ")
