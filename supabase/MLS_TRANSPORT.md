# MLS development transport — deployment is not end-to-end acceptance

On 2026-11-05, an initial read-only check found migrations through `20270114120000`.
**A subsequent read-only check, after the operator reported that the guarded CLI command
refused, found `20270115`, `20270116` and `20270117` recorded in order** on the linked
DEVELOPMENT project `wflcfgmqwymgqnuuxwqc`. The version names and stored SQL prefixes
agree with the three repository files (not a full byte-for-byte comparison); the
target-activation and epoch-activation RPCs exist. The
migration ledger contains no installation timestamp, so this does **not** establish who applied
them or whether the failed wrapper invocation reached an apply phase. Do **not** rerun the push
or repair the ledger. The read-only check found **zero pending epoch Commits** for two
participant-bearing enabled MLS sessions; schema does not publish a missing signed Add/Welcome.

`20270112120000_mls_initial_sender_activation.sql` removes the initial sender's
all-recipient-ACK requirement only after a complete immutable Welcome and fresh roster check;
it does not weaken successor Commit gates. The isolated PGlite suite passes, but no live
PostgreSQL concurrency or product/device test has run. The optional
`tools/deploy-mls-recovery-migrations.py` guard
requires Supabase CLI 3.0.0+, checks the explicit remote project and exact migration suffix,
skips Vault/roles/seeds, and classifies CLI errors without echoing raw output. Its offline tests
passed; the CLI is unavailable in this sandbox, and this agent performed no migration writes.
**The guarded push is not needed now that these versions are recorded.** This remains schema
evidence, not native send/decrypt, old-key recovery or zero-signer independent rejoin.
`reopen_mls_direct_conversation` is installed there for explicit caller-only reopening. The
revision-isolation migration changed the legacy device-key trigger and added a guarded recovery
RPC, but did NOT update any existing group, receipt or MLS session. The earlier stranded group
was removed in an authorized dev cleanup. A later read-only inspection found one active MLS
2-person/2-installation group at epoch 1 and revision 3; that does NOT establish a working
self-leave or cross-device MLS flow. A read-only inspection found the 09/10 records,
the new session-bound RPCs, and RLS-enabled leave tables without authenticated table
SELECT/INSERT grants. This is deployment evidence, NOT live concurrency or device acceptance.
ADR 0058 now selects automatic first-contact acceptance with
**no** QR/code/“verified” user ceremony. The first server-observed signer is not independently
authenticated; the native signed-tree/live-relay/epoch/pending/outbox checks still gate sends.
Do not treat this dev installation as a production release switch until current Android, iOS and
Desktop builds, Commit/recovery/media behavior, first-contact risk review and real cross-device
end-to-end tests pass. In particular, a database
cannot prove an opaque MLS Welcome or Commit is valid.

- `20261202120000_mls_device_key_packages.sql`: current GoTrue installation directory, Ed25519
  key registration and single-use KeyPackage publication/claim. An unregistered or new session
  blocks bootstrap rather than disappearing from the roster.
- `20261203120000_mls_application_transport.sql`: disabled-by-default MLS session state, an
  isolated opaque application-message relay and legacy downgrade guards. The app has a guarded
  route, but it is unavailable without a native session provider.
- `20261204120000_mls_initial_welcomes.sql`: conversation-, bootstrap- and sender-device-bound
  claims (exact lost-response retries return the same KeyPackage), a single immutable ciphertext
  Welcome addressed to **every other enrolled installation**, a
  per-installation keyset-paginated offline inbox, exact sender confirmation and a routing receipt.
  A receipt alone does not attest a successful native join and does not enable messaging. A later
  membership change requires ordered MLS Commits, not a second initial Welcome.
- `20261205120000_mls_pending_legacy_guards.sql`: immutable MLS-from-creation marker, new
  direct/group creation RPCs without plaintext group names or legacy member-added messages,
  and legacy message/media/title/URL-unfurl guards **from creation onward** (including while a
  Welcome is pending). A former legacy conversation cannot be relabelled MLS-only. A group must
  use a future native-encrypted title path. A session cannot be inserted without a matching
  initial Welcome or advanced beyond epoch 1 until the later ordered Commit transport and its
  exact receipt-gated successor epoch are present. These are server-side *downgrade checks*, not
  a proof of MLS validity or readiness to activate.
- `20261206120000_mls_client_routing_requirement.sql`: participant-scoped, fail-closed client
  routing for MLS-only conversations, including the interval before the first Welcome.
- `20261207120000_mls_initial_activation.sql`: only the enrolled original sender can activate
  the exact epoch-1 group after **every** target installation has acknowledged its Welcome and
  the participant and device snapshot still matches. A server receipt is not native MLS proof;
  a native group must first be re-opened with owner-bound first-observed signer pins.
- `20261208120000_mls_forward_inbox.sql`: ordered application-message cursor and join boundary;
  a new device cannot read earlier opaque wire rows. This is separate from UI timeline paging.
- `20261209120000_mls_only_new_conversations.sql`: revoke authenticated access to legacy
  plaintext-capable direct/group creation and old group title/photo/membership RPCs. These
  permissions must not be deployed alone as a purported working E2EE release. The protected
  creation RPCs remain available but cannot encrypt a group title or run without a native store.
- `20261210120000_mls_notifications_and_reads.sql`: MLS read/clear cursors in committed delivery
  order, an account badge that includes unread MLS wires, and an identifier-only `mls_message`
  push event. The Edge Function rechecks current membership, join/read/clear order, mute and
  preference switches before sending an intentionally generic alert. The provider payload also
  carries the recipient ID from the service-role device lookup: Android refuses MLS alerts/reads
  for a different signed-in owner and persists order-only read boundaries to suppress older FCM
  alerts after restart; iOS checks the signed-in recipient before a silent read dismissal. Older
  Edge deployments without this recipient field are intentionally rejected by Android. The old
  plaintext group invitation trigger is suppressed for MLS-from-birth/protected groups. Android recognizes the
  MLS protocol marker and rejects legacy inline reply/unauthenticated mark-read routes. The
  Android-only native MLS actions described below are distinct; iOS receives the generic APNs
  alert. This does **not** make the opaque server wire decryptable or prove APNs
  device delivery.

**Development push deployment (2026-11-03):** The linked dev database had the MLS push
trigger, pg_net and Vault webhook configuration, but the deployed `send-push` v14 function did
not handle `mls_message`: six of six recent webhook responses were HTTP 200 with
`ignored: unknown_type`. One current Android push registration and FCM secret name were present;
secret values and tokens were not inspected. The MLS-only `send-push` bundle was deployed as
v15 with JWT verification disabled for the authenticated pg_net webhook. An identifier-free
`mls_message` smoke call through the actual database dispatch returned HTTP 200 with
`ignored: missing_ids`, proving the dev function then took the MLS route without addressing any
user or provider. The historical failed events were **not** replayed. On 2026-11-04 the linked
DEVELOPMENT `send-push` was updated to ACTIVE v18 with the pinned `scripts/bundle-send-push.sh`
(esbuild 0.28.2, deploy-body SHA-256
`015cd46290bdb47b12979bb21cb928f8a8fad0ff11168a8b3454535047bb9971`). Node source,
raw and deployed-body bundle entry tests passed against fake FCM, and the live function readback
shows the `mls_message` branch, FID targeting, correct OAuth grant type, and neutral `New message`
alert; MLS plaintext/media keys are absent from provider data. No post-v18 trigger-path smoke or
real FCM/APNs delivery was performed. This does not prove that FCM accepted a real send, Android
displayed it, or APNs is configured/delivered; no iOS token or APNs secret is recorded on this
dev project. When Android is foregrounded, the service
intentionally suppresses OS push in favor of in-app announcements; an open conversation is
also suppressed by the in-app notification center. The center now reads BOTH direct and group
lists and opens each candidate with the chat lists' owner-bound native MLS preview opener; it
never turns an unauthenticated relay preview into an MLS banner. Stale server activity is used
only to avoid opening old chats on each signal; a recent candidate still requires authenticated
native content. One unreadable conversation or failed list RPC does not silence the others.
New common Kotlin tests for foreground announcements, locked vaults, stale rows and account
switching are written but could not be run in this environment (no JDK/Gradle). Desktop has no
push-provider token and uses its own local notification path when the window is not focused.
Foreground banners and real-device background FCM/APNs display remain unverified.

**Android MLS background preview (code written; Kotlin/Android tests NOT run):** The FCM
payload and provider alert remain generic. The Android receiver first erases every provider
preview/title/avatar, waits for the published local owner, checks current preview preferences
and the server-scoped conversation kind/mute, and opens only the exact latest completed, visible
native message with matching recipient, conversation, message ID and delivery order. Unknown,
locked, timed-out, stale, hidden or silent events keep generic wording. The notification builder
now retains that separately authenticated in-memory preview rather than resetting it to the
provider's generic line. Image/album/video-poster/uploaded-sticker references are opened only
from that native message, with their optional authenticated caption; a local kind label remains
when no raster can be opened. Android decrypts the sealed Storage object into its private cache,
decodes it to a bounded thumbnail, and silently updates the SAME still-active notification with
a hash-named PNG through its notification FileProvider. Provider `attachment_path`, key, media
metadata and caption never enter this path. The PNG is local plaintext available to Android's
notification panel when the user permits previews; unused images are removed after canceled
updates, the cache is cleared on sign-out or reconciled against the new owner on a detected
account switch, and older entries are pruned after two days. Opaque owner-scoped names allow
old/unknown cache files to be deleted without racing a current owner's pending thumbnail;
published old-format files survive only when referenced by that owner's active notification.
The backup-excluded read-cursor preferences also remember the last notification owner so a
cold FCM process can reconcile old unowned alerts before posting a new owner's MLS message;
sign-out clears that marker. Text/audio/generic MLS alerts do not wait for image decoding on
their first post. AFTER that post, FCM can try an authenticated image for at most two seconds.
If native catch-up is late, the protected group title is briefly unavailable, or the image
cannot be opened promptly, a non-expedited, network-constrained WorkManager job may silently
replace the line/title or add a photo/album/poster/sticker visual to the SAME active alert. Its durable row has owner/chat/message/order/kind/timestamps/badge only,
expires after ten minutes, and rechecks current account, consent, policy, channel and order.
Android 24–30 gets no second foreground-service notification. This update is best-effort, not
a guarantee that a raster appears before the job expires. The group's title comes only from
the native owner-bound TitleChanged index after current preview consent; a missing title leaves
the authenticated message body, and neither title nor media key enters FCM, WorkManager data,
our thread extras or a shortcut label. Rich posts also recheck the channel, owner and active
message/order. First-release Android message/mention pushes without an explicit MLS
protocol marker are dropped, not passed to the legacy provider-text/image notification path;
social alerts and legacy read/clear cleanup remain separate. Neither FCM/APNs nor Storage
receives the decrypted image or caption.
The separate Reply button queues an MLS-only owner-bound outbox delivery and refuses any later
legacy routing; it does not echo the typed plaintext back into the panel after consent may have
changed. Mark as read checks the exact owner/message/order against native protected history and
calls `mark_mls_conversation_read_confirmed`; a mismatch, offline failure or unconfirmed order
leaves the alert/read cursor intact. Per-message PendingIntents reject stale actions on newer
messages. No plaintext Edge/FCM/APNs or Room preview field was added. Kotlin/Android tests have
NOT run here. Photo appearance, action UX, lock-screen, consent and cross-account behavior,
foreground/background delivery and native group decoding still require real-device acceptance;
iOS APNs remains generic.

Manual source/artifact check, without a CI/CD pipeline or real push providers:

```sh
scripts/bundle-send-push.sh
node --experimental-transform-types supabase/functions/send-push/mls_entry.test.mjs
SEND_PUSH_BUNDLE=/tmp/send-push.mjs node --experimental-transform-types supabase/functions/send-push/mls_entry.test.mjs
SEND_PUSH_BUNDLE=/tmp/send-push.deploy.mjs node --experimental-transform-types supabase/functions/send-push/mls_entry.test.mjs
node --experimental-transform-types supabase/functions/send-push/provider_errors.test.mjs
```

The Node-only source and bundle tests exercise a generic MLS payload to a fake FCM endpoint,
plus silent-action/read suppression. The provider-error test confirms that fake tokens/response
bodies do not enter Edge logs. `.arena/` is temporary and must never be committed. Building a
bundle locally does not deploy it; a manual dev Edge deployment and a safe trigger-path readback
are separate steps. Do not send test notifications to users or replay previous pg_net jobs.

- `20261211120000_mls_key_package_availability.sql`: an authenticated installation can count
  its unclaimed, unexpired KeyPackages and confirm the exact public ref/wire/expiry after a lost
  publish response, even if one was subsequently claimed. No other installation can inspect
  or confirm its inventory; the server's answer is not independent identity proof.
- `20261212120000_mls_encrypted_media.sql`: separate private `mls-media` bucket, strict
  conversation/sender/client/generated-index `.bin` paths, active-session/member checks,
  session-bound uploads and ciphertext-only MIME. Legacy `chat-media` uploads stay blocked for MLS-from-birth
  conversations. An honest client encrypts before upload and keeps the per-object key, real
  filename, caption, MIME and plaintext length inside the MLS application wire; the server **cannot
  attest** that a malicious authorized uploader supplied ciphertext rather than raw bytes. MLS
  objects cannot be updated or deleted by a client: a native outbox attempt may publish later.
  Unreferenced encrypted-upload retention needs a reviewed lifecycle policy; no existing Storage
  data is deleted by this migration.
- `20261213120000_mls_opaque_export.sql`: service-role-only, current-participant MLS wire
  export RPC. Every page enforces the account's committed delivery-order join and clear bounds;
  leaving removes access, and rejoining cannot recover earlier wires. The DSAR Edge worker
  publishes `mls_messages.json` with opaque wires and public routing metadata in its 24-hour
  archive, not the native vault or private MLS keys. It does not generate MLS attachment URLs:
  their keys and references live inside native-authenticated payloads, not readable server rows.
  This cannot restore the owner's MLS timeline on another installation and is not a backup.
- `20261215120000_mls_confirmed_read.sql`: an authenticated MLS read RPC returns the exact
  committed delivery order or zero for a no-op; the older void `mark_conversation_read` RPC
  remains intact. The client compares the returned order with its native authenticated receive
  cursor before updating Android's owner-scoped no-backup alert boundary or iOS's delivered-alert
  cleanup, without waiting for its own silent push. Offline, zero-order, mismatched or refused
  receipts do not update the OS. The isolated PGlite read suite passed, and the migration is installed on dev, but Kotlin/platform
  wiring has not been compiled or device-accepted here; iOS may
  still show a delayed APNs alert while suspended.
- `20261218120000_mls_epoch_commit_transport.sql`: the first forward-only, **server-side**
  successor-epoch relay. A native author claims one-time KeyPackages bound to its device,
  conversation and Commit ID for each new installation. A Commit shares the same committed
  delivery-order sequence as application wires; removed devices are not targets, retained
  devices (including the author) get an ordered Commit, and newly added devices obtain a
  target-only encrypted Welcome. The old application-only receive RPC is disabled for that chat
  as soon as a Commit is published, even if an old client guesses a cursor beyond it. Publication
  freezes old/new rosters, sender keys, revisions, version and
  exact opaque wires. New application messages and private-media uploads pause while an epoch
  is pending; receipt-gated activation advances exactly one epoch and refuses roster drift,
  missing/forged targets, stale authors and skipped epochs. Joins/rejoins record the latest
  Commit or message position; changed or revoked installations cannot use the app feed or
  private-media policy to fetch later wires. RPC grants and private tables require the exact
  active installation. Neither the SQL receipt nor the opaque wire is proof that OpenMLS
  performed a transition. The product now routes same-roster and changed-roster Commits through
  their distinct native processors on one ordered feed, merging the ratchet and cursor before an
  ACK; a fresh installation can validate and ACK its own KeyPackage-backed successor Welcome.
  The native sender stages optional Welcome/Commit bytes after a durable pre-claim intent.
  These new Rust/Kotlin changes have NOT been compiled or device-tested. Server state alone must
  never justify an ACK or activation. PGlite tests cover the relay and role stubs; live PostgreSQL
  concurrency, group add/leave/title/photo UI and cross-platform acceptance remain open.
  Installed on the linked dev project.

`core:network` has RPC transport for these rows and MLS-from-birth conversation creation.
`core:data` reserves each public bootstrap retry ID in the owner-bound Room metadata table
**before** the first KeyPackage claim; ratchets, trust pins, encrypted drafts and Welcome bytes
must instead live in ONE OS-protected native session store. The used direct-chat repository now
calls only the MLS-from-birth provisioner. If that native store has not enrolled this owner and
installation, it refuses creation **before** calling any RPC. A conditional foreground/reconnect
loop joins and ACKs recipient Welcomes and retries durable sender activation when a native store
is installed. MLS text send, including replay of a previously committed wire, requires an
owner-bound native signed-tree and active relay roster/epoch check on every send and retry.
The group repository now routes a chosen title through the native v11 creation intent,
client-ID-bound MLS title sender and idempotent MLS-from-birth RPC. No UI success is returned
until the native history contains the exact acknowledged title. It never drops the name to
create an unnamed legacy group; an absent vault, activation/roster wait or uncertain
confirmation leaves a retryable protected intent and reports an error. The foreground lifecycle
retries it under the same account and installation. An admin removal or single-/multi-friend
addition reserves a native Commit intent before the role-checked, no-plaintext mutation RPC
and uses the common feed/ACK/activation retry. A separate admin-authorized role-only path
changes no MLS tree or content. Self-leave now uses the separate unaccepted request/Commit path
above; plaintext group-photo upload remains blocked.
Protected rename likewise prepares a bound MLS event only after native group, MLS
routing, admin and signed-tree/live-relay sender checks; opened titles are projected in memory
from owner-bound SQLCipher, never relay/Room title. The v12 native opaque-reference index now
looks up authenticated title records beyond the former 500-message preview scan, skips locally
hidden titles and backfills authorized completed v11 history. This index and the named-creation/
private-title flows have NOT been compiled or run on devices. Protected photo metadata remains
open. Recipients now require an immutable server snapshot
of the author's ADMIN role at the exact send transaction in addition to the authenticated MLS
sender and content; a regular member's forged title is suppressed without blocking the next MLS
message. The snapshot is trusted server role authority, NOT a cryptographic role signature or
independent device identity proof. The native roster/epoch/outbox checks still block unsafe sends.

- `20261219120000_mls_membership_state_roster.sql`: updates the authenticated,
  participant-scoped state RPC to return the FROZEN predecessor roster. A prospective device
  directory must not be mistaken for the existing MLS epoch. The target and signer are still
  validated in the local OpenMLS tree; a server reply is not identity assurance. Its isolated
  state/authorization regression and the 16-case PGlite suite pass. Installed on the linked dev project.
- `20261220120000_mls_group_removal.sql`: an authenticated group admin can remove a non-admin
  account (with at least two remaining MLS devices) without storing a legacy member-removed
  message. The exact Commit ID, author, previous epoch and old/new rosters are durably bound
  to the participant revision bump; a lost RPC response retries without deleting twice. The
  server refuses direct participant edits and a competing publisher for that mutation, but it
  **cannot** attest that the author actually reserved a native intent or signed the Commit.
  The Kotlin caller stores the intent FIRST, retries it on reconnect, and sends no
  application content until its signed tree and live roster/epoch agree. Isolated authorization, guard, replay, no-plaintext and ACK/activation
  regression passed. Live migration and native builds NOT run.
- `20261221120000_mls_group_addition.sql`: an admin can request an authorization-checked,
  read-only prospective roster for exactly one accepted friend; every target installation must
  have a live enrolled directory key and an unclaimed KeyPackage that stays valid for at least
  one minute. Planning and locked application refuse known-depleted devices without mutating
  participants; another conversation can still claim a package afterward. The group-add RPC
  takes a native-reserved Commit ID and
  the exact prospect, locks/rechecks the friend and complete current roster, then inserts the
  participant without a plaintext system message. A protected ledger binds author/device,
  target, old epoch, revision and rosters. Only that ID can claim the target's one-time packages
  or publish the corresponding Commit; a failed rival claim rolls back without consuming a key.
  The old unbound package-claim RPC is no longer granted to authenticated clients. A new
  initial-Welcome claim after a published Welcome or MLS session is blocked as well, so a
  fabricated bootstrap ID cannot drain the participant's packages. The security-definer
  initial/epoch claim wrappers retain the helper's owner-side execution privileges. Lost RPC
  replies retry the *same* ID, never plan/insert a second addition. The 17-case isolated
  PGlite suite passed, including the two-installation target, permission denial, exact retry,
  rival claim, Welcome/ACK/activation and pre-join access boundary. SQL cannot verify the
  opaque bytes are a signed OpenMLS Commit or attest the local reservation/real human identity.
  The original single-friend Kotlin path remains supported; the batch extension described
  below supersedes its former one-person picker. It has NOT been compiled or exercised on a
  device. This migration is installed on the linked dev project.
- `20270103120000_mls_atomic_group_multi_add.sql`: the authenticated admin can plan a
  canonical set of two or more accepted friends with every enrolled installation, then use ONE
  owner-bound native Commit reservation and ONE atomic participant mutation to add all of them.
  The planner refuses a known-depleted or nearly expired target KeyPackage, and the mutation
  rechecks before inserting participants. This avoids one predictable group-wide stall but is
  NOT a package claim or a concurrency guarantee: another chat can claim a package afterward.
  The single-target route stays available. The existing protected addition ledger binds the
  sorted account IDs, old/new rosters, epoch, author/device and revision increment by target
  count; the KeyPackage claim guard admits only the frozen target devices for the same Commit.
  An unknown RPC reply retries that identical Commit, not a new plan or partial participant
  insert. The common Commit/Welcome feed and ACK/activation path is unchanged. The picker and
  repository pass their entire selection to the Kotlin coordinator, but Kotlin/native builds
  and product multi-device tests have NOT run. The isolated real-migration SQL test and full
  manual PGlite chain passed 22/22 groups; this does NOT attest MLS signatures or live
  PostgreSQL concurrency. This migration is installed on the linked dev project. The signed
  native tree and live relay checks remain; no plaintext group system event is introduced.
- `20270104120000_mls_atomic_epoch_package_claims.sql`: the complete, canonical set of new
  installations for ONE reserved changed-roster Commit is claimed in ONE PostgreSQL transaction.
  The function checks the active sender, frozen predecessor, complete live target roster and
  exact device/revision/signer JSON before delegating each claim to the existing bound RPC. A
  missing last target (`ML009`) rolls back every earlier claim, including its Commit-ID binding.
  The KMP author sends one batch for 2+ new devices, checks result count/order/credential and
  stages no native Commit on a malformed or incomplete result. The one-device RPC remains; old
  clients can still partially claim sequentially, so this is not a global protocol cutover.
- `20270105120000_mls_atomic_initial_package_claims.sql`: the analogous initial Welcome RPC
  checks the exact current non-sender device set and holds the conversation lock across all
  bootstrap-bound claims. Last-device depletion rolls back the first device; refill and exact
  bootstrap-ID retry return the original rows. The product creator uses this batch for 2+
  recipients, validates all rows before creating a native Welcome, and keeps the single-target
  route for a one-device direct chat. Neither SQL wrapper proves MLS signatures or independently
  approves a human identity. The real-migration PGlite tests and full chain passed 23/23; these
  migrations are installed on dev, but Kotlin/native/device and live-concurrency tests have NOT run.
  The signed-tree/live-relay gate and self-leave constraints remain unchanged.
- `20270106120000_mls_explicit_direct_reopen.sql`: an authenticated, explicit New Chat action
  can unhide only the caller's existing MLS-from-birth direct chat. Neither a background birth
  retry nor the peer's own hidden/cleared preference changes. The client calls this only after
  its owner-bound native group matches the enabled relay. It never authorizes an MLS send.
  The SQL fixture tests its permissions and retained history; the function and its migration
  history entry are installed on the linked dev project.
- `20270107120000_mls_group_revision_isolation.sql`: legacy `device_keys` mutations still
  rotate legacy group sender keys, but can no longer advance the independent initial MLS group
  revision. An earlier linked dev initial Welcome was stranded (live 7 versus published 3)
  before the authorized cleanup; applying this migration alone did NOT repair that row.
  The only recovery RPC requires the
  original authenticated creator installation, exact published bootstrap, unchanged live MLS
  roster and initial group membership, and no MLS session/Commit/message or legacy group key/
  message. It restores only the stale counter and does not synthesize a native group, ACK or
  encrypted title. A new client first compares its owner-bound prepared Welcome against the
  immutable published one, then requests guarded repair and waits for every recipient's real
  native join/ACK before ordinary activation. The isolated full SQL suite passed 27/27; Kotlin,
  native, Android/iOS/Desktop interoperability and live PostgreSQL concurrency were not run.
- `20270108120000_mls_group_self_leave.sql` (**recorded on dev; device acceptance OPEN**):
  a current signed-in installation may record its OWN leave request as metadata without a
  plaintext system event or a local-only hide. A remaining member's foreground worker reads
  that request and stages/publishes the existing owner-bound native account-removal Commit;
  the exact server mutation permits a non-admin ONLY for that requester and atomically promotes
  the last administrator's successor. The request or SQL participant deletion is still
  **pending** until all retained devices ACK under that original migration's gate and the MLS
  epoch activates; the installed `20270117` migration narrows this to the author's own
  Commit ACK (plus every target Welcome ACK, if any). Status reads require
  the requesting device session, but do not themselves request an exit. A two-person group may
  rekey to one signed leaf; empty groups are forbidden and initial group birth remains >=2.
  A later addition can start from the singleton predecessor; a fresh Welcome recipient cannot
  import earlier epoch keys. An old leave request is cleared by a real protected rejoin so it
  cannot remove a new membership. The isolated real-migration SQL suite passes, including
  retry/role/receipt/send/denial cases; SQL only transports opaque placeholder bytes, not
  verified OpenMLS signatures. Rust singleton Commit/Welcome and Kotlin UI/reconciler tests
  have not been built or run here. Live PostgreSQL RLS/concurrency, native rejoin of a previously
  removed device into that SAME group and Android/iOS/Desktop device acceptance are open.
  This migration alone cannot close a sole member's group; see the next migration.
- `20270109120000_mls_group_last_member_shutdown.sql` (**recorded on dev; device acceptance OPEN**):
  after an exact, ACKed peer Remove Commit has activated a one-account successor, its final
  member may explicitly consent to terminate server membership without fabricating a
  zero-leaf OpenMLS Commit. The original one-leaf session is retained as a historical snapshot;
  the final participant is deleted only in the same transaction as an opaque closure record,
  leaving no account authorized to send, read or rejoin. No plaintext row or local-only hide
  substitutes for that terminal result. A previously recorded leave request is the ONLY way
  a foreground worker/pending-sheet retry may finish an exit after that account becomes sole
  member; a forged queue or stale status alone cannot create new consent. A read-only status
  distinguishes `pending` from `left`, and exact retries do not remove anyone twice. The
  isolated SQL regression covers both terminal paths, session/outsider denial, activation
  order and the inability to send from the former MLS epoch. Its wires are synthetic; native
  builds, Kotlin tests, live PostgreSQL races and device acceptance remain open. The exact
  `20270109120000` migration version is recorded on the linked dev project; this does not
  establish that an app has successfully called it.
- `20270110120000_mls_group_immediate_self_leave.sql` (**recorded on dev; device acceptance OPEN**):
  supersedes the earlier wait-for-peer UX. A person's own authenticated device-session request
  atomically records consent and REMOVES their server participant row. `Left` is returned only
  after that transaction; no peer approval, silent local hide, plaintext member event, or
  fabricated MLS Commit is involved. The server immediately denies the former member's
  reads and writes. The old MLS snapshot remains immutable while the remaining accounts' old
  epoch is frozen for new application sends. Their foreground worker batches every completed
  independent exit into ONE durable, peer-authored native Remove Commit, retaining the
  existing package/ACK/activation guard. A final member can close the group without waiting
  for that rekey because there are no recipients. The next genuine membership admission clears
  the old leave record; stale consent never authorizes a new removal. An unrelated in-flight
  epoch Commit may cause a transient fail-closed retry, not a request for anyone's approval.
  The isolated SQL suite covers this handoff with synthetic wires; native signed-tree and
  Kotlin device builds, live PostgreSQL RLS/concurrency, and product acceptance are OPEN.
  The exact `20270109120000` and `20270110120000` migration versions are recorded on
  linked dev. This read-only check did not exercise their concurrency or an app exit.
- `20270111120000_mls_group_rejoin_exit_boundary.sql` (**recorded on dev as of 2026-11-05;
  isolated SQL passed, native/Kotlin/device acceptance OPEN**): stores a server-authenticated, per-device
  historical exit epoch/revision before a later rejoin clears the old leave consent. A narrow
  SECURITY DEFINER RPC returns that boundary only for the signed-in owner of the exact prior
  installation, with an active session, pending recipient Welcome, matching single-use
  KeyPackage and current participation. The native v14 SQLCipher store can transactionally
  archive the old OpenMLS provider data *before* using the public staging API for the new
  Welcome. Old confirmed messages remain local history; abandoned outbox/inbox/rotation and
  membership work cannot leak into the new epoch segment. The skipped epochs remain inaccessible.
  No relay-supplied Welcome can replace an extant group without the matching exit proof; ACK is
  persisted locally only after native acceptance. A new KMP foreground receiver path requests
  the RPC and passes the proof through the owner-bound v2 ABI. The isolated migration suite
  exercises backfill, source/destination device and session constraints, KeyPackage reuse,
  trigger preservation and clear-on-rejoin. Native OpenMLS/SQLCipher history, rollback and ABI,
  and KMP tests were written but could not be compiled or run in this sandbox. An absent RPC
  fails closed for same-installation rejoin; it is not an invitation to bypass the proof.
- `20270115120000_mls_late_epoch_delivery.sql` (**recorded on linked dev; device acceptance OPEN**):
  the exact signed-in retained installation can discover activated, unacknowledged Commit hints
  and fetch the historic Commit from its ordered feed. A new installation can read only its own
  targeted encrypted Welcome after same-membership rotations, never after a changed membership,
  exit/revocation, or a different session. Native acceptance and the exact cursor must precede
  ACK; the closed-chat worker stops before later application messages and does not reapply older
  hints after one verified sequential catch-up. The full isolated PGlite suite passes, including
  direct/group and session/changed-membership regressions; Kotlin tests were added but NOT run
  here. This delivery migration alone does not change the successor all-ACK activation guard
  or enable independent offline rejoin; no placeholder SQL wire proves native encryption.
- `20270116120000_mls_offline_rotation_activation.sql` (**recorded on linked dev; device acceptance OPEN**):
  for a strict same-roster, unchanged-revision Commit with NO Welcome, only the author's exact
  server ACK is required before activation (the honest client must first persist it natively);
  every retained recipient row and the current live
  directory/epoch must still match. A recipient offline through two rotations can later fetch
  each exact signed Commit from the ordered feed and ACK after native persistence. An initial
  unacknowledged Welcome remains available if membership has not changed. The migration does
  not forge ACKs, change membership/Welcome activation gates or let an erased device rejoin
  without an author. Isolated direct/group SQL tests include missing/substituted receipt rows,
  targeted Welcome substitution and a still-blocked addition; the full PGlite suite passes.
  The native initial-join retry now accepts only a byte-identical previously stored Welcome
  across same-roster verified rotations, so a lost initial ACK remains retryable at a later epoch.
  A late initial Welcome/two-rotation native OpenMLS replay/decrypt/ACK-retry regression was written
  but NOT run here (Cargo unavailable). SQL cannot establish OpenMLS verification, live PostgreSQL
  concurrency or real-device E2EE.
- `20270117120000_mls_membership_liveness.sql` (**recorded on linked dev; device acceptance OPEN**):
  after the author has native-merged/ACKed its exact Commit and **all new Welcome targets** have
  native-joined/ACKed, an unchanged retained device's absent ACK no longer prevents activation.
  It is never forged: the signed ordered event feed and installed-device pending inbox retain
  each exact previous Commit for later OpenMLS replay. Target Welcome access remains gated by
  exact package, active session and unchanged membership. A group removal with no targets can
  finish with its author's ACK; a multi-target addition waits for every new target. An exact
  ACKed target may finish the transition without its author coming online again. Until
  activation succeeds it retains its native SQLCipher Welcome receipt for retry. An older
  client's already-cleared receipt is recovered from a target-only, session-bound ACKed hint;
  the product must fetch the complete Welcome, verify the same native persisted group, re-ACK
  and only then try activation. A replaced direct device can therefore be added on a later
  signer foreground pass **with or without** explicitly ending an old session; there is never
  an automatic session revocation. Synthetic PGlite direct/group, removal, multi-target,
  missing/substituted receipt, and late-rotation tests pass. Kotlin regressions exist but were
  NOT compiled/run (no JDK); Rust/native E2EE decrypt, actual PostgreSQL concurrency and
  cross-device tests were NOT run. This does NOT enable independent erased-device External
  Commit rejoin when no existing signer runs, nor pre-loss history recovery. No rollout or
  product acceptance is claimed.
- `20261225120000_mls_routing_batch.sql`: a bounded, session-checked batch of the same
  participant-scoped classification for widget/list cache reads. An unauthorized ID rejects
  the entire answer; missing/failed/offline answers in the app never permit a legacy Room
  fallback. The PGlite authorization/MLS-from-birth tests passed in the isolated 18-case suite;
  this migration is installed on dev, but Kotlin/device widget tests have NOT run.
- `20261226120000_mls_idempotent_named_group_birth.sql`: authenticated group creation with
  a caller-reserved v4 UUID and the exact member set. It inserts `title=NULL`, no photo and no
  legacy message, then returns the SAME owner-created MLS-only ID on an exact retry; another
  owner/member set or an occupied ID is refused. The earlier server-selected-ID group RPC loses
  authenticated EXECUTE so an old client cannot strand an unnamed group on a lost response.
  Only member IDs cross the new RPC boundary.
  The app reserves the name and immutable group/title-client IDs first in SQLCipher v11, then
  publishes/activates the exact Welcome and sends the title via the signed-tree-gated MLS
  application outbox. Both direct and named client bootstraps compare the COMPLETE directory/
  prepared-native Welcome's user set to the intended friend/invitees before a KeyPackage claim.
  A lost answer or restart retries the same IDs. Waiting on other devices or
  unsafe roster/epoch state does NOT count as success. Isolated PGlite suite 19/19 passed, not live
  PostgreSQL concurrency; Rust/Kotlin code and device tests have NOT been compiled or run here.
  This migration is installed on the linked dev project.
- `20261227120000_mls_sender_role_at_delivery.sql`: a BEFORE INSERT trigger snapshots the
  group sender's ADMIN role while holding the same conversation lock as send/role mutation;
  client-supplied bits are overwritten even on privileged inserts. Historical messages default
  false rather than reinterpreting today's role. Exact application/Commit feeds and confirmations
  return the immutable bit; the native v11 inbox/outbox binds it to the MLS-authenticated sender.
  PGlite tests passed in the isolated 19-case suite, NOT in live PostgreSQL; the Rust/Kotlin
  receive/projection tests have been written but NOT compiled or run. This migration is installed on dev; product usage is not validated.
- `20261228120000_mls_silent_action_notifications.sql`: the reserved `8e2e` UUIDv8
  client-ID tag labels *only* MLS reaction, edit, retraction and poll-vote wires as
  non-bubble actions. This is a public
  one-bit QoS hint: Supabase can distinguish an action from a visible message, but cannot learn
  which action, target ID, emoji, poll answer or text from the hint. Ordinary sends use version 4.
  The exact client ID is included in the native-authenticated MLS inner context; the recipient
  rejects tagged IDs with ordinary opened content; non-reserved UUIDv8 values remain normal.
  SQL keeps ALL action ciphertext in the ordered feed and signals active viewers, without
  bumping `last_message_at`, unread/badge or queuing a push. The Edge handler rechecks the
  saved client ID against delayed/spoofed webhooks. Pre-existing version-4 action wires and
  non-reserved UUIDv8 IDs are untouched and may still notify. SQL can never prove a malicious
  sender chose the correct hint; server suppression is not a message-authentication
  decision. The migration is installed on dev; isolated SQL and Node Edge tests passed, while
  Kotlin/real-device compilation and APNs/FCM behavior are still unverified.
- `20261229120000_mls_group_read_receipts.sql`: current group members can request a bounded
  snapshot of the other members' committed read and join delivery orders. The client refuses an
  incomplete or mismatched roster and compares native message orders, not legacy timestamps.
  This is social metadata, not proof of native receipt or signer identity. The migration is installed on dev; the isolated SQL fixture passed, but the Kotlin/device path was not built here.
- `20261230120000_mls_direct_read_receipts.sql`: a current participant of a protected, exactly
  two-person direct chat can request the current peer's read and join delivery orders (max 100
  distinct conversations). A different, missing or duplicate peer result cannot show native
  “Seen”; an older server leaves it Sent. The two nullable Room v23 peer-cursor columns migrate
  additively from v22 without guessing orders from old read times or deleting outbox/drafts. The
  isolated SQL fixture passed; the Room migration was additionally exercised with SQLite and
  Kotlin/Room/device tests have been written but NOT compiled or run. Both server migrations are installed on dev; Room 23's real compiler schema JSON still needs export on an equipped machine.
- `20261231120000_mls_pending_commit_inbox.sql`: read-only, keyset-paginated pending Commit
  routing for the exact active, enrolled installation and current member. It exposes only
  conversation/Commit IDs, created time and delivery order; the old epoch/roster, target signer,
  ACK state and join boundary are checked before returning a hint. A new device must use its
  own Welcome; a removed/revoked device cannot enumerate retained-device Commits. A partial
  index covers unacknowledged recipient rows. The existing ordered feed alone supplies signed
  Commit bytes; only the native SQLCipher/OpenMLS transition may ACK. The foreground client
  now processes closed chats and retries immutable outbox/receipt IDs every 15 seconds while
  online. Both isolated SQL Commit suites passed (21/21 SQL groups overall); Kotlin/native builds,
  live migration and multi-device product recovery have NOT run. This is not send authorization.
- `20270101120000_mls_initial_welcome_inbox_recovery.sql`: a pending-only initial Welcome
  inbox. It excludes ACKed historical envelopes and stale live-roster/revision invitations
  BEFORE the keyset limit, without deleting any row or weakening the exact device-only read.
  The foreground receiver verifies the whole page order before native joins, continues to
  independent chats after one bad Welcome and restarts from the failed, unacknowledged envelope
  on its next tick. A different sender's durable bootstrap ID can still resume independently.
- `20270102120000_mls_epoch_welcome_inbox_recovery.sql`: the corresponding successor Welcome
  inbox excludes stale predecessor/live-target rosters or revisions BEFORE page limiting;
  the direct target read still rejects ML017. The recipient processes other chats' native joins
  and exact receipt ACKs even if one target fails; it never marks the failed target complete.
  Both read-only routing migrations passed the isolated real-migration SQL suite (21/21 total).
  Kotlin syntax was parsed, but Kotlin/Rust tests, device behavior, live PostgreSQL concurrency
  and live product behavior have NOT been verified. Both migrations are installed on dev;
  neither authenticates the first-contact signer or
  changes any existing user, message, Storage object or previously stored envelope.

`core/mls-native` provides a SQLCipher-backed, owner-bound epoch-1 group/Welcome,
protected draft/outbox/history, new-installation successor Welcome receive and native application
send/receive. Additive v2–v7→v8 local schema upgrades store per-installation personal stars, hide
flags, both rotation and signed-membership ledgers, successor-join inbox and retained ciphertext
index in SQLCipher only after checking the owner, device and signer. A native star or single-chat hide revalidates completed
history and current pins; the hide masks the message from visible history/search/preview/widgets,
removes its star, but preserves exact authenticated history and the receive/read cursor. No star or
hide preference is sent to Supabase or copied to Room. The existing starred screen merges its
protected page with the legacy list while online and shows only native stars while offline;
these personal settings do not synchronize across devices. The additive
`20261214120000_starred_message_keyset.sql` migration supplies a legacy-only
`get_starred_messages_page(created_at,id)` composite keyset; the native session ABI adds a
separate `starred_page` operation for SQLCipher stars. The old timestamp-only RPC/ABI remain for
older callers. The screen resumes with the last fetched key (even after unstar), so equal-time
native and legacy rows can both be paged without skipping. This migration has only passed an
isolated PGlite test here; it has **not** been applied to the linked project. An absent
(never-provisioned) vault has no native page; a damaged or locked existing vault fails closed
rather than appearing empty.
Android, iOS and Desktop bridges are registered. Earlier native smoke tests and a signed iOS data
suite ran before the newest epoch code; this is
**not** a cross-installation product acceptance or security review of automatic first contact. For **unchanged first-observed pins only**, the native store
now stages an MLS self-update and exact SQLCipher outbox, processes each signed previous-epoch
Commit (or matching own pending Commit), and commits the successor ratchet with the shared feed
cursor. Product KMP retries lost recipient ACKs and sender activation without creating a new
Commit. A fresh installation's successor Welcome can now be opened on the same native store,
with rollback-safe first-observed pins, a shared cursor and retryable target ACK. A v8 local
Commit intent survives partial claims, and changed-roster native sender/receiver code keeps
historical messages bound to their OWN signed epoch roster. The common product feed, retry
coordinator and admin group mutation UI are wired in source, but concurrent Commit resolution,
first-contact security review and cross-platform builds/device tests remain open. Admin removal,
single-/multi-account addition and role-only changes have protected product triggers; self-leave
has a separate source-only request/peer-Commit path above, not yet accepted on devices. Named
group creation and encrypted title/photo paths are wired in source; a send
requires a valid signed-tree/live-relay/epoch/outbox match, NOT a comparison receipt. Recipients
bind historical administrator authorization to a server-frozen send-time role snapshot and the
MLS-authenticated sender, not to a cryptographic role or real-world identity proof. `tools/openmls-feasibility/` is an
isolated plaintext-capable experiment, not the shipping provider.

The composer now prepares MLS media in a cache-only scratch directory after native roster preflight,
seals each object under its own random key, and sends a bound MLS application payload containing
only sealed paths, keys, file extensions and authenticated plaintext lengths. Every Storage
object has a generated `.bin` name; the encrypted extension is restored only for local playback.
The shared media reader routes the
`mls/` prefix to the separate bucket and rejects missing keys/lengths. Decrypted cache entries
are keyed by a digest of key, nonce prefix and length, not only by the Storage path. A subsequent
native/KMP change (not compiled or device tested here) adds an additive SQLCipher v5 index for
confirmed, exact-ID attachments. Explicit MLS downloads now retain only authenticated Storage
**ciphertext** in the persistent media directory, with opaque hashed owner/path names; originals,
MIME types and keys stay in authenticated SQLCipher history, never Room. The plaintext cache may
be evicted by the OS and rehydrated by reopening the retained GCM file and verifying its length,
without a network request. The global storage view/pages and gallery-save flag derive from this
owner-bound native index. Account erasure clears the ciphertext, cache and MLS scratch before a
new owner can be published. A crash before native send may leave an undecryptable encrypted object
orphan; client deletion is disabled to avoid deleting an object a native pending wire may still
reference. A 2026-11-03 code fix creates the hashed persistent ciphertext parent before
FileKit's first atomic move (otherwise even a successfully GCM-opened attachment failed to
finish its download). Own sent MLS photos and sealed video posters now request the same verified
local copy as received photos, and Coil cannot fall back to a ciphertext URL after failed opening
or from a keyless MLS path.
Fake directory-enforcing photo/video/poster/voice/file/sticker and UI regressions are written but
Kotlin compilation and actual Android/iOS/Desktop media acceptance remain unverified. The linked
dev backend has an opaque MLS-bucket object paired with an application wire; server metadata
cannot attest that a client encrypted its bytes or that a recipient opened a playable local file. Do not feed
Welcome bytes, plaintext media keys or MLS drafts to Room's JSON outbox.

The isolated PGlite SQL tests (no live database or PostgreSQL concurrency verification) are:

```bash
npm test --prefix tools/group-e2ee-tests
```

The `mls-pending-commit-inbox.test.mjs` suite uses two independent pending chats to check
cross-chat keyset pages, owner/device isolation and ACK removal without affecting other devices.
The `mls-epoch-commit-transport.test.mjs` suite uses placeholder wires to check the shared
delivery order, bound KeyPackage claims, exact retries, per-device Welcome permission,
receipt-gated successor epochs, pending-send/media stops, add/remove/rejoin boundaries and
role denial. It cannot prove native OpenMLS verification or live PostgreSQL concurrency.
The `mls-initial-welcomes.test.mjs` suite checks multiple installations, cross-conversation and
unbound KeyPackage rejection, exact retry, target permissions, inbox pagination, stale roster,
revocation and **non-activation before the cutover RPC**. `mls-atomic-initial-claims.test.mjs`
loads the actual batch migration and checks complete-target binding, authorization, last-device
rollback, inventory refill and immutable bootstrap-ID retry. `mls-group-batch-addition.test.mjs`
loads the actual epoch batch-claim migration and checks malformed target sets, exhausted final
installation rollback, exact Commit-ID retry and the existing membership/Welcome boundary.
`mls-initial-activation.test.mjs` checks
all-device receipts, account/session permissions, directory changes, idempotent activation,
application-wire acceptance after cutover and plaintext refusal. `mls-only-conversation-creation.test.mjs` checks new direct/group
creation, immutable birth mode, plaintext rejection before a Welcome and refusal to convert a
legacy chat and authenticated clients' loss of legacy creation/group-management EXECUTE
privileges. These use placeholder ciphertext, not cryptographically valid OpenMLS messages.
The older application-transport-only suite loads migrations only through 20261203 and tests its
isolated transport rules; it does **not** represent authorization to enable a complete MLS group.
`mls-notifications-and-reads.test.mjs` covers the exact SQL event, active/legacy read cursors,
post-join and clear boundaries, badge counts, and revoked-session failures with opaque fixture
wires. It now checks that an `8e2e`-tagged action still reaches recipients without unread, push or
chat-list reordering. The HTTP entry test runs with
`node --experimental-transform-types supabase/functions/send-push/mls_entry.test.mjs` and
asserts that a delayed action webhook cannot inspect participants or call a provider after the
persisted ID is rechecked; neither test uses real service credentials or FCM/APNs.
`mls-direct-read-receipts.test.mjs` checks the member-scoped direct snapshot, other chat kinds,
three-person/removed peers, valid sessions, role grants, 100-ID bound and monotonic read cursor.
The local 21-group SQL suite passed; these are fixture metadata checks, not MLS-device receipts.
`mls-encrypted-media.test.mjs` checks the private bucket configuration and RLS against
active/pending/legacy conversations, sender folder spoofing, malformed paths and removed members.
It cannot prove the uploaded bytes really are ciphertext. `starred-message-keyset.test.mjs`
checks the additive legacy-star RPC's equal-timestamp pagination and owner/visibility guards;
this does not run native SQLCipher or exercise live Supabase policies.
`mls-opaque-export.test.mjs`
checks the service-role-only RPC, current membership, join/clear/rejoin order and pagination;
`export-user-data/mls-export.test.mjs` and `export-worker.test.mjs` check the archive allowlist,
owner authorization, actual ZIP content and failure-before-upload in an isolated Node Edge shim.
Neither is a live DSAR or native recovery test. The Edge Function's pure
recipient/payload tests run via
`deno test supabase/functions/send-push/mls_test.ts`. They do not call real FCM/APNs.
Native same-roster and changed-roster Commit, successor Welcome and KMP receipt-order tests
have been written, but Rust and Kotlin
could not be compiled or executed in this sandbox (no Cargo/JDK/Gradle). The PGlite fixtures
above contain placeholder wires and do not validate OpenMLS signatures or epoch transitions.

Still missing before release: independent *review of the first-contact risk*, a resolved native
lockfile/artifact review, built/tested membership Commits and self-leave UI,
protected group-photo metadata and on-device validation of the encrypted title path,
media-orphan lifecycle policy and protected metadata device audit, durable offline unsent user
drafts, validated cross-installation encrypted-media transfer, and real device and PostgreSQL
concurrency tests. The old RPC *definitions* remain for historical compatibility, but
`20261209120000` removes their client EXECUTE privileges on the linked dev project. This is not
a working universal E2EE cutover: a missing native provider refuses new chats. Named group
creation and automatic first-contact send are written in source, but current Kotlin/Rust builds
and real-device sends are not validated. A server-supplied first signer is NOT independently
authenticated. Do not mistake dev deployment for working native send/receive on every target.
