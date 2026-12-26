@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.tab

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Taps on the bottom-bar tab of the screen already shown. Home provides one flow per tab, so a
 * tab screen can react without knowing about Home; elsewhere it never emits.
 */
public val LocalTabReselections: ProvidableCompositionLocal<Flow<Unit>> = staticCompositionLocalOf { emptyFlow() }

/**
 * Runs [onReselected] when the user taps this screen's tab while it is shown, the platform
 * convention for "back to the top" (scroll a list up, close a search).
 */
@Composable
public fun OnTabReselected(onReselected: suspend () -> Unit) {
    val reselections = LocalTabReselections.current
    val currentOnReselected by rememberUpdatedState(onReselected)
    LaunchedEffect(reselections) {
        reselections.collect { currentOnReselected() }
    }
}
