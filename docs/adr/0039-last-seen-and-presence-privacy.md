# ADR 0039: Last-Seen Presence, Multi-Device Leases, and Symmetric Reciprocal Privacy

- **Status:** Accepted
- **Date:** 2026-10-21 (Hardened Phase 2: 2026-10-22)
- **Deciders:** Engineering (Realtime Collaboration, Privacy Engineering, Mobile KMP/Compose Architecture), Design & UX Research
- **Related ADRs:** ADR 0017 (Glass Sheets), ADR 0029 (Contact Info), ADR 0035 (Device Theme Sheet), ADR 0036 (Account Deletion), ADR 0037 (DSAR Export), ADR 0038 (Signed-In Device Sessions)

---

## Context

Prior to this decision, MetoChat tracked presence solely through an unfiltered global Supabase Realtime Presence channel (`online-users`, `20261015120000_presence.sql`):

1. **Global broadcast leakage:** Every authenticated client tracked itself on `online-users` regardless of blocks, friendships, or user privacy preferences.
2. **Binary `"Online"` indicator only:** When a peer left the app or lost connectivity, `ChatTopBar` fell back immediately to `@username` and `ContactInfoScreen` dropped presence completely, offering zero context on whether the contact stepped away moments ago or days ago.
3. **No audience control or multi-device lease isolation:** Users had no way to control who could observe their live presence and last-seen activity (`Everyone`, `Friends`, `Nobody`), nor any isolation between independent foreground devices signed into the same account.

---

## Decision

### 1. Isolated `public.user_presence` + Per-Client `public.user_presence_leases` (`20261102120000` & `20261103120000`)

- Keep presence timestamps and visibility out of `public.profiles` (`SELECT using (true)`) inside `public.user_presence (user_id, visibility, is_online, last_seen_at, lease_expires_at, updated_at)` with owner-only `SELECT` RLS (`user_id = (select auth.uid())`) and zero direct client `INSERT`/`UPDATE`/`DELETE` grants.
- Store active per-client leases in `public.user_presence_leases (user_id, client_key, auth_session_id, lease_expires_at)` with zero direct client table grants:
  - `public.heartbeat_presence(p_ttl_seconds, p_client_id)` upserts this client's lease (`90s` default renewed every `30s` while in foreground) and aggregates `max(lease_expires_at)` onto `user_presence`.
  - `public.disconnect_presence(p_client_id)` removes only this client's lease on background entry or `SignOutUseCase`, keeping `user_presence.is_online = true` without flapping whenever another signed-in device remains active.
  - `handle_presence_on_device_revoked()` revokes leases matching the terminated `auth_session_id` while preserving active leases belonging to surviving sessions on other devices (ADR 0038).
  - `pg_cron` (`reconcile_expired_user_presence()`) sweeps expired leases every minute, complemented by an exact client-side lease timer driven by calibrated `lease_expires_at`.

### 2. Symmetric Pairwise Reciprocity, Fail-Closed Badges, and Set-Based Fan-Out

`public.can_view_presence(p_viewer_id uuid, p_target_id uuid)` governs `public.get_peer_presence(uuid[])`, `public.get_my_online_peers()`, and single-query set-based `public.signal_presence_viewers(uuid)` fan-out:

1. **Bidirectional blocks win unconditionally:** `public.users_block_each_other(viewer, target)` returns `false` ahead of every visibility mode and friendship.
2. **Full pairwise symmetric reciprocity:**
   - Either party `'nobody'` -> `false`.
   - Both parties `'everyone'` -> `true`.
   - Either party `'friends'` -> requires an `'accepted'` row in `public.friendships`.
3. **Channel RLS alignment & fail-closed client cache:**
   - `realtime.messages` policies on `online-users` gate both `INSERT` (`can_broadcast_global_presence()`) and `SELECT` (`can_receive_global_presence()`) strictly to `visibility = 'everyone'`.
   - `SupabasePresenceRepository.observeOnlineUserIds()` is strictly **fail-closed**: only server-verified entries from `get_my_online_peers()` / `get_peer_presence(uuid[])` emit online badges, so blocked peers never flash green even transiently.
   - Invalid visibility inputs raise exact SQLSTATE `MC030` (`RemoteErrorCodes.INVALID_PRESENCE_VISIBILITY` -> `PresenceError.InvalidVisibility`).

### 3. Clock-Skew Calibration, Group Collaboration Presence, Zero-Oracle Reciprocity UX, and DSAR

- **Server clock calibration:** Presence RPCs return `server_now`, allowing `SupabasePresenceRepository` to translate `last_seen_at` and `lease_expires_at` by `clientClock.now() - server_now` so relative minute buckets and sub-second lease timers remain accurate regardless of device clock skew.
- **UI surfaces across Direct, Group, Contact Info, and Profile:**
  - **Direct `ChatTopBar`:** smooth `AnimatedContent` crossfade (`Typing` > `Online` > `Last seen …` > `@handle`).
  - **Group `ChatTopBar` & `Groups`:** Group `ChatTopBar` displays `"X members · Y online"` when other permitted members are online (`Typing` still takes top priority); `GroupInfoScreen` and friend pickers show live avatar status dots while suppressing any dot on the viewer's own member row.
  - **`ContactInfoHeader`:** renders `"Online"` (`primary`), `"Last seen …"` (`onSurfaceVariant`), or a calm zero-oracle self-privacy reminder strictly when hidden by the viewer's own `Nobody` / `Friends` setting—never revealing peer privacy or block state.
  - **`ProfileScreen` & `ProfilePresencePrivacySheet`:** **Last seen & online** tile under **Security** (`MetoSettingColors.Privacy` `#14B8A6`) opening an accessible radio bottom sheet (`Everyone`, `Friends`, `Nobody`) with process-death state restoration.
  - **`export-user-data` (v4):** exports own `visibility`, `last_seen_at`, and `updated_at` while omitting ephemeral runtime lease data (`is_online`, `lease_expires_at`, `user_presence_leases`).
