@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.di

import com.metoly.metochat.core.database.LocalDataEraser
import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.MetoDatabase
import com.metoly.metochat.core.database.RoomLocalDataEraser
import com.metoly.metochat.core.database.RoomLocalTransactions
import com.metoly.metochat.core.database.createMetoDatabase
import org.koin.dsl.module

/** The local database and its DAOs. */
public val databaseModule: org.koin.core.module.Module = module {
    single<MetoDatabase> { createMetoDatabase() }
    single<LocalTransactions> { RoomLocalTransactions(get()) }
    single<LocalDataEraser> { RoomLocalDataEraser(get()) }

    single { get<MetoDatabase>().conversationDao() }
    single { get<MetoDatabase>().messageDao() }
    single { get<MetoDatabase>().outboxDao() }
    single { get<MetoDatabase>().friendDao() }
    single { get<MetoDatabase>().friendRequestDao() }
    single { get<MetoDatabase>().profileDao() }
    single { get<MetoDatabase>().pagingStateDao() }
    single { get<MetoDatabase>().pendingReadDao() }
    single { get<MetoDatabase>().metadataDao() }
    single { get<MetoDatabase>().stickerLibraryDao() }
    single { get<MetoDatabase>().mediaFileDao() }
    single { get<MetoDatabase>().mlsStorageRecordDao() }
    single { get<MetoDatabase>().mlsIncomingEventDao() }
    single { get<MetoDatabase>().mlsDedupeMarkerDao() }
    single { get<MetoDatabase>().mlsCommitJournalDao() }
    single { get<MetoDatabase>().composerDraftDao() }
}
