@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shows app-wide toasts that must outlive the screen that triggered them, e.g. a confirmation
 * posted right before a bottom sheet closes. The app shell provides it through [LocalMetoToaster]
 * and renders the matching [MetoToastHost] above all screens.
 *
 * Screens whose toasts belong to them (a sheet that stays open) use their own [MetoToastState].
 */
public fun interface MetoToaster {
    public fun show(message: String, kind: MetoToastKind)
}

/** Shows a neutral [MetoToastKind.Info] toast. */
public fun MetoToaster.show(message: String): Unit = show(message, MetoToastKind.Info)

public val LocalMetoToaster: ProvidableCompositionLocal<MetoToaster> = staticCompositionLocalOf {
    error("No MetoToaster provided. The app shell must provide LocalMetoToaster.")
}

public object MetoToasterDefaults {
    /** Distance of the app-wide toast from the bottom safe area; clears the floating navigation bar. */
    public val BottomOffset: Dp = 96.dp
}
