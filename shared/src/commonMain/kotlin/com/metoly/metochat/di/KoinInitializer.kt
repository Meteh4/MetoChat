package com.metoly.metochat.di

import com.metoly.metochat.app.AppViewModel
import com.metoly.metochat.core.data.di.dataModule
import com.metoly.metochat.core.domain.di.domainModule
import com.metoly.metochat.feature.auth.impl.di.authFeatureModule
import com.metoly.metochat.feature.conversations.impl.di.conversationsFeatureModule
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.KoinAppDeclaration
import org.koin.dsl.module
import org.koin.mp.KoinPlatform

/** Root module: combines every module of the app (R-DI-2). */
internal val appModule: Module = module {
    includes(
        dataModule,
        domainModule,
        authFeatureModule,
        conversationsFeatureModule,
    )
    viewModelOf(::AppViewModel)
}

/** Starts Koin once. Safe to call from several entry points (iOS app init + view controller). */
public fun initKoin() {
    initKoin {}
}

public fun initKoin(appDeclaration: KoinAppDeclaration) {
    if (KoinPlatform.getKoinOrNull() != null) return
    startKoin {
        appDeclaration()
        modules(appModule)
    }
}
