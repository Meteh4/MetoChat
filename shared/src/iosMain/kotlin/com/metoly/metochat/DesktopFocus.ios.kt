@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import kotlinx.coroutines.flow.flow

actual fun observeDesktopWindowFocus(): Flow<Boolean> = flow(true)
