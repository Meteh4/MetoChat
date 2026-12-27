<!--suppress SpellCheckingInspection -->
# Supabase backend

MetoChat uses Supabase for its whole backend: authentication, database, RPCs and Realtime. Everything here is versioned;
changing the schema through the dashboard is forbidden (see `PROJECT_RULES.md` §8.3).

> **Current state — plaintext messaging (ADR 0087, 2026-12-27).** There is no end-to-end
> encryption: `20270119120000_plaintext_messaging.sql` removed the sealed/MLS server surface, so
> message content and attachment files are stored as the client sent them and the server can read
> them. The removed design's record lives in [Backend history](history.md); the documents linked
> below describe the current schema. Applied migrations are never edited.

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

## Backend documents

This file is the entry point: connect the app, apply the configuration, and troubleshoot.
The material that used to live here as numbered sections now sits next to its subject:

| Document | Covers |
|---|---|
| [Authentication](auth.md) | Google/Apple sign-in setup and the app's auth flows |
| [Schema](schema.md) | Tables, RPCs and error codes — the declared schema |
| [Storage, retention and erasure](storage.md) | Delete-for-me retention, the attachment registry, the deletion journal |
| [Operations](operations.md) | The operator boundary: grants, RLS, truncate guards, function lifecycle, live read-back (guarded by `tools/verify-operator-boundary-doc.py`) |
| [Push notifications](push.md) | FCM/APNs setup, function secrets, preview behaviour |
| [Backend history](history.md) | Historical: the removed MLS device directory, kept verbatim |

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
| iOS receives messages, but Android has signed-in sessions and no `android` row in `device_tokens` | The Android installation never registered a push target; the presence of `FCM_SERVICE_ACCOUNT` in the function does not register a phone. A `200` webhook response with `delivered=0` only means the function handled the event, not that FCM was called. | In Profile > Notifications, grant the device permission; if push is unavailable in this build, put all four `FIREBASE_*` values from the **same Android Firebase app** into the root `local.properties` and rebuild (see [Push notifications](push.md)). Open the Android app online. Check `adb logcat -s AndroidFirebase AndroidPushMessaging PushService PushRegistration` for Firebase initialization, FCM registration and *"Registered this installation for android push."* If FCM registered but the row is still absent, inspect the `PushRegistration` RPC error. Use `select platform, count(*) from public.device_tokens group by platform;` to check registration **without reading or sharing device tokens**. Only after an Android row exists should you investigate FCM send errors. The foreground in-app banner does not require that row; background OS push does. |
| The Gradle console warns *Android push is half configured … empty* | Some of the four `FIREBASE_*` values are missing, so the build registers no Android device at all (the app then reports that notifications are unavailable) | Fill in all four from the same app's `google-services.json` (see [Push notifications](push.md) §5.1) and run Build > Sync Project with Gradle Files: values are read from `local.properties` in the **repository root** or from environment variables of the Gradle process (Android Studio launched from the Dock does not see shell exports). |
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
| Apple native sheet stalls after password entry; logs show `AKAuthenticationError -7003` and `AuthorizationError 1001` | Apple did not issue a credential. The built bundle ID may not be enabled for Sign in with Apple on the signing team, the installed profile may be stale/missing the capability, or Apple may not yet have propagated a recent change. `1001` can be a system cancellation, not necessarily a user action. | Match `AKClientBundleID` to the **exact** App ID in the Apple Developer portal, then check the signed app and provisioning profile as in [Authentication](auth.md) §3.2. Fix/refresh the App ID and profile rather than changing Supabase or the user's password. With a Simulator-only build, signing and Apple-service acceptance cannot be proven. |
| Native sign-in fails with `Unacceptable audience in id_token` (Logs > Auth) | The client ID that issued the token is not in the provider's **Client IDs** list | Add the Web and iOS client IDs (Google) or the bundle ID (Apple) as described in section 3. |
| Native sign-in fails with `Nonces mismatch` | "Skip nonce checks" was combined with a token without nonce, or a stale build | Keep "Skip nonce checks" off and rebuild; the app always hashes the nonce correctly. |

An unconfirmed user who signed up via the app shows as *Waiting for verification* under Authentication > Users.
That is expected. Once the template contains `{{ .Token }}`, sign in with that account: the app opens the
