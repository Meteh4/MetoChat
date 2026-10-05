package com.metoly.metochat.core.data.di

import org.koin.core.module.Module

/**
 * Platform specific data bindings, most notably the
 * [com.metoly.metochat.core.data.auth.nativesignin.NativeIdTokenSource] implementation.
 */
internal expect val platformDataModule: Module
