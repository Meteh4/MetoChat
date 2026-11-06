@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.keepawake

import androidx.compose.runtime.Composable

@Suppress("unused") // Desktop does not sleep the display on its own the way a phone does.
@Composable
public actual fun KeepScreenOnEffect(enabled: Boolean): Unit = Unit
