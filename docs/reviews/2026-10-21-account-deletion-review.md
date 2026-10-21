# Architectural & Implementation Review: Account Deletion (ADR 0036)

- **Date:** 2026-10-21
- **Scope:** End-to-end audit of account deletion (Right to be Forgotten, GDPR Art. 17 / KVKK, Apple App Store §5.1.1(v), Google Play Data Safety): `docs/adr/0036-account-deletion.md`, `supabase/migrations/20261030120000_account_deletion.sql`, `supabase/templates/reauthentication.html`, `supabase/config.toml`, `core:model`, `core:network`, `core:domain`, `core:data`, `core:designsystem`, and `feature:profile:impl`.
- **Verdict:** **PASS** — all six findings identified during the review have been remediated and verified against the live Supabase project (`wflcfgmqwymgqnuuxwqc`) and unit test suites.

---

## 1. Executive Summary

The account deletion implementation satisfies privacy regulations and app store policies by executing a two-stage confirmation + email/OTP verification flow (`auth.reauthenticate()`) inside the Profile tab and delegating server-side erasure to a single transactional `security definer` Postgres RPC (`public.delete_account(p_email, p_code)`).

Crucially, the design solves the offline-first Room cache eviction challenge (`KeysetPager` with `keepItemsAheadOfFirstPage = true` and `revalidateStoredPages = false` in `OfflineFirstMessageRepository`) via a minimal, PII-free `public.message_tombstones (message_id, conversation_id, deleted_at)` table unioned into `public.get_message_changes(...).removed_ids`, achieving complete erasure of message content and sender attribution on the server while deterministically evicting removed messages from surviving group members' local Room databases.

---

## 2. Findings & Remediations

| ID | Severity | Area | Finding | Resolution |
| --- | --- | --- | --- | --- |
| **F-01** | Critical (Privacy / GDPR) | SQL (`20261030120000_account_deletion.sql`) | `insert_group_membership_event` (`20261015120800`) stored only `actor_name` and `member_name` in `messages.body` (not UUIDs). Matching `m.body like '%' \|\| me::text \|\| '%'` missed `kind = 'system'` events where another admin added or removed the deleting user, leaving their display name / `@username` in group timelines. | Updated `public.insert_group_membership_event` to include `actor_id` and `member_id` in the JSONB payload, added `public.is_system_event_for_user(...)` matching both UUIDs and `actor_name` / `member_name` snapshots for historical events, and verified tombstone + hard deletion in a rolled-back SQL transaction. |
| **F-02** | Critical (Realtime / Offline-First) | SQL (`20261030120000_account_deletion.sql`) | `SupabaseFriendRemoteDataSource` listens to Postgres Changes on `friendships` and `user_blocks` with column equality filters (`addressee_id`, `requester_id`, `blocker_id`). Direct `DELETE` WAL records carry only the primary key (`REPLICA IDENTITY DEFAULT`) and are not matched by RLS-filtered Postgres Changes subscriptions, leaving the deleted user in connected peers' local `friends` / `friend_requests` caches until restart. | Updated `delete_account` to emit `UPDATE` transitions (`user_blocks.unblocked_at = now()`, `friendships.status = 'declined', responded_at = now()`) immediately before hard-deleting the rows, matching the pattern established in `20261025120000_user_relationships.sql`. |
| **F-03** | Medium (Security / ADR Alignment) | SQL & ADR 0036 | ADR 0036 specified a 15-minute freshness window for the reauthentication code, whereas `delete_account` initially checked `interval '1 hour'`. | Tightened both `auth.users.reauthentication_sent_at` and `auth.one_time_tokens.created_at` checks in `delete_account` to `now() - interval '15 minutes'` and verified `MC023` rejection for a 16-minute-old token. |
| **F-04** | High (Test Compilation) | `feature:profile:impl` & `shared` tests | Test fakes in `ProfileThemeViewModelTest.kt`, `ProfileAccountDeletionViewModelTest.kt`, and `AppViewModelTest.kt` used outdated repository/use-case signatures (`ObserveCurrentUserProfileUseCase(profileRepository)` instead of `UserRepository`, `SignOutUseCase(sessionRepository)` without `PushRegistrationRepository`, and `InAppNotificationCenter.notifications` instead of `observeNotifications()`). | Updated all test fakes across `ProfileThemeViewModelTest.kt`, `ProfileAccountDeletionViewModelTest.kt`, and `AppViewModelTest.kt` to match the exact domain interfaces. |
| **F-05** | Low (UI / Accessibility) | `ProfileDeleteAccountSheet.kt` | Email and OTP fields in `ProfileDeleteAccountSheetContent` lacked autofill `ContentType` (`EmailAddress`, `SmsOtpCode`) and focus traversal (`FocusDirection.Down`) on `ImeAction.Next`. | Added `LocalFocusManager`, `ContentType.EmailAddress`, `ContentType.SmsOtpCode`, `onKeyboardAction = { focusManager.moveFocus(FocusDirection.Down) }`, and guarded `ImeAction.Done` with `if (canSubmit) onSubmit() else keyboard?.hide()`. |
| **F-06** | Low (Test Coverage) | `core:data` tests | `ProfileErrorMapper.toAccountDeletionError()` lacked dedicated unit test coverage in `core:data`. | Extracted `RemoteFailure.toAccountDeletionError()` and added `ProfileErrorMapperTest.kt` covering `MC022`, `MC023`, unknown domain codes, `SessionExpired`, `Network`, and unexpected throwables. |
