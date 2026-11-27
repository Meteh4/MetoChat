# What authenticates a processed MLS message — and which of the four named things the tree checks where

**Box:** P04-008 — **closed by measurement on 2026-11-17 for its acceptance text, with the asymmetry written down.**
Authenticate the sender leaf, epoch, group, and client ID of every processed message. **Acceptance:** a valid
ciphertext from a non-member leaf or wrong context is rejected. That acceptance holds at both admission points the
tree has (§2), and the row↔envelope↔AAD chain refuses transport-level substitution (§1). What the title lists and the
acceptance clause does not is a *per-message* comparison of the sender leaf's credential against the claimed sender
device: the tree authenticates the claim byte-exactly (§3), and the credential↔device binding is enforced where a
credential enters the tree — P04-006's chain, cited not re-proved. **Owned by:** `native/mls-core` (`receive.rs`,
`lifecycle.rs`, `transport_aad.rs`, `send.rs`) and `core/data` (`MlsIncomingMessageProcessor.kt`,
`MlsReceiveRecoveryStartup.kt`), over the shared `core/crypto/MlsTransportEnvelope.kt` format. **Guarded by:**
`tools/verify-mls-group-epoch-sender-authentication.py`, which re-derives every number on this page from the files it
cites — including the two that say something is absent.

MEASURED: native production sites that admit a message to OpenMLS verification=2;
fields of the transport projection authenticated inside an application ciphertext=6;
conjunctions of the row-to-envelope route match before native is consulted=4;
post-native identity gates that refuse the decrypted candidate with a constraint violation=2;
content kinds the receive path releases after verification=1;
typed route-refusal arms in the Kotlin envelope parser=2;
explicit group/epoch/sender-index checks on the commit admission=3;
comparisons of the sender leaf credential against the claimed sender device at receive time=0;
production call sites of the native-side AAD release gate beyond its own file=0

## 1. The receive hop by hop, with the refusal each hop returns

| # | Layer | Site | What it authenticates | On refusal |
|---|-------|------|----------------------|------------|
| 1 | client, Kotlin | `MlsIncomingMessageProcessor.kt:84-96` | the row must be shaped: transport present, not deleted, encrypted, `mlsGroupId` + `mlsEpoch` non-null, `mlsMessageDigest` matching `MLS_DIGEST_PATTERN` | `keepSealed` — the row stays sealed, no error is shown for a transport the app cannot route |
| 2 | client, Kotlin | `MlsIncomingMessageProcessor.kt:99-103` | membership catch-up first: `lifecycle.synchronizeAcceptedEvents(row.conversationId)` must succeed | `keepSealed` — catch-up is transient, and refusing durably would strand a row this leaf can read once events line up |
| 3 | client, Kotlin | `MlsIncomingMessageProcessor.kt:107-125` | `MlsTransportEnvelope.parse` with three expectations: the sender account from the row, `expectedConversationId`, `expectedEpoch = rowEpoch`; `WrongConversation` (`MlsTransportEnvelope.kt:171`) and `WrongEpoch` (`MlsTransportEnvelope.kt:184`) are the route refusals | `keepSealed`, except `UnsupportedVersion`/`UnsupportedCiphersuite` → `preserveOrRefuse` |
| 4 | client, Kotlin | `MlsIncomingMessageProcessor.kt:136-155` | the route match, four conjunctions: `clientMessageId` = row `clientId`, envelope epoch = row epoch, base64 GroupId equality, `mlsMessageDigest` = SHA-256 of the exact bytes | `keepSealed` — a row whose transport does not describe it stays sealed rather than being rewritten |
| 5 | native | `receive.rs:480-531` | pre-admission guards: deletion tombstone (`receive.rs:484`), fence-vs-loaded-state digest comparison (`receive.rs:515-523`), group load, past-epoch policy consistency | `GroupUnavailable` / `ProviderUnavailable` |
| 6 | native | `receive.rs:543-550` | `MlsMessageIn::tls_deserialize_exact`, `try_into_protocol_message`, `group.process_message(…)` — OpenMLS's own boundary: signature, ratchet, epoch, group | `MessageInvalid` for every variant; nothing downstream runs |
| 7 | native | `receive.rs:552-557` | content kind: only `ApplicationMessage` yields plaintext; a commit or proposal on this path is refused | `UnsupportedContent` |
| 8 | client, Kotlin | `MlsReceiveRecoveryStartup.kt:377-404` | the two post-native gates: `preparedCandidate.epoch` vs `expectedEpoch` (`MlsReceiveRecoveryStartup.kt:377`), candidate AAD vs the recomputed projection (`MlsReceiveRecoveryStartup.kt:388-394`) | `ConstraintViolation` on either, with the plaintext zeroed and a `discard(operationId)` request — uncertain cleanup retains local quarantine |
| 9 | client, Kotlin | `MlsAtomicCommit.kt:551` | plaintext releases only through `commitInsideAdmission`: the same durable-commit gate P04-006 measured, reached by `MlsReceiveRecoveryStartup.kt` | no release path — the gate's own contract at `MlsReceiveRecoveryStartup.kt:312` releases plaintext only after the commit reports success |

Hop 4 is the transport's identity question, and hops 3 and 8 wrap it: the envelope was parsed under the row's
conversation and epoch, its six projection fields go into the AAD, and the AAD must come back byte-equal from the
decrypted candidate. A relay that swaps any field trips hop 3, hop 4 or hop 8 before any plaintext exists. The server
half of that promise is not assumed — §6 reads it.

## 2. What OpenMLS decides, and what the tree adds on top

Hop 6 is the whole of the acceptance clause's first half: `process_message` verifies the sender's signature against
the current ratchet tree, so a leaf that is not in the tree — never added, removed, or replaced by an Update —
produces an error, and the tree's mapping (`receive.rs:550`, `map_err(|_| MlsNativeReceiveError::MessageInvalid)`)
lets no plaintext through on any variant. The same call enforces epoch and group equality *inside* the ciphertext's
own bindings: an application message carries its group context, and OpenMLS refuses one from a wrong epoch. What the
tree adds around it is durable-state admission (hop 5): a deleted group refuses by tombstone even while its provider
records still exist, and a fence that disagrees with the loaded provider state refuses before anything is decrypted
(`receive.rs:515-523` — "A fence from an earlier receive must agree with the authenticated provider view before
another ciphertext is admitted. Otherwise a stale/cross-process mutation could be mistaken for the current
pre-state").

The commit path at the other admission site is stricter in one way the app path is not, and that contrast is this
page's honest center. `lifecycle.rs:1354` — *after* `process_message` has succeeded at `lifecycle.rs:1403`, whose
comment at `lifecycle.rs:1400` names the division of labor ("`process_message` is the public OpenMLS verification
boundary") — re-checks three things itself: `processed.group_id().as_slice() != group_id`;
`processed.epoch().as_u64().checked_add(1) != Some(accepted_epoch)`, the commit must land on this leaf's next epoch,
which is the adjacency P04-005 measured; and `!matches!(processed.sender(), Sender::Member(index) if *index ==
expected_sender_index)`, the sender must be the exact member index whose commit was already authenticated against the
receipt chain (`lifecycle.rs:1384`). Any mismatch: `WrongGroup`, and the accepted tag is zeroed. The application path
at hop 6 never calls `processed.sender()` at all — **0** occurrences in `receive.rs`. Membership is what makes an
application message valid; there is no second identity check, because on that path there is no claim about identity
for a check to fail against — which is §3.

## 3. The client ID: bound where a leaf enters, byte-exact where a message rides

The four nouns of the title land in three places, and each is measurable:

| the box names | authenticated by | where |
|---------------|------------------|-------|
| sender leaf | OpenMLS tree signature at both admission sites; for commits, a second sender-index test | `receive.rs:549`, `lifecycle.rs:1407` |
| epoch | OpenMLS inside `process_message`; the row/parse/gate chain (hops 3, 4, 8); the commit path's `+1` adjacency | `MlsIncomingMessageProcessor.kt:107-125`, `lifecycle.rs:963` |
| group | the message's own group binding inside `process_message`, `group_id` of the loaded group, the row↔envelope GroupId conjunction, the deletion tombstone | `receive.rs:480-531`, `MlsIncomingMessageProcessor.kt:150` |
| client ID | at membership time only (`parse_device_binding`, `lifecycle.rs:1648`, is step 5 of P04-006's chain); at receive time the claim is authenticated, the identity behind it is not compared | `MlsTransportEnvelope.kt:66`, `MlsReceiveRecoveryStartup.kt:388` |

What "the claim is authenticated" means mechanically: the sender puts the six-field projection
(`transport_aad.rs:23-38` — account, conversation, GroupId, sender device, client message id, epoch, each
length-prefixed and framed by a domain separator and the version/ciphersuite bytes) into `set_aad` before encrypting
(`send.rs:1241`), so the AEAD of the MLS ciphertext covers those bytes; the receiver recomputes the projection from the
parsed envelope with the *row's* account (`MlsTransportEnvelope.kt:57-71`) and the candidate's AAD must be byte-equal
to it (hop 8). A member that signs a message claiming a foreign sender device passes hop 8 only by passing it honestly
— the bytes it signed *are* the claim, and the tree never asks whether that device string is the leaf's. The
identity↔device binding is what `decode_key_packages` enforced when the leaf was inserted: a leaf can misreport a
transport field that no consumer in this tree decides anything from (hop 4 compares `clientMessageId`, not the device
field; §5 counts it), while it cannot misreport the epoch, group, or account that hops 3, 4 and 8 read back against
the row.

## 4. The gate that exists and runs nowhere

`transport_aad.rs` exports a native-side equivalent of hop 8's comparison — `require_expected_aad` and
`release_application_plaintext(processed, &expected_aad)` (`transport_aad.rs:73-95`) — comparing `processed.aad()` to
the expected projection inside native, before plaintext is returned. Its production call sites beyond its own file:
**0**. The one call site elsewhere in the crate is `send.rs:1910`, inside the test module that opens at `send.rs:1443`;
inside `transport_aad.rs` the only production use is `release_application_plaintext` calling `require_expected_aad`
(`transport_aad.rs:86`), and `transport_aad.rs:95` is the test-module boundary itself. The crate's own test
`openmls_authenticates_aad_and_moved_context_is_rejected_before_plaintext` (`transport_aad.rs:143`) is the witness
that the property holds *of OpenMLS*: a moved context dies in the AEAD, not in the comparison. The crate's own build
says it from the other side: the run quoted on the P04-004 page records `dead_code` warnings naming
`require_expected_aad`, `release_application_plaintext` and `ContextMismatch` as never used, so rustc sees the pair as
dead *together* — the call at `transport_aad.rs:86` inside an uncalled function is not a live gate. The comparison
Kotlin performs instead is the same function the P04-004 gate counts, and its figure is the same 0. This page records
why 0 is survivable — hop 8 is the live gate, on the same bytes, after the same AEAD — and why the duplicate is worth
keeping: the native pair is the only way `processed.aad()` gets a typed refusal before the FFI copies leave the
process. Wire it or delete it; neither half is this box's acceptance.

## 5. What is measured absent

Three readings of "authenticate the client ID of every processed message" that the tree does not satisfy, each counted
rather than argued:

-  - **0** comparisons of `processed.sender()` against any expected identity on the application path. `.sender()`
  appears **5** times in the crate's production code, all in `lifecycle.rs` (`lifecycle.rs:967`, `lifecycle.rs:1231`,
  `lifecycle.rs:1384`, `lifecycle.rs:1407`, `lifecycle.rs:1710`) — the membership side, which is P04-005's ground. - **0** production call
  sites of the native release gate beyond its own file (§4), counted over `receive.rs`, `lifecycle.rs` and `send.rs`
  with test modules stripped: `send.rs:1910` is the only call anywhere outside `transport_aad.rs`, and it is a test. -
  **0** places where a claimed sender device changes a decision on the receive path. `sender_device_id` appears **0**
  times in `receive.rs` — the receive path never builds the projection in Rust; the Kotlin field name appears **0**
  times in `MlsIncomingMessageProcessor.kt` and **0** times in `MlsReceiveRecoveryStartup.kt`. The one receive-path
  consumer is `MlsTransportEnvelope.kt:66`, which copies it into the AAD bytes with no comparison next to it.

What is *not* absent, because the acceptance clause needs it and the tree has it: both admission sites sit behind
OpenMLS membership verification, the commit site re-verifies group, epoch and sender index afterward, the application
site's post-native gates refuse on epoch or AAD drift with a teardown of the staged operation, and no
`ProcessedMessageContent` other than `ApplicationMessage` reaches plaintext. What a *duplicate* delivery of any of
those does to the state is P04-009's box, still open, and nothing here speaks to it.

## 6. The row the client trusts, read from the deployed schema

Hop 4 compares the envelope against server-supplied columns, so the question "can the relay rewrite the row it is
being checked against?" is answerable only from the deployed database. **Read from the tree.** 2026-11-17, project
`wflcfgmqwymgqnuuxwqc`, `select`-only against `information_schema.columns`, `pg_proc`, and `pg_indexes` — definitions
read, nothing written:

-  - **10** `mls%` columns exist: `mls_transport`, `mls_group_id`, `mls_epoch`, `mls_message_digest` on both
  `messages` and `message_details` (all nullable), and `mls_transport` + `mls_message_digest` on `mls_messages` (both
  NOT NULL). The four the client reads are real columns, not computed views. -
  `public.enforce_mls_attempt_binding_update()` raises `invalid_message` (`EE008`) when an UPDATE on a live row
  changes `mls_transport`, `mls_group_id`, `mls_epoch` **or** `mls_message_digest`. The row hop 4 trusts cannot be
  re-pointed at a different ciphertext after the fact; only deletion moves. -
  `public.enforce_group_message_encryption()` refuses a group row that carries MLS transport *and* the legacy
  signed-ciphertext tuple or a plaintext `body` (`EG013`), and refuses MLS transport on a non-group or
  encryption-disabled conversation (`EM015`). A relay cannot smuggle a readable body next to the envelope hop 4
  matched. - `public.require_mls_canonical_ledger_row()` refuses a projection row with transport that has no canonical
  `mls_messages` row for the same `(conversation_id, sender_id, client_id)` (`EE031`) — the client message id hop 4
  checks is the ledger's join key, not a free string. - Uniqueness, as the tree has it: `messages_sender_client_key`
  on `(sender_id, client_id)`, `mls_messages_conversation_client_key` on `(conversation_id, client_id)`, and
  `mls_messages_conversation_group_epoch_client_key` on `(conversation_id, group_id, epoch, client_id)`. The group and
  the epoch are inside the durable key. `mls_message_digest` is in **no** index: the digest is bound and immutable,
  never deduplicated — which is exactly where P04-009 stops and this box stops.

## 7. Layer verdicts and what is deliberately not claimed

**Layer status.** `gradle`: ran on 2026-11-17 on the owner's machine; `bash scripts/selftest` → **BUILD SUCCESSFUL**
at every step and `TOTAL 584 tests, 0 failed, 0 errors, 0 skipped (76 classes)`, recorded in
`docs/qa/e2ee-owner-handoff.md` (AUDIT-398). The classes closest to this box, from that batch and the one before it
(AUDIT-296, 2026-11-15), all `0 failed`: `MlsAtomicCommitTest` 30, `DecryptMessageUseCaseSecurityTest` 14,
`MlsIncomingMessageProcessorTest` 6 — none of them sends a real ciphertext from a removed member; they cover the
sealed-row refusals and the release gate's shapes. `cargo`: the last recorded run (2026-11-17) of
`native/mls-core/validate.sh` is `test result: ok. 36 passed; 0 failed` (dated 2026-11-17, predates later
crate growth); the current Rust source census is **66** `#[test]` functions, and that census is what this
gate re-counts behind that number, and of `transport_aad.rs`'s 2 tests exactly **1**
(`openmls_authenticates_aad_and_moved_context_is_rejected_before_plaintext`) names this box. `unit-test`: ran on
2026-11-17 — `python3 -m unittest discover -s tools -p 'test_*.py'` → `Ran 1000 tests`, OK, which counts this gate's
own cases inside the run that shows them passing. `device`: none — the experiment is a second installation removed
from the group mid-flight whose queued ciphertext is delivered after the removal commit merges; every layer here
predicts refusal, and no hardware run is recorded. `probe`: not run; the MLS-side version of the same question would
need the removal sequenced against the journal, which `MlsReceiveProcessDeathProbe` does not attempt.

**What is deliberately not claimed.** No claim that a message's sender-device field is identity-checked at receive
time — §3 says exactly where the binding lives and §5 counts the zeros. No claim that the native-side AAD gate does
anything in production today — §4 counts its zero and names the live layer. No claim that the commit path's
sender-index check covers application messages — it covers commits, and P04-005's page owns that boundary. No claim
that the schema facts in §6 are current beyond their date: they are a `select`-only read of 2026-11-17, and no gate
here re-runs it. No claim that a build passed as of this writing: the `gradle` and `cargo` verdicts above are dated
quotes of recorded runs, and no gate here asserts them.
