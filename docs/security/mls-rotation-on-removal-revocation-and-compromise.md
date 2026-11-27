# MLS update and commit rotation on membership removal, device revocation, and suspected compromise (P04-010)

**Box:** P04-010 — **left open on purpose on 2026-11-17; this page does not tick it.** Roadmap demand: *Define
update/commit rotation on membership removal, device revocation, and suspected compromise.* **Acceptance:** *the
removed leaf is excluded from the new epoch's key schedule and old secrets are not reused for new messages.*
**Owned by:** `native/mls-core` (commit construction, sender-ratchet check, past-epoch pruning, group tombstones),
`core/data`'s `e2ee` / `group` / `device` packages, and the Delivery Service RPCs in `supabase/migrations/`.
**Guarded by:** the verification script `tools/verify-mls-rotation-on-removal-revocation-and-compromise.py` (with
its mutation suite in `tools/test_verify_mls_rotation_on_removal_revocation_and_compromise.py`), which re-derives
every figure below from the checked-in files; roadmap `MetoChat_E2EE_Remediation_Roadmap.md:1436` stays unchecked
because self-update does not satisfy leaf removal. **Cross-references:** ADR 0068
(`docs/adr/0068-mls-group-lifecycle-and-admin-authority.md`), ADR 0078
(`docs/adr/0078-mls-operational-policy.md`), `docs/security/group-fs-pcs-limits.md` (P04-039),
`docs/security/realtime-authorization-cache-limits.md` (P04-020), `docs/security/revocation-latency.md` (P02-035),
requirements `SR-09` (`docs/security/e2ee-security-requirements.md:31`) and `SR-11`
(`docs/security/e2ee-security-requirements.md:33`), and open boxes `P03-098`
(`MetoChat_E2EE_Remediation_Roadmap.md:1245`), `P03-102` (`MetoChat_E2EE_Remediation_Roadmap.md:1117`), and
`P04-068` (`MetoChat_E2EE_Remediation_Roadmap.md:1545`).

MEASURED: production native Remove or Update commit sites=1; production native Add commit sites
advancing the key schedule=1; production client callers constructing a RemoveDevice or SelfUpdate
proposal=6; MLS group writes inside remove_group_member, leave_group_conversation, and
revoke_mls_device=0; server-side Add-only assumptions blocking a welcomeless Remove or Update commit=2;
winning SQL predicates requiring an active device row on MLS RPCs=5; active-device predicates in
commit_mls_message and send_mls_message=0; production native outgoing message-creation sites enforcing
a post-ratchet digest change=1; maximum past MLS epochs retained for delayed decryption=5; native
group-deletion tombstone checks keyed on the opaque GroupId=17.

The acceptance splits cleanly down its conjunction. Its second half — *old secrets are not reused for new
messages* — holds across native encryption, client outbox retries, and the deployed ledger: the one production
`create_message` call refuses if the sender ratchet does not advance, retries re-send the stored ciphertext
without re-encrypting, `commit_mls_message` keys its replay identity on the exact epoch the payload claims
(`EM027`), and past-epoch decryption material stays capped at five epochs and seven days. Its first half — *the
removed leaf is excluded from the new epoch's key schedule* — is **zero** across all three named triggers:
nothing builds an MLS `Remove` or `Update` commit, no removal or revocation RPC writes an MLS group table, and
the commit ledger still cannot represent a `Remove`'s signed leaf decrement. Until P04-014 the ledger was also
the last place a welcomeless commit died; that specific rule is **gone by design** — see hop 8 — so the count of
surviving Add-only assumptions is **2**, not **3**: the `welcome not null` column and the additive-only
`leaf_count` write. Where an honest client compensates today is by refusing to send
(`resolveCommittedLeafSet` returns `null`) once the directory drops a participant or marks a device non-active,
trading group liveness for confidentiality without advancing the epoch or excluding the leaf.

## 1. The three triggers and the second clause, side by side

| Trigger or clause | Server write and gate today | Native key-schedule move | Honest surviving sender | Target device local state | Verdict |
| --- | --- | --- | --- | --- | --- |
| **Membership removal** (`remove_group_member`, `leave_group_conversation`) | Deletes `conversation_participants` row (`20261015120800_group_photos_and_membership_events.sql:503-504`, `:558-559`); **0** MLS group writes; MLS RPCs refuse the removed account with `EE007` | **0** `Remove` commits; leaf stays unblanked in surviving members' ratchet tree | Refuses new sends with `GroupUnresolved` because `resolveCommittedLeafSet` (`MlsCommittedLeafSet.kt:108-116`) fails when native leaves outnumber active directory rows | Calls `deleteConversationGroup` (`OfflineFirstGroupRepository.kt:473`), hashing the 36-byte conversation UUID (`MlsGroupStateDeletion.kt:278-281`) instead of the opaque 16-byte `GroupId` | **Open** — access removed and honest sends stall, leaf never evicted |
| **Device revocation** (`revoke_mls_device`) | Sets `mls_devices.lifecycle = 'revoked'` + audit row (`20270118131400_mls_revocation_audit.sql:259-278`); **0** MLS group writes; **5** winning SQL `lifecycle = 'active'` predicates stop KeyPackage offer/stock and commit submit/ack, **0** in `commit_mls_message` or `send_mls_message` | **0** `Remove` commits; if a new device is added first (`MlsDeviceLifecycleCoordinator.kt:294-355`), `add_members` advances the epoch with the revoked leaf still inside the new key schedule | Refuses new sends with `GroupUnresolved` via `resolveCommittedLeafSet` (`MlsDeviceLifecycleCoordinator.kt:477-484`) once `directoryLeafSet` drops the non-active row (`MlsCommittedLeafSet.kt:91`) | Cooperative self-wipe via `revokeDevice` (`DefaultDeviceSecurityCenter.kt:54`, `SupabaseMlsDeviceComparisonRepository.kt:44`) deletes `knownGroups` when the revoked device reads its directory | **Open** — mailbox closed and honest sends stall, leaf stays in tree and message RPCs omit active-device check |
| **Suspected compromise** (local key mismatch, peer key change, post-last-resort, 7-day cadence) | No compromise RPC; **0** `last_resort` columns on `mls_key_packages`; directory exposes `key_version` and `signing_key_fingerprint` via `get_mls_conversation_devices` (`20270118131600_mls_directory_fetch_bound.sql:150-160`) | **1** native forced self-update route and **0** `Remove` routes; the typed self-update caller changes its local leaf but cannot evict a different compromised leaf | Local fingerprint mismatch still returns `null` (`MlsDeviceLifecycleCoordinator.kt:230`); unapproved peer key change returns `CredentialChangeBlocked` (`MlsOutgoingMessageSender.kt:456`) and fails `validateCommittedLeafSet` (`MlsDeviceLifecycleCoordinator.kt:629`) | Local identity-vault rotation is not automatic; comparison marks `Unexplained` or `Rollback` (`SupabaseMlsDeviceComparisonRepository.kt:70-73`); the scheduler attempts cadence for recorded MLS candidates; the bounded ledger may omit groups | **Open** — member-removal path still does not exclude a revoked/compromised leaf; no PCS claim |
| **Old secrets not reused for new messages** (second acceptance clause) | `commit_mls_message` replays exact `(conversation_id, client_id)` envelopes (`20270118131700_mls_group_commit_sequence.sql:682-682`) and rejects altered retries — including the concurrent-insert loser — with `EM027` (`20270118131700_mls_group_commit_sequence.sql:682`, `:727`) | Single `group.create_message` (`send.rs:1226`) requires `MaxEpochs(5)` (`:1164-1168`) and refuses `pre_digest == post_digest` (`:1243-1246`); cleanup enforces `MAX_PAST_EPOCHS = 5` and 7-day age (`operational_policy.rs:16-22`, `receive.rs:404-406`) | Catches up commits before prepare (`MlsDeviceLifecycleCoordinator.kt:284`), enforces `candidate.epoch == conversation.checkpoint.epoch` (`MlsOutgoingMessageSender.kt:579`), and `submit` (`:845`) replays stored bytes with **0** encryption calls | Foreground and `afterCatchUp` run `deletePastEpochSecrets` (`MlsPastEpochSecretCleanup.kt:85`, `:136-139`, `:166`); `MlsLeafProcessingStore.kt:82` bounds leaf reach to `MAX_RETAINED_PAST_EPOCHS = 5L` | **Holds** across every epoch transition and every message inside an epoch |

Two consequences follow from reading the table as one system rather than file by file. First, an unmodified
surviving client does not silently encrypt fresh messages to a removed member or a revoked device: the exact
leaf-set comparison in `MlsCommittedLeafSet.kt:108-116` converts a missing `Remove` into
`MlsOutgoingCommitResult.GroupUnresolved` (`MlsOutgoingMessageSender.kt:442`), permanently stalling honest sends
in that group because no path shrinks the native leaf set. Second, a client pre-send refusal is not a protocol
exclusion: the leaf stays in the ratchet tree, a concurrent `add_members` commit rolls the epoch with its
`UpdatePath` still covering that leaf, and `commit_mls_message` accepts current-epoch ciphertext from a
non-cooperative sender without checking whether the sending device row is still active.

## 2. Where rotation stops: the eight measured trigger hops

1. **The typed self-update caller now exists; member removal still has no caller.** The port in
   `MlsConversationAdapter.kt:31` and `:34` declares `propose` and `commit` over `AddDevice`, `RemoveDevice`, and
   `SelfUpdate` (`MlsConversationAdapter.kt:132-141`). The production Kotlin cadence/sender path now has **5**
   `RemoveDevice`/`SelfUpdate` intent references and **3** `.propose(` dispatch call sites; all select
   `MlsProposalIntent.SelfUpdate`, with **0** `RemoveDevice` callers. The serialization wrapper remains a
   decorator, not the producer (`SerializedMlsConversationAdapter.kt:31`).
2. **Native key-schedule transitions now include SelfUpdate, but not Remove.** Across production native source,
   `self_update_group` stages one typed `MlsProposalIntent::SelfUpdate` through `propose_intent`; there are **0**
   native `Remove` operations and no remove-driven leaf retirement. The Add path remains at `lifecycle.rs:343`,
   finalized on the committer by `merge_pending_commit` (`lifecycle.rs:849`) and on existing members by
   `process_message` (`lifecycle.rs:1403`) plus `merge_staged_commit` (`lifecycle.rs:1451`). An `Add` ratchets the
   epoch secret while leaving every prior leaf intact, and the merge block in `lifecycle.rs:866-888` has **0**
   `self_removed` branches to retire a local group when an inbound `Remove` lands.
3. **Membership removal and voluntary leave stop at the participant table.** In the winning definition in
   `20261015120800_group_photos_and_membership_events.sql`, `remove_group_member` appends a `'member_removed'`
   event and deletes one `public.conversation_participants` row
   (`20261015120800_group_photos_and_membership_events.sql:501-505`), while `leave_group_conversation` transfers
   `admin` when needed, appends `'member_left'`, deletes the caller's participant row, and deletes
   `public.conversations` only when `participant_count = 1`
   (`20261015120800_group_photos_and_membership_events.sql:545-563`, cascading `mls_conversation_groups` only when
   the last participant exits; profile erasure performs the matching `created_by` handoff in
   `20261114173908_mls_account_deletion_handoff.sql:59-71`). In Kotlin, removing another user in
   `OfflineFirstGroupRepository.kt:401-409` calls `remote.removeMember` and refreshes the room row with no MLS
   call; leaving (`OfflineFirstGroupRepository.kt:419-424`), observing a vanished group on refresh
   (`OfflineFirstGroupRepository.kt:448-451`, `OfflineFirstConversationRepository.kt:347`), and deleting a group
   conversation (`OfflineFirstConversationRepository.kt:513`) all call the coordinator method
   `deleteConversationGroup`.
4. **Local retirement keys on the 36-byte conversation UUID instead of the opaque `GroupId`.** Both
   `registerConversation` (`MlsGroupStateDeletion.kt:82-83`) and `deleteConversationGroup`
   (`MlsGroupStateDeletion.kt:150-151`) pass the string through `conversationIdToGroupId`
   (`MlsGroupStateDeletion.kt:278-281`), producing its 36-byte UTF-8 representation. OpenMLS stores the group
   under the 16 random bytes returned by `get_or_create_mls_group` via
   `encode(uuid_send(gen_random_uuid()), 'base64')` (`20261114143610_mls_group_lifecycle.sql:90`), a distinction
   `MlsOutgoingMessageSender.kt:925-928` documents explicitly. When leave or removal runs
   `deleteConversationGroup`, the native tombstone write (`receive.rs:408-418`) and `MlsGroup::load` +
   `group.delete` (`receive.rs:430-436`) run against the 36-byte conversation UUID, missing the opaque `GroupId`
   consulted by **17** production `if group_is_deleted(` guards (`lifecycle.rs:236`, `:418`, `:538`, `:703`,
   `lifecycle.rs:940`, `:1211`, `:1521`;
   `receive.rs:349`, `:382`, `:455`, `:903`; `send.rs:544`, `:689`, `:828`, `:1064`, `:1130`, `:1295`).
   Only receive recovery feeds the real opaque `groupId` into
   `registerGroup` (`MlsReceiveRecoveryStartup.kt:341` and `MlsReceiveRecoveryStartup.kt:472` via
   `MlsPastEpochSecretCleanup.kt:133`), which reaches `deleteGroupState` only when the local device wipes itself
   on revocation (`MlsGroupStateDeletion.kt:172-176`).
5. **Device revocation stops at `mls_devices` and uneven RPC checks.** Calling `revoke_mls_device` flips
   `lifecycle = 'revoked'`, stamps `retired_at = now()`, and inserts into the audit table
   `mls_device_revocation_audit` (`20270118131400_mls_revocation_audit.sql:259-278`), touching no group table —
   matching its SQL comment (`20270118131400_mls_revocation_audit.sql:283-287`),
   `MlsDeviceDirectorySource.kt:291-296`, and the revoke dialog in
   `feature/profile/impl/src/commonMain/composeResources/values/strings.xml:301` (guarded by
   `tools/verify-mls-revoke-claims.py`). In `DefaultDeviceSecurityCenter.kt:145-153`, `revoke` stops once
   `revokeDeviceAttempt` succeeds; cooperative self-erasure fires only when the revoked device loads its own
   directory in `DefaultDeviceSecurityCenter.kt:56-58` or in `SupabaseMlsDeviceComparisonRepository.kt:40-45`.
   Across winning SQL bodies, **5** predicates demand `lifecycle = 'active'`: commit sender
   (`20270118131700_mls_group_commit_sequence.sql:148`, `EE025`), consumed package
   (`20270118131700_mls_group_commit_sequence.sql:240`, `EE024`), commit acknowledger
   (`20261114143626_mls_group_welcome_acknowledgements.sql:68`, `EE025`), offered mailbox package
   (`20270118130000_mls_key_package_lifetime_expiry.sql:63`), and own stock count
   (`20270118130300_mls_key_package_stock_count.sql:49`), alongside the upload filter
   `lifecycle in ('pending_approval', 'active')` in `publish_mls_key_package`
   (`20270118130100_mls_key_package_publish_quota.sql:48`, `EE022`). Neither `commit_mls_message`
   (`20270118125200_mls_message_conflict.sql:190`) nor `send_mls_message`
   (`20270118124800_mls_message_attempt_binding.sql:222`) joins `envelope_sender_device` to `public.mls_devices`
   (**0** active-device predicates — `commit_mls_message` reads the sender device out of the envelope at
   `20270118131700_mls_group_commit_sequence.sql:558-558` and never joins it to `mls_devices`), and
   `get_mls_group_commit_events`
   (`20270118130800_mls_group_commit_welcome_redaction.sql:75-91`) checks account participation rather than active
   device state — so when the owning account stays a group member, only the cooperative check at
   `MlsDeviceLifecycleCoordinator.kt:275` stops the revoked device from sending at the current epoch, and nothing
   stops that account's session from reading a subsequent `Add` commit whose tree still includes the revoked leaf.
6. **Honest-sender deadlock and Add-before-checkpoint ordering.** Before returning a group route to the sender,
   `resolveOutgoingConversationLocked` (`MlsDeviceLifecycleCoordinator.kt:577`) reads every participant device
   row from `get_mls_conversation_devices` (`20270118131600_mls_directory_fetch_bound.sql:150-160`) and checks
   `resolveCommittedLeafSet` (`MlsCommittedLeafSet.kt:108-116`). Because `directoryLeafSet` retains only active
   rows (`MlsCommittedLeafSet.kt:91`) and `resolveCommittedLeafSet` requires `committed == it.leaves`, any removed
   participant or revoked device left in `native.leaves` returns `null` and surfaces as `GroupUnresolved`
   (`MlsOutgoingMessageSender.kt:442`). In `MlsDeviceLifecycleCoordinator.kt:294-366`, however, a pending
   `add_members` commit for a newly discovered active KeyPackage is submitted and merged
   (`MlsDeviceLifecycleCoordinator.kt:319-355`) *before* `resolveOutgoingConversationLocked` runs
   (`MlsDeviceLifecycleCoordinator.kt:365`), advancing the group into a new epoch that still contains the stale
   leaf while still refusing the outgoing message.
7. **Suspected compromise blocks sends without rotating leaf material.** ADR 0078 mandates a self-update commit at
   least every seven days and immediately after a last-resort join or suspected compromise
   (`docs/adr/0078-mls-operational-policy.md:34` and `:84`). In the shipped client, a local signing-key
   fingerprint mismatch returns `null` (`MlsDeviceLifecycleCoordinator.kt:230`); an unapproved peer key change
   flagged by `observeDirectoryKeyHistory` (`MlsDeviceLifecycleCoordinator.kt:489-517`) returns
   `CredentialChangeBlocked` (`MlsOutgoingMessageSender.kt:456`) and fails `validateCommittedLeafSet`
   (`MlsDeviceLifecycleCoordinator.kt:629`); zero `last_resort` columns or `LastResortExtension` sites exist.
   P04-068 now supplies the seven-day foreground self-update and immediate post-Welcome path plus a trusted
   `MlsSelfUpdateRequest.requestImmediate` entry point; there is still no automatic compromise detector, and the
   self-update changes only this leaf rather than removing a different compromised member.
8. **Two server-side Add-only assumptions block welcomeless commits, down from three.** Neither an MLS
   `Remove` nor a `SelfUpdate` emits a `Welcome` or claims a `KeyPackage`. P04-014 removed one of the three
   blockers: `mls_group_commit_events_welcome_nonempty` is dropped and replaced by the length-only
   `mls_group_commit_events_welcome_bounded`, whose own comment says *a self-update/Remove Commit has no
   Welcome* and that empty bytes are a real no-Welcome marker
   (`20270118131700_mls_group_commit_sequence.sql:32-37`), and the winning
   `accept_mls_group_commit` accepts `p_welcome = ''`, refusing only a missing value
   (`20270118131700_mls_group_commit_sequence.sql:106-115`). Two blockers remain: (a) `welcome` is still
   `not null` on the table (`20261114143610_mls_group_lifecycle.sql:27`, never dropped), so a `Remove` can
   store an empty string but no absent value, and (b) `accept_mls_group_commit` updates `leaf_count` strictly
   by `leaf_count + coalesce(array_length(p_key_packages, 1), 0)`
   (`20270118131700_mls_group_commit_sequence.sql:264-266`, with **0** `leaf_count` subtractions anywhere in
   `supabase/migrations/`), so no `Remove` can record the leaf it deletes. The client still pairs that with the
   guard `group.welcomes.size != 1` at `MlsDeviceLifecycleCoordinator.kt:380`.

## 3. Why old secrets are not reused for new messages

The second acceptance clause is built in and holds across native preparation, outbox retry, server admission, and
past-epoch cleanup:

9. **Single native encryption entry with mandatory ratchet advance.** Across `native/mls-core/src/*.rs`, only
   **1** production line invokes `group.create_message` (`send.rs:1226`). Before reaching it, `prepare_inner`
   rejects tombstoned groups (`send.rs:1125-1136`) and rejects any loaded group whose `past_epoch_deletion_policy()`
   disagrees with `self.operational_policy.past_epoch_deletion_policy()` (`send.rs:1164`). Immediately after
   serializing the MLS ciphertext, it compares the staged provider digest against `loaded_state_digest` and fails
   with `ProviderUnavailable` if `pre_digest == post_digest` (`send.rs:1243`), making it impossible to stage a
   new application message whose sender-ratchet state did not move forward. On the client, `ensureConversation`
   catches up accepted commits first (`MlsDeviceLifecycleCoordinator.kt:284`), `prepareAndCommit` rejects
   `candidate.epoch != conversation.checkpoint.epoch` (`MlsOutgoingMessageSender.kt:579`) and re-runs
   `validateCommittedLeafSet` (`MlsOutgoingMessageSender.kt:528-552`) before persisting, and retry submission in
   `MlsOutgoingMessageSender.kt:956` sends the already-sealed `MlsOutboxEnvelope` to `commitMlsMessage`
   (`MlsOutgoingMessageSender.kt:1022`) and `sendMlsMessage` (`:1009`) with **0** calls back to `native.prepare`.
10. **Canonical replay identity and bounded past-epoch retention.** Holding `for update` on the canonical row,
    the winning `commit_mls_message` returns an identical retry even after a later commit advanced the group
    (`20270118131700_mls_group_commit_sequence.sql:682-682`), rejects an altered same-ID retry with `EM027`
    (`20270118131700_mls_group_commit_sequence.sql:682`, and again on the concurrent-insert loser at
    `20270118131700_mls_group_commit_sequence.sql:727-727`), and compares
    `saved.epoch is distinct from p_mls_epoch` as one of five identity fields
    (`20270118131700_mls_group_commit_sequence.sql:672`). P04-014 **retired** the old
    `p_mls_epoch <> current_epoch` / `EM020` fence on purpose;
    `MlsRemoteRejection.kt:173` still maps that code for older servers, but the winning body carries no
    `current_epoch`. Epoch truth moved to the client's own checkpoint: `candidate.epoch !=
    conversation.checkpoint.epoch` refuses to prepare (`MlsOutgoingMessageSender.kt:579`). The downstream
    projection RPC `send_mls_message` does not check an epoch either, relying on the canonical row committed
    ahead of it.
    Retained decryption secrets are bounded by `MAX_PAST_EPOCHS: usize = 5`,
    `SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE: u32 = 32`, `SENDER_RATCHET_MAX_FORWARD_DISTANCE: u32 = 1_000`, and a
    seven-day `PAST_EPOCH_CLEANUP_AGE` (`operational_policy.rs:16-22`), with `KeepAll` and `usize::MAX` rejected
    in `operational_policy.rs:78-86`; foreground entry and `afterCatchUp` (`MlsPastEpochSecretCleanup.kt:85` and
    `MlsPastEpochSecretCleanup.kt:136-139`) call `group.delete_past_epoch_secrets` (`receive.rs:404-406`, erasing
    records via `storage.rs:860-865` and `storage.rs:899-910`), matching `MAX_RETAINED_PAST_EPOCHS: Long = 5L` in
    `MlsLeafProcessingStore.kt:82`. Keeping up to five past epochs opens late inbound ciphertext only — outgoing
    `create_message` always uses the current epoch and the next sender generation, while the forward-secrecy
    window for already-sent messages remains governed by `docs/security/group-fs-pcs-limits.md`.

## 4. Deployment corroboration (`2026-11-17`)

Two `select`-only catalog queries executed on 2026-11-17 against Supabase project `wflcfgmqwymgqnuuxwqc`
(`pg_proc`, `pg_constraint`, and `information_schema.columns` in schema `public`) match every SQL fact above:

- **15 public functions matched the winning migrations:** `accept_mls_group_commit`,
  `acknowledge_mls_group_commit`, `claim_mls_key_package`, `commit_mls_message`, `get_mls_conversation_devices`,
  `get_mls_group_commit_events`, `get_mls_key_package_stock`, `get_mls_key_packages`, `get_or_create_mls_group`,
  `handoff_mls_group_creator_before_profile_delete`, `leave_group_conversation`, `publish_mls_key_package`,
  `remove_group_member`, `revoke_mls_device`, and `send_mls_message`. All three of `remove_group_member`,
  `leave_group_conversation`, and `revoke_mls_device` carry zero references to `mls_conversation_groups` or
  `mls_group_commit_events`; the `commit_mls_message` in that snapshot enforced `p_mls_epoch <> current_epoch`
  (`EM020`) and carried zero `mls_devices` predicates — P04-014 has since replaced that body, so the epoch
  fence is history and `EM027` is the live replay code; `send_mls_message` checks neither `current_epoch` nor
  `mls_devices`; the
  live `get_mls_conversation_devices` applies `mls_directory_row_limit()` without filtering out revoked rows; and
  `accept_mls_group_commit` carries both `d.lifecycle = 'active'` predicates, the blank-welcome `EM016` refusal,
  and the additive `leaf_count` update.
- **39 validated constraints across 5 `mls_*` tables and 26 columns across 3 group/mailbox tables:** on table
  `mls_group_commit_events` (12 columns), `welcome` was `NOT NULL` under validated check constraint
  `mls_group_commit_events_welcome_nonempty` (`welcome <> ''` and `char_length(welcome) <= 6000000`); P04-014
  drops that constraint and replaces it with `mls_group_commit_events_welcome_bounded`
  (`char_length(welcome) <= 6000000`), leaving `not null` as the only welcome-shape blocker; on table
  `mls_conversation_groups` (5 columns), `leaf_count` is bounded `1..150` by validated constraint
  `mls_conversation_groups_leaf_count_bounded`; on `mls_key_packages` (9 columns), `expires_at` defaults to
  `now() + '28 days'::interval` and **0** `last_resort` columns exist; on `mls_devices`, validated constraints
  `mls_devices_lifecycle_known` and `mls_devices_retired_is_timestamped` match the tree.

## 5. Closure contract: what must flip before the checkbox moves

Ticking `MetoChat_E2EE_Remediation_Roadmap.md:1529` requires five code moves together: (1) native `Remove` and
`SelfUpdate` commit builders, merge handling, and `self_removed()` local retirement in
`native/mls-core/src/lifecycle.rs`, wired to real callers of `MlsProposalIntent.RemoveDevice` and
`MlsProposalIntent.SelfUpdate`; (2) welcomeless commit persistence and signed `leaf_count` deltas in
`public.mls_group_commit_events`, `public.accept_mls_group_commit`, and `MlsDeviceLifecycleCoordinator`; (3)
committed `Remove` rotation on membership removal and device revocation (`P03-102`, rewriting the P03-098 dialog
guarded by `tools/verify-mls-revoke-claims.py` and passing the opaque `GroupId` instead of the 36-byte
conversation UUID into `MlsGroupStateDeletionCoordinator`), paired with active-device or epoch-excluded rejection
on post-revocation message submission and commit replay; (4) immediate and seven-day `SelfUpdate` rotation for
suspected compromise and last-resort joins (`P04-068`, updating `docs/security/group-fs-pcs-limits.md`); and (5)
keeping every non-reuse invariant in §3 intact and confirming leaf exclusion on a two-device run. The F3 rule in
this box's gate fires in both directions: ticking `[x]` while a trigger figure is still zero fails, and landing a
producer while this page still reports zero fails.

## 6. Verification status and deliberate non-claims

**Layer status.**

- `gradle`: **not run in this session** (no Android SDK/NDK in this workspace). The latest recorded JVM run in
  `docs/qa/e2ee-owner-handoff.md` is `TOTAL 584 tests 0 failed 0 errors 0 skipped (76 classes)` on 2026-11-17
  (`AUDIT-398`), covering `MlsCommittedLeafSet`, `MlsGroupStateDeletion`, past-epoch cleanup, and outgoing sender
  fences, and covering **0** MLS `Remove` or `SelfUpdate` commits.
- `cargo`: **not run in this session** (`cargo` is not installed here). The Rust crate contains **60** `#[test]`
  functions across `native/mls-core/src/*.rs` covering operational policy, sender-ratchet digest progression,
  past-epoch pruning, tombstones, `add_members` and self-update; the new guard test was not run here.
- `unit-test`: **run on 2026-11-17** — the gate
  `python3 tools/verify-mls-rotation-on-removal-revocation-and-compromise.py` exited `0`, its suite
  `tools/test_verify_mls_rotation_on_removal_revocation_and_compromise.py` passed, and full discovery via
  `python3 -m unittest discover -s tools -p 'test_*.py'` finished with `Ran 1125 tests`, OK (alongside all 52
  `tools/verify-*.py` gates, `scripts/verify-rich-push.sh`, and `tools/count-roadmap-census.py`).
- `device`: **not run, and blocked for the reason the owner recorded on 2026-11-17** (no connected Android or iOS
  hardware in this environment); parked with the hardware queue until `Remove` and `SelfUpdate` commits exist to
  execute on device.
- `probe`: **not run.** Three live probes are deferred to the implementation boxes: a two-device leaf eviction
  check on member removal and device revocation (`P03-102`), a two-device `epoch_authenticator` transition check
  on self-update (`P04-068`), and a direct `commit_mls_message` call from a revoked device row whose owning
  account remains in `conversation_participants`.

**What is deliberately not claimed.**

- This page does **not** claim P04-010 is closed or satisfied by `resolveCommittedLeafSet` returning `null`;
  stalling honest senders is fail-closed degradation, not an epoch rotation.
- This page does **not** claim post-compromise security (`SR-11`) or forward secrecy narrower than the five-epoch
  / 32-generation / seven-day retention policy owned by `docs/security/group-fs-pcs-limits.md`.
- This page does **not** claim that `deleteConversationGroup` deletes an opaque native OpenMLS group; hop 4
  documents the 36-byte conversation-UUID vs 16-byte `GroupId` mismatch verbatim.
- This page does **not** alter `docs/adr/0078-mls-operational-policy.md`, the P03-098 revoke string checked by
  `tools/verify-mls-revoke-claims.py`, or any database object on `wflcfgmqwymgqnuuxwqc`, and makes no claim about
  legacy sender-key groups or direct-message sessions outside the MLS stack.


