@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

actual fun observeDesktopWindowFocus(): Flow<Boolean> = flowOf(true)
