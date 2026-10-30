@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.navigation

import androidx.navigation3.runtime.NavKey

/**
 * A destination the screen under it **hands something over to**: it is presented by an element
 * that travels across the two screens (a photo out of its bubble into the viewer, R-MOT-13), so the
 * graph's shared-axis slide is replaced by a plain crossfade on this step.
 *
 * Without the opt-in the graph slides the old screen out *while* that element is already flying:
 * the photo is on screen twice, once riding its screen sideways and once riding the hero, and the
 * hand-over reads as two unrelated animations. A crossfade keeps both screens still, so the only
 * thing that moves is the element that was handed over.
 *
 * It says nothing about how the *element* moves — that stays with the shared-element layout — and
 * nothing about the other destinations: every step without this key keeps the graph's transitions.
 */
public interface HeroDestination : NavKey
