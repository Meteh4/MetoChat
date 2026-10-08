package com.metoly.metochat.core.data.common

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart

private val log = Logger.withTag("LiveQuery")

/**
 * A query that stays fresh: it runs [fetch] right away and again on every signal of [changes]
 * (Realtime), restarting for each signed-in user. A newer signal cancels an in-flight fetch.
 *
 * If Realtime is unavailable the initial result is still delivered; fetch failures are emitted as
 * [AppResult.Failure] and the next signal retries.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T, E> liveQuery(
    signedInUserId: Flow<String?>,
    changes: (userId: String) -> Flow<Unit>,
    mapError: (Throwable) -> E,
    fetch: suspend () -> T,
): Flow<AppResult<T, E>> = signedInUserId.flatMapLatest { userId ->
    if (userId == null) {
        emptyFlow()
    } else {
        changes(userId)
            .catch { error -> log.w(error) { "Live updates unavailable, showing a one-off result" } }
            .onStart { emit(Unit) }
            .mapLatest {
                val result: AppResult<T, E> = suspendRunCatching { fetch() }.fold(
                    onSuccess = { AppResult.Success(it) },
                    onFailure = { error ->
                        log.w(error) { "Live query fetch failed" }
                        AppResult.Failure(mapError(error))
                    },
                )
                result
            }
    }
}
