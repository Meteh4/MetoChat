@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.image

/**
 * Physical memory is the whole device's RAM on iOS, not a heap the app owns: 2 % of it is about
 * 120 MB on a 6 GB iPhone and 60 MB on a 3 GB one, enough for a few pages of the media viewer and
 * far below what the system kills an app for holding.
 */
internal actual val imageMemoryCachePercent: Double = 0.02
