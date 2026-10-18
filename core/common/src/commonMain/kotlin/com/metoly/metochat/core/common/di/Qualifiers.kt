@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.common.di

/**
 * Koin qualifier name for the application-wide [kotlinx.coroutines.CoroutineScope]
 * (`SupervisorJob() + Dispatchers.Default`), used for work that must outlive any screen.
 */
public const val APPLICATION_SCOPE: String = "ApplicationScope"
