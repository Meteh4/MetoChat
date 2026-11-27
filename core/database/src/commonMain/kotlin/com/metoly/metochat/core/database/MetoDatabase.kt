@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database

import androidx.room3.ConstructedBy
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor
import com.metoly.metochat.core.database.dao.ComposerDraftDao
import com.metoly.metochat.core.database.dao.ConversationDao
import com.metoly.metochat.core.database.dao.FriendDao
import com.metoly.metochat.core.database.dao.FriendRequestDao
import com.metoly.metochat.core.database.dao.MediaFileDao
import com.metoly.metochat.core.database.dao.MlsCommitJournalDao
import com.metoly.metochat.core.database.dao.MlsDedupeMarkerDao
import com.metoly.metochat.core.database.dao.MlsFenceRecordDao
import com.metoly.metochat.core.database.dao.MlsIncomingEventDao
import com.metoly.metochat.core.database.dao.MlsStorageRecordDao
import com.metoly.metochat.core.database.dao.MessageDao
import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.dao.OutboxDao
import com.metoly.metochat.core.database.dao.PagingStateDao
import com.metoly.metochat.core.database.dao.PendingReadDao
import com.metoly.metochat.core.database.dao.StickerLibraryDao
import com.metoly.metochat.core.database.dao.ProfileDao
import com.metoly.metochat.core.database.entity.ComposerDraftEntity
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.database.entity.FriendEntity
import com.metoly.metochat.core.database.entity.FriendRequestEntity
import com.metoly.metochat.core.database.entity.MediaFileEntity
import com.metoly.metochat.core.database.entity.MlsCommitJournalEntity
import com.metoly.metochat.core.database.entity.MlsDedupeMarkerEntity
import com.metoly.metochat.core.database.entity.MlsIncomingEventEntity
import com.metoly.metochat.core.database.entity.MlsStorageRecordEntity
import com.metoly.metochat.core.database.entity.MessageEntity
import com.metoly.metochat.core.database.entity.MetadataEntity
import com.metoly.metochat.core.database.entity.OutboxEntity
import com.metoly.metochat.core.database.entity.PagingStateEntity
import com.metoly.metochat.core.database.entity.PendingReadEntity
import com.metoly.metochat.core.database.entity.ProfileEntity
import com.metoly.metochat.core.database.entity.StickerPackEntity
import com.metoly.metochat.core.database.entity.StickerPackItemEntity
import com.metoly.metochat.core.database.entity.StickerRecentUseEntity

/**
 * The app's single local database: an offline cache of what the server returned for the
 * signed-in user, the work waiting for the network (outbox, read receipts), and the local data the
 * user wrote (the sticker library and the composer drafts).
 *
 * Holds the data of one user at a time (`MetadataEntity.OWNER_USER_ID`); everything is erased on
 * sign-out and before another user's data is written. See docs/adr/0004-offline-first-pagination.md.
 * Schema changes come with a migration in [MetoDatabaseMigrations] (the outbox must survive them).
 */
@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        OutboxEntity::class,
        FriendEntity::class,
        FriendRequestEntity::class,
        ProfileEntity::class,
        PagingStateEntity::class,
        PendingReadEntity::class,
        MetadataEntity::class,
        StickerPackEntity::class,
        StickerPackItemEntity::class,
        StickerRecentUseEntity::class,
        MediaFileEntity::class,
        MlsStorageRecordEntity::class,
        MlsIncomingEventEntity::class,
        MlsDedupeMarkerEntity::class,
        MlsCommitJournalEntity::class,
        ComposerDraftEntity::class,
    ],
    version = MetoDatabase.VERSION,
    exportSchema = true,
)
@ConstructedBy(MetoDatabaseConstructor::class)
public abstract class MetoDatabase : RoomDatabase() {

    public abstract fun conversationDao(): ConversationDao

    public abstract fun messageDao(): MessageDao

    public abstract fun outboxDao(): OutboxDao

    public abstract fun friendDao(): FriendDao

    public abstract fun friendRequestDao(): FriendRequestDao

    public abstract fun profileDao(): ProfileDao

    public abstract fun pagingStateDao(): PagingStateDao

    public abstract fun pendingReadDao(): PendingReadDao

    public abstract fun metadataDao(): MetadataDao

    public abstract fun stickerLibraryDao(): StickerLibraryDao

    public abstract fun mediaFileDao(): MediaFileDao

    public abstract fun mlsStorageRecordDao(): MlsStorageRecordDao

    public abstract fun mlsFenceRecordDao(): MlsFenceRecordDao

    public abstract fun mlsIncomingEventDao(): MlsIncomingEventDao

    public abstract fun mlsDedupeMarkerDao(): MlsDedupeMarkerDao

    public abstract fun mlsCommitJournalDao(): MlsCommitJournalDao

    public abstract fun composerDraftDao(): ComposerDraftDao

    internal companion object {
        const val VERSION: Int = 24
        const val FILE_NAME: String = "metochat.db"
    }
}

/** Implemented by Room's code generator for every target. */
@Suppress("KotlinNoActualForExpect")
public expect object MetoDatabaseConstructor : RoomDatabaseConstructor<MetoDatabase> {
    override fun initialize(): MetoDatabase
}
