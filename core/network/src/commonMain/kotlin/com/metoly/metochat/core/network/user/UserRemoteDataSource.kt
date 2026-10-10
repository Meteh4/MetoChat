package com.metoly.metochat.core.network.user

import com.metoly.metochat.core.network.user.dto.ProfileDto

/** Reads `public.profiles`. Methods throw Supabase/Ktor exceptions; `core:data` maps them. */
public interface UserRemoteDataSource {

    public suspend fun fetchProfile(userId: String): ProfileDto?

    public suspend fun findByUsername(username: String): ProfileDto?
}
