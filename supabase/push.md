# Push notifications (Android and iOS)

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
| `ATTACHMENT_DELETION_WORKER_SECRET` | Invented here too, independently of the push secret: `openssl rand -hex 32`. The P06-024 function `delete-queued-attachments` refuses any request that does not carry it as `x-metochat-attachment-deletion-secret`; the same value goes into the Vault secret `attachment_deletion_worker_secret` so `dispatch_attachment_deletion_worker()` can send it. See the attachment-deletion worker in [Storage, retention and erasure](storage.md). |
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

