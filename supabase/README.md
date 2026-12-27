<!--suppress SpellCheckingInspection -->
# Supabase backend

MetoChat uses Supabase for its whole backend: authentication, database, RPCs and Realtime. Everything here is versioned;
changing the schema through the dashboard is forbidden (see `PROJECT_RULES.md` §8.3).

> **Current state — plaintext messaging (ADR 0087, 2026-12-27).** There is no end-to-end
> encryption: `20270119120000_plaintext_messaging.sql` removed the sealed/MLS server surface, so
> message content and attachment files are stored as the client sent them and the server can read
> them. Sections below that describe sealed rows, the MLS device directory or ciphertext-only
> writes describe the schema **before** that migration and are kept as the historical/operator
> record of it; they do not describe the current schema. Applied migrations are never edited.

```
supabase/
├── config.toml                # Auth settings (redirect URLs, OTP length, password policy, providers)
├── templates/                 # Email templates (verification + password reset codes)
├── migrations/                # SQL migrations, applied in file-name order
└── functions/                 # Edge Functions (send-push, for push notifications)
```

## 1. Connect the app

1. Create a project at <https://supabase.com/dashboard>.
2. Copy `local.properties.example` to `local.properties` in the repository root and fill in:
   - `SUPABASE_URL`: Project Settings > API > Project URL
   - `SUPABASE_PUBLISHABLE_KEY`: Project Settings > API Keys > **publishable** (or legacy `anon`) key
3. Rebuild. Without these values the app still starts, but every auth request fails with a network error.

> **Migrations before functions.** Every Edge Function reads tables the migrations create
> (`export-user-data` reads `device_sessions` and `user_presence`, ADR 0038 & ADR 0039). Deploying a
> function first makes that flow fail with "table does not exist" until the migration lands — a DSAR
> export is a legal obligation, so run `supabase db push` first, then `supabase functions deploy`.

> **Never** use the `service_role` / secret key in the app. It bypasses Row Level Security.

## 2. Apply the configuration

With the [Supabase CLI](https://supabase.com/docs/guides/cli):

```bash
supabase login
supabase link --project-ref <your-project-ref>
supabase db push        # applies supabase/migrations (run it again after pulling new migrations)
supabase config push    # applies the auth settings from config.toml
```

Run these from the repository root (the folder that contains `supabase/`). `db push` compares the files in
`supabase/migrations` with the history table `supabase_migrations.schema_migrations` of the linked project and
applies only the missing ones, in file-name order. Check first with `supabase migration list` and
`supabase db push --dry-run`.

> **Migration applied by hand earlier?** If you ran a migration in the SQL Editor — or unbundled it with
> `supabase db pull`, which writes a `…_remote_schema.sql` baseline and records that instead — the history
> table has no row for the file, and `db push` fails with "already exists" (`42P07`). `db push` trusts the
> history table, never the schema, so this is the expected error rather than a duplicate run. Confirm the
> objects are actually there before repairing (a table existing does not mean its functions, trigger and
> policies do), then record it: `supabase migration repair --status applied 20261031120000`. After that
> `supabase migration list` shows a Remote value for it and the next push skips it.

> **`config push` overwrites the dashboard.** It replaces the project's auth settings with `config.toml`, where
> Google and Apple are `enabled = false`. If you configured providers in the dashboard, do not run it (or set the
> providers up in `config.toml` first).

If you prefer the dashboard, apply the same values by hand:

| Setting | Where | Value |
| --- | --- | --- |
| Site URL | Authentication > URL Configuration | `metochat://auth-callback` |
| Redirect URLs | Authentication > URL Configuration | `metochat://auth-callback`, `http://localhost:*`, `http://localhost:*/**` |
| Email provider | Authentication > Sign In / Providers > Email | Enabled, **Confirm email** on |
| Password policy | Authentication > Sign In / Providers > Email | Minimum 8, letters and digits |
| Email OTP length | Authentication > Sign In / Providers > Email | 6 (the app accepts 6 to 10 digits) |
| "Confirm signup" template | Authentication > Emails | Must contain `{{ .Token }}` (see `templates/confirmation.html`) |
| "Reset password" template | Authentication > Emails | Must contain `{{ .Token }}` (see `templates/recovery.html`) |
| "Reauthentication" template | Authentication > Emails | Must contain `{{ .Token }}` (see `templates/reauthentication.html`, used by account deletion — ADR 0036) |

The app verifies **codes**, not magic links: if a template only contains `{{ .ConfirmationURL }}`,
users receive a link the app cannot complete. Always include `{{ .Token }}`.

> **Custom SMTP is required to edit templates on new free-tier projects.** Since 3 June 2026, free-tier
> projects created after that date that send through Supabase's default email provider cannot modify
> auth email templates; the default (link-only) templates are used as-is. Configure custom SMTP first
> (see below), then the templates become editable. Projects created before that date and paid plans
> are not affected.

For real users, configure a custom SMTP server (Authentication > Emails > SMTP Settings);
the built-in sender is heavily rate-limited, only delivers to members of your Supabase organization,
and meant for testing only. Example with [Resend](https://resend.com):

| Field | Value |
| --- | --- |
| Host | `smtp.resend.com` |
| Port | `465` |
| Username | `resend` |
| Password | A Resend API key |
| Sender email | An address on a domain verified in Resend |
| Sender name | `MetoChat` |

After saving, raise the email limit under Authentication > Rate Limits and paste the templates.

**Free option without a domain: Gmail SMTP.** Requires 2-Step Verification on the Google account and an
[App Password](https://support.google.com/accounts/answer/185833) (never the normal account password).

| Field | Value |
| --- | --- |
| Host | `smtp.gmail.com` |
| Port | `587` (465 often fails for personal Gmail accounts) |
| Username | Your Gmail address |
| Password | The 16-character App Password |
| Sender email | The same Gmail address |
| Sender name | `MetoChat` |

Gmail has a daily sending limit and is fine for development and small tests, not for production.
The App Password only goes into the Supabase dashboard, never into the app or this repository.

**Development without email:** turning off *Confirm email* (Authentication > Sign In / Providers > Email)
lets sign-up return a session immediately; the app handles this and opens the main screen. Password reset
and email verification still need working email delivery.

## 3. Google and Apple sign-in

The app uses the **native** sign-in UI of each platform and exchanges the returned ID token for a
Supabase session (`id_token` grant, with a hashed nonce). The browser OAuth flow (PKCE) is only a
fallback where no native option exists or a native provider is not configured:

| Platform | Google | Apple |
| --- | --- | --- |
| Android | Native (Credential Manager bottom sheet) | Browser (Custom Tabs), Apple has no Android SDK |
| iOS | Native (GoogleSignIn SDK) | Native (Sign in with Apple sheet) |
| Desktop | System browser, redirect to `http://localhost:<port>` | Same |

Every native provider is optional: with an empty client ID the app silently uses the browser flow.

### 3.1 Google (free)

Google Cloud Console > **Google Auth Platform** (APIs & Services > OAuth consent screen):
configure the app name and support email. With only the default scopes (`openid`, `email`,
`profile`) no verification is needed; click **Publish app**, otherwise only listed test users can sign in.

Then create three OAuth clients under **Clients** (APIs & Services > Credentials):

1. **Web application**: authorized redirect URI `https://<project-ref>.supabase.co/auth/v1/callback`.
   Used by Supabase for the browser flow *and* as the audience of Android ID tokens.
   Put its ID into `local.properties` as `GOOGLE_WEB_CLIENT_ID`.
2. **Android**: package name `com.metoly.metochat` and the **SHA-1** of your signing key. For the debug key:
   `keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android`
   (or `./gradlew :androidApp:signingReport`). Add the release / Play App Signing SHA-1 later as well.
   This client is not referenced in code; Google uses it to verify the app that asks for a token.
3. **iOS**: the exact iOS app bundle ID, `com.metoly.metochat` (the default
   `METO_IOS_BUNDLE_ID`, independent of the signing `TEAM_ID`). Only override this in
   `Local.xcconfig` if intentionally using a different registered App ID. Copy
   `iosApp/Configuration/Local.xcconfig.example` to `Local.xcconfig` and set
   `GOOGLE_IOS_CLIENT_ID_PREFIX` to the part of the client ID before `.apps.googleusercontent.com`.
   This also registers the reversed client ID URL scheme in Info.plist.

Supabase > Authentication > Sign In / Providers > **Google**:
- enable, paste the **Web** client ID and secret,
- **Client IDs** (authorized client IDs): `<web client id>,<ios client id>`. Native tokens are rejected
  with *Unacceptable audience* if their client ID is missing here,
- leave **Skip nonce checks** off (the app always sends a nonce).

### 3.2 Apple (requires the paid Apple Developer Program)

Apple does not offer Sign in with Apple to free / personal teams, neither natively nor on the web.
Until a paid membership is available, keep the provider disabled; the button then reports
"This sign-in method is not available right now."

With a membership:
1. Certificates, Identifiers & Profiles > Identifiers > the app's **exact bundle ID**: enable
   **Sign in with Apple** for the same paid team used to sign the app. The native auth log's
   `AKClientBundleID` is the bundle ID actually requesting authorization. For example,
   `com.metoly.metochat.MetoChatVWF4AZ4734` is **not** the registered
   `com.metoly.metochat`. The default is now exactly `com.metoly.metochat`; `TEAM_ID` selects
   the signing team, not part of the App ID. If an older build used a suffixed identifier, the
   corrected build is a separate installation, with a different native token audience and APNs
   topic. Provision `com.metoly.metochat` and its Share/Widget extension IDs for this team.
2. In `Local.xcconfig` set `TEAM_ID`, `METO_NATIVE_APPLE_SIGN_IN=YES` and
   `METO_APPLE_CAPABILITIES=YES` (Debug uses `Configuration/MetoChat.entitlements`; Release uses
   `MetoChatProduction.entitlements`). Both flags must be YES for the native sheet. Enable the
   capability on the exact App ID in the portal and refresh the provisioning profile; a local
   entitlement file alone does not grant authorization.
3. For the browser flow on Android / desktop: create a **Services ID** with return URL
   `https://<project-ref>.supabase.co/auth/v1/callback`, a Sign in with Apple **key**, and generate the
   client secret (JWT) as described in the [Supabase Apple guide](https://supabase.com/docs/guides/auth/social-login/auth-apple).
   The secret expires every 6 months; set a reminder to rotate it.
4. Supabase > Authentication > Sign In / Providers > **Apple**: enable; **Client IDs**:
   `<services id>,com.metoly.metochat` (the **built** bundle ID is the audience of native iOS tokens);
   secret from step 3. Supabase is reached only **after** Apple returns a credential. A native
   `AKAuthenticationError -7003` with `ASAuthorizationError 1001` at the Apple sheet is not fixed by
   changing Supabase provider settings: first compare the built bundle ID, paid signing team,
   portal App ID/capability, embedded profile and signed entitlements. Apple DTS notes this pair
   can also reflect a propagation delay after enabling the capability or regenerating a profile.
   A `1001` callback is not proof that the person intentionally cancelled.

On the Mac, inspect the **installed build**, not just the source `.entitlements` file:

```bash
xcodebuild -project iosApp/iosApp.xcodeproj -target iosApp -configuration Debug -showBuildSettings \
  | grep -E ' (DEVELOPMENT_TEAM|PRODUCT_BUNDLE_IDENTIFIER|CODE_SIGN_ENTITLEMENTS) = '
codesign -d --entitlements :- /path/to/MetoChat.app
# On a provisioned device build (not a Simulator build):
security cms -D -i /path/to/MetoChat.app/embedded.mobileprovision \
  | plutil -extract Entitlements xml1 -o - -
```

The bundle ID must match the explicit Apple Developer App ID; both the signed app **and** its
provisioning profile must include `com.apple.developer.applesignin = [Default]`. Refresh the profile
and rebuild after changing portal capabilities. A Simulator does not supply a device provisioning
profile and cannot establish whether the Apple service accepts that App ID on a signed device.
Do not enter an Apple ID password into the app, this repository or a support chat.

Apple shares the user's name only on the first authorization; the app stores it in
`user_metadata.display_name` immediately.

If a provider is not enabled in Supabase, the app shows "This sign-in method is not available right now."

## 4. Schema

| Table | Purpose | RLS |
| --- | --- | --- |
| `profiles` | Public profile per user (`username`, `display_name`, `avatar_url`, and since `20261019120000_profile_details.sql` `first_name` 2–32, `last_name` ≤32, `bio` ≤140). Created by the `on_auth_user_created` trigger from the sign-up metadata (`display_name`, or `full_name` / `name` from OAuth), which also generates a unique `username` (`^[a-z0-9_]{3,20}$`). Once a user entered a first name, the `profiles_sync_display_name` trigger keeps `display_name` = `first_name last_name` (≤65), so every RPC keeps reading `display_name`. | Select: signed-in users. Update: own row only (the app edits names, username, bio and `avatar_url` through it; a taken username is refused by `profiles_username_key`). No client inserts/deletes. |
| `friendships` | One row per pair: `requester_id`, `addressee_id`, `status` (`pending` / `accepted` / `declined`). | Select: own rows only. No direct writes. |
| `conversations` | A chat (`kind` direct / group, `created_at`, `last_message_at`). | Select: participants only. No direct writes. |
| `conversation_participants` | Members of each conversation, with group role (`admin` / `member`), each member's read cursor `last_read_at` (every message up to it has been seen), that member's notification mute `muted_until` (`null` = not muted, far future = until switched back on), that member's pin `pinned_at` (`null` = not pinned; a pinned chat leads that member's list — ADR 0032) and that member's archive `archived_at` (`null` = not archived; an archived chat is in that member's Archive and not in their chat list — ADR 0033). | Select: members of your conversations. No direct writes. |
| `messages` | One row per message: `sender_id`, `client_id`, `kind` (`text`, `image`, `multi_image`, `video`, `audio`, `document`, `location`, `system`), `body` (text, event JSON, or optional media caption, up to 4000 characters), `latitude` / `longitude` / `location_label` for locations, server-authored `link_preview` / `link_preview_suppressed` for `text` URL cards ([ADR 0045](../docs/adr/0045-link-previews.md)), `created_at`. `(sender_id, client_id)` is unique, so a retried send is stored once. System membership events are written only by group RPCs and cannot be edited, replied to, reacted to, starred, deleted, or hidden through message actions. | Select: participants only. No direct writes. |
| `link_preview_cache` | Server-only SHA-256 cache of SSRF-validated `unfurl-link` results (`ready` 24h TTL, `empty` 1h TTL) read synchronously by `send_message` / `edit_message` and written by `unfurl-link`; expired rows and unreferenced thumbnails in the public `link-previews` Storage bucket (2 MiB raster limit) are swept opportunistically by `purge_expired_link_previews` ([ADR 0045](../docs/adr/0045-link-previews.md)). | `service_role` only; no direct client writes. |
| `link_unfurl_rate_limits` | Per-user fixed-window rate limiter (`consume_link_unfurl_quota`, 20 live outbound fetches/minute) protecting `unfurl-link` from abuse ([ADR 0045](../docs/adr/0045-link-previews.md)). | `service_role` only; no direct client access. |
| `message_attachments` | One row per file of a message, ordered by `position`: Storage path, MIME type and size (taken from Storage, not from the app), original file name, width / height, duration, video thumbnail path, voice waveform. | Select: participants only. No direct writes. |
| `message_mentions` | One row per member a message calls by name: `message_id`, `user_id`, primary key on the pair and an index on `(user_id, created_at)` for "what mentions me". Written by `send_message` only and also carried in `message_details.mentioned_user_ids` ([ADR 0040](../docs/adr/0040-group-mentions.md)). | Select: participants only. No direct writes. |
| `sticker_packs` | Account-owned pack names and timestamps, with deletion tombstones for offline conflict resolution. | Select/insert/update: own `user_id` only. |
| `sticker_pack_items` | Account-owned sticker metadata and private Storage path; deleted stickers remain as tombstones. | Select/insert/update: own `user_id`; composite foreign key keeps every item in the same user's pack. |
| `device_tokens` | Push registrations: one row per app installation (`platform` `android`/`ios`/`desktop`, `token` = Firebase Installation ID or APNs device token, `updated_at` refreshed by every registration). Unique on `(platform, token)`, so re-registering moves a device to the account that just signed in. | Select/insert/update/delete: own rows only (writes go through the RPCs below). |
| `notification_preferences` | One row per account: `messages_enabled`, `groups_enabled`, `friend_requests_enabled`, `mentions_enabled` (a mention still reaches the reader while the group is muted or its switch is off, [ADR 0040](../docs/adr/0040-group-mentions.md)) and `preview_enabled` (defaults, materialized on first read by `get_notification_preferences`). | Select/update: own row only (writes go through the RPC below). |
| `message_tombstones` | Minimal PII-free tombstone rows (`message_id`, `conversation_id`, `deleted_at`) written when hard-deleting a user's messages during account deletion so surviving group members' `get_message_changes` delta sync evicts those messages from Room (`20261030120000_account_deletion.sql`, [ADR 0036](../docs/adr/0036-account-deletion.md)). | Select: conversation participants only. No direct writes. |
| `dsar_export_jobs` | Asynchronous DSAR data export jobs per user (`pending` → `processing` → `ready` / `expired` / `failed`), delivery method (`in_app` / `email`), Storage path in private `dsar-exports`, size, and 24-hour `expires_at` (`20261031120000_dsar_data_export.sql`, [ADR 0037](../docs/adr/0037-dsar-data-export.md)). | Select: own `user_id` only. Mutated exclusively via RPCs and `export-user-data`. |
| `device_sessions` | Mirror of the account's GoTrue sessions for Profile › Security › Devices: one row per `auth_session_id` (unique), with the installation id the app keeps, a device name (null until the installation reports one — the app shows a localized neutral label, so no English noun is stored), `platform` (`android` / `ios` / `desktop` / `unknown`), OS and app versions, `created_at` (the sign-in time), `last_seen_at` (heartbeat) and the revocation tombstone (`revoked_at`, `revoked_reason`). Sessions that only exist in `auth.sessions` (pre-migration or browser OAuth) are backfilled on read (`20261101120000_device_sessions.sql`, [ADR 0038](../docs/adr/0038-device-sessions.md)). The RPCs write GoTrue's own `auth.sessions` / `auth.refresh_tokens` (what its logout and `RevokeTokenFamily` do); re-run the staging checks in the staging section of the ADR after a Supabase Auth upgrade. Closed rows older than 30 days are swept by the `purge_revoked_device_sessions` `pg_cron` job when the extension is available; on a project without `pg_cron` the migration says so with a notice and the owned sweep in `reconcile_device_sessions()` remains the only cleanup. | Select: own rows only. No client inserts/updates/deletes; every write goes through the RPCs below, which also re-check the caller's GoTrue session (`MC028`). |
| `user_presence` | Per-account presence state and audience setting (`visibility`: `everyone` / `friends` / `nobody`, `is_online`, `last_seen_at`, `lease_expires_at`, `updated_at`) isolated out of `profiles` (`20261102120000_last_seen_privacy.sql`, `20261103120000_presence_multidevice_and_reciprocity.sql`, [ADR 0039](../docs/adr/0039-last-seen-and-presence-privacy.md)). | Select: own row only. Mutated exclusively through `security definer` RPCs and triggers. |
| `user_presence_leases` | Per-client/per-session active leases (`(user_id, client_key)`, `auth_session_id`, `lease_expires_at`) so locking one device or revoking one session never drops another open device offline ([ADR 0039](../docs/adr/0039-last-seen-and-presence-privacy.md)). | No direct client grants; managed solely by `heartbeat_presence`, `disconnect_presence`, device-revocation triggers, and `reconcile_expired_user_presence`. |

Social-graph and chat writes go through `security definer` RPCs that enforce the rules atomically (no self-friendship, chats only between friends, one direct chat per pair). Sticker backups use authenticated table upserts protected by the RLS policies below:

> **Historical (superseded by `20270119120000_plaintext_messaging.sql`):** the next two
> paragraphs describe the write guard and location shape of the removed sealed/MLS design.

**Pre-release message write guard (historical):** `20261130120000_message_security_write_guard.sql` guards
UPDATEs of previously sealed rows against plaintext downgrades and refuses new plaintext content
in edits to legacy user rows inside enabled groups. Message identity and encryption markers are
immutable across UPDATEs, preventing direct-to-group row moves or retroactive sealing. It also locks
group INSERTs against the rollout
switch and rejects signed rows that carry cleartext location coordinates or link previews. Metadata
refresh, content-clearing deletes, quote scrubbing and server-authored membership events remain
possible. It does **not** make direct chats or disabled groups E2EE, protect Storage/attachments, or
replace the universal ciphertext-only release migration (ADR 0058). The migration has only been exercised with isolated PGlite fixtures; do not treat it as applied to a live project.

**Encrypted location shape (historical):** `20261201120000_encrypted_location_shape.sql` permits `location`
messages whose coordinates and label are only in the sealed envelope and requires public location
columns to be null for every encrypted row, including direct chats. Plaintext locations retain
mandatory coordinates. The atomic constraint change refuses to apply if existing sealed rows have
public coordinates: inspect them in staging and do not silently erase data. Isolated SQL and client
fixture tests are not a protocol/security review, nor evidence this migration is live.

| RPC | Used by |
| --- | --- |
| `send_friend_request(p_addressee_id)` | Add friend sheet. Returns `accepted` when the other user had already asked you. |
| `respond_to_friend_request(p_request_id, p_accept)` | Add friend sheet, incoming requests |
| `get_incoming_friend_requests(p_before_sent_at?, p_before_id?, p_limit = 50)` | Add friend sheet, keyset pagination (newest first) |
| `get_friends(p_after_sort_key?, p_after_id?, p_limit = 50)` | Create chat sheet, keyset pagination by `profile_sort_key(display_name, username)` |
| `create_direct_conversation(p_friend_id)` | Create chat sheet. Returns the existing chat if there already is one. |
| `get_my_group_conversations(p_conversation_id?, p_before_activity_at?, p_before_id?, p_limit = 50)` | Groups tab and group settings: group photo path, member roles, last message, unread count, participants (each with their `last_read_at` read cursor, for the per-member "Seen by" lists — [ADR 0046](../docs/adr/0046-group-member-read-receipts.md)), and `last_message_mentions_me` ([ADR 0040](../docs/adr/0040-group-mentions.md)). |
| `create_group_conversation(p_title, p_member_ids)` | Creates a group with the caller as administrator and server-persisted member-added events. |
| `rename_group_conversation(p_conversation_id, p_title)` | Renames a group; administrator only. |
| `set_group_photo(p_conversation_id, p_photo_path)` | Changes the private group photo; administrator only, and validates that the path belongs to an uploaded image in `chat-media`. |
| `add_group_members(p_conversation_id, p_member_ids)` | Adds accepted friends; administrator only, with server-persisted member-added events. |
| `set_group_member_role(p_conversation_id, p_member_id, p_role)` | Changes a member/admin role; administrator only, and the final administrator cannot be demoted. |
| `remove_group_member(p_conversation_id, p_member_id)` | Removes a regular member; records the membership event before changing membership. |
| `leave_group_conversation(p_conversation_id)` | Leaves a group; records the membership event before changing membership. |
| `get_my_conversations(p_conversation_id?, p_before_activity_at?, p_before_id?, p_before_pinned?, p_archived = false, p_limit = 50)` | Chats tab and its Archive (`p_archived = true`: the two lists are disjoint), and the chat header: peer, last message (with kind, attachment count, file name, duration), unread count (capped at 100), peer's read cursor, mute end, pin instant, archive instant, and whether that newest message calls the reader by name (`last_message_mentions_me`, the in-app banner's half of [ADR 0040](../docs/adr/0040-group-mentions.md)) |
| `send_message(p_conversation_id, p_client_id, p_kind, p_body?, p_attachments = '[]', p_location?, p_reply_to_id?, p_mentions = '[]', p_suppress_link_preview = false)` | Chat screen and location picker. Idempotent per client id. Verifies that every attachment was uploaded into the message's own folder. `p_mentions` carries a group text message's member ids ([ADR 0040](../docs/adr/0040-group-mentions.md)). For `text` messages with a URL, attaches fresh `link_preview_cache` metadata synchronously or dispatches `unfurl-link` asynchronously unless `p_suppress_link_preview` is `true` ([ADR 0045](../docs/adr/0045-link-previews.md)). |
| `forward_message(p_source_message_id, p_target_conversation_id, p_client_id)` | Forward sheet, for a message that carries no file (text, location, poll, bundled sticker): it copies the stored row and returns it as `setof message_details`, so the copy is written exactly the way `send_message` writes one and the message triggers run for it. Idempotent per client id, and it refuses a tombstone, a membership event or a message with attachments (`MC010`) — a forward of a file is a client upload through `send_message` instead (ADR 0005 §8). |
| `get_messages(p_conversation_id, p_before_created_at?, p_before_id?, p_limit = 50)` | Chat screen, keyset pagination (newest first) |
| `search_messages(p_conversation_id, p_query, p_before_created_at?, p_before_id?, p_limit = 30)` | Chat search bar: the messages of one conversation whose text, media caption, or unfurled `link_preview` metadata (`title`, `description`, `site_name`, `domain` — [ADR 0045](../docs/adr/0045-link-previews.md)) contains `p_query`, newest first, with the same visibility rules and the same keyset as `get_messages` (R-PAGE-8) |
| `mark_conversation_read(p_conversation_id, p_last_message_id)` | Chat screen, while visible. Never moves the cursor back. |
| `register_device_token(p_platform, p_token)` | Notification settings and startup: registers (or moves) this installation's push target for the signed-in account. `MC020` when the platform or the token is malformed. |
| `unregister_device_token(p_token)` | Sign-out, a revoked permission, or a target the platform retired. Unknown tokens are ignored. |
| `get_notification_preferences()` | Notification settings. Materializes the default row on first read. |
| `set_notification_preferences(p_messages_enabled, p_groups_enabled, p_friend_requests_enabled, p_preview_enabled, p_mentions_enabled)` | Notification settings. Returns the stored row. |
| `set_conversation_muted(p_conversation_id, p_muted_until)` | Chat menu ("Mute notifications"): `null` switches a conversation's notifications back on. |
| `set_conversation_pinned(p_conversation_id, p_pinned)` | Chat list ("Pin chat" / "Unpin chat"): pins the chat for this participant only, so it leads the list; `false` unpins it ([ADR 0032](../docs/adr/0032-conversation-pinning.md)). |
| `set_conversation_archived(p_conversation_id, p_archived)` | Chat list ("Archive chat" / "Unarchive chat"): moves the chat to this participant's Archive, keeping the first archive instant; `false` brings it back to the chat list. A new message does not unarchive it ([ADR 0033](../docs/adr/0033-conversation-archive.md)). |
| `delete_account(p_email, p_code)` | Profile ("Delete account"): verifies the signed-in user's email (`MC022`) and fresh `auth.reauthenticate()` one-time code (`MC023`), marks the account's unreferenced registry rows `deletion_eligible` so the P06-024 worker can erase them through the Storage API (`avatars`, `sticker-library`, `dsar-exports`, `chat-media`) — it deletes no catalog row and, with the worker knobs closed, **erases nothing today**; the limits of what deletion can reach are stated separately in [ADR 0036 §5](../docs/adr/0036-account-deletion.md) — deletes 1:1 conversations, exits groups (recording `message_tombstones` for hard-erased messages and transferring admin if needed), and deletes `auth.users` ([ADR 0036](../docs/adr/0036-account-deletion.md)). |
| `get_latest_data_export_job()` | Profile ("Export your data"): reconciles expired/stale export jobs and returns the user's latest DSAR export job plus `next_allowed_request_at` ([ADR 0037](../docs/adr/0037-dsar-data-export.md)). |
| `request_data_export(p_delivery_method)` | Profile ("Export your data"): enqueues an asynchronous DSAR data export (`in_app` or `email`), enforcing a single-active-job guard (`MC025`) and a 1-per-24h rate limit (`MC024`), and dispatches `export-user-data` ([ADR 0037](../docs/adr/0037-dsar-data-export.md)). |
| `register_device_session(p_device_id, p_device_name, p_platform, p_os_version?, p_app_version?)` | Startup and account switch: upserts this installation's row for its own GoTrue session (sanitized name/versions, `last_seen_at` refreshed) ([ADR 0038](../docs/adr/0038-device-sessions.md)). |
| `touch_device_session()` | Foreground and Realtime heartbeat; the database ignores calls less than 60 seconds apart. |
| `list_device_sessions()` | Profile ("Devices"): reconciles vanished sessions, backfills `auth.sessions`, and returns every live device with `is_current` for the caller's own session, current first then by `last_seen_at`. |
| `revoke_device_session(p_device_session_id)` | Profile ("Devices" › Sign out): revokes the session's whole refresh-token family, deletes the `auth.sessions` row, and marks the mirror row `user_revoked`. `MC029` when the row is not a live session of the caller; the caller's next call after being revoked elsewhere fails with `MC028`. |
| `revoke_other_device_sessions()` | Profile ("Devices" › Sign out all other devices): revokes the refresh-token family of, and deletes, every GoTrue session of the account except the caller's (including sessions that were never listed), then closes their mirror rows. Returns how many were ended. |
| `heartbeat_presence(p_ttl_seconds = 90, p_client_id = 'default')` | Foreground lease loop: renews `(user_id, client_key)` in `user_presence_leases`, stamps authoritative `last_seen_at`, aggregates `max(lease_expires_at)` onto `user_presence`, and fans out `inbox:{peer}` `presence_changed` on offline → online transitions ([ADR 0039](../docs/adr/0039-last-seen-and-presence-privacy.md)). |
| `disconnect_presence(p_client_id = null)` | Foreground exit and `SignOutUseCase`: removes this client's lease and marks `user_presence` offline only when no other active device lease remains. |
| `get_my_presence_settings()` | Startup and Profile ("Last seen & online"): returns `visibility`, `last_seen_at`, and `server_now`. |
| `set_presence_visibility(p_visibility)` | Profile ("Last seen & online"): validates `everyone` / `friends` / `nobody` (`MC030` otherwise) and signals affected peers. |
| `get_peer_presence(p_user_ids)` | Batch-fetches block- and symmetric-reciprocity-filtered `is_online`, `last_seen_at`, `lease_expires_at`, and `server_now`. |
| `get_my_online_peers()` | Seeds currently permitted online friends and conversation participants (`everyone` and `friends` audiences) with `lease_expires_at` and `server_now`. |
| `get_unread_message_count(p_user_id)` | `send-push` only (app icon badge). Service role; not callable by the app. |

Every list RPC clamps `p_limit` to 1–100 and returns the first page when called without a cursor (`20261010120000_pagination.sql`, [ADR 0004](../docs/adr/0004-offline-first-pagination.md)). The app stores these pages in its device database, so it also works offline.

Domain errors use custom SQLSTATE codes (`MC001` user not found … `MC401` not authenticated) that the app maps to typed errors. `MC008` means an invalid message; media messages add `MC009` (an attachment is not in Storage; the app uploads it again and retries); group operations use `MC012`–`MC016` for title, permissions, last-administrator protection, capacity, and required members. A mention array is part of that `MC008` check; the feature itself is described in [ADR 0040](../docs/adr/0040-group-mentions.md), and §5 explains the push it sends.

Group photos and server-persisted join / leave events are added by `20261015120700_group_photos_and_membership_events.sql` and `20261015120800_group_photos_and_membership_events.sql`. The enum change is isolated so PostgreSQL commits the new `system` message kind before RPCs reference it.

**Storage.** Photos, videos, voice messages and documents are stored in the **private** bucket `chat-media` (50 MB per file, the free-plan limit), created by `20261009120000_media_messages.sql`:

| Path | Who may read | Who may upload | Who may delete |
| --- | --- | --- | --- |
| `<conversation_id>/<sender_id>/<client_id>/<index>.<ext>` | Participants of the conversation | The user `<sender_id>`, if they are a participant | The sender, while no message references the file |
| `<conversation_id>/<admin_user_id>/<photo_id>/group-photo.jpg` | Participants of the group | A participant may upload into their own folder; only an administrator can set the current photo path | The uploader, while no message references the file |

Objects are never overwritten. Group photos are re-encoded as JPEG (maximum 640 px, quality 84) before upload; their Storage paths stay private and load with authenticated image headers. The app shows photos through authenticated URLs and plays videos and voice messages through signed URLs (6 h). See [ADR 0003](../docs/adr/0003-media-messages.md).

The **private** `sticker-library` bucket (5 MB per PNG/WebP/GIF file) and its tables are created by
`20261015120300_sticker_library_backup.sql`; `20261022120000_gif_stickers.sql` adds GIF to the
bucket, the row constraints and `send_message` ([ADR 0022](../docs/adr/0022-stickers.md)). Paths
are `<user_id>/<pack_id>/<sticker_id>.<ext>`;
users can read, replace, and delete objects only inside their own first-level folder.
Sticker-library metadata is read in keyset pages. The app syncs it in the background while online,
keeps the Room copy usable offline, and uses deletion tombstones so an offline removal does not
restore on reconnect. Sticker-pack backups are separate from message attachments and are never
public.

The **public** `avatars` bucket (2 MiB per JPEG/PNG/WebP file) is created by
`20261019120000_profile_details.sql`. Paths are `<user_id>/<photo_id>.jpg`; users upload, replace
and delete objects only inside their own first-level folder, and anyone can read them (profile
photos are shown wherever a user appears, and OAuth avatars are public URLs already). The app
re-encodes a photo as JPEG (maximum 512 px, quality 86) before uploading, writes every change to a
fresh path, points `profiles.avatar_url` at its public URL and then deletes the previous object,
so avatar URLs can be cached forever. See [ADR 0017](../docs/adr/0017-profile-editing.md).

**Maps.** Location messages use OpenStreetMap tiles and the public Nominatim geocoder directly from the app. They are free and need no key and no Supabase configuration.

**Realtime.** Everything runs on **private** channels authorized by RLS policies on `realtime.messages` (Realtime Authorization):

| Channel | Events | Who may join |
| --- | --- | --- |
| `online-users` | Presence (online status) | Signed-in users |
| `conversation:<id>` | `messages_changed` (sent by a trigger via `realtime.send`), `typing` (sent by clients) | Participants |
| `inbox:<user_id>` | `conversations_changed` (new message, new chat, read cursor moved) | That user only |

Broadcast payloads are only refresh signals; the app re-reads through the RPCs above. `friendships` stays in the `supabase_realtime` publication (Postgres Changes as refresh signals). See [ADR 0002](../docs/adr/0002-messaging-architecture.md) for the design.

### The MLS device directory: what RLS decides, and what it cannot

> **Historical — removed by `20270119120000_plaintext_messaging.sql` (ADR 0087).** The MLS device
> directory tables (`mls_devices`, `mls_key_packages`, …) and their RPCs were dropped; there is
> no device directory and no client-side key validation any more. This section is kept as the
> record of how that surface was authorised while it existed.

Everything in the table above is authorization. The MLS device directory is the one part of this schema where
authorization and *trust* come apart, so they are stated separately here rather than assumed from each other. The
rule, from the migration that builds it (`20270118123900_mls_device_registration.sql`): "a client may **ask** for
a challenge and **submit** a registration with a proof, and may read the directory; it may not write the
directory."

Read that as two facts, not one. RLS policies and grants decide *whose* rows a caller may read and *which
function* may write them. Nothing in SQL decides whether a stored credential is authentic, and the same migration
says so in its own header: "It **cannot** verify the signature: verifying an MLS leaf signature needs the curve the
clients hold, and pgcrypto has no Ed25519 verifier." ADR 0077 places the Authentication Service in the client, so
the directory stores a signed binding and the joining clients are the ones who validate it. `register_mls_device`
checks that the challenge was issued to this account and this device, that it is unexpired and unused, and that a
proof was presented at all; `EE019 proof_missing` is as far as the SQL layer is entitled to speak.

The boundary as the shipped migrations leave it, generated by `tools/verify-directory-trust-doc.py --report`:

| Object | RLS, forced | Policies | Client-role privileges |
| --- | --- | --- | --- |
| `mls_devices` | on, not forced | 2 SELECT-only policies | `authenticated`: select; `anon`: nothing |
| `mls_device_key_history` | on, not forced | 2 SELECT-only policies | `authenticated`: select; `anon`: nothing |
| `mls_key_packages` | on, not forced | 0 policies (RLS denies by default) | `authenticated`: nothing; `anon`: nothing |
| `mls_device_challenges` | on, not forced | 0 policies (RLS denies by default) | `authenticated`: nothing; `anon`: nothing |

Two of those four are the interesting ones. `mls_key_packages` and `mls_device_challenges` have RLS enabled and
**no policy**, so even a granted read would return nothing: the mailbox and the one-shot challenge are reachable
only through `get_mls_key_packages`, `claim_mls_key_package` and `request_mls_device_challenge`, which is what
makes a claim atomic rather than merely unlikely. The two readable tables each carry SELECT-only policies, one for
the account's own rows and one for peers in shared conversations — a sender has to be able to enumerate the
devices it is encrypting to. That second policy is where the distinction above bites hardest: a row it lets you
read about a peer's device is authorized to be *visible*, not proven to *you* by the database.

- `mls_devices` CHECK constraints (7): mls_devices_device_id_is_v4; mls_devices_key_version_positive; mls_devices_ciphersuite_selected; mls_devices_lifecycle_known; mls_devices_active_is_activated; mls_devices_retired_is_timestamped; mls_devices_material_not_blank

Every one of those seven is a shape check: the device id is a UUID v4, the ciphersuite is the single suite ADR 0064
selected, `key_version >= 1`, `lifecycle` is one of the five known states, `active` implies `activated_at`, a
retired state implies `retired_at`, and `mls_devices_material_not_blank` forbids an *empty* fingerprint, key or
signature. None of them verifies a signature, and that is the whole point of listing them: a row satisfying all
seven is a well-formed claim, not a checked one. The credential is consumed when a client joins it to a group,
and `P02-056` is the open box that makes the client refuse one it cannot validate.

- Client-callable MLS functions (17 of 27): accept_mls_group_commit; acknowledge_mls_group_commit; claim_mls_key_package; commit_mls_message; confirm_mls_message; get_mls_conversation_devices; get_mls_group_commit_events; get_mls_group_state_echoes; get_mls_key_package_stock; get_mls_key_packages; get_or_create_mls_group; publish_mls_group_state_echo; publish_mls_key_package; register_mls_device; request_mls_device_challenge; revoke_mls_device; send_mls_message
- Not callable from a client token (3): consume_mls_write_budget; mls_directory_row_limit; prune_mls_key_packages
- Trigger functions (7): charge_mls_message_write_budget; enforce_mls_attempt_binding_update; handoff_mls_group_creator_before_profile_delete; mls_device_key_history_is_append_only; mls_device_key_history_record; mls_device_revocation_audit_is_append_only; require_mls_canonical_ledger_row
- MLS functions whose ACL still lists `anon` (3): mls_device_key_history_is_append_only; mls_device_key_history_record; mls_device_revocation_audit_is_append_only
- `security definer` (24 of 27); not definer: mls_device_key_history_is_append_only; mls_device_revocation_audit_is_append_only; mls_directory_row_limit
- search_path: 24 of 27 pin it to the empty schema; 1 pin it to something wider (mls_device_key_history_record); 2 pin it nowhere (mls_device_key_history_is_append_only; mls_device_revocation_audit_is_append_only)

Three readings of that list are the ones an administrator actually needs.

The three functions a client token cannot call are the platform-scheduled pruning and budget paths and
`mls_directory_row_limit` (`20270118131600_mls_directory_fetch_bound.sql`), so nothing in the boundary above
depends on a client behaving, and neither does the ledger: `mls_devices` is written only by `register_mls_device`,
`revoke_mls_device` and the recorder trigger. The third one is not a path but the ceiling, and it is unreachable on
purpose: a size limit a client could call is a size limit a client could negotiate, and the answer it bounds is the
set of devices an MLS group is about to be built from. It is `immutable`, so the value cannot move underneath a
running query either — changing it takes a migration.

`anon` appears in exactly three of the 27 ACLs, and all three are trigger functions:
`mls_device_key_history_record`, `mls_device_key_history_is_append_only` and — since `P02-039` —
`mls_device_revocation_audit_is_append_only`. That is harmless while they stay `returns trigger`, because Postgres
refuses the direct call (`0A000 trigger functions can only be called as triggers`) before any body runs; the claim
was measured for the ledger pair, and the third one is new here, so what is claimed about it is only that its body
raises a constant and that `tools/p02-039-tests/` runs it. It is a
statement about a return type, so it is enforced rather than remembered: rule H6 of
the former `tools/verify-mls-key-history-ledger.py` (removed 2026-12-27 with the MLS design) failed the day either one stopped
being a trigger function, and the same rule
failed if the append-only guard's body grows a data access.

24 of the 27 pin `search_path` to the empty schema. The three that do not are that trigger trio, and the wider pin
belongs to the recorder, which has to resolve the ledger table it writes; a fourth variation would be the shape of a
search-path hijack, so the former `tools/verify-directory-trust-doc.py` (removed 2026-12-27) refused one. The new guard pins nothing on purpose:
like the ledger's, its body reads no object, so a pinned path would be an authority with nothing to use it on.

One consequence of that ceiling belongs to the operator, not the app: `get_mls_conversation_devices` may now answer
`EE035 mls_directory_too_large` instead of a row set, and that is a *third* outcome to distinguish from "RLS
refused you" and "this group has no devices". The read refuses rather than paging because its rows decide who joins
a group; the ceiling is 10 000 rows, which is 100 participants (the `MC015` group cap, enforced in
`create_group_conversation` and `add_group_members`) times 100 device generations each, and reaching it means a
group's members have accumulated history the schema never prunes. the former `tools/verify-directory-fetch-bound.py` (removed with the directory design) pinned that
shape — one literal, one probe, a refusal in front of the answer — and `tools/p02-038-tests/` ran it against real
Postgres, including the row at which the answer stops being returned.

And the limit that no grant can express: `revoke_mls_device` retires a row in the directory. It does not evict the
device from an MLS group, and it cannot — group removal is a separate path (`P02-026`). Revoking here changes who
the app encrypts to next, not what the departed device can still read. The user-facing wording is held to the same
line by the former `tools/verify-mls-revoke-claims.py` (R3) and `tools/verify-session-device-copy.py` (both removed with the directory design).

Enrollment is the one place where a client token can *grow* a table, so it carries a ceiling (`P02-036`,
`20270118131200_mls_device_registration_quota.sql`). `register_mls_device` refuses a ninth new device identity per
account per rolling 24 hours: `device_registration_quota_exceeded`, raised as `EE032`, one fixed phrase with no
counts, ceilings, device ids or key material in it. What the ceiling is for is the amplification, not the row: each
registration also appends `mls_device_key_history`, which is append-only by trigger and cannot be trimmed, so an
unbounded enrollment path would be an unbounded write into the one table that refuses deletion.

Three choices in that gate are worth knowing before changing it. It counts from the rows rather than a counter
table, because a counter is a second truth that can drift from the thing it claims to count. It exempts key
rotation twice over — an already-known device short-circuits, and the count keeps only first sightings — because
recovery from a lost vault must not have to wait out someone else's window; rotation's own limit is `P02-037`. And
it deliberately does not serialise: the count is not taken under a lock, so `k` simultaneous registrations on a
fresh account can land on `8 + k − 1`. Closing that would mean locking `profiles` for the insert, which adds a
deadlock edge against profile edits and account deletion for a control that is an abuse brake, not a quota an
account can run out of and should not be billed by.

The behaviour is witnessed against a real Postgres in `tools/p02-036-tests/` (`npm test`; it replays
`20270118123800 → 123900 → 124000 → 130400 → 131200` into PGlite and counts, rather than reading SQL text): the
eighth row lands and the ninth is refused with `EE032`, the refusal leaves no directory row and no ledger append,
the challenge it never reached stays usable, rotation at the ceiling still succeeds, freeing a row reopens the slot
immediately, and one account's ceiling is not another's. `tools/verify-registration-quota.py` guards the ways that
witness could go stale — the gate drifting behind the lock or the insert, a superseded definition, the delta
stopping being quota-only, `EE032` acquiring a second meaning, and an acceptance assertion being deleted while the
run stayed green.

Key updates carry their own ceiling on the branch P02-036 leaves open (`P02-037`,
`20270118131300_mls_device_key_update_quota.sql`): at most **4 new `key_version` rows per device per rolling 24
hours**, refused as `EE033 key_update_quota_exceeded`. The split is deliberate and it is the reason two numbers
exist instead of one. Counting rotations inside the device ceiling would bill recovery to the device budget, and
an account that lost a vault would be told to wait a day; counting new devices inside this one would let the same
8-per-day control be spent on key churn instead. Read together they are one rule — a fixed number of permanent
rows per account per window, whichever path produced them, and the ceiling in the header above plus this one makes
the worst case 8 × (1 + 4) = 40 rows and 40 ledger appends per account per window, which is arithmetic on two
judgements rather than a measurement of traffic.

Two properties of this gate are worth knowing before editing it. A call whose `(device, key_version)` row already
exists is **not** charged: `mls_devices_identity_unique` would refuse it at the insert as `EE021`
(`device_identity_conflict`) at no cost, and letting the quota answer first would replace a true message — you
already registered that — with a false one — wait until tomorrow. And no monotonicity rule is imposed on
`key_version`: it looks like the stronger control, but the read path already takes the highest version, history is
append-only and cannot be rewritten by any client call (the only `UPDATE` on `mls_devices` in the whole migration
history is `revoke_mls_device` setting `lifecycle = 'revoked'`), and a strict increase rule would put a new
refusal on the recovery path for a device whose local state is behind the server's. Nothing in the shipped client
rotates today — `MlsDeviceLifecycleCoordinator` registers the version it reads back, `own?.version ?: 1` — so any
legitimate use of this budget is recovery plus retries, which is what makes 4 a comfortable ceiling and also why it
is not worth tuning tighter on evidence the product does not have yet.

`tools/p02-037-tests/` runs the same six-file chain and asserts both halves of the acceptance plus the exemptions:
the fifth update in a window is refused with no row and no ledger append, a second device of the same account keeps
its own budget, descending `key_version` churn spends the budget exactly like ascending churn (the ceiling counts
rows, not version arithmetic), a duplicate identity still answers `EE021` at a full window, and the challenge a
refusal never reached stays usable. `tools/verify-key-update-quota.py` guards placement relative to P02-036's
clause, the quota-only delta through *both* markers, the duplicate exemption, the single meaning of `EE033`, and the
witness list.

A revocation leaves two records, and `P02-039` added the second one. `revoke_mls_device` already set
`lifecycle = 'revoked'` with `retired_at`, and the recorder trigger appended the ledger row that says *what* the key
was; nothing recorded *who* retired it, so the app's promise that removing a device is "recorded" rested on a
timestamp. There is now `public.mls_device_revocation_audit`: the retiring account, the role the call arrived on,
the GoTrue session and the installation id copied from `device_sessions` at that moment, the key version and the
prior lifecycle. It holds no key material — the ledger is where a reader goes for the key — and it has **no policy
and no grant to any role**, so no client reads it, including the account whose device was retired; the row is
evidence for whoever investigates, which is also why the actor columns sit on a separate table rather than on
`mls_devices`, where the conversation-participant read policy would have made them peer-visible. `actor_role` is stored even though every
client-token call reports the same value: the deployed function's EXECUTE ACL is `authenticated, postgres,
service_role` (read back live on 2026-11-16 — the platform's default privileges grant what no migration file does),
while a call that carries no `auth.uid()` refuses `EE401` before the role is read, so the column is evidence about
the role rather than a constant. `channel` CHECKs to one value, so a writer that wants a second one has to widen a
constraint in a migration someone reads. UPDATE and TRUNCATE of the table
are refused by trigger (`EE034`); DELETE is left open deliberately, because account erasure must still reach it.
`tools/p02-039-tests/` runs six migration files (five applied whole, one sliced for the session reader and the
session table) and asserts the retirement is unchanged, that every refusal —
`EE401`, both `EE022` paths, and another account's device — writes nothing at all, that the copied installation id
survives the deletion of the session row it came from, and that no client role can select or insert;
`tools/verify-revocation-audit.py` guards the column set, the insert's position after the UPDATE, the actor's
provenance in the request rather than in an argument, and that the eligibility predicate the client's copy is pinned
to is stated identically in both statements of the body — the copy guard reads their union, which is right for its
own question and blind to a read and a write that drift apart. What the record does *not* say is how long the retired
device's already-issued credential stays acceptable — that bound is auth configuration rather than schema, and
`docs/security/revocation-latency.md` documents it with the values read from the live project and the date they were
read.
To re-check any of it against a running project, this is the whole query. Catalog views only, `SELECT` only, no
row content:

```sql
select c.relname, c.relrowsecurity as rls, c.relforcerowsecurity as forced,
       (select count(*) from pg_policies p
         where p.schemaname = 'public' and p.tablename = c.relname) as policies,
       (select coalesce(string_agg(t, ' '), '(none)') from (
          select distinct r.rolname || '.' || lower(a.privilege_type) as t
            from aclexplode(c.relacl) a
            join pg_roles r on r.oid = a.grantee
           where r.rolname in ('anon', 'authenticated')
             and a.privilege_type in ('SELECT','INSERT','UPDATE','DELETE','TRUNCATE')) s) as client_privs
  from pg_class c
  join pg_namespace n on n.oid = c.relnamespace
 where n.nspname = 'public' and c.relkind = 'r'
   and c.relname in ('mls_devices', 'mls_device_key_history',
                     'mls_key_packages', 'mls_device_challenges')
 order by c.relname;

select p.proname, format_type(p.prorettype, null) as returns, p.prosecdef as definer,
       coalesce(p.proconfig::text, '(no search_path pin)') as config
  from pg_proc p
  join pg_namespace n on n.oid = p.pronamespace
 where n.nspname = 'public' and p.proname like '%mls%'
 order by p.proname;
```

Expected at the time of writing (2026-11-16, project `your-project-ref`): four table rows with policy counts
2 / 2 / 0 / 0 and `authenticated.select` on the first two only; and 23 function rows, 22 of them definer, 6 of
them `returns trigger`, 21 pinning `search_path=""`. Every one of those numbers also falls out of `--report`
above, which reads only `supabase/migrations/` — that is why they are printed here as a check and not as a
promise. If the two stop agreeing, the migration won: rewrite the sentences, do not soften
`tools/verify-directory-trust-doc.py`.

### Delete-for-me retention

Apply migrations in order with the Supabase CLI, but review the pending migration list before
`supabase db push`: it may include other future-dated features in this repository. The
`20261108120000_retention_job.sql` migration originally expired per-user hidden markers after
90 days; `20261129120000_preserve_message_hidden.sql` replaces that behavior without rewriting
migration history. A hidden marker now remains while
its message exists; deleting the message or account cascades the marker. The deprecated
`retention_hidden_ttl_days` setting is removed, while the legacy `hidden_deleted` response/log
field remains zero for new runs. The scheduled job still cleans tombstones and orphaned media.
The migration adds a `message_id` index for cascading deletions; measure its build/lock time on a
production-sized staging copy before deployment. Do not roll back to the old expiry function: a
subsequent run could reveal still-existing messages again.

Before rollout, an authorized database operator should inspect the historical audit trail:

```sql
select count(*) filter (where hidden_deleted > 0) as runs_with_expired_markers,
       coalesce(sum(hidden_deleted), 0) as expired_markers
from public.retention_run_log;
```

A positive count means previous jobs erased some delete-for-me markers; it does **not** identify
affected users or allow those markers to be reconstructed. Coordinate any historical impact
review with privacy and product owners. The isolated PostgreSQL fixture and its limits are in
[`tools/retention-tests`](../tools/retention-tests/README.md).

### Storage lifecycle: registry, references, and erasure (P06-042)

Deleting a row from `storage.objects` in SQL does **not** remove the physical object — it orphans it,
and that orphan is the incident behind `storage_deletion_journal`. Erasing bytes is therefore not a
database operation at all: it is a Supabase Storage API call made by a server-only process. Everything
below exists to keep that one fact from being lost.

#### The model: three tables and one rule

| Table | What it holds | Why it is separate |
| --- | --- | --- |
| `attachment_objects` | One row per **physical object identity**: bucket, path, content type, size, `lifecycle_state`, `physical_state`, attempt bookkeeping. | It must outlive every referencing row. A missing `message_attachments` row is not evidence that bytes are gone, and the registry is what makes that distinction possible. |
| `attachment_object_references` | One row per **(object, holder, subject)**: `reference_class` says who references it, `reference_id` carries the polymorphic subject key (`<message_id>/<position>`, `<conversation_id>`, `<user_id>`, …). | An object may be referenced by several holders; erasure has to wait for all of them. |
| `storage_deletion_journal` | One row per erasure attempt or confirmed absence. | The registry records an opinion about an object; the journal records that something happened. It is **append-only by trigger**: `UPDATE` and `DELETE` raise `MC026`. |

The rule that ties them together: **a reference is only a reference if its subject exists.** A
reference row pointing at a deleted message is not a lifecycle reference — it is a permanent lock,
because an object with a reference is never a deletion candidate and the trigger that removes
references only fires on a delete of a subject that is already gone. Check, do not assume:

```sql
select public.attachment_dangling_reference_report(null) -> 'summary';
-- {"references": 36, "healthy": 36, "dangling": 0, "known_classes": 36}
```

`dangling` must be **0**. Anything else is a repair, not a cleanup: `restore_message_attachment_rows(batch,
false)` rebuilds provable `message_attachments` rows (conventional path parsing only, geometry left
`NULL`, a poster frame restored as the video's `thumbnail_path` and never promoted to an attachment of
its own). Dry by default; `true` is the dry run.

#### Lifecycle states

| `lifecycle_state` | Meaning | Written by |
| --- | --- | --- |
| `reserved` | An upload slot was claimed and its window opened; no bytes are proven yet. | `reserve_upload_path` (window bounded by `upload_reservation_ttl`) |
| `uploaded` | The object exists and is referenced by a live holder. | `register_attachment_object`, `promote_reserved_upload` |
| `deletion_eligible` | Every reference is gone and the marking knob allowed it to be queued. | `mark_attachment_deletion_candidates`, the account/DSAR/link-preview queue transitions |
| `deletion_queued` | Claimed by the worker under a row lock; an erasure attempt is (or was) in flight. | `claim_queued_attachment_deletions` |
| `deleted_confirmed` | The Storage API returned 2xx. Tied by CHECK to a non-null `deletion_confirmed_at`. | `record_attachment_deletion_outcome` |
| `quarantined` | Terminal for every automatic path: retries exhausted (`deletion_dead_lettered_at`) or an object nobody can classify. | retry dead-lettering, reconciliation |
| `deletion_failed` | Allowed by the schema, written by **nothing** in this lifecycle. A row here came from outside it and should be investigated rather than trusted. | — |

Two fields are deliberately distinct from the state: `physical_state` (`unknown` / `present` /
`missing` / `failed`) is a claim about bytes and is repaired only by reconciliation against the
catalog; `deletion_confirmed_at` is a claim that the API said so. Nothing merges them, and no count in
a report is allowed to add them together.

#### Authority: who may do what

- **No client ever receives the `service_role` key** — the app uses the anon key and RLS, and the
  erasure path is unreachable from it. The only holders of the secret are the Edge Function runtime
  (injected by the platform) and server-side tooling.
- Catalog writes are server-only: registry registration, promotion, claiming and outcome recording are
  `security definer` functions with `search_path = ''`, `EXECUTE` revoked from `public`, `anon` and
  `authenticated`, and granted to `service_role` only.
- **There is no SQL-delete shortcut and none may be documented as one.** `delete from storage.objects`
  removes the metadata and leaves the bytes; `delete from attachment_objects` removes the only record
  an object has and is refused outright wherever bytes may exist (the reservation sweep refuses any row
  with a reference or with a catalog object). Both are catalog losses, not erasures.
- The journal is append-only by construction, so an erasure claim cannot be edited away after the fact.

#### Operator functions

| Function | Read or write | Use it when |
| --- | --- | --- |
| `attachment_dangling_reference_report(limit)` | read-only | after any change to capture triggers, and as the first step of every audit |
| `attachment_deletion_dry_run_report()` | read-only | before opening any knob; it counts what *would* be eligible |
| `attachment_orphan_candidate_inventory(limit)` | read-only | to see catalog objects that have no registry row at all — an inventory, explicitly **not** a deletion plan |
| `reconcile_registry_physical_state(batch, dry)` | write, dry by default | when `physical_state` is `unknown` on a row whose catalog object is absent |
| `restore_message_attachment_rows(batch, dry)` | write, dry by default | when the dangling report is non-zero for message classes |
| `sweep_expired_upload_reservations(limit)` | write | to retire expired reservations — never touches a row with a reference or with a catalog object |
| `attachment_deletion_candidates()` | read-only | the marking rule's own view, for review |
| `recover_stuck_attachment_deletions(batch, max_attempts, dry)` | write, dry by default | to re-offer `deletion_queued` rows whose backoff has passed, and dead-letter them at the limit |
| `requeue_quarantined_attachment_deletion(object_id, reason)` | write | to bring one dead-lettered object back by hand, with a recorded reason |

#### The worker

The erasing process is the Edge Function `delete-queued-attachments` plus three SQL functions in
`20270118121800_attachment_deletion_worker.sql`:

| Piece | What it does |
| --- | --- |
| `claim_queued_attachment_deletions(p_batch_limit)` | The **lease**: moves `attachment_objects` rows `deletion_eligible` → `deletion_queued` under a row lock and returns their identity (bucket, path, generation, size). Deletes nothing. |
| `record_attachment_deletion_outcome(p_object_id, p_outcome, p_http_status)` | The **per-object result**: `confirmed` completes the lifecycle to `deleted_confirmed`; `missing`/`failed` advance `physical_state` only. Raises on any other outcome string, so an unrecognised Storage response can never be recorded as success. |
| `dispatch_attachment_deletion_worker()` | Queues one pg_net POST to the function, reading the URL and shared secret from Vault so neither appears on a shell. |

**It ships DISABLED and stays disabled.** `retention_config` key
`retention_attachment_worker_enabled` is `'false'`, and every read is `is distinct from 'true'`, so a
missing row means closed too. Opening it is an owner decision requiring its own explicit approval
(ADR 0070 lists production enablement as open). Note that the worker only *consumes*
`deletion_eligible` rows, and only `retention_attachment_marking_enabled` produces those — that knob is
also closed.

**There is a schedule, and it is inert.** `20270118122400` registers one `pg_cron` job whose command
text carries the guard itself:

```sql
select case
         when (select value from public.retention_config
               where key = 'retention_attachment_worker_enabled') = 'true'
         then public.dispatch_attachment_deletion_worker()
       end;
```

With the knob closed the job runs, evaluates the guard and **never invokes the worker**: no pg_net
request, no Vault read, no warning. That is deliberate — the guard lives in the command so it stays
visible in `cron.job` to anyone auditing the schedule, and closing the knob takes effect without
touching cron.

**Retries are bounded and end somewhere.** `20270118122600` re-offers `deletion_queued` rows as
`deletion_eligible` only after `next_deletion_attempt_at` has passed, increments `deletion_attempts` on
each attempt, and at the limit dead-letters the row to `quarantined` with `deletion_dead_lettered_at`.
A stuck row is therefore visible, immobile and terminal rather than silently looping — and
`physical_state`, the attempt count and the next-attempt time all remain on the row.

Deploy in the repository's standing order — **migrations before functions**:

```bash
supabase db push --linked
supabase secrets set ATTACHMENT_DELETION_WORKER_SECRET="$(openssl rand -hex 32)"
supabase functions deploy delete-queued-attachments
```

For the SQL dispatch path to work, the same random value and the function URL must also exist in
Vault (a name exists once, so use `vault.create_secret` only the first time):

```sql
select vault.create_secret('https://<project-ref>.supabase.co/functions/v1/delete-queued-attachments', 'attachment_deletion_worker_url');
select vault.create_secret('<the same long random value>', 'attachment_deletion_worker_secret');
select name from vault.decrypted_secrets where name like 'attachment_deletion_worker%';
```

Without both, `dispatch_attachment_deletion_worker()` raises a warning and returns
`{"dispatched": false, "reason": "vault_secrets_missing"}` rather than failing the caller. Calling the
function directly with the secret header works without Vault, which is what the verification probe
does.

**Status of the evidence:** the classification rule is unit-tested locally with a fake fetch
(`supabase/functions/delete-queued-attachments/index_test.ts`, run with `deno test
supabase/functions`), and the live status codes for a missing object were observed by the P06-024 probe
against a throwaway fixture — not against user data. The code is written so a wrong guess stays safe:
only an explicit 2xx is ever treated as `confirmed`, and everything else means "not erased". The
isolated procedure is in
[`docs/qa.md#isolated-test-environment`](../docs/qa.md#isolated-test-environment) §6j.

### The operator's view: grants, RLS, function lifecycle, and what stays visible

> **Snapshot note (ADR 0087):** the live read-back column below was read on 2026-11-16, under the
> sealed/MLS schema. Its sealed-row counts (`messages_sealed`, `messages_flagged_encrypted`, …)
> describe columns the plaintext migration dropped; the grants/RLS material above the generated
> table is the durable part. Re-read the live project before quoting its numbers as current.

**P09-024.** Everything above this line describes the schema from the point of view of the app. This section is for
the person who runs the project: what the database is actually allowed to do, how that is enforced, and where the
enforcement stops. It was written from two sources kept deliberately apart — `supabase/migrations/` for what this
repository installs, and one read of the live project for what is true right now. The live half was read from the
project with `select` only against `pg_class`, `pg_policy`, `pg_proc`, `pg_roles` and `information_schema`, and no
message content was read: the message table was counted, not selected from.

| rule | what the files declare | what the project reported on 2026-11-16 |
|---|---|---|
| tables_total = 48 | every table is created by a migration | rls_on = 48 |
| rls_forced = 0 | no migration writes `force row level security` | tables_without_policies = 19 |
| policies_live = 45 | counted from `pg_policy`, not from files (see the note under the table) | svc_truncate_refused = 3 |
| functions_total = 225 | 136 first definitions and 220 redefinitions in the files | functions_locked_from_clients = 103 |
| functions_executable_by_anon = 10 | all 10 are trigger or guard bodies, not RPCs | messages_rows = 9 |
| messages_sealed = 6 | `ciphertext` and `nonce` both present | messages_flagged_encrypted = 8 |
| messages_plaintext_body = 1 | a pre-cutover row; the seal is enforced by trigger, not by the column set | |

<!-- generated by tools/verify-operator-boundary-doc.py --emit-table; do not hand-edit -->
| rule the operator inherits | counted from `supabase/migrations/` | live read-back | agrees? |
|---|---|---|---|
| tables with `enable row level security` | 49 | 48 of 48 | yes, exactly |
| tables with `force row level security` | 0 | 0 | yes — and see the bypass note below |
| `revoke` statements | 367 | — (privileges are read per object, not counted) | n/a |
| `grant` statements | 262 | — | n/a |
| `security definer` / `security invoker` | 305 / 41 | 225 functions in `public` | the live total is larger: platform and trigger bodies are included |
| functions a client cannot execute | — | 103 locked, 10 reachable as `anon` | the `anon` set is trigger support bodies, not RPCs |
| `set search_path = ''` pins | 357 of 358 pins written | 223 of 225 carry a pin | the 2 without are the append-only guards named in §4's directory section |
| policies | 68 created − 9 dropped | 45 in `pg_policy`, 19 tables with none | **no** — and that is the point: policy counts are not recoverable from text |
| migrations defining a function | 136 first definitions, 225 redefinitions | — | rollback limits: `docs/qa.md#rollback-limits` |
<!-- end generated table -->

**Why the middle column cannot be derived from the last one.** The repository writes 68 `create policy` statements
and 9 `drop policy` statements; the project reports 45 live policies, because some of those statements target
tables that were later removed and some are issued from inside dynamic SQL that a text scan cannot attribute. The
two RLS columns *do* agree exactly — 48 `alter table … enable row level security` in the files, 48 tables with
`relrowsecurity` live, and 0 `force row level security` in both — which is worth knowing in both directions: the
invariant is real, and it is also held by something other than this repository, because the platform installs an
`ensure_rls` event trigger on `ddl_command_end` whose function (`public.rls_auto_enable`, owned by `postgres`,
created by no migration here) enables RLS on any new `public` table. An operator who drops that trigger does not
break a query; they remove a guard this repository does not own.

**The limit that surprises people.** `service_role` has BYPASSRLS, so Row Level Security is not a defence against
the worker role or against `supabase_admin`, and `relforcerowsecurity` is 0 of 48 precisely because the platform
role is *meant* to write across accounts. What protects the three evidence tables is not RLS but a privilege plus a
statement-level trigger: `mls_device_key_history`, `storage_deletion_journal` and `mls_device_revocation_audit`
refuses TRUNCATE for `service_role` (`has_table_privilege` answers false live, and each carries a
`*_no_truncate` trigger installed by `20270118131000`, `20270118131400` and `20270118124000`). The other 45 tables
can be truncated by the worker role; nothing in the schema stops it, which is the honest shape of "the database
will not let you lose the evidence".

**The flag is not the seal.** `messages.is_encrypted` is a flag, not proof: the project reported messages_flagged_encrypted = 8
against messages_sealed = 6 — two rows assert encryption without carrying
`ciphertext` and `nonce` (device-key-era rows) — and one row still has messages_plaintext_body = 1 because it
predates the sealing requirement. `enforce_message_security_on_update`, `reject_qr_plaintext_message` and
`enforce_group_message_encryption` are what keep new writes sealed; the column set is plaintext-capable by design
(`body text`, `link_preview jsonb`, `latitude`, `longitude`, `location_label text` all still exist and are
nullable), so the boundary is a rule the schema enforces rather than a shape the schema has. Roll one of those
triggers back and the table starts accepting plaintext again, and nothing else complains.

**Residual metadata: what stays visible with every message sealed.** This is the half a grant table cannot express.
On a sealed conversation the database does not see message content, and it is *not* true that it therefore knows
nothing: the content boundary and the metadata boundary are different claims, and only the first is enforced by
cryptography.

* **Who talks to whom, and how much.** `messages` keeps `conversation_id`, `sender_id`, `client_id`,
  `reply_to_id`, `kind`, `created_at`, `edited_at`, `deleted_at` and `updated_at` in the clear, so the relation
  graph, the message rate per pair, thread structure and deletion timing are visible to anyone with database
  access — a sealed message's size travels with it, which is its own signal.
* **Attachments.** `attachment_objects` stores `bucket_id`, `object_path`, `object_generation`, `object_class`,
  `owner_uuid`, `content_type`, `size_bytes`, `max_size_bytes`, `reservation_key` and the lifecycle timestamps: the
  object's name is metadata too, and the reservation columns describe an upload before any bytes exist.
* **Link previews.** `link_preview_cache` holds `normalized_url`, `url_hash`, `status`, `fetched_at`,
  `expires_at` and a `preview` jsonb — the URL is the user's, and the preview body is fetched by a worker that
  *sees* the page. On the project read this turn the table had 0 rows, so this is a statement about what the schema
  can hold, not an observation about what it holds today.
* **Presence and devices.** `user_presence` (`is_online`, `last_seen_at`, `visibility`), `user_presence_leases`,
  `device_sessions` (`platform`, `os_version`, `app_version`, `device_name`) and `device_tokens` (the provider
  token) are all writable and readable by the worker role, which is why `P02-028`'s scoping rule is a scoping rule
  and not a style preference.
* **MLS directory.** §4's directory section above covers what the device directory reveals; the line worth
  repeating here is that its *counts* are metadata even where its payloads are not readable.

A sentence anywhere in this repository that claims E2EE means the server learns nothing is out of scope for
`tools/verify-product-claims.py` only if it is not in a shipped string file; the disclosure
`docs/security/product-claims-policy.md` §4 requires is the one that says residual metadata remains.

**Re-checking this section.** The operator's route, read-only — run it in the SQL editor and compare against the
middle column above:

```sql
-- re-check: grants, RLS, function lifecycle (structure and counts only)
select c.relname as table_name, c.relrowsecurity, c.relforcerowsecurity,
       (select count(*) from pg_policy p where p.polrelid = c.oid) as policies,
       has_table_privilege('anon', c.oid, 'select') as anon_select,
       has_table_privilege('authenticated', c.oid, 'select') as auth_select,
       has_table_privilege('service_role', c.oid, 'truncate') as svc_truncate
from pg_class c join pg_namespace n on n.oid = c.relnamespace
where n.nspname = 'public' and c.relkind in ('r', 'p')
order by c.relname;

select count(*) as functions_total,
       count(*) filter (where p.prosecdef) as security_definer,
       count(*) filter (where p.proconfig::text like '%search_path=%') as search_path_pinned,
       count(*) filter (where has_function_privilege('anon', p.oid, 'execute')) as anon_execute,
       count(*) filter (where not has_function_privilege('anon', p.oid, 'execute')
                          and not has_function_privilege('authenticated', p.oid, 'execute')) as locked
from pg_proc p join pg_namespace n on n.oid = p.pronamespace
where n.nspname = 'public';

select rolname, rolbypassrls, rolcanlogin from pg_roles
where rolname in ('anon', 'authenticated', 'service_role');
```

Nothing here was deployed and nothing here can be: this is a documentation change. The counts belong to the project
read on 2026-11-16 and will not match after a schema change, which is why the query is printed instead of the
numbers being trusted. **No build, no device test and no Gradle result underlies** any figure above, and the client
half of "what a user can read" is not addressed by this section at all.

## 5. Push notifications (Android and iOS)

Notifications are decided by the **server**, not by the client: Postgres triggers forward the
identifiers of a new message, friend request or group membership to the `send-push` Edge Function
(`pg_net`), and the function resolves participants, mutes, preferences and devices from there. See
[ADR 0013](../docs/adr/0013-notifications.md) for the design; the steps below make it work.

```
send_message / forward_message / send_friend_request / add_group_members / mark_conversation_read
        └── trigger → public.dispatch_notification_push(jsonb)      (20261016120000_notifications.sql,
                        │                                            20261023120000_read_receipt_push.sql)
                        └── net.http_post (x-metochat-push-secret)  →  send-push (Edge Function)
                                └── FCM (Android, by installation id) / APNs (iOS, by device token)
```

A read cursor that moved (`conversation_participants.last_read_at`) sends a **silent** push to the
reader's own phones, so the chat's notification leaves every device ([ADR 0023](../docs/adr/0023-conversation-notifications.md));
the message push carries the parts of a conversation notification (sender, avatar, picture) next to
the plain `title`/`body` older builds read. **After pulling these changes, redeploy the function and
push the migration** — in that order or the other, both are backward compatible with the apps.

A **mention** leaves as `data.type = "mention"` instead of `"message"`: it overrides the
conversation's `muted_until` and the group switch (never the preview switch), collapses into the
conversation's thread, and asks Android for the separate `mentions` channel, so the user can keep
group chatter quiet and still be called by name ([ADR 0040](../docs/adr/0040-group-mentions.md)).
The in-app banner applies the same rule from `last_message_mentions_me`, so the two channels cannot
disagree about who is reached.

Everything is optional: `send-push` skips a provider whose secrets are missing, and without the Vault
secrets the triggers return immediately. Push also needs the app to be built with the platform values
below — the app reports "notifications are unavailable in this build" instead of failing.

**One platform is enough.** A project that only ships Android skips every `APNS_*` secret (and the
other way around): the function then sends through the configured provider only, and the log names the
missing one the first time a device of that platform needs it. What a platform still needs is its own
provider secret, the `PUSH_WEBHOOK_SECRET`/Vault pair, the deployed function and its app build values —
none of which are shared between Android and iOS.

1. **Apply the migration** (`supabase db push`): `20261016120000_notifications.sql` creates
   `device_tokens`, `notification_preferences`, `conversation_participants.muted_until`, the RPCs,
   the triggers and the dispatch hook.
2. **Deploy the function:**
   ```bash
   supabase functions deploy send-push
   ```
   `supabase/config.toml` already sets `[functions.send-push] verify_jwt = false` (the caller is the
   database and authenticates with the shared secret; `pg_net` has no user session to send).
   `SUPABASE_URL` and `SUPABASE_SERVICE_ROLE_KEY` are provided by the platform inside the function.

   Without the CLI, the dashboard editor takes **one self-contained file**: bundle the entrypoint and
   paste the result (the CLI does the same bundling, it just ships an `.eszip`):
   ```bash
   npx esbuild supabase/functions/send-push/index.ts --bundle --format=esm \
     --platform=neutral --target=es2022 --minify --outfile=/tmp/send-push.mjs
   ```
   A function deployed that way reads as minified code in the dashboard. The files under
   `supabase/functions/` stay the source of truth: the next `supabase functions deploy send-push`
   replaces the pasted bundle with the CLI's own. For a reproducible bundle with a pinned esbuild
   and recorded SHA-256 hashes, run `scripts/bundle-send-push.sh [project-ref]`; it also writes the
   exact body the Management API accepts and never deploys by itself. Record the deployed version
   and bundle hashes with each deploy.
   **The preview is built here, from the stored row.** Messages are plaintext (ADR 0087), so when the
   recipient's `preview_enabled` is on, the function puts the (truncated) message text into the push
   title/body and may attach the photo/sticker path; when it is off, it sends kind-only wording and
   no picture. Android receives a data-only message and renders the notification itself (it may
   enrich it from its local cache); APNs carries the alert directly. The function must still never
   log message text, tokens or provider responses beyond status-only lines.
3. **Function secrets** (`supabase secrets set NAME=value`, never in this repository — §5.1 says
   where each value comes from):
   ```bash
   supabase secrets set PUSH_WEBHOOK_SECRET="$(openssl rand -hex 32)"                # invent it here
   supabase secrets set FCM_SERVICE_ACCOUNT="$(cat ~/Downloads/*-firebase-adminsdk-*.json)"  # Android
   supabase secrets set APNS_KEY_P8="$(cat ~/Downloads/AuthKey_XXXXXXXXXX.p8)" APNS_KEY_ID=XXXXXXXXXX \
                        APNS_TEAM_ID=YYYYYYYYYY APNS_BUNDLE_ID=<the built bundle identifier>       # iOS
   supabase secrets set APNS_ENVIRONMENT=sandbox   # Xcode debug builds (see §5.1); production is the default
   ```
   `FCM_SERVICE_ACCOUNT` is the **whole JSON** of a Firebase service account key. A project that only
   uses one platform sets only that provider's secrets.
4. **Vault secrets** (SQL Editor), so the triggers know where to post and with which secret — use the
   same value as `PUSH_WEBHOOK_SECRET`:
   ```sql
   select vault.create_secret('https://<project-ref>.supabase.co/functions/v1/send-push', 'notification_push_url');
   select vault.create_secret('<the same long random value>', 'notification_push_secret');
   -- Verify; without **both** rows the triggers dispatch nothing (they warn in the logs instead):
   select name from vault.decrypted_secrets where name like 'notification_push%';
   ```
   A name exists once, so creating it a second time fails; change the value of an existing one with
   `select vault.update_secret((select id from vault.secrets where name = 'notification_push_url'), 'https://…');`
5. **Android app** (Firebase console > Project settings > **Your apps** > *Add app* > Android,
   package name `com.metoly.metochat`; the SHA-1 fingerprint is only needed for Google sign-in, not
   for push): copy the four values out of the app's `google-services.json` into `local.properties` —
   `FIREBASE_ANDROID_APP_ID`, `FIREBASE_PROJECT_ID`, `FIREBASE_API_KEY`, `FIREBASE_SENDER_ID` — and
   rebuild. Make sure **Cloud Messaging API (V1)** is enabled in the Firebase project. No
   `google-services.json` and no Google Services Gradle plugin are needed: the app initializes
   Firebase itself from these values.
6. **iOS app:** create an **APNs key** (Apple Developer > Certificates, Identifiers & Profiles >
   **Keys** > +, "Apple Push Notifications service (APNs)") and note its Key ID; set
   `METO_APPLE_CAPABILITIES=YES` in `iosApp/Configuration/Local.xcconfig` (it signs the
   `aps-environment` entitlement; needs a paid Apple Developer Program team) and rebuild in Xcode.

#### Which device a registration belongs to

`device_tokens` has one row per app installation, keyed by `(platform, token)` where the token is the FCM
installation id (Android) or the APNs device token (iOS). Since
`20270118131500_push_registration_session_binding.sql` each row also remembers `session_id` — the GoTrue session
that was written into it by `register_device_token`, read from the access token and never from an argument. That
single binding is what lets the *account owner* clean up after a device that cannot be trusted to clean up after
itself: `revoke_device_session()` and `revoke_other_device_sessions()` delete the registrations belonging to the
sessions they end, scoped by `user_id = auth.uid()`, and both answer with how much they removed
(`unregister_device_token()` now returns a count too, where it used to return void).

Two things this deliberately does not do. It does not add a foreign key to `auth.sessions`: GoTrue deletes rows of
that table for reasons that are not a revocation decision, and a cascade would unsubscribe devices on them. And it
does not backfill: a row written before the column exists keeps `session_id NULL`, is not reachable through this
path, and still goes when the device signs itself out, when the account is deleted, or when the sender's staleness
rule retires it. `tools/verify-push-cleanup-scoping.py` guards the shape and
`tools/p02-028-tests/` executes the behaviour, including the NULL case as a measurement rather than an apology.

Deployed 2026-11-16 and read back (AUDIT-372): 4 registrations existed and 3 carried no binding at that moment —
which is the expected state, not a defect. A device that keeps being used re-binds itself on its next
`sync()`, because the upsert updates `session_id` too; only an installation that never opens the app again stays
unbound, and that one belongs to the account-deletion cascade and the sender's staleness rule.

### 5.1 Where each value comes from

| Value | Where it comes from |
| --- | --- |
| `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY` | Injected by the platform into every Edge Function, nothing to set. Manually: Dashboard > Project Settings > API (project URL) and API keys (the `service_role` / secret key — server side only, it must never reach the app). |
| `PUSH_WEBHOOK_SECRET` | Invented here; nobody issues it: `openssl rand -hex 32`. The database trigger sends it as `x-metochat-push-secret`, so the same value goes into the Vault secret `notification_push_secret`, otherwise the function answers `401` to the triggers. |
| `ATTACHMENT_DELETION_WORKER_SECRET` | Invented here too, independently of the push secret: `openssl rand -hex 32`. The P06-024 function `delete-queued-attachments` refuses any request that does not carry it as `x-metochat-attachment-deletion-secret`; the same value goes into the Vault secret `attachment_deletion_worker_secret` so `dispatch_attachment_deletion_worker()` can send it. See §4's *Attachment deletion worker*. |
| Vault `attachment_deletion_worker_url` | `https://<project-ref>.supabase.co/functions/v1/delete-queued-attachments`. Optional: if this row is absent, the dispatch function derives it from `notification_push_url` by replacing the trailing `/send-push` with `/delete-queued-attachments`. |
| Vault `notification_push_url` | `https://<project-ref>.supabase.co/functions/v1/send-push`; `<project-ref>` is the one in the dashboard URL (`supabase projects list`). Local stack: `http://kong:8000/functions/v1/send-push`. |
| `FCM_SERVICE_ACCOUNT` | Firebase console > ⚙ Project settings > **Service accounts** > "Firebase Admin SDK" > **Generate new private key** → a `*-firebase-adminsdk-*.json` download. The whole file is the secret; the function reads `project_id`, `private_key` and `client_email` from it. |
| `APNS_KEY_P8`, `APNS_KEY_ID` | Apple Developer > Certificates, Identifiers & Profiles > **Keys** > + > tick "Apple Push Notifications service (APNs)" > Register > Download. The file `AuthKey_<KEY_ID>.p8` can be downloaded **once** — keep it safe, and read the key id out of its name. One key serves both APNs environments. |
| `APNS_TEAM_ID` | Apple Developer > Account > **Membership details** (10 characters); the same value as `TEAM_ID` in `iosApp/Configuration/Local.xcconfig`, which the project embeds into `DEVELOPMENT_TEAM`. |
| `APNS_BUNDLE_ID` | The bundle identifier the app is actually built with: Xcode > target *iosApp* > General > Bundle Identifier (`PRODUCT_BUNDLE_IDENTIFIER` uses `METO_IOS_BUNDLE_ID`, default `com.metoly.metochat` regardless of `TEAM_ID`). APNs uses the built value as its `apns-topic`; replacing a previously suffixed bundle ID requires updating this secret. |
| `APNS_ENVIRONMENT` | `sandbox` for signed Debug builds (`Configuration/MetoChat.entitlements` has `development`), `production` for TestFlight/App Store (`Configuration/MetoChatProduction.entitlements` has `production`). The main app Release target selects the production file automatically; no manual edit before Archive. Unset defaults to `production`, so sandbox tokens are rejected and the stored device row can be removed if this secret is omitted. One function deployment sends to **one** environment at a time, even when the `.p8` key permits both. |
| `FIREBASE_ANDROID_APP_ID`, `FIREBASE_PROJECT_ID`, `FIREBASE_API_KEY`, `FIREBASE_SENDER_ID` | The Android app's `google-services.json` (Firebase console > Project settings > Your apps > the Android app): `client.client_info.mobilesdk_app_id`, `project_info.project_id`, `client.api_key[0].current_key`, `project_info.project_number`. These are app build values (`local.properties`), not function secrets. |

### 5.2 macOS: the whole setup as commands

Prerequisites, once: Xcode (App Store, or `xcode-select --install`), Docker Desktop only if you run the
local stack, and

```bash
brew install supabase/tap/supabase
brew install deno                 # only for the function's own tests
brew install --cask temurin@21    # JDK for the Android build (Android Studio brings one too)
```

```bash
cd <repository>
supabase login                                # opens the browser
supabase link --project-ref <PROJECT-REF>     # the ref of your project (it is in the dashboard URL)
supabase db push                              # applies every migration in supabase/migrations
supabase functions deploy send-push

# A random value nobody issues; it goes into the function **and** into Vault (below).
export PUSH_SECRET="$(openssl rand -hex 32)"
supabase secrets set PUSH_WEBHOOK_SECRET="$PUSH_SECRET"

# Keep the two downloaded keys outside the repository, readable only by you.
mkdir -p ~/.config/metochat && chmod 700 ~/.config/metochat
mv ~/Downloads/*-firebase-adminsdk-*.json ~/.config/metochat/fcm-service-account.json   # Firebase
mv ~/Downloads/AuthKey_*.p8 ~/.config/metochat/                                         # Apple
chmod 600 ~/.config/metochat/*

supabase secrets set FCM_SERVICE_ACCOUNT="$(cat ~/.config/metochat/fcm-service-account.json)"
supabase secrets set APNS_KEY_P8="$(cat ~/.config/metochat/AuthKey_<KEY_ID>.p8)" \
                     APNS_KEY_ID=<KEY_ID> APNS_TEAM_ID=<TEAM_ID> \
                     APNS_BUNDLE_ID="$(xcodebuild -project iosApp/iosApp.xcodeproj -target iosApp -showBuildSettings 2>/dev/null | awk -F' = ' '/PRODUCT_BUNDLE_IDENTIFIER/{print $2; exit}')"
supabase secrets set APNS_ENVIRONMENT=sandbox   # Xcode debug builds; `production` when archiving
supabase secrets list
```

The bundle identifier is read out of the project, so set `TEAM_ID` in
`iosApp/Configuration/Local.xcconfig` first (it is part of the built id). `security find-identity -v -p
codesigning` prints the team id in parentheses after each identity, and Xcode > target *iosApp* >
General shows the same bundle identifier.

Vault — no `psql` needed, the linked project runs it through the Management API:

```bash
cat > /tmp/vault-push.sql <<SQL
select vault.create_secret('https://<PROJECT-REF>.supabase.co/functions/v1/send-push', 'notification_push_url');
select vault.create_secret('$PUSH_SECRET', 'notification_push_secret');
SQL
supabase db query --linked -f /tmp/vault-push.sql

# Both names have to come back; without them the triggers dispatch nothing.
echo "select name from vault.decrypted_secrets where name like 'notification_push%';" > /tmp/check-vault.sql
supabase db query --linked -f /tmp/check-vault.sql
```

The four Android build values, straight out of `google-services.json`:

```bash
python3 - ~/Downloads/google-services.json <<'PY' >> local.properties
import json, sys
d = json.load(open(sys.argv[1]))
c = d["client"][0]
print("FIREBASE_ANDROID_APP_ID=" + c["client_info"]["mobilesdk_app_id"])
print("FIREBASE_PROJECT_ID=" + d["project_info"]["project_id"])
print("FIREBASE_API_KEY=" + c["api_key"][0]["current_key"])
print("FIREBASE_SENDER_ID=" + d["project_info"]["project_number"])
PY
```

(`local.properties` also needs `sdk.dir=$HOME/Library/Android/sdk` when the build runs outside Android
Studio.) iOS: write the git-ignored `iosApp/Configuration/Local.xcconfig` and open the project:

```
cat > iosApp/Configuration/Local.xcconfig <<'EOF'
TEAM_ID=<TEAM_ID>
GOOGLE_IOS_CLIENT_ID_PREFIX=<the part before .apps.googleusercontent.com>
METO_NATIVE_APPLE_SIGN_IN=NO
METO_APPLE_CAPABILITIES=YES
EOF
open iosApp/iosApp.xcodeproj
```

Run it: `./gradlew :androidApp:installDebug` (Android), ⌘R in Xcode on a real device (iOS — a Simulator
never receives a real push), `./gradlew :desktopApp:run` (desktop, in-app banners only). The suites:
`./gradlew allTests` and `deno test supabase/functions`.

Before deploying `send-push`, type-check the Edge entrypoint and run its local JWT regression tests:

```bash
deno check supabase/functions/send-push/index.ts
deno test supabase/functions/_shared/jwt_test.ts
```

These tests cover WebCrypto PKCS#8 key import and RS256 signing. EC key import alone does not verify
ES256 JWT signature formatting; neither local test replaces a real APNs/FCM device delivery test.

Check the state with SQL from the terminal, and read the log in the dashboard — the CLI no longer ships
a `functions logs` command:

```bash
cat > /tmp/check-push.sql <<'SQL'
select * from net._http_response order by created desc limit 5;
select * from public.device_tokens;
SQL
supabase db query --linked -f /tmp/check-push.sql
```

Verify: send a message from a second account to a backgrounded app; a notification should appear and
open the chat. Nothing showing up? Check the function log (Dashboard > Edge Functions > `send-push` >
Logs) and

```sql
select * from net._http_response order by created desc limit 5;   -- what the triggers posted
select * from public.device_tokens where user_id = '<user>';      -- what is registered
```

## 6. Auth flows implemented in the app

| Flow | Supabase calls |
| --- | --- |
| Email sign-up | `signUpWith(Email)` with `display_name` metadata, then `verifyEmailOtp(SIGNUP)`; resend with `resendEmail(SIGNUP)` |
| Email sign-in | `signInWith(Email)`; an unconfirmed account is sent to the code screen |
| Forgot password | `resetPasswordForEmail`, then `verifyEmailOtp(RECOVERY)` + `updateUser { password }` |
| Google / Apple (native) | Platform SDK returns an ID token, then `signInWith(IDToken) { provider; idToken; nonce; accessToken }` |
| Google / Apple (browser fallback) | `signInWith(Google/Apple)`, callback handled by `exchangeCodeForSession` |
| Sign out | `signOut()`, falling back to clearing the local session when offline; also clears native provider state |
| Delete account | `reauthenticate()` sends a one-time code to the signed-in user's email, then `postgrest.rpc("delete_account", { p_email, p_code })` verifies the code and erases all server data and `auth.users`, followed by local `signOut()` and `LocalDataEraser.eraseAll()` ([ADR 0036](../docs/adr/0036-account-deletion.md)) |

## 7. Troubleshooting

| Symptom | Cause | Fix |
| --- | --- | --- |
| `supabase db push` stops with **Remote migration versions not found in local migrations directory** and names a version the repository does not have (e.g. `20261027120000`) | The database already has a migration from a branch that is not in this checkout — the history table is ahead of the files. The CLI's printed hint suggests `migration repair --status reverted`, which is **wrong here**: the schema *does* have that migration, and marking it reverted makes the next push try to apply it again | Bring the migration into the checkout, do not un-record it: `git fetch && git merge origin/main` (or `git pull`) so the file exists under `supabase/migrations/`, then re-run `supabase migration list` — the error is gone and the missing *files* (if any) are what a push applies. Repair is only for a migration that was run by hand in the SQL Editor, and then with `--status applied`, never `reverted`. If the push next reports a local migration *older* than the last applied one — the case when a branch was merged after a newer migration landed — insert it deliberately with `supabase db push --include-all` |
| …and the version it names is in **no branch at all** (`git pull` does not help, `git log -S<version>` is empty) | The history row comes from a migration that only ever existed on one machine: `supabase migration new` created it, `supabase db push` recorded it, and the file was deleted or renamed before anyone committed it. The CLI cannot order a version it has no file for, so it refuses to push anything | Do **not** run the printed `--status reverted` hint before knowing what that version ran: repair only edits the history table, it never undoes SQL. Read it first — `select version, name, statements from supabase_migrations.schema_migrations where version = '<version>';` — and check the objects it claims to own (`select to_regclass('public.device_sessions');`). **If the statements are this repository's `20261101120000_device_sessions.sql`**, the schema is already correct and must not run again (that file is not idempotent): `supabase migration repair --status reverted <old version>` and then `supabase migration repair --status applied 20261101120000`, so `supabase migration list` has both sides in step and `supabase db push` reports up to date. **If they are unrelated and nothing collides**, drop the stray row and push: `supabase migration repair --status reverted <old version> && supabase db push`. Do not use `supabase db pull` to silence this — it writes a new migration from the schema diff and records that instead. |
| Chats / friends never load; Logcat shows `PGRST202 Could not find the function public.get_…` or "Database schema is out of date" | The `20261008120000_social_graph_and_conversations.sql` migration has not been applied | Run `supabase db push`, or open Dashboard > SQL Editor > New query, paste the **whole** file and click Run. If it still fails right after applying, run `notify pgrst, 'reload schema';` once. |
| After updating the app, Chats / friends / friend requests stop loading; Logcat shows `PGRST202 … get_my_conversations`, `get_friends` or `get_incoming_friend_requests` with `p_limit` | The `20261010120000_pagination.sql` migration has not been applied | Run `supabase db push` (or paste the whole file into the SQL Editor and run it). |
| After updating the app, the friend list is empty everywhere and searching finds nobody; Logcat shows `PGRST202 Could not find the function public.get_friends(text, text, uuid, integer)` (or `PGRST203` "could not choose the best candidate function") | The client now always sends `p_query`, so it needs the `20261018120000_friend_search.sql` migration: without it the old three-argument `get_friends` rejects the call, and the search box has nothing to answer it | Run `supabase db push`. Client and migration belong to the same commit — the migration alone is harmless, the client alone breaks friend fetching (R-PAGE-8). The search field itself degrades to matching the stored friends while the server refuses. |
| The chat list fails to refresh (*Something went wrong while loading your chats*) after a chat was deleted and started again, or after a new chat was created; Logcat shows `JsonDecodingException … Unexpected symbol 'n' in numeric literal at path: $[0].last_message_attachment_count` | A conversation with no visible message returns null `last_message_*` columns from the list RPCs, and an app built before `20261024120000_empty_chat_preview.sql` declared the attachment count non-null, so one such row failed the whole page | Pull and rebuild (the client now accepts the null), and run `supabase db push` so the RPCs return `0` there. Sending one message in that chat also clears the symptom on an old build. |
| After updating the app, the chat list stops loading and pinning a chat fails; Logcat shows `PGRST202 … get_my_conversations` with `p_before_pinned`, or `search_my_conversations` / `set_conversation_pinned` cannot be found | The `20261027120000_conversation_pinning.sql` migration has not been applied — the client sends the pin flag with every cursor | Run `supabase db push`. The migration alone is harmless (the new argument has a default, so older builds keep paging), while a client without it cannot page the chat list (ADR 0032). |
| After updating the app, the chat list stops loading and archiving a chat fails; Logcat shows `PGRST202 … get_my_conversations` with `p_archived`, or `set_conversation_archived` cannot be found | The `20261028120000_conversation_archive.sql` migration has not been applied — the client sends the archive flag with every page | Run `supabase db push`. The migration alone is harmless (the new argument has a default, so older builds keep paging), while a client without it cannot page the chat list (ADR 0033). |
| Opening a chat shows *Something went wrong* / Logcat shows `PGRST202 … public.send_message` or `get_messages` | The `20261008200000_messaging.sql` migration has not been applied | Run `supabase db push` (or paste the whole file into the SQL Editor and run it). |
| The chat search bar answers *The search could not be completed.*; Logcat shows `PGRST202 Could not find the function public.search_messages` | The `20261018130000_message_search.sql` migration has not been applied | Run `supabase db push`. The chat itself keeps working: a search is a question to the server, so only it waits for the migration (R-PAGE-8). |
| Messages only appear after reopening the chat; typing is never shown | Realtime Authorization for the `conversation:` / `inbox:` topics is missing, or private channels are not allowed | Apply the messaging migration (it creates the policies). Realtime > Settings: private channels must be allowed. Database broadcasts are private, so a public channel would receive nothing. |
| Putting the app in the background logs *"Error while listening for messages. Trying again in 7s"* with a `java.net.SocketException: Software caused connection abort` | supabase-kt's Realtime client, not the app: Android suspends or aborts a background app's sockets, the read fails, and the library closes the socket and reconnects after its 7 s delay (`RealtimeImpl.reconnect`). Nothing is lost — every rejoined channel refetches | Nothing to fix, and nothing to do with push: notifications do not travel over this socket. They arrive through FCM, which starts the app process even when it was frozen or swiped away (ADR 0013); the socket only carries the in-app updates of an app that is on screen. Once Android freezes the cached process the retry loop stops by itself. |
| Sending a photo, video, voice message, document or location fails; Logcat shows `PGRST202 … public.send_message` with `p_kind`, or `Bucket not found` | The `20261009120000_media_messages.sql` migration has not been applied | Run `supabase db push` (or paste the whole file into the SQL Editor and run it). |
| Sticker packs do not appear on another signed-in device, or sticker backup fails with `Bucket not found` / RLS errors | The `20261015120300_sticker_library_backup.sql` migration has not been applied | Run `supabase db push`. Confirm the private `sticker-library` bucket and its `storage.objects` policies exist. |
| A GIF sticker is imported but its backup fails with a `check constraint` / `mime type not supported` error, or sending it fails in `send_message` | The `20261022120000_gif_stickers.sql` migration has not been applied | Run `supabase db push`. The sticker stays in the device library and is backed up on the next sync once the migration is in. |
| Groups fail to refresh with `PGRST202` for `get_my_group_conversations` even though `20261015120400_group_conversations.sql` is listed as applied | The group RPCs may be missing from the database or PostgREST's schema cache | Run `supabase db push` to apply `20261015120600_restore_group_conversations.sql`, which idempotently restores the group SQL objects and refreshes the schema cache. |
| Group photos cannot be saved or membership activity is not shown in chat | The `20261015120700_group_photos_and_membership_events.sql` or `20261015120800_group_photos_and_membership_events.sql` migration has not been applied | Run `supabase db push` and confirm both migrations are applied in order. |
| The in-app banner announces messages, but the notification panel stays empty — with the app in the background or closed | Either FCM delivered nothing (no registered device, the permission denied, wrong project/key, the app was force-stopped, an emulator without Google Play services), or it delivered and the notification was not shown (the user hides notifications / silenced the "Messages" channel). While the app is **on screen** the panel stays empty by design: the banner replaces the OS notification (ADR 0013) | Read the device log first: `adb logcat -s PushService` says *"registered this installation"* once FCM handed over an installation id — but only `PushRegistration` *"Registered this installation for android push."* proves the row was written; *"Removed this installation's push registration: notifications are not allowed (Denied)"* makes the permission the culprit, and only *"FCM delivered a …"* proves the message itself arrived. Then `adb shell cmd appops get com.metoly.metochat POST_NOTIFICATION` (Android 13+; `deny` means blocked) and `select platform, count(*) from public.device_tokens group by platform;` (no `android` row ⇒ nothing to send to), the function log (Dashboard > Edge Functions > `send-push` > Logs) for `FCM_SERVICE_ACCOUNT`/`SENDER_ID_MISMATCH`, and `select * from net._http_response order by created desc limit 5;` for the webhook. |
| iOS receives messages, but Android has signed-in sessions and no `android` row in `device_tokens` | The Android installation never registered a push target; the presence of `FCM_SERVICE_ACCOUNT` in the function does not register a phone. A `200` webhook response with `delivered=0` only means the function handled the event, not that FCM was called. | In Profile > Notifications, grant the device permission; if push is unavailable in this build, put all four `FIREBASE_*` values from the **same Android Firebase app** into the root `local.properties` and rebuild (§5). Open the Android app online. Check `adb logcat -s AndroidFirebase AndroidPushMessaging PushService PushRegistration` for Firebase initialization, FCM registration and *"Registered this installation for android push."* If FCM registered but the row is still absent, inspect the `PushRegistration` RPC error. Use `select platform, count(*) from public.device_tokens group by platform;` to check registration **without reading or sharing device tokens**. Only after an Android row exists should you investigate FCM send errors. The foreground in-app banner does not require that row; background OS push does. |
| The Gradle console warns *Android push is half configured … empty* | Some of the four `FIREBASE_*` values are missing, so the build registers no Android device at all (the app then reports that notifications are unavailable) | Fill in all four from the same app's `google-services.json` (§5.1) and run Build > Sync Project with Gradle Files: values are read from `local.properties` in the **repository root** or from environment variables of the Gradle process (Android Studio launched from the Dock does not see shell exports). |
| `device_tokens` holds the device, but the Edge Function log stays empty, FCM shows nothing and `net._http_response` has no row | The chain broke **before** the function: the message trigger, `pg_net` or the Vault secrets. A dispatch without `notification_push_url` / `notification_push_secret` returns immediately (by design, so the write never fails) and only warns — which the database now writes, see the log | Walk the links: `select tgname from pg_trigger where tgrelid = 'public.messages'::regclass and not tgisinternal;` (trigger), `select extname from pg_extension where extname = 'pg_net';`, `select name from vault.decrypted_secrets where name like 'notification_push%';` (both, step 4), then `select * from net._http_response order by created desc limit 5;` (the answer of the function). Dashboard > Logs also prints *"push: notification_push_url / notification_push_secret are missing in Vault"* for every event since `20261017120000_push_configuration_warning.sql`. |
| **Reply** from an Android notification ends with *"Your reply could not be sent"*, "Mark as read" does nothing, or the notification shows no avatar, no photo and no sticker although the push arrived | The app's session was not usable when the button or the push arrived: a build from before `AuthConfig.android.kt` turned supabase-kt's lifecycle callbacks off (they put the session back to `Initializing` whenever the app left the screen, so every background action waited in vain), or the process slept past its token's end and the refresh failed (offline), or `send-push` is an old deploy that sends no `attachment_path` | `adb logcat -s PushService PushActions PushSession` says which: `PushSession` logs *"The signed-in account was not ready within 5s (auth state …, session …, token …, database owner …)"* — `session Initializing` with the app merely in the background means the old build; `token expired` means the refresh did not go through (check the network, then the Auth logs); `PushService` logs *"Fetching a notification picture failed: …"* when the download itself failed, and nothing about a picture at all when the push carried no `attachment_path` (redeploy `send-push`; `preview_enabled` must be true in `notification_preferences`). |
| No push notification arrives, though the app says notifications are on | Nothing was posted, or `send-push` could not send | Check `select * from net._http_response order by created desc limit 5;` (nothing → the Vault secrets are missing, step 4), then the function log (Dashboard > Edge Functions > `send-push` > Logs) and `select platform, count(*) from public.device_tokens group by platform;` (no row → the app never registered; `adb logcat -s PushRegistration` names the reason: the permission, or `FIREBASE_*` empty in the build). |
| Every start logs *"Default FirebaseApp failed to initialize because no default options were found … google-services was not applied"* | A build from before `AndroidFirebaseApp`: the SDK's startup provider reads the `google_app_id` resource, which only the Google Services plugin generates, so it left the process without a default app until the app built one | Pull and rebuild. The provider is removed from the merged manifest and the app shell initializes Firebase before any component of the process can run — the process a push starts, which has no screen and no registration sync, is the one that needed it. The message alone never blocked FCM (the app initialized Firebase when it first registered); it only made a process without a default app look normal. |
| Push works on Android but not on iOS (or the other way around) | The other provider's secrets are missing; `send-push` skips a provider without configuration | Set the `FCM_SERVICE_ACCOUNT` or the `APNS_*` secrets (step 3). APNs `BadDeviceToken` for a simulator build is expected: an iOS Simulator cannot receive real pushes. |
| Xcode says *"Personal development teams, including …, do not support the Push Notifications capability"* | The build is signed by a free (personal) Apple ID; only a paid Apple Developer Program team can sign the push entitlement (`aps-environment`) and create APNs keys, so a free team can never receive a real push | Either enroll in the Apple Developer Program, or — to keep working without it — set `METO_APPLE_CAPABILITIES=NO` in `iosApp/Configuration/Local.xcconfig`: the build then signs without the entitlement, runs on a device, and simply registers no device for push (banners, deep links and everything else keep working). A Simulator build needs no account at all and can be fed a simulated notification (`xcrun simctl push`), which exercises the app-side path — the system notification opens its `deep_link` — but never the APNs/device-token chain. |
| iOS pushes arrive in a signed Debug build but not in TestFlight / the App Store build (or the other way around) | `APNS_ENVIRONMENT` does not match the signed app: Debug uses the **sandbox** (`api.sandbox.push.apple.com`) with `development` entitlement, while Release/TestFlight uses the production gateway with `production` entitlement | Use `APNS_ENVIRONMENT=sandbox` for Debug or `APNS_ENVIRONMENT=production` for TestFlight/App Store. The iosApp Release target selects `Configuration/MetoChatProduction.entitlements` automatically; do not manually flip the Debug entitlement or reuse a sandbox token for production. Inspect the actual signed archive entitlements and app registration if this still fails. |
| A device registered once and then silently stopped receiving push, with an APNs `BadDeviceToken`/`410` or FCM `UNREGISTERED` in the log | The token was rejected for this environment or installation, so the function deleted the device row (by design) | Fix the cause (APNs environment, Firebase project), then bring the app to the foreground: the registration sync runs again and re-registers the device. |
| The function log says `Unauthorized` and `net._http_response` shows `401` | `PUSH_WEBHOOK_SECRET` and the Vault secret `notification_push_secret` differ (or one is missing) | Set both to the same value: `supabase secrets set PUSH_WEBHOOK_SECRET=…` and `select vault.update_secret((select id from vault.secrets where name = 'notification_push_secret'), '<same value>');` |
| Uploads fail with `new row violates row-level security policy` | The Storage policies of `chat-media` are missing, or the user is not a participant of the chat | Apply the media migration. Storage > Policies must list the three `chat-media` policies on `storage.objects`. |
| Uploading a large video fails with `Payload too large` / 413 | The file is larger than 50 MB (bucket and free-plan limit) | Expected. The app rejects files over 50 MB before uploading; send a shorter video. |
| Maps stay gray / place names never load | No internet access, or OpenStreetMap blocked the request (policy violation or rate limit) | Check the connection. The app sends an identifying User-Agent and at most one geocoding request per second; do not change `AppHttpIdentity` to a generic value. |
| Nobody is ever shown online, or "Last seen" never updates | `20261102120000_last_seen_privacy.sql` / `20261103120000_presence_multidevice_and_reciprocity.sql` have not been applied, Realtime Authorization policies for `online-users` / `inbox:{uid}` private channels are missing, or either user's `visibility` (`everyone` / `friends` / `nobody`, symmetric reciprocity & block rules — ADR 0039) hides presence | Run `supabase db push` (creates `public.user_presence`, `public.user_presence_leases`, `inbox:{uid}` `presence_changed` signals, and `heartbeat_presence` / `disconnect_presence` / `get_peer_presence` / `get_my_online_peers` / `set_presence_visibility`). Check **Profile > Security > Last seen & online** on both accounts and confirm Realtime > Settings allows private channels. |
| The sign-up email contains a **link instead of a code** | The "Confirm signup" template still uses the default `{{ .ConfirmationURL }}`. On free-tier projects created after 3 June 2026 the template cannot be edited without custom SMTP. | Set up custom SMTP (section 2), then Authentication > Emails > **Confirm signup**: replace the body with `templates/confirmation.html` (must contain `{{ .Token }}`). Do the same for **Reset password** with `templates/recovery.html`. |
| Clicking the link confirms the account, but the page does not open | Verification happens on Supabase before the redirect. The redirect to `metochat://auth-callback` only opens on a phone with the app installed, not in a desktop browser. | Nothing is broken: the account is confirmed and sign-in works. Switch to codes as described above. |
| The email link opens `http://localhost:3000/...` | Site URL is still the default, and `metochat://auth-callback` is not an allowed redirect URL, so Supabase falls back to the Site URL | Authentication > URL Configuration: Site URL `metochat://auth-callback`; add the redirect URLs from section 2. |
| `error_code=otp_expired` on a link | The link was already used, replaced by a newer email, or opened by an email security scanner | Use the 6-digit code instead (fix the template above). Unconfirmed users can sign in again to get to the code screen, then tap **Resend code**. |
| "Resend code" shows *We cannot send another email right now* | Email quota reached: the built-in mail service allows **2 emails per hour per project**, shared by sign-ups, resends and password resets. A per-user 60 s window also applies. | Wait, or set up custom SMTP (Authentication > Emails > SMTP Settings) and raise the limit under Authentication > Rate Limits. |
| Sign-up fails with *We could not send the email* (`unexpected_failure: Error sending confirmation email` in Logcat) | Supabase could not deliver through the custom SMTP server. Most often the sender domain is still **pending** verification at the provider, or the SMTP host/port/password is wrong. | Wait until the domain is verified (DNS records can take minutes to hours), or for testing use the provider's test sender (Resend: `onboarding@resend.dev`, which only delivers to your own Resend account address). Check Logs > Auth in the Supabase dashboard for the exact SMTP error. |
| No email arrives at all | The built-in mail service only delivers to members of your Supabase organization | Use an address of a team member for testing, or set up custom SMTP. |
| Android Google sign-in fails, Logcat shows `[28444] Developer console is not set up correctly` or `[10]` | The Android OAuth client is missing or its package name / SHA-1 does not match the installed build, or `GOOGLE_WEB_CLIENT_ID` holds the Android client ID instead of the Web one | Create the Android client with the SHA-1 of the key that signed this build (section 3.1) and use the **Web** client ID in `local.properties`. Changes can take a few minutes to propagate. |
| Google sign-in on Android opens the browser instead of the bottom sheet | `GOOGLE_WEB_CLIENT_ID` is empty, the device has no Google Play services, or no Google account could be used | Expected fallback. Set the client ID and rebuild; on emulators use a "Google Play" system image signed in with a Google account. |
| Apple native sheet stalls after password entry; logs show `AKAuthenticationError -7003` and `AuthorizationError 1001` | Apple did not issue a credential. The built bundle ID may not be enabled for Sign in with Apple on the signing team, the installed profile may be stale/missing the capability, or Apple may not yet have propagated a recent change. `1001` can be a system cancellation, not necessarily a user action. | Match `AKClientBundleID` to the **exact** App ID in the Apple Developer portal, then check the signed app and provisioning profile as in §3.2. Fix/refresh the App ID and profile rather than changing Supabase or the user's password. With a Simulator-only build, signing and Apple-service acceptance cannot be proven. |
| Native sign-in fails with `Unacceptable audience in id_token` (Logs > Auth) | The client ID that issued the token is not in the provider's **Client IDs** list | Add the Web and iOS client IDs (Google) or the bundle ID (Apple) as described in section 3. |
| Native sign-in fails with `Nonces mismatch` | "Skip nonce checks" was combined with a token without nonce, or a stale build | Keep "Skip nonce checks" off and rebuild; the app always hashes the nonce correctly. |

An unconfirmed user who signed up via the app shows as *Waiting for verification* under Authentication > Users.
That is expected. Once the template contains `{{ .Token }}`, sign in with that account: the app opens the
code screen, and **Resend code** sends a new code.
