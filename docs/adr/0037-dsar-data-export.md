<!--suppress SpellCheckingInspection -->
# ADR 0037: DSAR data export (right of access & data portability) — asynchronous job pipeline, ZIP/JSON archive, signed media manifest, and 24-hour rate limit

- **Status:** Accepted
- **Date:** 2026-10-21

## Context

Under GDPR Article 15 ("Right of access") and Article 20 ("Right to data portability"), as well as
KVKK Article 11, a signed-in user must be able to request and receive a structured, commonly used,
machine-readable copy of the personal data MetoChat holds about them. Previously, while users could
permanently erase their account (`delete_account`, ADR 0036), they had no way to export their
profile, social graph, conversation metadata, messages, reactions, poll votes, custom sticker
metadata, and media download links before or without leaving the service:

1. **Data Engineering (`engineering-data-engineer`):** Assembling a user's entire conversation and
   message history, reactions, stars, poll votes, and signed Storage URLs across `avatars`,
   `sticker-library`, and `chat-media` cannot run synchronously inside a single client-blocking
   PostgREST transaction without risking statement timeouts and memory pressure on large accounts.
   It requires an asynchronous job state machine (`pending` -> `processing` -> `ready` / `failed` /
   `expired`), keyset-paginated data collection (R-PAGE-1), a private object storage bucket with
   time-bounded access, and rate limiting against abuse.
2. **Privacy Engineering (`engineering-privacy-engineer`):** A data export must include all personal
   data belonging to the requester while strictly protecting the rights and freedoms of other users
   (GDPR Article 15(4)). In particular:
   - Blocks where another user blocked the requester (`user_blocks.blocked_id = me`) and moderation
     reports (`user_reports`) must **never** be disclosed in the export (ADR 0029);
   - Messages cleared by the user (`conversation_participants.cleared_at`), hidden for the user
     (`message_hidden`), or deleted for everyone (`messages.deleted_at is not null`) must not leak
     deleted content;
   - Email delivery must target **only** the authenticated user's verified `auth.users.email` (never
     an arbitrary user-supplied address);
   - Export archives must expire automatically after 24 hours (`expires_at`), be blocked at the
     Storage RLS boundary once expired, and be purged immediately if the user deletes their account
     (ADR 0036) or signs out on the device (R-OFF-6).

## Decisions

### 1. Asynchronous job state machine (`public.dsar_export_jobs`)

`public.dsar_export_jobs` tracks each export request per user:

- `status`: `'pending'` | `'processing'` | `'ready'` | `'expired'` | `'failed'`
- `delivery_method`: `'in_app'` | `'email'`
- `storage_path`, `file_name`, `size_bytes`: populated when the `.zip` archive is uploaded to the
  private `dsar-exports` bucket
- `requested_at`, `completed_at`, `expires_at` (`completed_at + interval '24 hours'`), `email_sent_at`

Clients have `SELECT`-only RLS access (`user_id = (select auth.uid())`) and cannot `INSERT`,
`UPDATE`, or `DELETE` rows directly. All mutations happen through `security definer` RPCs and the
`export-user-data` Edge Function.

### 2. Rate limiting and concurrency control (`public.request_data_export`)

`public.request_data_export(p_delivery_method text)` (`security definer`, `set search_path = ''`)
serializes requests per user by locking `public.profiles` (`where id = me for update`):

1. **Authentication & validation:** Verifies `auth.uid()` (`MC401` if null) and checks that
   `p_delivery_method` is `'in_app'` or `'email'` (`MC027` `dsar_export_invalid_delivery_method`).
2. **Housekeeping:** Marks any `'ready'` job of the user with `expires_at <= now()` as `'expired'`,
   and marks any stale `'pending'` or `'processing'` job older than 15 minutes as `'failed'` so an
   interrupted worker never permanently blocks future requests.
3. **Single active job guard:** If the user already has a `'pending'` or `'processing'` job, raises
   `MC025` (`dsar_export_in_progress`).
4. **24-hour rate limit:** If the user has any non-failed job (`status in ('pending', 'processing',
   'ready', 'expired')`) with `requested_at > now() - interval '24 hours'`, raises `MC024`
   (`dsar_export_rate_limited`). Failed jobs do not count against the 24-hour quota. Downloading an
   already-`ready` archive is unrestricted until `expires_at`.
5. **Dispatch & realtime signal:** Inserts a `'pending'` row, invokes `public.dispatch_data_export_job`
   via `pg_net`, and returns the job payload (including `next_allowed_request_at`). An `AFTER INSERT
   OR UPDATE` trigger on `public.dsar_export_jobs` broadcasts `data_export_changed` to the user's
   private `inbox:<user_id>` Realtime topic so open screens update without polling.

### 3. Dual-trigger worker (`export-user-data` Edge Function) and ZIP/JSON structure

To ensure exports complete reliably both on hosted Supabase (with `pg_net` Vault secrets) and in
environments where Vault webhooks are not configured:

- `public.dispatch_data_export_job` posts `{ "job_id": "<uuid>" }` via `pg_net` using the Vault
  webhook secret (`x-metochat-push-secret`), deriving the function URL from `data_export_worker_url`
  or `notification_push_url`.
- The client also triggers `export-user-data` asynchronously on `applicationScope` with the signed-in
  user's `Authorization: Bearer <jwt>` token after `request_data_export` returns a `pending` job.
- `export-user-data` atomically claims the job (`status = 'pending' -> 'processing'`), making
  concurrent triggers idempotent.

The generated `.zip` archive (`metochat-export-<YYYY-MM-DD>.zip`) contains formatted UTF-8 JSON files:

| File in ZIP | Contents | Privacy & pagination rules |
| --- | --- | --- |
| `export_manifest.json` | Schema version, `job_id`, `user_id`, `exported_at`, `delivery_method`, `media_urls_expire_at`, file list | — |
| `profile.json` | `auth.users` (`id`, `email`, `created_at`), `public.profiles`, `public.notification_preferences`, registered device platforms (`device_tokens` without raw push tokens) | Raw push tokens are omitted so an exported file cannot be used to target APNs/FCM directly. |
| `social_graph.json` | `friendships` involving the user and `user_blocks` where `blocker_id = me` | Excludes `user_blocks` where `blocked_id = me` and excludes `user_reports` (GDPR Art. 15(4), ADR 0029). |
| `conversations.json` | Participating `conversations` and the user's own `conversation_participants` state (`role`, `joined_at`, `last_read_at`, `cleared_at`, `hidden_at`, `muted_until`, `pinned_at`, `archived_at`) | Only the requester's own participation metadata is exported. |
| `messages.json` | Keyset-paginated (`created_at asc, id asc`) visible messages in the user's conversations, plus the user's own `message_reactions`, `message_stars`, and `message_poll_votes` | Respects `cleared_at` and `message_hidden`; tombstoned (`deleted_at is not null`) messages omit body/location/attachments. |
| `stickers.json` | `sticker_packs` and `sticker_pack_items` owned by the user (ADR 0012) | Keyset-ordered by `(created_at, id)`. |
| `media_urls.json` | Metadata and 24-hour signed URLs (`createSignedUrl`) for the user's avatar (`avatars`), custom stickers (`sticker-library`), and exported message attachments (`chat-media`) | Signed URLs expire after 24 hours alongside the archive. |
| `README.txt` | Human-readable overview of the archive structure and expiration policy | English only (R-LANG-*). |

### 4. Storage RLS and Account Deletion (`delete_account`) integration

- The private `dsar-exports` bucket restricts object size to 100 MiB and MIME types to
  `application/zip` and `application/json`.
- A `SELECT` RLS policy on `storage.objects` permits authenticated downloads from `dsar-exports`
  **only** when `(storage.foldername(name))[1] = auth.uid()::text` AND a matching row in
  `public.dsar_export_jobs` has `status = 'ready'` and `expires_at > now()`. Once `expires_at`
  passes, Storage itself refuses downloads (`MC026` / `NotFound`).
- `public.delete_account` (ADR 0036) is updated to delete all objects owned by the user in
  `dsar-exports` and all rows in `public.dsar_export_jobs` inside the same atomic erasure
  transaction.

### 5. Compose Multiplatform UI & streaming download (`feature:profile:impl`, `core:ui`, `core:data`)

1. **Promoted file saver (`core:ui`):** `rememberSaveFileAs` is promoted from `feature:chat:impl` to
   `core:ui` (`com.metoly.metochat.core.ui.file.SaveFileAs.kt`, R-COMP-2) and reused by both the
   media viewer (audio saving) and the Profile screen (DSAR `.zip` saving), requiring zero runtime
   storage permissions on Android, iOS, or Desktop (R-PERM-4).
2. **Streaming download & sign-out cleanup (`core:data`):** `SupabaseDataExportRepository` streams
   the archive from `dsar-exports` into `LocalFileStore.exportsDirectory()` (`cacheDir/exports`) via
   `kotlinx.io.RawSink`, reporting byte progress without buffering the archive in memory.
   `SessionLocalDataOwner` deletes `files.exportsDirectory()` on sign-out and account switch
   (R-OFF-6).
3. **Profile entry & glass sheet (`feature:profile:impl`):**
   - `ProfileSettingsGroup` adds an `"Export your data"` `MetoDisclosureRow` (`MetoIcons.Download`,
     `MetoSettingColors.DataExport`) in the Account section above `"Delete account"`, with a dynamic
     subtitle reflecting whether an archive is ready, preparing, or available to request.
   - `ProfileDataExportSheet` (`MetoGlassModalBottomSheet`) presents delivery method radio tiles
     (`In-app download` vs. `Send link to email`), included data categories, live status transitions
     (`AnimatedContent` + `MaterialTheme.motionScheme`), download progress, and rate-limit cooldown
     information while keeping any existing `Ready` archive downloadable.

## Consequences

- Migration `20261031120000_dsar_data_export.sql` provisions `public.dsar_export_jobs`, the
  `dsar-exports` bucket + RLS, `public.request_data_export`, `public.get_latest_data_export_job`,
  `public.dispatch_data_export_job`, and updates `public.delete_account`.
- Edge Function `supabase/functions/export-user-data/index.ts` (with `_shared/zip.ts` and unit tests)
  builds the `.zip` archive, uploads it to `dsar-exports`, and dispatches notifications/email.
- `RemoteErrorCodes` gains `MC024` (`DSAR_EXPORT_RATE_LIMITED`), `MC025` (`DSAR_EXPORT_IN_PROGRESS`),
  `MC026` (`DSAR_EXPORT_EXPIRED`), and `MC027` (`DSAR_EXPORT_INVALID_DELIVERY_METHOD`).
- `core:model`, `core:domain`, `core:network`, `core:data`, `core:designsystem`, `core:ui`, and
  `feature:profile:impl` gain full end-to-end DSAR data export support and unit tests.
