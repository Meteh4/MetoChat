@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.connectivity.usecase

import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository

/** Reports the app's foreground state, so live updates resume at once after the background. */
public class SetAppInForegroundUseCase(private val repository: LiveUpdatesRepository) {
    public operator fun invoke(isInForeground: Boolean): Unit = repository.setAppInForeground(isInForeground)
}
