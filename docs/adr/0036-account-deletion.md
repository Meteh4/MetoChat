<!--suppress SpellCheckingInspection -->
# ADR 0036: Account deletion (right to be forgotten) — `delete_account` RPC orchestrator, PII-free sync tombstones, and email/OTP verification

- **Status:** Accepted — **partially invalidated by INC-002 (2026-11-09); see the correction notice below**
- **Date:** 2026-10-21

> **Correction notice — 2026-11-09 (INC-002).** This ADR's Context §2 correctly identifies that
> `storage.protect_delete()` blocks direct SQL deletion and that cascades alone would orphan objects.
> Its Decision then bypasses that guard with `set_config('storage.allow_delete_query', 'true', true)`
> and treats the resulting `DELETE FROM storage.objects` as erasure. **That premise is wrong.**
> Supabase documents that deleting catalog rows by SQL does *not* remove the object from the bucket;
> it orphans it (<https://supabase.com/docs/guides/storage/management/delete-objects>). The guard was
> protecting against exactly this outcome.
>
> Consequently the Option C comparison row claiming **"Full compliance: … and Storage objects"** under
> GDPR Art. 17 / KVKK is **not substantiated**: relational rows are erased, physical media is not.
> The account-deletion flow still satisfies the store-policy requirement to delete the account record
> rather than deactivate it, and the relational erasure is real. Only the Storage erasure claim fails.
>
> This notice does not silently rewrite the historical acceptance above. SR-21 remains unmet; the
> durable fix is P06-036…P06-042, interim containment is proposed in ADR 0081 (P00-097, undecided),
> and user-facing wording was corrected under P09-079. Evidence:
> `docs/security/incidents.md#inc-002-erasure-deletes-catalog-rows-not-physical-bytes`.

## Context

MetoChat had no path for a signed-in user to delete their account. While `public.profiles` and
several child tables declared `on delete cascade` foreign keys from `auth.users`, a user-initiated
right-to-erasure flow was missing across the database, network/data/domain layers, and Profile tab:

1. **Privacy & Data Protection (`engineering-privacy-engineer`):** Under GDPR Article 17 ("Right to
   erasure / right to be forgotten") and KVKK Article 7, a user must be able to withdraw consent and
   have their personal data — identity, profile details, messages, voice recordings, photos, videos,
   documents, location pins, sticker backups, social graph, push tokens, and reports — permanently
   erased without undue delay, both on the server and on synced devices.
2. **Security & Compliance (`security-compliance-auditor`):** Account deletion is irreversible and
   high-impact. A stolen unlocked device or accidental tap must not destroy an account without
   fresh proof of possession of the account's primary identity factor (verified email + one-time
   reauthentication code), enforced server-side inside the same atomic transaction that performs the
   deletion. Furthermore, Supabase Storage (`storage.objects`) has no foreign key to `auth.users`
   and is guarded by the `storage.protect_delete()` trigger (`SQLSTATE 42501`), so relying on
   relational cascades alone would leave every uploaded avatar, custom sticker, and chat attachment
   orphaned in object storage.
3. **App Store & Play Store Policy (`marketing-app-store-optimizer`):** Apple App Store Review
   Guideline §5.1.1(v) and Google Play's Data Safety Account Deletion policy require an easily
   discoverable in-app account deletion flow inside Account/Profile settings that permanently
   deletes the account record (rather than merely deactivating or freezing it), works for both
   email/password and OAuth (Google/Apple) accounts, and clearly explains what data is removed.

## Decisions

### 1. Tombstone vs. anonymization vs. hard erasure

We evaluated three architectural models for how a deleted user's identity and messages behave in
existing conversations:

| Criterion | Option A: Profile anonymization (`"Deleted User"` row in `profiles`) | Option B: In-place message row tombstones (`messages.deleted_at = now()`) | Option C (Chosen): Hard relational + Storage erasure with PII-free sync tombstones (`message_tombstones`) |
| --- | --- | --- | --- |
| **GDPR Art. 17 / KVKK erasure** | **Fails:** Keeps message bodies, voice notes, photos, and GPS locations under a pseudonymous `sender_id`. Pseudonymization is not erasure (GDPR Recital 26). | **Partial:** Blanks `body`, but retains per-message timestamps, conversation correlation, and requires keeping a `sender_id` target. | **Full compliance:** Removes `auth.users`, `profiles`, `messages`, `message_attachments`, `polls`, `reactions`, `stars`, `user_reports`, and Storage objects. |
| **Schema invariant (`profiles.id -> auth.users.id`)** | **Breaks ADR 0001:** Requires dropping `profiles_id_fkey` (`references auth.users on delete cascade`) and filtering ghost rows out of `search_users`, `friendships`, and RLS policies. | **Breaks FK:** `messages.sender_id` is `not null references public.profiles(id) on delete cascade`; rows cannot survive when `profiles` is deleted. | **Preserves all FKs:** `profiles.id` remains 1:1 with `auth.users.id`; `messages.sender_id` remains `not null`. |
| **Direct (`1:1`) conversations** | Leaves dead 1:1 threads in the peer's chat list pointing to a ghost profile. | Leaves 1:1 threads full of `"This message was deleted"` bubbles with no living peer. | Deletes the `direct` conversation and all its `chat-media` objects after signaling the peer; the peer's client automatically evicts the conversation and its local cache. |
| **Group (`group`) conversations & offline-first Room caches** | Keeps old messages attributed to `"Deleted User"`. | Leaves potentially hundreds of `"This message was deleted"` gray bubbles in the group timeline. | Hard-deletes the user's messages (and membership system events naming the user) and writes only opaque `(message_id, conversation_id, deleted_at)` rows to `public.message_tombstones` so `get_message_changes()` deterministically evicts cached rows from peers' local SQLite databases. |

**Why `public.message_tombstones` is required for offline-first clients:**
In `OfflineFirstMessageRepository`, `KeysetPager` uses `keepItemsAheadOfFirstPage = true` (so a
user's own newly confirmed messages are not dropped during a concurrent refresh) and
`revalidateStoredPages = false` (relying on `get_message_changes` after every refresh to update or
remove older cached messages). If a message in a surviving group conversation were hard-deleted from
`public.messages` without recording its `message_id` for `get_message_changes`, a group member's
device that had already cached that message in Room would never learn of its removal if the message
sat ahead of the new first page or on page 2+.

`public.message_tombstones (message_id uuid primary key, conversation_id uuid not null references public.conversations(id) on delete cascade, deleted_at timestamptz not null default now())`
stores **zero PII** — no `sender_id`, no `user_id`, no text, no media path — only the opaque message
UUID, the surviving group's conversation UUID (with `on delete cascade` when the group itself is
eventually deleted), and the deletion timestamp. `get_message_changes` unions `message_hidden` with
`message_tombstones` into `removed_ids`, which `OfflineFirstMessageRepository.applyChanges` passes
directly to `MessageDao.delete(ids)`.

### 2. Single-transaction `security definer` orchestrator (`public.delete_account`)

`public.delete_account(p_email text, p_code text)` (`security definer`, `set search_path = ''`)
executes the entire verification and erasure pipeline atomically:

1. **Authentication & row lock:** Reads `auth.uid()` (`MC401` `not_authenticated` if null) and
   locks the caller's row in `auth.users` (`for update`).
2. **Email & reauthentication OTP verification:**
   - Compares `lower(btrim(p_email))` against the locked `auth.users.email`. A blank or mismatched
     email raises `MC022` (`account_deletion_email_mismatch`).
   - Validates that `p_code` (whitespace-stripped) is 6–10 ASCII digits (`OtpCodeValidator` bounds)
     and computes GoTrue's SHA-224 token digest:
     `encode(extensions.digest(convert_to(lower(email) || code, 'UTF8'), 'sha224'), 'hex')`.
   - Verifies that the digest matches either `auth.users.reauthentication_token` (with
     `reauthentication_sent_at >= now() - interval '15 minutes'`) or a live row in
     `auth.one_time_tokens` (`token_type = 'reauthentication_token'`,
     `created_at >= now() - interval '15 minutes'`). Any mismatch or expiry raises `MC023`
     (`account_deletion_invalid_code`).
3. **Conversation participation & group admin succession:**
   - Locks every conversation the user participates in (`order by c.id for update`).
   - **Direct conversations (`kind = 'direct'`) and single-member group conversations:** Signals
     any peer via `signal_conversation_participants` and `broadcast_signal('conversation:' || id, 'messages_changed', ...)`
     while participant rows still exist, and schedules the conversation for full deletion.
   - **Surviving group conversations (`kind = 'group'` with at least one other member):**
     - Deletes the caller's `conversation_participants` row (firing
       `conversation_participants_after_delete` to notify remaining members' inboxes).
     - If no remaining member has `role = 'admin'`, promotes the earliest-joined remaining member
       (`order by joined_at asc, user_id asc limit 1`) to `role = 'admin'` — matching
       `leave_group_conversation` (ADR 0018).
     - If `conversations.group_photo_path` was uploaded under the caller's folder
       (`(storage.foldername(group_photo_path))[2] = me::text`), resets `group_photo_path = null` so
       the group falls back cleanly to its default avatar instead of pointing to a deleted object.
     - Intentionally does **not** insert a `"member_left"` system message (which would embed the
       deleted user's display name in the group timeline after erasure).
4. **Storage cleanup (`avatars`, `sticker-library`, `chat-media`):**
   - Sets `perform set_config('storage.allow_delete_query', 'true', true);` for the current
     transaction so Supabase Storage's `storage.protect_delete()` trigger permits the cleanup.
   - Deletes all rows in `storage.objects` belonging to the user in `avatars` and `sticker-library`
     (`owner = me`, `owner_id = me::text`, or `(storage.foldername(name))[1] = me::text`).
   - Deletes all rows in `storage.objects` in `chat-media` uploaded by the user
     (`owner = me`, `owner_id = me::text`, `(storage.foldername(name))[2] = me::text`, or referenced
     by `message_attachments` of the user's messages), plus all objects under conversations being
     deleted in full (`(storage.foldername(name))[1] = any(deleted_conversation_ids)`).
5. **Messages, reply quotes, reactions, polls, stars & sync tombstones:**
   - Records `public.message_tombstones` for all messages in surviving conversations that are sent
     by `me` or are `kind = 'system'` membership events referencing `me` (matched via
     `public.is_system_event_for_user` against both `actor_id` / `member_id` UUIDs written by
     `public.insert_group_membership_event` and `actor_name` / `member_name` snapshots for
     historical events).
   - Updates surviving messages that quoted any of those messages (`reply_to_id = null, updated_at = now()`)
     so cached reply previews are scrubbed on peer devices.
   - Bumps `updated_at = now()` on surviving messages where `me` had a reaction or poll vote, then
     deletes `me`'s rows from `message_reactions`, `message_poll_votes`, `message_stars`, and
     `message_hidden`.
   - Hard-deletes `me`'s messages (and `kind = 'system'` membership events referencing `me`) and
     deletes all conversations in `v_deleted_conversations`.
   - Recalculates `last_message_at` on surviving affected conversations and broadcasts
     `messages_changed` and `conversations_changed`.
6. **Device tokens, reports, social graph, profile, and auth record:**
   - Updates active `public.user_blocks` (`unblocked_at = now()`) and `public.friendships`
     (`status = 'declined', responded_at = now()`) before deleting them so connected peers'
     RLS-filtered Postgres Changes subscriptions (`friendshipChanges`, `blockChanges`) receive
     `UPDATE` events (`DELETE` WAL records carry only the primary key) and immediately evict the
     deleted user from local caches.
   - Explicitly deletes the caller's rows in `device_tokens`, `notification_preferences`,
     `sticker_pack_items`, `sticker_packs`, `user_reports` (`reporter_id = me or reported_id = me`),
     `user_blocks` (`blocker_id = me or blocked_id = me`), `friendships`
     (`requester_id = me or addressee_id = me`), `profiles`, and finally `auth.users` (which
     cascades `auth.identities`, `auth.sessions`, `auth.refresh_tokens`, `auth.mfa_factors`, and
     `auth.one_time_tokens`).

### 3. Reauthentication OTP delivery for all sign-in providers

Both email/password accounts and OAuth accounts (Google, Apple) have a confirmed email address in
`auth.users`. `SupabaseAuthRepository.sendReauthenticationCode()` calls Supabase Auth's
`auth.reauthenticate()` (`GET /auth/v1/reauthenticate`), which:

- Works identically regardless of whether the user signed in with a password or an OAuth provider;
- Enforces GoTrue's per-user 60-second frequency limit (`over_email_send_rate_limit`);
- Sends the `reauthentication` email template containing `{{ .Token }}` without mutating or
  rotating the client's current session token prior to deletion.

### 4. Two-step confirmation + email/OTP verification in Profile (`feature:profile:impl`)

1. **Entry point:** `ProfileSettingsGroup` (`ProfileSections.kt`) adds a destructive `"Delete account"`
   `MetoDisclosureRow` (`MetoIcons.Delete`, `isDestructive = true`) under the Account group.
2. **Stage 1 — Warning dialog (`DeleteAccountConfirmationDialog`):** A destructive
   `MetoAlertDialog` (ADR 0030) explains that the user's profile, messages, media, stickers, and
   friend connections will be permanently deleted and cannot be recovered. Tapping `"Send code"`
   calls `SendAccountDeletionCodeUseCase` and transitions to `ProfileSheet.DeleteAccount` (with a
   60-second resend cooldown). If GoTrue reports `EmailSendLimitReached` because a code was already
   sent within the last 60 seconds, the sheet still opens so the user can enter that code.
3. **Stage 2 — Verification sheet (`ProfileSheet.DeleteAccount` / `ProfileDeleteAccountSheet`):**
   A `MetoGlassModalBottomSheet` (blocking dismissal while deletion is in flight) presents:
   - An email confirmation field (`MetoTextField`) requiring the user to type their signed-in
     account's email address;
   - A numeric verification code field (`MetoTextField`, 6–10 digits) for the OTP sent to that
     email, plus a cooldown-aware `"Resend code"` action;
   - A destructive `"Delete account permanently"` `MetoPrimaryButton(isDestructive = true)`.
4. **Client teardown:** Once `DeleteAccountUseCase` succeeds on the server,
   `OfflineFirstProfileRepository.deleteAccount` invokes `sessionRepository.signOut()`, which clears
   the local session token, transitions `AppViewModel` to `RootState.Auth`, and triggers
   `SessionLocalDataOwner` to wipe all Room tables, outbox files, cached sticker files, and
   downloaded media files on the device.

### 5. Two separate statements: what the account service deletes, and what it cannot

These are deliberately two statements, not one sentence with a qualifier. Merging them is how products end
up promising "your data is gone" while a screenshot sits in somebody else's camera roll — and P06-041 exists
because that promise is the one that gets tested in a support conversation rather than in a test suite.

**Statement 1 — what the account service deletes.** On a verified `delete_account` call the service removes
the account's server-side data, and the list below is read from the function body rather than from memory:
the profile row, its conversations that have no other participant, its messages in those conversations (and
PII-free tombstones where a group history must stay coherent), its `conversation_participants` rows,
`message_reactions` / `message_poll_votes` / `message_stars` / `message_hidden` rows it owns, its
`device_tokens` and `notification_preferences`, the `sticker_packs` and `sticker_pack_items` it owns, its
`dsar_export_jobs` rows, `user_reports`, `user_blocks` and `friendships` involving it, and finally the
`auth.users` row (whose session rows the platform removes with it). Protected objects owned by the
account are **not** deleted by SQL: they are marked `deletion_eligible` on the P06-002 registry and erased
through the Storage API by the P06-024 worker, which is the only process permitted to remove bytes. As of
2026-11-11 both attachment knobs are `false` and the worker is therefore gated, so an account deletion
today **queues and does not erase** — stated here because the difference matters to whoever answers a
deletion request, and because a documentation page that says "purges all Storage objects" would be false.

**Statement 2 — what it cannot delete, and never claims to.** Account deletion cannot reach anything that
already left our infrastructure:

- **Recipient copies.** A message the account sent exists on the recipient's device once delivered. Its
  plaintext was decrypted there, under keys this service never held. Deleting the account removes the
  server's copy and the object's bytes; it does not remove what another person already received.
- **Screenshots, saved files and re-exports.** A file the recipient saved, forwarded, printed, or captured
  is outside every API this service has.
- **Backups taken outside the platform's retention.** Nothing here can recall a copy made by a third party
  from data that was legitimately served to them at the time.
- **The account's own downloaded export.** A DSAR package already delivered is a copy; deleting the account
  removes the export's server-side object, not the file the user already has.

This is a property of end-to-end encryption rather than a shortcoming of the deletion path: the service
never held the plaintext, so it cannot withdraw it from places it was never able to read.

> **Correction (ADR 0087, 2026-12-27):** the sentence above is historical. End-to-end encryption
> was removed; the service stores message content in plaintext, so it *can* read its own copies
> and delete them, but it still cannot withdraw copies that already left the server (recipient
> devices, exports, screenshots). The bound stated below is unchanged; only its justification
> is now reach, not unreadability. What the service
can promise is bounded and checkable — the server-side deletion above, through the registry and the worker
— and the product must not imply more. Recipients' *server-side* copies in shared conversations are a
different question with its own policy (P06-037); they are not part of this statement.

### 6. Another participant's copy: what the mechanism protects, and the one declared exception

Account deletion is not the only claim on an object. A message the account sent may still sit in a surviving
conversation, and the bytes behind it are the same bytes the surviving participants can still fetch. The
policy below is stated because P06-037 asks what happens in that case; it is short because the mechanism
already implements most of it, and the honest part is saying where it does not.

**Rule 1 — an object with a surviving reference is never queued.** Erasure is per object identity, and both
marking paths require **zero** references: `mark_attachment_deletion_candidates` refuses a referenced row, and
`delete_account`'s final transition marks only this account's *unreferenced* registry rows. The registry row has
no foreign key to `profiles`, so it outlives its owner and stays visible as the identity of an object the
account no longer uses. Consequence: if another participant's retained history still references an object, the
deleting account cannot take it away, and no accidental destruction is possible through this path. The
mechanism is a guard rather than a proven route today — measured 2026-11-11, **zero** objects carry more than
one reference — which is exactly why it is worth stating before it becomes load-bearing.

**Rule 2 — shared history is replaced, not silently emptied.** A message the account sent in a group is
hard-erased and recorded as a PII-free tombstone, so every surviving participant sees the same coherent history
rather than a hole. That is the explicit policy that removes the content from server-side history for everyone,
and it is different from the object rule above: the tombstone removes the reference, which is what then allows
the object to become eligible. The recipient's *local* copy is governed by §5 Statement 2 and is untouched.

**Rule 3 — the declared exception: the group photo leaves with its uploader.** When the account owned a group
conversation's photo, `delete_account` clears `group_photo_path` for that conversation, which drops the
conversation's reference and lets the object become eligible like any other unreferenced row. This is a
deliberate policy and not an accident of the implementation: the photo is the uploader's content, and erasure is
the uploader's right; the cost is that the other members watch the photo disappear from a group they still
belong to. What is **missing** is a notice — no system event tells the group why the photo vanished, so from the
members' side it *is* still an unexplained deletion. That gap is recorded as the next product step (a
system-event string in all 12 locales, the same class of work as §5's in-app copy) rather than quietly fixed
here. If a future decision is that the group keeps the photo instead, that inversion must delete this rule
first: it cannot be changed by loosening the reference guard, only by transferring ownership explicitly.

**Rule 4 — nothing unaccounted for is erased at all.** Objects with no registry row are left in place by
account deletion, on purpose; they are P06-035's inventory, counted and visible, not silent casualties. The
direction of every failure here is retention with a record, never destruction without one.

## Alternatives considered

- **Asking for a password instead of an email OTP** — rejected: users who signed in with Google or
  Apple OAuth do not have a password in `auth.users`, so a password prompt would lock OAuth users
  out of deleting their account (violating Apple App Store §5.1.1(v)). An email reauthentication OTP
  works uniformly across every auth provider.
- **Calling `auth.verifyEmailOtp` on the client before calling `delete_account` without `p_code`** —
  rejected: verifying the OTP in a separate client HTTP call before the RPC would leave `delete_account`
  callable by any active JWT without proof of reauthentication at the database boundary, and would
  churn the client session right before deletion. Verifying `p_email` and `p_code` inside
  `public.delete_account` while holding `for update` on `auth.users` makes reauthentication and
  erasure atomic.
- **Deleting Storage objects from the client before calling the RPC** — rejected: if the user typed
  an invalid or expired OTP code, client-first Storage deletion would destroy the user's media
  before the OTP check failed.

## Consequences

- Migration `20261030120000_account_deletion.sql` creates `public.message_tombstones`, updates
  `public.get_message_changes`, and adds `public.delete_account(text, text)`.
- `RemoteErrorCodes` gains `MC022` (`ACCOUNT_DELETION_EMAIL_MISMATCH`) and `MC023`
  (`ACCOUNT_DELETION_INVALID_CODE`).
- `core:model` gains `AccountDeletionError`; `core:domain` gains `SendAccountDeletionCodeUseCase`
  and `DeleteAccountUseCase`.
- `feature:profile:impl` gains the two-stage confirmation dialog and email/OTP verification glass
  sheet (`ProfileDeleteAccountSheet`), covered by unit tests in `ProfileViewModelTest`.
