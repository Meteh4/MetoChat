# Architectural & Privacy Review: DSAR Data Export (ADR 0037)

- **Date:** 2026-10-21
- **Scope:** End-to-end engineering (`engineering-data-engineer` & `engineering-privacy-engineer`) implementation and audit of DSAR personal data export (GDPR Art. 15 Right of Access & Art. 20 Right to Data Portability / KVKK Md. 11): `docs/adr/0037-dsar-data-export.md`, `supabase/migrations/20261031120000_dsar_data_export.sql`, `supabase/functions/_shared/zip.ts`, `supabase/functions/export-user-data/index.ts`, `core:model`, `core:domain`, `core:network`, `core:data`, `core:designsystem`, `core:ui`, `feature:chat:impl`, and `feature:profile:impl`.
- **Verdict:** **PASS** — deployed and verified against live Supabase project `wflcfgmqwymgqnuuxwqc` (migration `20261031120000_dsar_data_export` and Edge Function `export-user-data` v1 `ACTIVE`).

---

## 1. Executive Summary (`engineering-privacy-engineer` & `engineering-data-engineer`)

| Dimension | Specification & Implementation |
| --- | --- |
| **Ne (What)** | Asynchronous DSAR personal data export (`public.dsar_export_jobs` + `export-user-data` Edge Function + private `dsar-exports` Storage bucket + in-app / email delivery in `ProfileDataExportSheet`). |
| **Nasıl (How)** | `request_data_export(p_delivery_method)` atomically locks the user's profile row (`FOR UPDATE`), reconciles expired/stale jobs, enforces a single-active-job guard (`MC025`) and a 1-per-24-hours rate limit (`MC024`), inserts a `pending` job, and dispatches `export-user-data` via both `pg_net` and an idempotent client nudge. Keyset pagination (`(created_at, id)`, `R-PAGE-1`) streams all user records into a deterministic `.zip` archive (`export_manifest.json`, `profile.json`, `social_graph.json`, `conversations.json`, `messages.json`, `stickers.json`, `media_urls.json`, `README.txt`) with 24-hour signed media URLs. |
| **Neden (Why)** | Without a self-service export pipeline, users cannot exercise their statutory rights of access and portability (GDPR Art. 15 & Art. 20 / KVKK Md. 11). |

---

## 2. Privacy & Security Guarantees (`GDPR Art. 15(4)` & `ADR 0029` / `ADR 0036`)

1. **Third-Party Rights & Asymmetric Block Privacy (`GDPR Art. 15(4)` / `ADR 0029`):**
   - `social_graph.json` exports only blocks initiated by the requesting user (`blocker_id = user_id`). Blocks where the user is `blocked_id` are never disclosed.
   - `public.user_reports` rows are excluded in both directions to protect reporter confidentiality and moderation integrity.
   - `messages.json` respects `conversation_participants.cleared_at`, `public.message_hidden`, and `messages.deleted_at` (scrubbing body, location, and attachments of deleted-for-everyone messages).
   - `profile.json` omits raw push tokens (`device_tokens.token`) and internal authentication secrets.
2. **Defense-in-Depth Access Control & 24-Hour Retention:**
   - The `dsar-exports` Storage bucket is private (`public = false`), restricted to `application/zip` and `application/json`, and guarded by an RLS `SELECT` policy requiring `(storage.foldername(name))[1] = auth.uid()::text` **and** a matching `public.dsar_export_jobs` row with `status = 'ready'` and `expires_at > now()`.
   - `public.reconcile_user_data_export_jobs` automatically transitions expired `ready` jobs (`expires_at <= now()`) to `expired` and purges their `.zip` objects from `storage.objects`, and transitions stuck `pending`/`processing` jobs older than 15 minutes to `failed` (`worker_timeout`) so a transient failure never consumes the 24-hour rate-limit quota.
3. **Session & Account-Deletion Hygiene (`R-OFF-6` & `ADR 0036`):**
   - `SessionLocalDataOwner.erase()` deletes `LocalFileStore.exportsDirectory()` (`cache/exports`) on sign-out or account switch, and `SupabaseDataExportRepository` immediately resets `latestJob` to `null`.
   - `public.delete_account(p_email, p_code)` (`ADR 0036`) purges all objects in `dsar-exports` and deletes `public.dsar_export_jobs` rows.
