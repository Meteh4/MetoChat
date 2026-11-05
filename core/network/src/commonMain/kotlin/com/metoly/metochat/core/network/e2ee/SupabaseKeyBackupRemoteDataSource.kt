@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** `save_key_backup` / `get_my_key_backup` / `delete_my_key_backup` (20261113120000). */
internal class SupabaseKeyBackupRemoteDataSource(
    private val supabase: SupabaseClient,
) : KeyBackupRemoteDataSource {

    override suspend fun saveBackup(backup: KeyBackupDto) {
        supabase.postgrest.rpc(
            function = SAVE_RPC,
            parameters = buildJsonObject {
                put("p_encrypted_key_bundle", backup.encryptedKeyBundle)
                put("p_salt", backup.salt)
                put("p_version", backup.version)
            },
        )
    }

    override suspend fun loadBackup(): KeyBackupDto? =
        supabase.postgrest
            .rpc(function = LOAD_RPC)
            .decodeList<KeyBackupDto>()
            .firstOrNull()

    override suspend fun deleteBackup() {
        supabase.postgrest.rpc(function = DELETE_RPC)
    }

    private companion object {
        const val SAVE_RPC = "save_key_backup"
        const val LOAD_RPC = "get_my_key_backup"
        const val DELETE_RPC = "delete_my_key_backup"
    }
}
