@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.time

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.ui.resources.Res
import com.metoly.metochat.core.ui.resources.ui_date_today
import com.metoly.metochat.core.ui.resources.ui_date_yesterday
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.stringResource

/**
 * A date or time ready for display. Relative days stay symbolic so they are localized at render
 * time; everything else is formatted up front, outside composition (R-PERF-8).
 */
@Immutable
@Serializable
public sealed interface DateLabel {

    @Serializable
    public data object Today : DateLabel

    @Serializable
    public data object Yesterday : DateLabel

    @Serializable
    public data class Text(val text: String) : DateLabel
}

@Composable
public fun DateLabel.asString(): String = when (this) {
    DateLabel.Today -> stringResource(Res.string.ui_date_today)
    DateLabel.Yesterday -> stringResource(Res.string.ui_date_yesterday)
    is DateLabel.Text -> text
}
