# Last-Seen Presence & Privacy Perfection Review (ADR 0039 — Phases 1–3 Complete)

- **Date:** 2026-10-22
- **Branch:** `arena/23af1bb0-metochat`
- **Supabase Project:** `wflcfgmqwymgqnuuxwqc` (PostgreSQL `17.11.0.002`, `export-user-data` v4 `ACTIVE`)
- **Migrations Applied Live:**
  1. `20261102120000_last_seen_privacy.sql` (`20261021213438` on remote)
  2. `20261103120000_presence_multidevice_and_reciprocity.sql` (`20261021220606` on remote)
- **Specialist Review Lenses:**
  1. **Senior UI Designer** (`core:designsystem`, `core:ui`, `ChatTopBar`, `ContactInfoHeader`, `GroupsDialogRows`, `ProfilePresencePrivacySheet`)
  2. **Senior UX Designer & Researcher** (`design-ux-researcher` — availability anxiety, full symmetric reciprocity, zero-oracle self-privacy micro-copy)
  3. **Senior Compose Multiplatform Developer** (Liquid Glass chrome, `AnimatedContent`, `@Preview` matrix, state restoration, accessibility)
  4. **Senior Kotlin, Realtime Collaboration & Privacy Systems Engineer** (`engineering-realtime-collaboration-engineer`, `engineering-privacy-engineer`)

---

## 1. End-to-End Resolution of All 10 Perfection Audit Items (`[P0-1]` – `[P2-10]`)

| ID | Domain | Finding | Resolution | Status |
| --- | --- | --- | --- | --- |
| **`[P0-1]`** | Privacy / SQL | `can_view_presence` allowed `'friends'` viewers to observe non-friends set to `'everyone'`. | Enforced full symmetric pairwise reciprocity in `public.can_view_presence`, `signal_presence_viewers`, `get_my_online_peers`, and tightened `can_receive_global_presence()` to `visibility = 'everyone'`. | **Verified Live** |
| **`[P0-2]`** | Privacy / KMP Data | Optimistic fallback (`serverSnapshot == null`) on global channel could flash green for blocked peers before RPC completion or on network error. | Made `SupabasePresenceRepository.observeOnlineUserIds()` strictly fail-closed (`entry.presence.isOnline == true` in `peerCache`), immediately batch-verifying uncached global channel joins/leaves via `get_peer_presence`. | **Verified + Tested** |
| **`[P0-3]`** | Realtime / UX | `'friends'`-visibility friends do not track on `online-users`, hiding their green badges in `ConversationsScreen`, `CreateChatScreen`, and `Groups` until opening a chat. | Added `public.get_my_online_peers()` and automatic seeding in `SupabasePresenceRepository` on session start, foreground entry, network recovery, `inbox` rejoin, and visibility updates. | **Verified Live + Tested** |
| **`[P0-4]`** | Error Contract | Confirm exact SQLSTATE code alignment across PostgreSQL, `RemoteErrorCodes`, and mapper tests. | Verified SQL `errcode = 'MC030'` == `RemoteErrorCodes.INVALID_PRESENCE_VISIBILITY` == `PresenceError.InvalidVisibility`, plus `MC028` rollback tests in `SupabasePresenceRepositoryTest`. | **Verified Live + Tested** |
| **`[P1-5]`** | Multi-Device Realtime | Single-row lease caused presence flapping when locking one device while another remained foregrounded. | Added `public.user_presence_leases (user_id, client_key, auth_session_id, lease_expires_at)` + per-process `clientId` on `heartbeat_presence` / `disconnect_presence` + session-scoped `device_sessions` revocation handling. | **Verified Live + Tested** |
| **`[P1-6]`** | PostgreSQL Scale | Per-row PL/pgSQL `can_view_presence` subqueries inside `signal_presence_viewers`. | Replaced with a single set-based CTE joining `friendships`, `conversation_participants`, `user_presence`, and anti-joining active `user_blocks`. | **Verified Live** |
| **`[P1-7]`** | Crash Latency | Abrupt peer crash/network drop could linger online up to `90s + 60s = 150s` awaiting `pg_cron`. | Exposed `lease_expires_at` on `get_peer_presence` / `get_my_online_peers` and added an exact coroutine expiry watcher in `SupabasePresenceRepository` that immediately expires/re-verifies elapsed leases. | **Verified Live + Tested** |
| **`[P1-8]`** | Group Collaboration | Group headers and rosters lacked live presence context. | Added privacy-filtered `onlineMemberCount` (`"X members · Y online"`, excluding self) in Group `ChatTopBar` and live `isOnline` avatar badges in `GroupMemberRow` (hiding self dot) & `GroupFriendSelectionRow`. | **Verified + Tested** |
| **`[P2-9]`** | Clock Skew | Skewed client system clocks shifted relative `"Xm ago"` labels and lease timers. | Returned `server_now` from presence RPCs and calibrated incoming timestamps (`clientClock.now() - server_now`) at the `SupabasePresenceRepository` boundary. | **Verified Live + Tested** |
| **`[P2-10]`** | UX Clarity & Tests | Viewers under `Nobody` / `Friends` could forget why presence disappeared; expanded test coverage across data, chat, contact info, profile, and groups. | Added zero-oracle `OwnPresenceRestrictionUi` reminder in `ContactInfoHeader` plus unit test suites across `SupabasePresenceRepositoryTest`, `ContactInfoViewModelTest`, `ChatHeaderPresenceStateTest`, `GroupsPresenceViewModelTest`, `ProfilePresencePrivacyViewModelTest`, and `MetoDateTimeFormatterTest`. | **Verified + Tested** |

---

## 2. Live PostgreSQL 17.11 Verification Matrix (`wflcfgmqwymgqnuuxwqc`)

All 16 assertions executed inside a rolled-back transaction against live `wflcfgmqwymgqnuuxwqc` passed cleanly:

1. Multi-device partial disconnect (`android-pixel` disconnects while `desktop-mac` remains active -> `is_online = true`, zero flap).
2. Multi-device final disconnect (`desktop-mac` disconnects -> `is_online = false`, `last_seen_at` stamped).
3. Per-session device revocation (`device_sessions.revoked_at` on secondary laptop session preserves primary phone online lease).
4. Final-session device revocation immediately clears `is_online = false`.
5. Mutual accepted friends with `'friends'` visibility see each other (`can_view_presence = true`).
6. Symmetric reciprocity: `'friends'` viewer cannot view non-friend `'everyone'` peer (`can_view_presence = false`).
7. Non-friend `'everyone'` viewer cannot view `'friends'` target (`can_view_presence = false`).
8. Active `user_blocks` overrides accepted friendship for blocker (`can_view_presence = false`).
9. Active `user_blocks` overrides accepted friendship for blocked peer (`can_view_presence = false`).
10. `can_receive_global_presence()` rejects `'friends'` / `'nobody'` viewers (`false`).
11. `can_receive_global_presence()` permits `'everyone'` viewers (`true`).
12. `get_my_online_peers()` seeds permitted `'friends'` online peers while excluding non-friends and blocked peers.
13. `get_my_online_peers()` populates non-null `lease_expires_at` and `server_now`.
14. Switching visibility to `'everyone'` immediately expands `get_my_online_peers()` to permitted group participants while still excluding blocked peers.
15. Invalid visibility string raises SQLSTATE `MC030`.
16. `reconcile_expired_user_presence()` flips expired leases offline cleanly.
