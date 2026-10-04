package com.metoly.metochat.navigation

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith

/** Material "shared axis X"-style transitions used by every graph (R-NAV-12). */
internal object NavTransitions {

    private const val OFFSET_FRACTION = 10

    fun forward(): ContentTransform =
        (slideInHorizontally { width -> width / OFFSET_FRACTION } + fadeIn()) togetherWith
            (slideOutHorizontally { width -> -width / OFFSET_FRACTION } + fadeOut())

    fun backward(): ContentTransform =
        (slideInHorizontally { width -> -width / OFFSET_FRACTION } + fadeIn()) togetherWith
            (slideOutHorizontally { width -> width / OFFSET_FRACTION } + fadeOut())
}
