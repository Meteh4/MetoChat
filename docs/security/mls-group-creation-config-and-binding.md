# Group creation: the approved config, the one extension, and the identity the leaf carries

**Box:** P04-003. **Written:** 2026-11-17. **Owned by:** `tools/verify-mls-group-creation-config.py`, which re-derives
every count here from `native/mls-core/src/*.rs` and `supabase/migrations/`. The numbers that other gates already own
are cited, not restated: the retention ceiling `MaxPastEpochs(5)` and its Kotlin twin belong to
`tools/verify-catchup-epoch-ceiling.py` (P04-032), the `150`-leaf equality to
`tools/verify-leaf-ceiling-and-size-bounds.py` (P04-030), the six checks of `accept_mls_group_commit` to
`tools/verify-admin-sql-authority.py` (P04-012), the KeyPackage mailbox's claim rules to
`tools/verify-key-package-claim-semantics.py`, and the lifecycle those groups live in to ADR 0068. This page covers
the **creation** step and the credential the creator's leaf carries.

MEASURED: production MLS group-creation call sites in native = 1; MLS group configs built outside the policy file = 0;
ratchet-tree extension flags in the policy = 2; explicit leaf capability declarations in native = 0;
bound-device equality checks in production native = 12; staged flushes in prepare_group outside the no-add
branch = 0; DS predicates binding a commit sender to an active registered device = 1

## 1. One call site, one config, and why both are the point

`MlsGroup::new_with_group_id` appears **once** in the crate outside a test module — in `prepare_group`
(`native/mls-core/src/lifecycle.rs:270`) — and its config argument is
`MlsOperationalConfig::approved().create_group_config()`. There are **0** MLS group configs built anywhere else:
`MlsGroupCreateConfig::builder()` and `MlsGroupJoinConfig::builder()` exist only inside
`native/mls-core/src/operational_policy.rs`, and the struct's fields are private *"on purpose"*, because a caller who
could build one could also pick OpenMLS's defaults — which the policy file names as the wrong values: *"OpenMLS's
defaults deliberately retain zero past epochs and tolerate five out-of-order sender generations; those defaults are
not the product policy."* The box asks for "the approved create config"; what makes it more than a name is that
`approved()` is the only door, and `try_new` refuses both unbounded encodings (`KeepAll`, and `usize::MAX`, which
OpenMLS silently reloads as `KeepAll`).

`MlsCoreBootstrap::initialize` builds both configs once at the ABI boundary — *"Validate the one adapter-owned
operational policy at the native boundary"* — so a device that cannot construct the policy never reaches group code.

## 2. Extensions: exactly one, and it is the ratchet tree

`use_ratchet_tree_extension(true)` appears **twice** in the policy — the create config and the join config — and no
other extension is requested or required anywhere in `native/mls-core/src/*.rs`. The reason is a trust argument, not a
convenience one, and the file states it: *"The Welcome carries the authenticated ratchet tree, so a join does not
depend on a stale or unauthenticated tree fetched from a separate cache."* A joiner that had to fetch the tree from
the DS would be accepting group topology from the party that also orders commits; carrying it inside the Welcome puts
it under the same signature as the commit that created the epoch. Wire format is `MIXED_PLAINTEXT_WIRE_FORMAT_POLICY`
for both directions, with the DS-facing rationale inline: *"the DS needs to order and recipients need to bind the
public commit to the Welcome; application messages remain encrypted regardless of this handshake policy."*

## 3. Capabilities: what this tree actually declares

Measured, native sets **0** `LeafNodeCapabilities` and calls no `.capabilities(...)` — the box's word "capabilities"
is not implemented as a capability list, and this page will not pretend it is. What the project pins instead is the
small set a leaf can be *refused* for:

| refusal | where | what it rules out |
| --- | --- | --- |
| `package.ciphersuite() != CIPHERSUITE` → `MessageInvalid` | `decode_key_packages`, and the provisioning path | any suite but `MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519` |
| `credential.credential_type() != CredentialType::Basic` → `MessageInvalid` | same two places | X.509 or any other credential format |
| `ProtocolVersion::Mls10` passed to `input.validate(...)` | same two places | MLS 1.0 only; no version negotiation |
| `record.ciphersuite != SUPPORTED_CIPHERSUITE` → `CredentialUnavailable` | `validate_record` | a locally stored identity from another suite |
| `mls_devices_ciphersuite_selected`, `mls_key_packages_ciphersuite_selected` | `20270118123800:78`, `20261114143539:21` | the same suite, enforced at the table |

So the capability model is a **conjunction of singletons**: one version, one suite, one credential type, on both sides
of the wire. A capability *extension* would let a leaf advertise something else and let peers decide; this tree
removes the decision instead. P03-053 ("gate MLS writes on conversation cutover state and all participating device
capabilities") is still open, and the per-device gating it asks for is not this page's claim.

## 4. "Group state is protected": four separate things

**State reaches the store only after the DS has agreed.** `prepare_group` builds a `StagedMlsStorageBackend` and
creates or mutates the group inside it; the only `flush()` reachable from it sits in the branch the source comments
for: *"A fresh owner-only group has no DS membership mutation to authorize. Persist that epoch-0 bootstrap, but never
flush a group that contains an unaccepted Add commit."* Measured, **0** staged flushes happen outside that branch. An
Add commit travels as `PendingGroupCommit`, whose doc says *"Dropping this value discards the mutation without
flushing provider state"*, and `commit_group_pending` merges it only when the receipt matches exactly
(`accepted_epoch != pending.epoch || accepted_commit_hash != pending.commit_hash` → `WrongGroup`). The earlier
creation of the group through an unstaged provider is what the code refuses to do, in its own words: *"Creating the
group through the direct provider first would leave an epoch-0 tree on the protected store even when DS acceptance
later rejected the pending membership commit."*

**The store is the host's, and it has no fallback.** `native/mls-core/src/storage.rs`: *"The Rust adapter owns no
database, file, memory, or plaintext fallback"*, and a production backend *"must not write `value` directly to Room,
a file, or an unprotected cache"*. Both quotes are checked against the source, not the page.

**A deleted group stays deleted.** `prepare_group` and `join_group` each read the deletion tombstone before touching
state and return `GroupDeleted`.

**One group, one mutation at a time.** `ensure_group` claims the `GroupId` in the processor's `active_groups` list and
returns `OperationUnavailable` if it is already claimed — the cheap anti-reentrancy edge that keeps two pending
commits for one group from racing each other into the store. Resource bounds sit beside it: `MAX_GROUP_ID_BYTES`,
`MAX_IDENTIFIER_BYTES`, `MAX_WELCOME_BYTES` on both commit and Welcome, `MAX_MEMBER_PACKAGES = 64` mirrored by the
DS's own `> 64` refusal (`EM016`), and the leaf ceiling cited to P04-030.

## 5. The creator's leaf and the registered device identity

Six equality checks in production native (measured) require that the device the caller names is the device the
processor was built for: `send.rs` refuses `self.bound_device_id != device_id` at `ensure_group` and at `group_epoch`,
and again inside `validate_prepare_input` on the send path; `lifecycle.rs` repeats it in `validate_identity_input` and
`validate_group_input`; and `receive.rs:955` applies it once more in `validate_group_maintenance_input`, so the
*receive* and *maintain* paths are bound to the same device as the create path rather than to whichever device a
caller mentions. The FFI boundary and the internal function cannot disagree, and neither can the send and receive
halves of the ratchet. `MlsNativeOutgoingProcessor::new` takes `bound_device_id` once, at
construction, *"over the caller's authenticated protected-store bridge"* — after that a call naming another device is
`InvalidInput`, not a re-bind.

The leaf itself is then built from the stored identity, not from caller bytes:

```text
let identity = read_identity(&direct_provider, account_id, device_id)?;   // protected store, keyed by device_id
let signing_key = SignatureKeyPair::read(..., &identity.signing_key_public, ...)
    .ok_or(MlsNativeOutgoingError::SigningKeyMissing)?;
let credential = CredentialWithKey {
    credential: BasicCredential::new(identity.binding.clone()).into(),
    signature_key: signing_key.public().into(),
};
```

`read_identity` runs `validate_record`, which requires `record.account_id == account_id`, `record.device_id ==
device_id`, suite equality, and non-empty `binding`/`binding_signature`; the private key is read from the protected
provider *by the public-key reference the record names*, so a record whose key is not in the store yields
`SigningKeyMissing` rather than a group with a foreign leaf. The record is the one written at provisioning, beside the
challenge-bound `key_package` whose ciphersuite was already checked.

On the server, the matching fact is narrower and worth stating precisely: `accept_mls_group_commit` measures
**1** predicate that binds a commit to a device — `mls_devices d where d.user_id = me and d.device_id =
p_sender_device_id and d.lifecycle = 'active'`, raising `device_not_active`/`EE025`. It compares *which device the
caller is*, and nothing else about the leaf: the stored `signing_key_fingerprint` and `leaf_public_key` are never
mentioned inside that body. So the credential-to-identity equality is a client-side property, and the server-side
property is device-membership-and-liveness. A page that claimed the DS verifies the creator's credential would be
overclaiming by exactly the margin of those two unused columns.

## 6. What would make this page wrong

| Change in the tree | What this page then says, and must be rewritten to |
| --- | --- |
| A second production `MlsGroup::new*` call site, or a config built outside `operational_policy.rs` | §1's "one door" is false; the default-fallback the policy exists to block is back |
| An extension added to either config, or `use_ratchet_tree_extension(false)` | §2's "exactly one" and the Welcome-trust argument both need re-arguing |
| `LeafNodeCapabilities` set anywhere in native | §3's conjunction-of-singletons becomes a capability model, and P03-053's open question arrives here first |
| A `flush()` reachable with a pending Add, or a direct-provider creation before staging | §4's first paragraph is void — that is the exact leak the staging exists to prevent |
| Removal of either storage quote in §4 | the protection claim has no source behind it and the gate fails on the quote, not on this page |
| `EE025`'s predicate widened to compare `signing_key_fingerprint` or `leaf_public_key` | §5's closing admission becomes false in the *good* direction, and the sentence must say so |

## Live read-back

**Live read-back (2026-11-17, `select`-only, project `wflcfgmqwymgqnuuxwqc`).** Two catalog reads, no DDL, no row contents. `pg_proc`: `accept_mls_group_commit` is deployed `prosecdef = true`,
executable by `authenticated`, with `device_not_active` appearing **1** time, `lifecycle` **2**, and
`signing_key_fingerprint` / `leaf_public_key` appearing **0** times — §5's narrow claim holds against the running
schema, not only the files; `get_or_create_mls_group` and `register_mls_device` are `prosecdef` and client-executable,
and `register_mls_device` mentions the fingerprint and the leaf key **3** times each, which is where that material
*is* used. `pg_attribute`/`pg_constraint`/`pg_trigger` on `mls_devices`: **11** live columns including
`signing_key_fingerprint`, `leaf_public_key`, `binding_signature`, `lifecycle` and `key_version`, all not-null;
**7** check constraints, all `convalidated = true` — including `mls_devices_device_id_is_v4` (a device id must be a
UUID v4, so it is not a caller-chosen string), `mls_devices_material_not_blank` (neither key nor fingerprint may be
empty), `mls_devices_active_is_activated` and `mls_devices_retired_is_timestamped` (a device cannot be `active`
without `activated_at`, nor `revoked`/`replaced` without `retired_at`); plus **1** non-internal trigger,
`mls_devices_key_history`, `tgenabled = O`. The 7 constraints match the migration tree exactly — `grep` counts 7,
and only after the identifier class allows digits: `mls_devices_device_id_is_v4` ends in a digit, the same trap P04-002
records for `set_group_e2ee_enabled`.

## Layer status

**Layer status.** `gradle`: ran on 2026-11-17 on the owner's machine and the run was red — `./gradlew
:core:crypto:jvmTest :core:domain:jvmTest :core:data:jvmTest :feature:chat:impl:jvmTest` → **BUILD FAILED in 1m 25s**
at `:core:domain:jvmTest`, `180 tests completed, 1 failed` (`SealedTimelineOpenerTest >
aProgressOnlyEmissionReusesTheOpenedFrameWithoutWalkingMessagesAgain`, `java.lang.AssertionError` at
`SealedTimelineOpenerTest.kt:57`). Nothing in that failure belongs to this box — the create path is Rust and SQL and
no Kotlin file of it exists — and the two filters that do touch its Kotlin neighbours came back green on the same
day: `:core:crypto:jvmTest --tests "*MlsTransportEnvelopeTest"` → `BUILD SUCCESSFUL in 12s`, `:core:data:jvmTest
--tests "*MlsIncomingMessageProcessorTest" --tests "*MessageSendConfirmationTest" --tests "*MlsAtomicCommitTest"` →
`BUILD SUCCESSFUL in 8s`. `cargo`: ran on 2026-11-17 in `native/mls-core` — `./validate.sh` → `test result: ok. 36
passed; 0 failed`, which includes `operational_policy.rs`'s own `#[cfg(test)]` tests; the sentences about
`prepare_group`, the staged provider and the identity record are still read from
`native/mls-core/src/lifecycle.rs`, `send.rs`, `lib.rs` and `storage.rs` source, and no other box's figure is
borrowed as support for this one. `unit-test`: the tools suite ran on 2026-11-17 (`Ran 793 tests`,
OK), the same run that carries this gate's 27 mutation cases and P04-002's 23; it covers the gates staying honest,
not the protocol, and nothing here is a `cargo` result. `device`: none — provisioning a real device, and the `provision_device` → `register_mls_device` challenge
round-trip, is unobserved here. `probe`: not run; the experiment that would bear on §4 is to kill the app after
`ensure_group` returns a pending commit and before `commit_group`, then confirm no epoch-1 state exists locally while
the DS has the commit — a claim currently read from `PendingGroupCommit`'s drop semantics rather than from a device log.

## What is deliberately not claimed

No claim that the DS validates the creator's credential bytes — §5 measures the opposite (**0** references to the two
stored key columns inside the accept body). No claim that capabilities are negotiated, advertised, or versioned; the
tree refuses everything but its singletons, which is a different and weaker-sounding property. No claim that the
staged-write discipline survives a host that ignores its own storage contract: the guarantees in §4 are shared between
Rust and the Kotlin primitives, and the Kotlin half is what no run in this environment covers. No claim of a build, a
device result, a migration, or a validated-constraint inference from the `NOT VALID`-adjacent reads above. The live
read-back in this page is **schema** evidence with a date; the first authority for every figure is the tree.
