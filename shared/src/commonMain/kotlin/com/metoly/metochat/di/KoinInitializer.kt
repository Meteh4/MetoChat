@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.di

import com.metoly.metochat.DeepLinkRoutes
import com.metoly.metochat.IncomingShareInbox
import com.metoly.metochat.app.AppViewModel
import com.metoly.metochat.core.data.di.dataModule
import com.metoly.metochat.core.domain.di.domainModule
import com.metoly.metochat.feature.auth.impl.di.authFeatureModule
import com.metoly.metochat.feature.chat.impl.di.chatFeatureModule
import com.metoly.metochat.feature.contacts.impl.di.contactsFeatureModule
import com.metoly.metochat.feature.conversations.impl.di.conversationsFeatureModule
import com.metoly.metochat.feature.groups.impl.di.groupsFeatureModule
import com.metoly.metochat.feature.home.impl.di.homeFeatureModule
import com.metoly.metochat.feature.profile.impl.di.profileFeatureModule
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
        homeFeatureModule,
        conversationsFeatureModule,
        contactsFeatureModule,
        groupsFeatureModule,
        profileFeatureModule,
        chatFeatureModule,
    )
    viewModelOf(::AppViewModel)
    // Holds the synthetic back stack of a deep link until a graph can show it (R-NAV-13).
    single { DeepLinkRoutes(get()) }
    single { IncomingShareInbox() }
}

/** Starts Koin once (Android/desktop). iOS uses the bridge-taking `initKoin` from iosMain. Repeated calls are ignored. */
fun initKoin() {
    initKoin {}
}

fun initKoin(appDeclaration: KoinAppDeclaration) {
    if (KoinPlatform.getKoinOrNull() != null) return
    startKoin {
        appDeclaration()
        modules(appModule)
    }
}
