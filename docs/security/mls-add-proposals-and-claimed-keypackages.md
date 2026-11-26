# Turning a claimed KeyPackage into an Add: what validates the leaf, and what bounds the set

**Box:** P04-006 — **closed by measurement on 2026-11-17 for its acceptance text.** The box's *title* asks for "Add
proposals"; this tree implements an Add **commit** with a Welcome, and the standalone-proposal form is measured
absent (§5). That wording limit is not the acceptance clause, which is about revoked/pending devices and leaf
credentials, and both of those hold at the layers the tree can show. **Owned by:** client MLS (`native/mls-core`,
`core/data`) and the KeyPackage mailbox (`supabase/migrations`). **Guarded by:**
`tools/verify-mls-add-proposal-keypackage-consumption.py`, which re-derives every number on this page from the files
it cites — including the ones that say something is absent.

MEASURED: native production sites that build an Add commit=1; validation steps a claimed package must pass before it
reaches the tree=5; refusal branches inside that decode boundary=10; predicates the store applies to each package at
consumption=5; client rows that type the store's EE024 for the two RPCs=2; SQL predicates that gate a KeyPackage on
the device being `active`=2; conversation or group columns on the KeyPackage mailbox=0; native production sites that
build a standalone proposal or a commit from proposals=0

## 1. The path, hop by hop

| # | Layer | Site | What it decides | What it produces on refusal |
|---|-------|------|-----------------|-----------------------------|
| 1 | client, Kotlin | `MlsDeviceLifecycleCoordinator.kt:226` | pull the mailbox for *this conversation* — the only input the Add set is built from | `null`, nothing staged |
| 2 | client, Kotlin | `:246-247` | drop this installation's own rows, then one row per `(accountId, deviceId)` | the extra rows never reach native |
| 3 | client, Kotlin | `:250-254` | decode each row; a row that will not decode is skipped, loudly (log with `MlsFailureCode.InvalidInput`) | that device is not added |
| 4 | native | `send.rs:199-236` | identifiers, group-id length, and "this group is not already mid-flight" before any work | `InvalidInput`, `OperationUnavailable` |
| 5 | native | `lifecycle.rs:1116-1163` | validate the credential chain of every package (§2) | `MessageInvalid` / `InvalidInput` |
| 6 | native | `lifecycle.rs:286-311` | skip a package whose leaf is already in the tree; refuse two packages for one device; refuse a roster over the projection cap | `InvalidInput` |
| 7 | native | `lifecycle.rs:336-338` | the one `add_members` call that builds the Add commit | `ProviderUnavailable` |
| 8 | client, Kotlin | `:292-298` | the returned receipt must be shaped: one Welcome, a 32-byte hash, at most 64 selected packages | `discardGroup`, `null` |
| 9 | store | `20261114144144_…sql:125-152` | consume each exact package under five predicates (§3) | **EE024** `key_package_unavailable`, whole accept aborted |
| 10 | store | `:165-166` | advance `leaf_count` by the number of packages consumed | — |

The round trip is the point: hop 8 does not send the store the rows it *asked for*, it sends the rows native says it
*used* (`group.selectedKeyPackages`, packed at `:299-312`), and hop 9 refuses unless each of those is still
claimable, right now, for a device that is still `active`. The codec on the way out
(`MlsNativeLifecycle.kt:122-127`) adds four guards of its own: the kind must agree with the sender-binding presence,
the count must be `0..64`, no frame may be empty, and a `Joined` group may not report selected packages at all.

## 2. "every added leaf's credential is validated"

`decode_key_packages` (`lifecycle.rs:1116`) is the only place a claimed package becomes an OpenMLS `KeyPackage`, and
it runs five checks per package before the Add is ever built:

1. `KeyPackageIn::tls_deserialize_exact` (`:1131`) — a well-formed MLS `KeyPackageIn`, no trailing bytes;
2. `input.validate(&RustCrypto::default(), ProtocolVersion::Mls10)` (`:1133-1137`) — OpenMLS' own validation,
   which covers the leaf-node signature and the lifetime window against the same crypto provider the group uses;
3. `package.ciphersuite() != CIPHERSUITE` (`:1141`) — the suite must be the one this build is configured for;
4. `credential.credential_type() != CredentialType::Basic` (`:1145`) — no other credential type enters a leaf;
5. `parse_device_binding(basic.identity())` (`:1150`) — the identity string must parse into
   `(account_id, device_id, key_version, fingerprint)` or the package is refused.

The doc comment above the struct it fills (`:1105-1107`) states the reason in the terms this box cares about: the
projection is parsed *"so the DS-selected mailbox cannot cause duplicate leaves for one approved account/device
pair or smuggle a different credential type into an Add commit."* Steps 3-5 are what the repository adds on top of
OpenMLS; steps 1-2 are OpenMLS'. The total is nine refusal branches in that function — every one of them returns a
typed `MlsNativeOutgoingError`, and none of them is a log line.

Two more checks sit at the call site rather than inside it, and they are the ones that make "validated" mean
*validated for this group*: a package whose leaf signature key is already in the tree is skipped (`:290-297`), and
two packages for one `(account_id, device_id)` abort the whole prepare (`:299-304`) rather than picking one.

## 3. "revoked/pending devices are never added"

The tree enforces this with an **equality on one state**, not a blacklist, at two SQL layers and one client layer:

- **At listing.** `get_mls_key_packages` (`20270118130000_…sql:63-68`) returns a package only for a device whose
  `d.lifecycle = 'active'`, that is `claimed_at is null`, and that is inside its lifetime plus the one-hour skew
  margin OpenMLS itself allows.
- **At consumption.** Inside the loop in `accept_mls_group_commit` (`20261114144144_…sql:132-146`) the update
  that marks the package consumed carries five predicates: not the sender's own device, the **exact package
  bytes**, still unclaimed, the target shares the conversation, and the device row is `lifecycle = 'active'` *at
  the key_version the package was published under*. A miss on any one of them updates 0 rows, and `updated <> 1`
  raises **EE024** (`:148-150`) so the entire commit is aborted, not partially applied.
- **At the client's leaf-set resolution.** The directory read deliberately carries non-active rows — *"so a
  committed group leaf cannot be silently treated as active after revoke, replacement, or a pending approval"*
  (`MlsDeviceDirectorySource.kt:180-182`), and the coordinator refuses to resolve an outgoing group whose
  committed leaves no longer match (`MlsDeviceLifecycleCoordinator.kt:393-400`).

The state space this equality ranges over is fixed by the schema: `mls_devices_lifecycle_known` admits exactly five
values — `pending_approval`, `active`, `revoked`, `replaced`, `legacy_only`
(`20270118123800_mls_device_directory.sql:81-89`) — and `mls_devices_retired_is_timestamped` in the same file
forces a `retired_at` on the last three. So "pending" and "revoked" are not conventions a caller has to remember;
they are the only ways a device row can fail to be `active`.

**Measured absence, stated plainly:** the claim RPC itself does **not** check the device lifecycle. The winning
`claim_mls_key_package` (`20270118130500_mls_key_package_claim_floor.sql:43-76`) guards `p.user_id <> me`, exact
package text, `claimed_at is null`, the lifetime window, a floor of 10 live packages, and a shared conversation —
and no `lifecycle` predicate at all. A revoked device's published packages can therefore still be *claimed*; they
cannot be *consumed*, because hop 9 re-checks. That is a deliberate division of labour (a claim is irrevocable
consumption, ADR 0078 §1, and ratcheted by `tools/verify-key-package-claim-semantics.py`), and this page records it
as the place where the box's sentence is enforced *later* rather than *earliest*.

## 4. "for the exact eligible device set"

The set is exact in three senses the tree can show, and incomplete in one it cannot:

- **One leaf per device**, twice: Kotlin `distinctBy { it.accountId to it.deviceId }` (`:247`) and native's
  `selected_identities.insert(identity)` refusal (`lifecycle.rs:299-304`). Two packages for one device is an
  abort, not a choice. The mailbox's own `mls_key_packages_identity_unique`
  (`20261114143539_…sql:25`) is unique over `(user_id, device_id, key_version, key_package)` — it deduplicates
  package *text*, not devices, which is exactly why the two device-level checks above are load-bearing.
- **Bounded, four ways, with the same number:** native `MAX_MEMBER_PACKAGES` (4 production uses in
  `lifecycle.rs`: total-blob length, count, per-frame length, trailing bytes), the coordinator's
  `group.selectedKeyPackages.size > 64` (`:294`), the store's `coalesce(array_length(p_key_packages, 1), 0) > 64`
  (`20261114144144_…sql:47`), and the per-package `char_length(package) > 400000` bound (`:127`). All four land
  on **64**; the store then checks the *resulting* roster against its own 150 ceiling (`:121-122`), which is
  P04-004's unreconciled pair and is not this page's to resolve.
- **Recorded, then read back.** The store appends each consumed row's `device_id` to `recipient_device_ids`
  (`:152`) and writes it into `mls_group_commit_events` with the package array (`:155-160`); the client reads it
  again on the catch-up path to decide whether a commit targeted this device
  (`MlsDeviceLifecycleCoordinator.kt:530-531`). The set is therefore an artefact of the accepted commit, not an
  inference from the sender's logs.

## 5. What this box does not settle

- **No standalone Add proposals.** `create_add_proposals`, `create_commit_by_proposer`, `process_proposals` and
  any `Proposals` handling: **0** production sites in the crate. What exists is `QueuedProposal` storage plumbing
  (7 sites in `storage.rs`) that persists whatever proposals OpenMLS queues — P04-007's subject — and nothing
  that *originates* an Add as a proposal. The membership change in this tree is a Commit with a Welcome. Anyone who
  needs the proposal form (e.g. to add a member that is offline for the whole commit) is not served by what this
  page certifies.
- **A device with nothing to add is not a refusal.** `get_mls_key_packages` is an inner join over the mailbox, so
  an `active` device whose stock is drained simply produces no row and is left out of the Add;
  `tools/verify-mls-directory-completeness.py` guards the *directory* read against silent omission, and nothing
  comparable exists for the mailbox. The honest form is: the tree adds the eligible devices that have a live
  unclaimed package, and does not report the difference.
- **An empty recorded recipient set is read as "targeted".** `recipientDeviceIds.isEmpty() || …contains(deviceId)`
  (`:529-530`) treats a commit with no recorded recipients as if it named this device — the compatibility reading
  for rows written before the field existed, and a place where a future tightening should be deliberate.
- **Message-level authentication is elsewhere:** P04-008/-009.

## 6. File ↔ deployed

**Live read-back**, `select`-only against project `wflcfgmqwymgqnuuxwqc` on 2026-11-17, reading
`pg_get_functiondef` for the three KeyPackage RPCs and `information_schema` / `pg_constraint` / `pg_indexes` for
the tables they touch. Deployed: `accept_mls_group_commit` 6289 characters, 137 lines, 13 `raise exception`, 13
`errcode`, with `lifecycle = 'active'`, `claimed_at is null`, `updated <> 1`, `key_package = package`,
`p.device_id <> p_sender_device_id`, `> 64`, `400000` and `returning p.device_id` all present and lifetime/floor
**absent**; `claim_mls_key_package` 3558 characters, 73 lines, 3 raises, 3 errcodes, with `claimed_at is null`,
the lifetime window and the `> 10` floor present and `lifecycle = 'active'` **absent**; `get_mls_key_packages`
1616 characters, 40 lines, 2 raises, with `lifecycle = 'active'`, `claimed_at is null` and the lifetime window
present. `public.mls_key_packages` has **9** columns — `id, user_id, device_id, key_version, ciphersuite,
key_package, claimed_at, created_at, expires_at` — with **0** conversation or group column and **0**
`consumed_at`; the two constraints named in §3 (`mls_devices_lifecycle_known`,
`mls_devices_retired_is_timestamped`) and the unique index `mls_key_packages_identity_unique` exist with the
definitions this page quotes. Every figure above is the same number the file yields, so the deployment matches the
tree.

**Layer status.** `gradle`: ran on 2026-11-17 on the owner's machine; `bash scripts/selftest` →
**BUILD SUCCESSFUL** at every step and `TOTAL 584 tests, 0 failed, 0 errors, 0 skipped (76 classes)`, recorded
verbatim in `docs/qa/e2ee-owner-handoff.md` (AUDIT-398) and read from JUnit XML. The classes closest to this box,
same batch, all `0 failed`: `MlsAtomicCommitTest 30`, `MlsCommittedLeafSetTest 6`,
`MlsDeviceLifecycleCoordinatorCatchUpTest 3`, `MlsRemoteRejectionTest 5`, `MlsLeafProcessingStoreTest 10`. **None
of them was written for §2's validation chain**; they cover the commit receipt, the leaf-set projection and the
refusal mapping. `cargo`: the last recorded run (2026-11-17) of `native/mls-core/validate.sh` is
`test result: ok. 36 passed; 0 failed`, also recorded in the handoff log; of `lifecycle.rs`'s 3 unit tests exactly
**1** names this box (`group_result_rejects_more_than_the_bounded_package_batch`, the batch bound), so `36 passed`
does not certify §2. `unit-test`: ran on 2026-11-17 — `python3 -m unittest discover -s tools -p 'test_*.py'` →
`Ran 907 tests`, OK in 199s, which counts this gate's 46 cases inside the run that shows them passing rather than
asserting them beside it. `device`: none — the experiment this box would want on hardware is two devices where B's
mailbox holds two packages for one device and one for a revoked installation, and the sender must abort with EE024
rather than add either; that needs a provisioned device and is unobserved here. `probe`: not run; the SQL-shaped
version of the same question (claim a package belonging to a device flipped to `revoked`, then attempt the accept
and record whether the answer is EE024) writes, and this page's reads are `select`-only.

**What is deliberately not claimed.** No claim that a claim is bound to a conversation or a group — the mailbox
carries 0 such columns and §3 says where the binding actually happens. No claim that the Add set is *complete*
over the eligible devices — §5. No claim that the store authenticates the credential: it compares exact bytes, and
OpenMLS in the client does the signature work. No claim that a build passed on the owner's machine as of this
writing: the `gradle` and `cargo` verdicts above are dated quotes of recorded runs, and no gate here asserts them.
