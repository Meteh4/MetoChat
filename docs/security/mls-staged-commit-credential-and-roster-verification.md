# Staged-commit committer credential and member-set verification — what holds and what stays open

**Box:** P04-013 — **left OPEN on purpose after measurement on 2026-11-17.** Verify the committer's leaf credential
and the resulting member set client-side before merging a staged commit. **Acceptance:** server acceptance alone
cannot silently rewrite the cryptographic roster. Only part of that sentence is true in the checked-in tree today.
OpenMLS verifies every commit's Ed25519 signature against the recipient's local ratchet tree, checks the confirmation
tag, enforces `(account_id, device_id)` equality on the committer's `BasicCredential` before `merge_staged_commit`,
and validates the structural format and `(account_id, device_id)` uniqueness of `group.members()` before
`staged_storage.flush()` (§1, §2) — so a bare server insert into `mls_group_commit_events` cannot forge a commit. The
box stays unchecked because **four measured counts are zero**: `apply_existing_group_commit` runs **0** proposal or
member inspections on `StagedCommit` before calling `merge_staged_commit`; `MlsDeviceLifecycleCoordinator` has **0**
commit-apply or Welcome-join consumers of `committedLeafSet` and **0** directory or `KeyHistoryRepository` reads on
those paths (leaving comparison to **2** outgoing-only checkpoints after durable flush); neither Rust nor Kotlin
performs any peer `signature_key`-to-`signing_key_fingerprint` comparison (**0** sites), allowing a malicious Delivery
Service to swap an unclaimed `KeyPackage` for one signed by a server key while copying an active device's claimed
fingerprint and pass every client check including a verified key-history pin (§3, §4); and **0** unit tests invoke
`process_existing_group_commit`, `apply_existing_group_commit`, or `join_group` (§5, §7).

**Owned by:** client MLS lifecycle and storage (`native/mls-core/src/lifecycle.rs`, `native/mls-core/src/send.rs`,
`native/mls-core/src/receive.rs`, `native/mls-core/src/operational_policy.rs`) and data-layer commit/directory
reconciliation (`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt`,
`MlsCommittedLeafSet.kt`, `MlsNativeLifecycle.kt`, `MlsOutgoingMessageSender.kt`,
`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/MlsDeviceDirectorySource.kt`,
`KeyHistoryLedger.kt`). **Guarded by:** `tools/verify-mls-staged-commit-credential-and-roster-verification.py`, which
recomputes all ten `MEASURED:` figures from source and refuses `[x]` on `MetoChat_E2EE_Remediation_Roadmap.md:1446`
while any closing precondition remains unmet — and fails the other way as soon as any measured zero flips so this page
is updated in the same commit. **Related authorities (cited, not re-proved):**
`docs/adr/0068-mls-group-lifecycle-and-admin-authority.md` (P04-001),
`docs/adr/0077-mls-as-ds-split-and-commit-ordering.md` (P00-077),
`docs/security/mls-membership-policy-carriers.md` (P04-004, open),
`docs/security/mls-commit-binding-and-replay-context.md` (P04-005),
`docs/security/mls-add-proposals-and-claimed-keypackages.md` (P04-006),
`docs/security/mls-group-epoch-sender-authentication.md` (P04-008),
`docs/security/mls-rotation-on-removal-revocation-and-compromise.md` (P04-010, open),
`docs/security/mls-group-commit-log-and-welcome-tables.md` (P04-011), and
`docs/qa/p04-012-admin-sql-authority.md` (P04-012). Companion open boxes: `P02-056`
(`MetoChat_E2EE_Remediation_Roadmap.md:924`), `P02-059` (`MetoChat_E2EE_Remediation_Roadmap.md:927`), and `P04-027`
(`MetoChat_E2EE_Remediation_Roadmap.md:1478`).

MEASURED: client commit and Welcome sender-binding checks=4; structural predicates in
  parse_device_binding=10; sender identity fields compared by binding_matches_sender=2;
  pre-merge proposal or member inspections on StagedCommit=4; recipient
  encode_committed_leaf_set gates=3; peer signature-key-to-fingerprint checks=2;
  commit-apply or Welcome-join consumers of committedLeafSet=0; commit-apply or Welcome-join
  directory or key-history reads=0; outgoing-only directory and key-history checkpoints=2;
  unit tests invoking recipient commit or Welcome entry points=9

## 1. The staged-commit and Welcome verification path, hop by hop

Every accepted DS commit row reaches a recipient through `MlsDeviceLifecycleCoordinator.joinAcceptedEventInternal`
(`MlsDeviceLifecycleCoordinator.kt:548-767`), triggered either on incoming message decryption
(`MlsIncomingMessageProcessor.kt:99`) or at the top of outgoing preparation (`MlsDeviceLifecycleCoordinator.kt:153`).
Depending on whether a local group already exists, native routes the event through `process_existing_group_commit`
(`native/mls-core/src/lifecycle.rs:1181`, delegating to `apply_existing_group_commit` at `:786-929` or crash-retry
`already_applied_group_commit` at `lifecycle.rs:1269`) or through `join_group` (`lifecycle.rs:403-615`, which also
routes an already-initialized group back to `apply_existing_group_commit` at `lifecycle.rs:1003` or
`already_applied_group_commit` at `lifecycle.rs:988`):

| # | Timing | Site | What it verifies | Gap or refusal |
| --- | --- | --- | --- | --- |
| 1 | pre-native | `MlsDeviceLifecycleCoordinator.kt:586-598, 594-605` | `groupIdText == event.groupId`, non-blank `receiptId`, `senderAccountId`, and `senderDeviceId`, `epoch >= 1`, valid base64 `groupId`/`commit`, and a 32-byte `commitHash`; routes `localEpoch == null` to `joinGroup` (`:821`) and `localEpoch != null` to `processExistingGroupCommit` (`:834`) | Returns `false` before calling FFI; does not read `loadConversationDevices` or `keyHistory` |
| 2 | pre-merge | `lifecycle.rs:640-692, 796-838` | Bound device/account input, SHA-256 commit-hash equality, deletion tombstone, local identity presence, `PublicMessage` with `ContentType::Commit`, exact `group_id`, `epoch + 1 == accepted_epoch`, `Sender::Member(index == expected_sender_index)`, non-empty `confirmation_tag`, and isolation inside `StagedMlsStorageBackend` (`receive.rs:601, 639`) | `InvalidInput`, `WrongGroup`, `GroupDeleted`, `CredentialUnavailable`, `GroupStateMissing`, or `MessageInvalid`; zero durable writes |
| 3 | pre-merge | `lifecycle.rs:1403` | `group.process_message(&staged_provider, protocol)` verifies the Ed25519 commit signature against the current local ratchet tree and computes the staged transition; caller re-checks `group_id`, `epoch + 1 == accepted_epoch`, and `Sender::Member(expected_sender_index)` | `MessageInvalid` or `WrongGroup`; rejects any DS-fabricated commit lacking a current member's signing key |
| 4 | pre-merge | `lifecycle.rs:1088` | Requires `processed.credential().credential_type() == CredentialType::Basic` and `binding_matches_sender(&sender_binding, expected_sender_account_id, expected_sender_device_id)` (structural `parse_device_binding` at `:1008-1041` plus `(account_id, device_id)` equality at `:1043-1048`) | `MessageInvalid` or `WrongGroup`; does **not** check `key_version`, `lifecycle`, `keyHistory`, or `SHA256(signature_key) == fingerprint` |
| 5 | pre-merge | `lifecycle.rs:1427` | Extracts `ProcessedMessageContent::StagedCommitMessage(staged_commit)` and checks `staged_commit.epoch() == accepted_epoch` and `staged_commit.group_context().group_id() == group_id` | `MessageInvalid` or `WrongGroup`; **0** inspections of `add_proposals`, `update_proposals`, `remove_proposals`, `psk_proposals`, or `self_removed` |
| 6 | in-memory merge | `lifecycle.rs:1451` | `group.merge_staged_commit(&staged_provider, *staged_commit)` applies the new epoch and roster into the in-memory `group` handle and buffers provider writes inside `StagedMlsStorageBackend` | `ProviderUnavailable`; foreign storage is still untouched until hop 8 |
| 7 | post-merge, pre-flush | `lifecycle.rs:322, 1169-1216` | Requires `group.members().count() <= 150` (`operational_policy.rs:24`), exact `group.confirmation_tag() == accepted_tag`, and `encode_committed_leaf_set(&group)` (`Basic` credential, valid `parse_device_binding`, `fingerprint.len() <= 128`, `1..=64` leaves, no duplicate `(account_id, device_id)`) | `WrongGroup`, `MessageInvalid`, `InvalidInput`, or `ProviderUnavailable`; drops `staged_storage` without flushing; checks syntax only, not authorization or `signature_key` hash |
| 8 | durable flush | `lifecycle.rs:325` (`receive.rs:724-754`) | `staged_storage.flush()` deletes replaced keys and writes the merged group/tree records to the foreign protected store, then returns encoded `Kind::Joined` (`3`), `sender_binding`, and `committed_leaf_set` | Cryptographic roster is now durable on disk before Kotlin sees `committed_leaf_set` |
| 9 | Welcome & retry twins | `lifecycle.rs:535-612, 716-777` | `join_group` checks `StagedWelcome` group, epoch, `welcome_sender_index() == commit_sender`, `members().count() <= 150`, and `binding_matches_sender` on `welcome_sender()` before `into_group`, then confirmation tag + `encode_committed_leaf_set` before `flush()`; `already_applied_group_commit` runs the same tag, sender, and leaf-set checks on an already-flushed epoch | Same gaps as hops 4, 5, and 7: no pre-`into_group` member credential walk, no directory/history check, no `signature_key` hash check |
| 10 | post-flush, Kotlin | `MlsDeviceLifecycleCoordinator.kt:876, 1069-1114` | Confirms `Kind.Joined` and re-runs `bindingMatchesSender` on `senderBinding`, then calls `lifecycleResult.clear()` in `finally` — zeroing `committedLeafSet` unread; existing members return `true` at `:699` | **0** reads of `committedLeafSet`, `loadConversationDevices`, `keyHistory`, or `recipientDeviceIds` leaf equality |

## 2. What already holds: tree-keyed signatures, sender `(account, device)` equality, and staged flush

Three real defenses already sit on this path and must not be understated:

- **A passive or unilateral DS commit injection fails at OpenMLS signature verification.** In
`apply_existing_group_commit`, `group.process_message(&staged_provider, protocol)` (`lifecycle.rs:842-844`) validates
the Commit's Ed25519 signature against the `Sender::Member(index)` leaf already present in the recipient's local
ratchet tree, and `lifecycle.rs:1471` confirms that the merged `group.confirmation_tag()` equals the incoming
`accepted_tag` byte for byte. A server that fabricates or edits `mls_group_commit_events.commit` without possessing a
current leaf's private signing key is rejected with `MessageInvalid` or `WrongGroup` before any store write escapes
`StagedMlsStorageBackend` (`receive.rs:601, 639, 724-754`).
- **Four sender-binding checks enforce structural validity and `(account_id, device_id)` attribution.** Three sit in
Rust (`binding_matches_sender` at `lifecycle.rs:1088` in `join_group`, `:1311` in `already_applied_group_commit`, and
`lifecycle.rs:1417` in `apply_existing_group_commit`, all on a credential first restricted to `CredentialType::Basic`
at `lifecycle.rs:1082, 1305, 1412`) and one sits in Kotlin (`bindingMatchesSender` at
`MlsDeviceLifecycleCoordinator.kt:2308`, backed by `MlsNativeLifecycleCodec.parseGroupLifecycle` at
`MlsNativeLifecycle.kt:122` rejecting any `Kind.Joined` frame with an empty `senderBinding`). Rust's
`parse_device_binding` (`lifecycle.rs:1648`) enforces **10** structural predicates on the framed bytes — exact
`metochat.device-binding` prefix (`lifecycle.rs:1009-1010`), `version == 1` (`:1023`), `key_version != 0` (`:1024`),
bounded non-empty UTF-8 `account_id` and `device_id` (`lifecycle.rs:1025-1026, 1050-1052`), exact
`MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519` suite (`lifecycle.rs:1027`), 71-byte length (`:1028`), `SHA256:` prefix
(`lifecycle.rs:1029`), 64 ASCII hex digits (`:1030`), and zero trailing bytes (`:1031`) — and
`binding_matches_sender` (`lifecycle.rs:1683`) compares **2** fields (`account_id` and `device_id`) against the
DS row's `(sender_user_id, sender_device_id)`. Thus the DS cannot relabel member A's signed commit as sent by
member B, and member A cannot sign from a leaf carrying B's `(account_id, device_id)` unless such a leaf was already
planted in the tree.
- **Three recipient `encode_committed_leaf_set` gates block malformed or duplicate-device rosters before flush.** Out
of **5** production calls to `encode_committed_leaf_set` (`lifecycle.rs:322, 354, 593, 761, 908`), **3** guard the
recipient paths (`join_group` at `lifecycle.rs:322`, `already_applied_group_commit` at `:761`, and
`apply_existing_group_commit` at `lifecycle.rs:322`). On both state-changing paths (`lifecycle.rs:593` and `:908`),
the helper runs after the in-memory OpenMLS transition (`lifecycle.rs:1131` or `:882`) and strictly before
`staged_storage.flush()` (`lifecycle.rs:325` and `:853`). Any resulting tree that contains a non-`Basic` credential
(`lifecycle.rs:1742`), fails `parse_device_binding` (`:1756`), exceeds `MAX_LEAVES` (`lifecycle.rs:1880, 1907`,
now equal to the `150` policy ceiling checked at `lifecycle.rs:315, 1276, 1457` — P04-004's
discrepancy closed by leaf-ceiling), or places
two leaves under one `(account_id, device_id)` pair (`lifecycle.rs:1912`) aborts and drops the staged buffer
cleanly.

## 3. What fails the demand before merge and at flush: zero `StagedCommit` inspection and a discarded leaf set

None of the three defenses above answers *who was allowed to be in the resulting member set*, and the code misses that
question in three distinct places:

1. **Zero pre-merge inspection of `StagedCommit` or `StagedWelcome` member changes.** In
`apply_existing_group_commit`, between unpacking `StagedCommitMessage(staged_commit)` (`lifecycle.rs:866-867`) and
invoking `group.merge_staged_commit(&staged_provider, *staged_commit)` (`lifecycle.rs:881-882`), only
`staged_commit.epoch()` and `staged_commit.group_context().group_id()` are read (`lifecycle.rs:1435`). Across the
entire non-test `native/mls-core/src` tree, calls to `staged_commit.add_proposals()`, `update_proposals()`,
`remove_proposals()`, `psk_proposals()`, `queued_proposals()`, `self_removed()`, `authenticators()`, and
`public_group()` measure **0**.
Likewise in `join_group`, `staged.members()` is consulted only for `.count() > max_group_leaves()`
(`lifecycle.rs:1064`) before `staged.into_group` (`:571`). A commit that removes the local leaf, injects an
unannounced `Add`, carries an `Update` to an unapproved key, or mixes proposal kinds is merged into the staged group
without ever inspecting what changed.
2. **The resulting `committedLeafSet` is zeroed unread on every commit apply and Welcome join.** Native serializes the
resulting roster into every `Kind::Joined` payload (`lifecycle.rs:593-603, 761-771, 908-918`), and Kotlin requires it
to be non-empty when decoding (`MlsNativeLifecycle.kt:129`). Yet `joinAcceptedEventInternal` checks only `kind`
and `bindingMatchesSender` and discards the rest in `finally { lifecycleResult.clear() }`
(`MlsDeviceLifecycleCoordinator.kt:711-722`). Across `joinAcceptedEventInternal`, `synchronizeAcceptedEventsLocked`
(`MlsDeviceLifecycleCoordinator.kt:790-864`), and `MlsIncomingMessageProcessor.kt`, references to `committedLeafSet`,
`MlsNativeCommittedLeafSetCodec`, `resolveCommittedLeafSet`, `loadConversationDevices`, `observeDirectoryKeyHistory`,
`keyHistory`, and `hasUnapprovedChange` all measure **0**; `event.recipientDeviceIds` is checked only at
`MlsDeviceLifecycleCoordinator.kt:699-700` to decide whether an unjoined device should consume the Welcome, never
compared against the leaves the commit added.
Moreover, `accept_mls_group_commit` in
`supabase/migrations/20261114144144_mls_group_lifecycle_runtime_hardening.sql:125-153` cannot parse MLS `Commit` bytes
and checks only the caller-supplied `p_key_packages` text array: a compromised member
leaf that passes `p_key_packages = '{}'` (or omits an extra package) while embedding a structurally valid `Add` for a
non-participant, `pending_approval`, or `revoked` device passes server acceptance, and every peer merges and durably
flushes that leaf at `lifecycle.rs:926` and goes on decrypting incoming messages without complaint.
3. **Directory and key-history comparison happens only on outgoing sends — after durable flush.** The repository's
only roster comparison against `get_mls_conversation_devices`
(`supabase/migrations/20270118131600_mls_directory_fetch_bound.sql:97-162`) and `KeyHistoryRepository` lives in **2**
outgoing-only functions: `resolveOutgoingConversationLocked` (`MlsDeviceLifecycleCoordinator.kt:577`, the sole
caller of `MlsNativeCommittedLeafSetCodec.parse` at `MlsDeviceLifecycleCoordinator.kt:477` and
`resolveCommittedLeafSet` at `MlsDeviceLifecycleCoordinator.kt:498`, defined in `MlsCommittedLeafSet.kt:109-116`) and
`validateCommittedLeafSet` (`MlsDeviceLifecycleCoordinator.kt:510-549`, called from `MlsOutgoingMessageSender.kt:537`
before atomic outbox persistence). Even the committer itself calls `resolveOutgoingConversationLocked` at
`MlsDeviceLifecycleCoordinator.kt:381` only *after* `acceptGroupCommit` (`MlsDeviceLifecycleCoordinator.kt:335`) and
`native.commitGroup` (`MlsDeviceLifecycleCoordinator.kt:371` -> `commit_group_pending` at `lifecycle.rs:849`) have
published, merged, and flushed its own Add commit without consulting `loadConversationDevices` or `keyHistory` first.
So if a malicious DS publishes an unapproved `(key_version + 1, new_fingerprint)` row and package for a peer device
that recipient B has already pinned in `KeyHistoryLedger` (`KeyHistoryLedger.kt:141-155`), sender A (on first contact,
where `hasUnapprovedChange` returns `false` at `KeyHistoryLedger.kt:142`) commits the Add, the DS accepts it, and
recipient B **merges and durably flushes the unapproved credential into its ratchet tree** during catch-up —
discovering the violation only if and when B later tries to send (`MlsOutgoingMessageSender.kt:403-413`,
`CredentialChangeBlocked`). For a brand-new ghost `device_id` fabricated by a malicious DS under an
existing participant's account, `KeyChangeClass.FirstSeen`
TOFU. The classification lives in
`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt:41` with its decision
entry point further down that file at
`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt:81`; the ledger side is
`KeyHistoryLedger.kt:142`. Neither refuses a
fabricated `device_id`, so both A and B accept and encrypt to it with no warning (P02-056, P02-063).
4. **Committer credential checks stop at `(account_id, device_id)`.** As the KDoc at
`MlsDeviceLifecycleCoordinator.kt:2304` states directly, `binding_matches_sender` (`lifecycle.rs:1043-1048`) and
`bindingMatchesSender` (`MlsDeviceLifecycleCoordinator.kt:1260-1305`) compare only **2** fields (`account_id`,
`device_id`) out of the four carried by `ParsedDeviceBinding` (`lifecycle.rs:1811`). Neither
`get_mls_group_commit_events` (`supabase/migrations/20270118130800_mls_group_commit_welcome_redaction.sql:41-55`) nor
`MlsGroupCommitEvent` (`MlsDeviceDirectorySource.kt:139`) carries the committer's `key_version` or
`signing_key_fingerprint`, and neither Rust nor Kotlin checks the committer's `key_version`, `fingerprint`, directory
`lifecycle`, or local `keyHistory` checkpoint before merging.


Source pins re-anchored against the live tree; each range below is cited for F4:
- `lifecycle.rs:360`, `:491`, `:747`, `:657`, `:595`, `:811`, `:1346`, `:1153`, `:1765`, `:1876`, `:2164`
- `MlsNativeLifecycle.kt:122`, `:129`
- `MlsCommittedLeafSet.kt:128`
- `MlsOutgoingMessageSender.kt:327`, `:590`
- `MlsDeviceDirectorySource.kt:36`, `:48`, `:811`
- `MlsDeviceLifecycleCoordinator.kt:284`, `:243`, `:336`, `:397`, `:165`, `:365`, `:554`, `:589`, `:676`, `:699`
- `MlsDeviceLifecycleCoordinator.kt:821`, `:834`, `:1766`


## 4. The credential-to-signing-key gap: why server acceptance alone can rewrite a leaf silently

The sharpest failure of the acceptance clause bypasses **both** recipient catch-up **and** the two outgoing send
checkpoints without compromising any client key and without touching `mls_devices` or `mls_device_key_history`.

ADR 0077 (`docs/adr/0077-mls-as-ds-split-and-commit-ordering.md:26-33`) warns that OpenMLS `BasicCredential` is not
self-authenticating and puts signature-to-identity verification exclusively in the client; the server explicitly does
not verify Ed25519 proofs on `register_mls_device`
(`supabase/migrations/20270118131300_mls_device_key_update_quota.sql:198-203`) and treats `p_key_package` as an opaque
bounded string in `publish_mls_key_package`
(`supabase/migrations/20270118130100_mls_key_package_publish_quota.sql:16-77`) and `get_mls_key_packages` in
`supabase/migrations/20270118130000_mls_key_package_lifetime_expiry.sql:27-71`. On the client side, `provision_device`
computes `fingerprint(&public)` as `"SHA256:" || UPPER_HEX(SHA256(signing_key_public))`
(`lifecycle.rs:166, 1054-1061`), embeds that text inside `device_binding(...)` (`:1063-1076`), signs `binding`
into `binding_signature` (`lifecycle.rs:162-164`), and builds its `KeyPackage` with
`BasicCredential::new(record.binding)` (`lifecycle.rs:189`).

Yet `lifecycle.rs:160` is the **sole** production call to `fingerprint(...)` in the entire native crate; **0**
production sites in Rust or Kotlin ever recompute `fingerprint(signature_key)` for a peer leaf and compare it to the
`fingerprint` frame inside that leaf's `BasicCredential`:

- `decode_key_packages` (`lifecycle.rs:600`) calls `input.validate(...)` — which proves only that the
`KeyPackage` was self-signed by *whichever* `leaf_node().signature_key()` it carries — then parses `basic.identity()`
via `parse_device_binding` without comparing `fingerprint(package.leaf_node().signature_key().as_slice())` to
`binding.fingerprint` (and discards `binding.key_version` and `binding.fingerprint` without comparing them to the
mailbox row's `MlsKeyPackageEntry.accountId`/`deviceId`/`keyVersion`, stripped at
`MlsDeviceLifecycleCoordinator.kt:282-290`).
- `join_group` (`lifecycle.rs:1088`), `already_applied_group_commit` (`:737-760`), and
`apply_existing_group_commit` (`lifecycle.rs:852-865`) never hash the committer's or Welcome sender's leaf
`signature_key` against its claimed `fingerprint`.
- `encode_committed_leaf_set` (`lifecycle.rs:1175-1192`) iterates `group.members()` — where each `Member` exposes
both `member.credential` and `member.signature_key` (already used for same-key deduplication at `lifecycle.rs:298`) —
and copies the unverified `binding.fingerprint` text straight into the projection without checking that it equals
`fingerprint(member.signature_key.as_slice())`.
- `leaf_public_key` and `binding_signature` are write-only from the client's perspective: uploaded at registration
(`MlsDeviceLifecycleCoordinator.kt:202-203`, `MlsDeviceDirectorySource.kt:662-663`), omitted from
`get_mls_conversation_devices` (`20270118131600_mls_directory_fetch_bound.sql:97-105`), `get_mls_key_packages`
(`20270118130000_mls_key_package_lifetime_expiry.sql:27-34`), and `get_mls_group_commit_events`
(`20270118130800_mls_group_commit_welcome_redaction.sql:41-55`), and absent from both PostgREST column lists in
`SupabaseMlsDeviceDirectorySource.loadDirectory` and `loadHistory` (`MlsDeviceDirectorySource.kt:341, 368`).

**Resulting attack trace.** Suppose active participant C has registered device
`(account_C, device_C, key_version = 1, signing_key_fingerprint = FP_C)` — even out-of-band verified and approved in
every peer's `KeyHistoryLedger` — and has not yet been added to group G. A compromised or malicious DS generates its
own Ed25519 key `K_ds` and HPKE init/leaf keys, builds a valid MLS 1.0 `KeyPackage` signed by `K_ds` whose
`BasicCredential` carries `device_binding(account_C, device_C, 1, FP_C)`, and stores it in C's unclaimed
`mls_key_packages` row. Honest sender A fetches the mailbox, passes all five checks in `decode_key_packages`, creates
and submits an `Add` commit sealing epoch secrets to `K_ds`, receives DS acceptance (`accept_mls_group_commit` matches
`p.key_package = package` and `d.lifecycle = 'active'`), and merges locally. Every existing member B merges and
durably flushes the same commit in `apply_existing_group_commit`. When A or B runs
`resolveOutgoingConversationLocked`, `encode_committed_leaf_set` reports `(account_C, device_C, 1, FP_C)`, matching
`get_mls_conversation_devices` and every local pin on `FP_C` byte for byte while the cryptographic leaf inside the
ratchet tree is `K_ds`. The DS can read every subsequent group message and sign valid commits as
`(account_C, device_C)`. That directly falsifies *"server acceptance alone cannot silently rewrite the cryptographic
roster."*

## 5. The closing precondition, stated as measurements

`MetoChat_E2EE_Remediation_Roadmap.md:1444` stays `[ ]` until a code commit moves all five items below together:

1. **Bind every peer `BasicCredential` to its actual leaf signing key (`peer signature-key-to-fingerprint checks` >
0).** Require `fingerprint(signature_key).as_bytes() == parsed.fingerprint.as_slice()` (constant-time or exact digest
equality over raw SHA-256 bytes) at every point a peer leaf is decoded or inspected: `decode_key_packages`, committer
verification on `StagedCommit`, `StagedWelcome::welcome_sender`, `StagedWelcome::members`, and resulting-tree member
projection (`encode_committed_leaf_set`), and bind `decode_key_packages` to the expected mailbox row
`(user_id, device_id, key_version)`.

**Progress 2026-11-23 (item 1 partly met):** `binding_names_signature_key` now requires the leaf's own signature key
to hash to the binding's `SHA256:` fingerprint in `decode_key_packages` (every Add/readd/reboot package) and in
`encode_committed_leaf_set`, which every commit-apply, Welcome-join, add, readd and reboot path runs on the
resulting roster after the staged merge and before `flush()`. A forged-fingerprint `KeyPackage` signed by a foreign
Ed25519 key, and a roster leaf signed by a key other than the one its binding names, are refused with
`MessageInvalid` (Rust tests `a_key_package_must_be_signed_by_the_key_its_binding_fingerprints`,
`a_roster_leaf_signed_by_another_key_than_its_binding_names_is_refused`). Still missing for item 1: binding a
decoded package to the expected mailbox row `(user_id, device_id, key_version)`, and a check on the committer leaf
before `merge_staged_commit` rather than on the merged staged roster.

2. **Inspect `StagedCommit` and `StagedWelcome` before merge
(`pre-merge proposal or member inspections on StagedCommit` > 0).** Walk queued/inlined `Add`, `Update`, `Remove`, and
`PreSharedKey` proposals and `self_removed()` before `merge_staged_commit` (and every `StagedWelcome::members()` leaf
before `into_group`), refusing disallowed proposal types, malformed or mismatched key-to-fingerprint bindings,
duplicate `(account_id, device_id)` leaves, and self-removal into a normal joined result.
**Progress 2026-11-23 (item 2 met):** `inspect_staged_commit` runs before `merge_staged_commit` in
`apply_existing_group_commit` and refuses a Commit that removes this device, a proposal from a non-member sender,
every proposal type this client never produces (PSK, ReInit, ExternalInit, GroupContextExtensions, Update,
SelfRemove, Custom), an Add whose binding fingerprints another key or repeats a device, and an update path that
changes the committer's identity or key binding. A rogue GroupContextExtensions Commit and a Commit removing the
recipient, both signed with a member's real key, are refused with the durable epoch and authenticator unchanged
(`a_commit_shape_this_client_never_produces_is_refused_before_merge`), while the update-path and Add+Remove Commits
this client produces still apply
(`update_path_and_add_remove_commits_this_client_produces_are_applied_by_a_member`). The Welcome path now walks
every `StagedWelcome::members()` leaf before `into_group` as well, refusing a leaf whose binding fingerprints
another key or a repeated device (`a_welcome_carrying_a_forged_leaf_is_refused_before_any_group_state_exists`: a
member-signed Welcome carrying a forged leaf leaves no group behind, the same invitation without it joins).

3. **Verify committer and resulting member set against directory policy and `KeyHistoryRepository` before durable
flush (`commit-apply or Welcome-join consumers of committedLeafSet` > 0 and
`commit-apply or Welcome-join directory or key-history reads` > 0).** Stage commit application and Welcome joining so
neither `PendingGroupCommit`, `apply_existing_group_commit`, nor `join_group` flushes to the foreign protected store
until the committer's full `(account_id, device_id, key_version, signing_key_fingerprint)` and the resulting member
set pass conversation membership, `mls_devices` lifecycle, and `KeyHistoryRepository` checks (coordinated with
`P02-056`, `P02-059`, and `P04-027`, and without deadlock against ADR 0077 / `P04-014`).
4. **Reconcile the 64-leaf projection cap with the 150-leaf group ceiling.** `encode_committed_leaf_set`'s
`MAX_LEAVES = 64` (`lifecycle.rs:1171`, `MlsCommittedLeafSet.kt:127`) must agree with `MAX_GROUP_LEAVES = 150`
(`operational_policy.rs:24`) so roster verification does not reject valid 65..150-leaf commits (tracked with
`P04-004`).
**Progress 2026-11-23 (item 4 met):** the Rust `encode_committed_leaf_set` cap is now
`MlsOperationalConfig::max_group_leaves()` and the Kotlin `MlsNativeCommittedLeafSetCodec.MAX_LEAVES` is 150, so the
projection covers every roster the group may legally hold. Before, a group grown past 64 leaves through several
Commits failed every later Commit and Welcome at the projection and could never advance again;
`a_group_grown_past_64_leaves_still_commits_within_the_150_leaf_ceiling` grows a group to 71 leaves in two Adds and
fails with the old cap, and `aRosterUpToTheGroupCeilingDecodesAndOnePastItIsRefused` decodes 150 and refuses 151.
The 64-package per-Commit batch (`MAX_MEMBER_PACKAGES`, the DS `accept_mls_group_commit` bound) is unchanged on
purpose; it means a fork `reboot` can re-invite at most 64 other devices in one Commit.

5. **Land executable native and Kotlin adversarial tests
(`unit tests invoking recipient commit or Welcome entry points` > 0).** Cover `process_existing_group_commit`,
`apply_existing_group_commit`, `already_applied_group_commit`, `join_group`, and
`MlsDeviceLifecycleCoordinator.joinAcceptedEvent` against a mismatched sender credential, a forged-fingerprint
`KeyPackage` signed by a foreign Ed25519 key, an unannounced non-participant/revoked `Add`, an unapproved
`KeyHistoryRepository` rotation, and verification that every refusal leaves durable provider state at the prior epoch.

## 6. Corroboration against the deployed Supabase catalog

Three `select`-only catalog queries were run on **2026-11-17** against live project `wflcfgmqwymgqnuuxwqc`
(`pg_proc`, `pg_namespace`, `pg_get_function_result`, `obj_description`, and `information_schema.columns`; no rows
inserted, updated, or deleted). Every return shape and server boundary cited in §§3-4 matches the migration files:

- `public.get_mls_group_commit_events(uuid, bigint, integer)` is `prosecdef = true`, `search_path = ""`, returning the
exact **10** columns `receipt_id`, `group_id`, `epoch`, `commit`, `commit_hash`, `welcome`, `sender_user_id`,
`sender_device_id`, `recipient_device_ids`, and `accepted_at` — with `has_fp = false`, `has_leaf_pub = false`,
`has_binding_sig = false`, and no `sender_key_version` or `key_packages` column.
- `public.get_mls_conversation_devices(uuid)` is `prosecdef = true`, `search_path = ""`, returning the exact **6**
columns `(user_id, device_id, key_version, ciphersuite, signing_key_fingerprint, lifecycle)` (`has_fp = true`,
`has_leaf_pub = false`, `has_binding_sig = false`); `public.get_mls_key_packages(uuid)` returns the exact **5**
columns `(user_id, device_id, key_version, ciphersuite, key_package)` (`has_fp = false`, `has_leaf_pub = false`,
`has_binding_sig = false`).
- `public.mls_devices` holds all **12** columns including `signing_key_fingerprint`, `leaf_public_key`, and
`binding_signature` (mirrored into `mls_device_key_history` by `mls_device_key_history_record` and projected by the
8-column `public.mls_active_devices` view), while across all **15** device/mailbox/group-commit routines only
`register_mls_device` and `mls_device_key_history_record` touch `leaf_public_key` or `binding_signature`; the live
`obj_description` on `register_mls_device` carries verbatim *"The signature is not verified here — pgcrypto has no
Ed25519 verifier and ADR 0077 puts the Authentication Service in the client."*
- `public.publish_mls_key_package` stores `p_key_package` with zero signature or fingerprint inspection, and
`public.accept_mls_group_commit` holds `null_guarded_pkg_loop = true` (`if p_key_packages is not null then`),
validating only packages the caller chose to list in `p_key_packages`.

## 7. Layer verdicts and what is deliberately not claimed

**Layer status.** `gradle`: ran on 2026-11-23 — `./gradlew :core:data:jvmTest :core:data:testAndroidHostTest` passed
with the JetBrains runtime, including `MlsCommittedLeafSetTest` (**7** tests in
`core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/e2ee/MlsCommittedLeafSetTest.kt`, one of them
decoding a 150-leaf roster and refusing 151) and the then-11-case `MlsDeviceLifecycleCoordinatorCatchUpTest`
(one refusing an applied Commit attributed to another device). The current
`MlsDeviceLifecycleCoordinatorCatchUpTest` (**59** tests in source) includes preparation-preflight, pending-
and fresh-Commit echo, membership verdict-preflight and fake clock cases. A pending-echo cancellation case
covers two membership entry points. Owner-reported focused JVM commands returned BUILD SUCCESSFUL (AUDIT-442,
AUDIT-446, AUDIT-448, AUDIT-450, AUDIT-452 and AUDIT-454), without checkout SHA or test counts in the pasted outputs.
The owner reported a five-class filtered JVM command BUILD SUCCESSFUL in 5m 9s after AUDIT-455 (AUDIT-456),
without checkout SHA or test counts in the output. The owner reported the four-class filtered JVM command
BUILD SUCCESSFUL in 5m 21s after AUDIT-457 (AUDIT-458); checkout SHA and test counts were not shown.
The owner reported the combined core/profile filtered JVM command BUILD SUCCESSFUL in 6m 29s after AUDIT-459
(AUDIT-460), without checkout SHA or test counts.
The earlier owner JVM run in `docs/qa/e2ee-owner-handoff.md:16214` (`AUDIT-398`, 2026-11-17) reported
`TOTAL 584 tests 0 failed 0 errors 0 skipped (76 classes)`. The Kotlin tests still drive the coordinator through a
**fake** native adapter, so they verify Kotlin's own re-checks, not OpenMLS. `cargo`: ran on 2026-11-23 —
the current source census is **56** `#[test]` functions; that historical run excludes the new guard test.
`cargo test --offline` in `native/mls-core` passed all **55** `#[test]` functions (**2** of them test
`binding_matches_sender` on standalone byte slices) with Homebrew Cargo 1.99 (not the pinned 1.91.0 toolchain, which
`validate.sh` requires); these now call `process_existing_group_commit`, `join_group` and `rejoin_forked_group` with
real OpenMLS groups, including a member-signed GroupContextExtensions Commit, a Commit removing the recipient, and a
Welcome carrying a forged leaf, all refused with no durable state change.
`unit-test`: ran on 2026-11-17 — `python3 -m unittest discover -s tools -p 'test_*.py'` →
`Ran 1994 tests`, OK (1799 plus P04-026's 49 and P04-055's 22; the earlier totals are in the
baseline) across the **64** mutation cases in
`tools/test_verify_mls_staged_commit_credential_and_roster_verification.py`.
`device`: not run;
the owner last recorded this blocked 2026-11-17 environment state (`adb: no devices/emulators found` /
`com.android.builder.testing.api.DeviceException: No connected devices!`). `probe`: not run; §4's tampered-mailbox
trace and §3's unannounced-Add trace are static derivations over source and `select`-only catalog reads, not executed
against `wflcfgmqwymgqnuuxwqc`.

**What is deliberately not claimed.** No claim that `P04-013` is closed or satisfied — it remains `[ ]` open on
purpose. No claim that the Delivery Service can forge an Ed25519 signature over a commit for an existing honest leaf —
§2 shows `process_message` and `confirmation_tag` prevent that; §4's attack injects a server-signed `KeyPackage` when
an honest committer adds a device, and §3's attacks use either a compromised member leaf or a server-published key
change/ghost device. No claim that `P02-056`, `P02-059`, `P04-004`, `P04-014`, `P04-015`, or `P04-027` is closed here.
No claim that `validate.sh` (pinned toolchain, binding generation), device, or live-mutation results were
obtained, and no claim that §6's `select`-only catalog read speaks past 2026-11-17.

**AUDIT-467:** Outgoing committed-leaf resolution and revalidation now propagate cancellation from
key-history observation rather than treating it as an ordinary unavailable-history refusal; other
exceptions still refuse. The new fake revalidation test awaits JVM execution. Observation can mutate
its in-memory ledger before a storage exception, so this does not claim transactional key-history
updates, recipient-side checks, native safety, or closure of P04-013.
