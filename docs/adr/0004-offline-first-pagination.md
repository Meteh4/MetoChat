<!--suppress SpellCheckingInspection -->
# ADR 0004: Pagination of every growing list, offline first

- **Status:** Accepted
- **Date:** 2026-10-10

## Context

Until now only messages were paginated, and only in memory. The chat list, the friend list and the
incoming friend requests were loaded whole. Nothing survived an app restart: without a connection
the app showed spinners, and a message written offline failed at once.

MetoChat must handle accounts with thousands of conversations, friends and messages. It must also
stay usable without a connection:
- everything loaded before shows at once;
- messages written offline are sent when the connection returns, even after an app restart.

The design must work on Android, iOS and Desktop and cost nothing to run. It builds on
[ADR 0002](0002-messaging-architecture.md) (live queries) and [ADR 0003](0003-media-messages.md)
(send pipeline).

Server side: `supabase/migrations/20261010120000_pagination.sql` (M5).

## Decisions

### 1. Keyset pagination for every growing list (server)
Every list RPC takes the cursor of the last item the client already has, plus `p_limit`. The limit
defaults to 50 and is clamped to 1–100. Without a cursor the RPC returns the first page, so older
app versions keep working.

| List | RPC | Order (total) |
| --- | --- | --- |
| Messages | `get_messages` (M3/M4) | `created_at desc, id desc` |
| Conversations | `get_my_conversations` | `pinned first` ([ADR 0032](0032-conversation-pinning.md)), then `coalesce(last_message_at, created_at) desc, id desc` |
| Friends | `get_friends` | `profile_sort_key(display_name, username) collate "C", id` |
| Incoming requests | `get_incoming_friend_requests` | `created_at desc, id desc` |

- **Name order:** `profile_sort_key` lower-cases the name and folds Turkish and other accented
  letters. With `collate "C"` (byte order) it compares exactly like SQLite's `BINARY` collation, so
  the device database orders friends the same way the server does.
- **Single conversation:** `get_my_conversations(p_conversation_id => …)` returns one
  conversation (the chat screen's header).
- **Indexes:** each order has a matching composite index.

### 2. Room 3 as the device database (`core:database`)
- **Room 3** (`androidx.room3`), stable and multiplatform, runs on the **bundled SQLite driver**.
  Every platform therefore gets the same SQLite version and the same behavior.
  - Rejected: SQLDelight (SQL-first, more boilerplate for observing queries) and a hand-made file
    cache (no queries, no transactions).
- **Tables:** `conversations`, `messages`, `outbox`, `friends`, `friend_requests`, `profiles`,
  `paging_state`, `pending_reads`, `metadata`.
- **Storage format:**
  - Times are stored as epoch microseconds, so cursors round-trip exactly.
  - Message content is stored as JSON of the domain model.
- **Schema changes:** the database is a cache, so a schema change without a migration recreates
  it. The outbox is the exception: changes that touch it need a migration. The user-authored sticker
  library is a second non-cache dataset; its offline-first backup and migration are specified in
  [ADR 0012](0012-sticker-library-backup.md).
- **Module rules:** `core:database` exposes DAOs, entities and `LocalTransactions`. Only `core:data`
  depends on it (R-MOD-5).

### 3. `KeysetPager`: one engine for every list (`core:data`)
Each list is a `KeysetPager` over its table:

- **Read:**
  - The UI observes the first `limit` stored rows, so stored data shows at once, online or not.
  - `loadMore` raises `limit` by one page.
  - `hasMore` is true when more rows are stored, or when the end has not been reached and the
    device is online.
- **Refresh:** the pager refetches the first page on start, on every Realtime change signal and
  when the connection returns.
  - It deletes items in the page's range that the server no longer returns.
  - Lists ordered by time remember the newest key of the previous refresh (`paging_state.anchor`).
    When a full new first page no longer reaches it, rows may be missing in between, so the stored
    tail is dropped and refetched while scrolling.
- **Load more:**
  - Stored rows are shown first.
  - Lists whose items change in place (names, avatars, removals) refetch those pages while online.
    Messages never change, so they only fetch beyond what is stored.
- **Bounded storage:** when nobody watches a list it is trimmed to a maximum. Trimmed rows are
  fetched again when needed.
- **Consistency:**
  - A fetched page is applied in one transaction.
  - Only one fetch per list runs at a time, so pages are applied in order.
- **Retries:**
  - Online failures are reported once per streak, then retried with backoff (2 s doubling to 30 s).
  - Offline, nothing is retried and nothing is reported.
  - Fatal errors (session expired, conversation not found) stop the retries.

The domain sees `Flow<AppResult<PagedList<T>, E>>` plus `loadMore…()` use cases.

### 4. Offline writes
- **Messages:** every unconfirmed message is mirrored into the `outbox` table, in order, by one
  writer coroutine.
  - Prepared files live under the app's files directory (`outbox/<client id>`), not the cache, so
    the system cannot delete them.
  - When the app starts, the outbox is read oldest first and resumed.
  - Uploads and `send_message` wait for a connection and retry network failures. A message written
    offline stays "sending" and is never marked as failed for lack of a connection.
  - Server deduplication by `client_id` keeps retries safe.
- **Read receipts:** a conversation read offline is recorded in `pending_reads` and sent when
  online.
- **Unchanged:** creating a chat, sending or answering friend requests and searching users still
  need a connection. They fail with a network error.

### 5. One account per database
`LocalDataOwner` follows the session:
- **Sign-out, or sign-in as a different account:** the database, outbox files, and local sticker-library files are erased (sticker backup is described in [ADR 0012](0012-sticker-library-backup.md)).
- **Session still loading at start:** nothing is erased, so an offline start shows the cache.

Repositories read and write only for the published owner.

### 6. Connectivity and UI
- **Connectivity:** `NetworkMonitor` follows the platform:
  - Android: `ConnectivityManager` callbacks (`ACCESS_NETWORK_STATE`).
  - iOS: `NWPathMonitor`.
  - Desktop: polls the network interfaces every 3 s.
- **Offline banner:** `ObserveConnectivityUseCase` feeds `OfflineBanner` on the chat list and the
  chat screen.
- **Paging UI (`core:ui`):**
  - `LoadMoreNearEnd` asks for the next page a few rows before the end.
  - `LoadMoreFooter` shows the loading indicator or a retry button.
  - `LoadMoreController` owns the `LoadMoreStatus` in the ViewModel. After a failure it stops
    automatic loading until the user retries, so there is never a request loop.
- **Screens:** chat list, chat (older messages), friend picker (create chat) and incoming requests
  (add friend).

## Consequences

- The app starts instantly from the database and stays usable offline.
- Lists of any length cost one page per request.
- A Realtime signal costs one first-page fetch, not a full reload.
- The repositories are more complex. The shared `KeysetPager` keeps that complexity in one tested
  place (`KeysetPagerTest`, `OfflineFirstMessageRepositoryTest`).
- M5 must be applied (`supabase db push`) before this app version is used. Without it the list
  RPCs fail with `PGRST202`.
- Room's exported schemas (`core/database/schemas/`) are generated by the first build and must be
  committed.
- `PROJECT_RULES.md` §8.4 (R-PAGE-*), §8.5 and the new §8.8 (R-OFF-*) were updated to match.
