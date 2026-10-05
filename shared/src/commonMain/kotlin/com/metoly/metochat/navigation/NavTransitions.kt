package com.metoly.metochat.navigation

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith

/** Transitions a Navigation 3 graph uses for push and pop (R-NAV-12). */
internal sealed interface NavTransitions {

    fun forward(): ContentTransform

    fun backward(): ContentTransform

    /** Material "shared axis X"-style transitions for regular full-screen destinations. */
    object SharedAxis : NavTransitions {

        private const val OFFSET_FRACTION = 10

        override fun forward(): ContentTransform =
            (slideInHorizontally { width -> width / OFFSET_FRACTION } + fadeIn()) togetherWith
                (slideOutHorizontally { width -> -width / OFFSET_FRACTION } + fadeOut())

        override fun backward(): ContentTransform =
            (slideInHorizontally { width -> -width / OFFSET_FRACTION } + fadeIn()) togetherWith
                (slideOutHorizontally { width -> width / OFFSET_FRACTION } + fadeOut())
    }

    /**
     * Sheet-style transitions for graphs whose destinations are glass sheets over a shared
     * backdrop: a new sheet rises from the bottom edge while the previous one fades out; on pop
     * the top sheet sinks back down while the previous one fades in. The backdrop stays put.
     */
    object Sheet : NavTransitions {

        override fun forward(): ContentTransform =
            (slideInVertically { height -> height } + fadeIn()) togetherWith fadeOut()

        override fun backward(): ContentTransform =
            fadeIn() togetherWith (slideOutVertically { height -> height } + fadeOut())
    }
}
