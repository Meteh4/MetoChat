@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.di

import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.feature.contacts.impl.navigation.ContactsEntryProviderInstaller
import com.metoly.metochat.feature.contacts.impl.ui.addfriend.AddFriendViewModel
import com.metoly.metochat.feature.contacts.impl.ui.createchat.CreateChatViewModel
import com.metoly.metochat.feature.contacts.impl.ui.myqrcode.MyQrCodeViewModel
import com.metoly.metochat.feature.contacts.impl.ui.userinvite.UserInviteViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.qualifier.named
import org.koin.dsl.module

val contactsFeatureModule: Module = module {
    viewModelOf(::AddFriendViewModel)
    viewModelOf(::CreateChatViewModel)
    viewModelOf(::MyQrCodeViewModel)
    viewModelOf(::UserInviteViewModel)
    single<EntryProviderInstaller>(named("contacts")) { ContactsEntryProviderInstaller() }
}
