package com.metoly.metochat.core.network.user

import com.metoly.metochat.core.network.user.dto.ProfileDto
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns

internal class SupabaseUserRemoteDataSource(private val supabase: SupabaseClient) : UserRemoteDataSource {

    override suspend fun fetchProfile(userId: String): ProfileDto? = selectSingleProfile(column = "id", value = userId)

    override suspend fun findByUsername(username: String): ProfileDto? =
        selectSingleProfile(column = "username", value = username)

    private suspend fun selectSingleProfile(column: String, value: String): ProfileDto? =
        supabase.postgrest.from(PROFILES_TABLE)
            .select(Columns.list(*ProfileDto.COLUMNS)) {
                filter { eq(column, value) }
                limit(1)
            }
            .decodeSingleOrNull<ProfileDto>()

    private companion object {
        const val PROFILES_TABLE = "profiles"
    }
}
