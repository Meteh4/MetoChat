@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.friend.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.friend.BlockedUser
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.user.UserId

/**
 * The accounts the signed-in user has blocked, and the one action that changes the list (ADR 0029).
 *
 * This is a **management** list, not an offline-first feed: it is read on demand while the Profile
 * tab's sheet is open, because neither reviewing nor lifting a block makes sense without a
 * connection. It is a separate port from [FriendRepository] — listing blocks is not a friendship
 * operation, and keeping it apart leaves every existing friend fake untouched (SRP).
 *
 * The list is keyset-paginated on `(blockedAt, userId)` (R-PAGE-1); [after] is the last row the
 * caller already has, or `null` for the first page. `loadPage` returns only the new rows, so the
 * caller decides `hasMore` from the page size and keeps the pages it loaded.
 */
public interface BlockedUsersRepository {

    public suspend fun loadPage(after: BlockedUser?, limit: Int): AppResult<List<BlockedUser>, FriendError>

    /** Blocks again ([blocked] `true`, used by the sheet's Undo) or lifts a block ([blocked] `false`). */
    public suspend fun setBlocked(userId: UserId, blocked: Boolean): EmptyResult<FriendError>
}
