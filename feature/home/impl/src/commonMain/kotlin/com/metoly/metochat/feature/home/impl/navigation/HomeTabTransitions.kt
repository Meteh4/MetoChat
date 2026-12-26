@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.home.impl.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.IntOffset
import androidx.navigation3.runtime.get
import androidx.navigation3.scene.Scene
import kotlin.math.sign

/** Horizontal slide between tabs: towards the left when moving to a tab further right, and vice versa. */
internal object HomeTabTransitions {

    private val slideSpec: FiniteAnimationSpec<IntOffset> = spring(
        stiffness = Spring.StiffnessMediumLow,
        visibilityThreshold = IntOffset.VisibilityThreshold,
    )

    fun AnimatedContentTransitionScope<Scene<HomeTab>>.slideBetweenTabs(): ContentTransform {
        val from = initialState.metadata[HomeTabKey]?.ordinal ?: 0
        val to = targetState.metadata[HomeTabKey]?.ordinal ?: 0
        val direction = (to - from).sign
        return slideInHorizontally(slideSpec) { width -> width * direction } togetherWith
            slideOutHorizontally(slideSpec) { width -> -width * direction }
    }
}
