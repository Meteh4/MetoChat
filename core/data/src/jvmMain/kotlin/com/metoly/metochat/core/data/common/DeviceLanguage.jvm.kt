@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.common

import java.util.Locale

internal actual fun deviceLanguageTag(): String = Locale.getDefault().toLanguageTag()
