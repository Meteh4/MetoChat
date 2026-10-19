@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.paging

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/**
 * State of the "load the next page" action of a paged list (PROJECT_RULES §8.4).
 *
 * After a failure, automatic loading stops until the user taps retry: a list must never spin in a
 * request loop while the server is unreachable.
 */
@Immutable
@Serializable
public enum class LoadMoreStatus {
    Idle,
    Loading,
    Failed,
}
