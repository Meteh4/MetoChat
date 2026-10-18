@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.common

/** BCP-47 tag of the user's preferred language (e.g. `tr-TR`), used for place names. */
internal expect fun deviceLanguageTag(): String
