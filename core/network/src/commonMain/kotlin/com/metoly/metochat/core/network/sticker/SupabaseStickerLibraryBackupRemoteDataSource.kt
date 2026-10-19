@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.sticker

import com.metoly.metochat.core.network.media.StorageBuckets
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.storage.BucketApi
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType

/** Direct authenticated calls; RLS and the private bucket policy scope every operation to auth.uid(). */
internal class SupabaseStickerLibraryBackupRemoteDataSource(
    private val supabase: SupabaseClient,
) : StickerLibraryBackupRemoteDataSource {

    private val bucket: BucketApi get() = supabase.storage.from(StorageBuckets.STICKER_LIBRARY)

    override suspend fun fetchPacks(userId: String): List<StickerPackBackupDto> = fetchRows(
        userId = userId,
        table = STICKER_PACKS_TABLE,
        columns = PACK_COLUMNS,
        idOf = StickerPackBackupDto::id,
    )

    override suspend fun fetchItems(userId: String): List<StickerPackItemBackupDto> = fetchRows(
        userId = userId,
        table = STICKER_PACK_ITEMS_TABLE,
        columns = ITEM_COLUMNS,
        idOf = StickerPackItemBackupDto::id,
    )

    override suspend fun upsertPack(pack: StickerPackBackupDto) {
        supabase.postgrest.from(STICKER_PACKS_TABLE).upsert(pack) { onConflict = "id" }
    }

    override suspend fun upsertItem(item: StickerPackItemBackupDto) {
        supabase.postgrest.from(STICKER_PACK_ITEMS_TABLE).upsert(item) { onConflict = "id" }
    }

    override suspend fun uploadSticker(path: String, bytes: ByteArray, mimeType: String) {
        bucket.upload(path, bytes) {
            contentType = ContentType.parse(mimeType)
            upsert = true
        }
    }

    override suspend fun downloadSticker(path: String): ByteArray = bucket.downloadAuthenticated(path)

    override suspend fun deleteSticker(path: String) {
        bucket.delete(path)
    }

    private suspend inline fun <reified T : Any> fetchRows(
        userId: String,
        table: String,
        columns: Array<String>,
        crossinline idOf: (T) -> String,
    ): List<T> {
        val rows = mutableListOf<T>()
        var afterId: String? = null
        while (true) {
            val cursor = afterId
            val page = supabase.postgrest.from(table)
                .select(Columns.list(*columns)) {
                    filter {
                        eq("user_id", userId)
                        if (cursor != null) gt("id", cursor)
                    }
                    order("id", Order.ASCENDING)
                    limit(PAGE_SIZE.toLong())
                }
                .decodeList<T>()
            if (page.isEmpty()) break
            rows += page
            afterId = idOf(page.last())
            if (page.size < PAGE_SIZE) break
        }
        return rows
    }

    private companion object {
        const val STICKER_PACKS_TABLE = "sticker_packs"
        const val STICKER_PACK_ITEMS_TABLE = "sticker_pack_items"
        const val PAGE_SIZE = 100
        val PACK_COLUMNS = arrayOf("id", "user_id", "name", "created_at_millis", "updated_at_millis", "is_deleted")
        val ITEM_COLUMNS = arrayOf(
            "id",
            "user_id",
            "pack_id",
            "name",
            "storage_path",
            "mime_type",
            "size_bytes",
            "position",
            "updated_at_millis",
            "is_deleted",
        )
    }
}
