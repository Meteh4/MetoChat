# ADR 0075: MLS key history and the transparency level this app does not claim

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.

- **Status:** Drafted by measurement on 2026-11-16 under roadmap **P02-052**. **This document decides nothing.**
  **P02-053 was recorded the same day by the owner as option A** — keep the client-checkpoint level and enforce the
  wording; the choice, the alternatives and their consequences were visible to the owner before it was made, and
  no schema, client code, or product copy was changed by writing this file. Its whole job is to turn the one-line stance already shipped in ADR 0064 — "Key
  transparency level: client-checkpoint tamper-evident history only"
  (`docs/adr/0064-e2ee-protocol-and-library-selection.md:231`) — into a record whose every sentence can be
  checked against the tree.
- **Date:** 2026-11-16
- **Owners:** security-architect, protocol-engineer
- **Roadmap tasks:** P02-052 (this draft), P02-053 (the approval this draft waited for; recorded as option A on
  2026-11-16), P02-035 (the same discipline applied to revocation), P02-063 (the cross-group check this level does
  *not* include), P11-004 (witnesses, "if triggered" — the path B and C would take if the level is ever raised)
- **Depends on:** ADR 0064 (protocol and library selection), ADR 0076 (the FFI boundary), ADR 0077 (the
  Authentication/Delivery Service split, commit ordering, and fork detection)

## The two things that get called transparency

**Client-checkpoint tamper-evidence** is what exists. *This device* keeps what it last accepted for a peer
device, so it can notice that the directory now answers something else. It answers "has this key changed under my
feet?" and it answers it without trusting anyone else. It cannot answer "is this server telling everybody
something different?" — there is nothing outside this installation to compare against.

**Independent witness-based transparency** is what does not exist: a third party publishes or attests the
sequence (signed tree heads, an audit log, a Merkle tree somebody else can diff), so a *rewritten* history can be
detected by someone who is not the writer. That needs infrastructure this deployment does not have, and the
migration that builds the history table says so in its own header rather than letting the table's name imply it.

The two are already separated in the shipped record, which is why this ADR cites rather than restates:
"Operator-only append-only history is not independent key transparency"
(`docs/security/e2ee-threat-model.md:51`).

## The mechanism as shipped

Stated at file-and-line so the limits below are about code rather than about intent:

1. **The checkpoint** — `KeyHistoryCheckpoint` is what this installation last accepted for one device
   (`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt:19`, P02-016).
   Approval is per version and is kept per previous verification rather than inherited (P02-021, same lines).
2. **Four classes of answer, not "changed / not changed"** (
   `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt:27-56`, P02-017 —
   the file's own heading asks "why there are four rather than \"changed\" and \"not changed\""). *First seen* is
   trust-on-first-use, "a decision that has not been made yet", and the pin "must be displayed as such";
   *Approved* "is a change somebody compared and accepted"; *Unexplained* "is a change nobody has looked at: the
   case that must not become a silent switch" and carries `previousVersion` plus `previousFingerprint`
   (`:50`) so the expected and the arriving value can both be shown; *Rollback* "is the directory answering with
   something **older** than what was already accepted, which no legitimate update does", and per-entry the code
   adds: "it is history moving backwards, and it is treated as an attack until somebody proves otherwise".
   `Unchanged` is the fifth entry, the ordinary one — "the ordinary case, and the only one that needs no
   attention" (`:43`). Each carries its own `SecurityOutcome`
   (`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt:102-108`), which
   is the stated reason for the split: "so no two of them are handled by the same code path by accident". The
   same block rules out the inference this ADR must not make either — "a classification is a fact about key
   material, and it is never rendered in terms of who the person talks to" (`:36`).
3. **Where it lives** — one device-scoped preferences string, key `e2ee.key_history.v1`
   (`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/PreferencesKeyHistoryStorage.kt:32`).
   Device-scoped rather than account-scoped is a written decision, not an accident: storing checkpoints per
   account "would leave the previous account's checkpoints behind on a device they no longer control", while
   storing them per installation means "the *device that made the comparison* remembers it, which is the thing a
   verification is about" (`:8-13`). The codec refuses to guess: a malformed
   checkpoint is not repaired, the device falls back to first contact, because a checkpoint "read back wrong is
   worse than no checkpoint at all, because it can read as verified"
   (`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/KeyHistoryCodec.kt:9-10`). The failure
   direction is *less trust*, never *verified*.
4. **Server side** — `public.mls_device_key_history` copies every `mls_devices` transition by trigger, so no new
   client write path appears ("there is no new way for a client to write key material",
   `supabase/migrations/20270118124000_mls_device_key_history.sql:13-15`); ordering is by identity rather than
   uuid, because "order is the point, and insertion order is the only order that cannot be reinterpreted"
   (`:33-34`); UPDATE is refused with `EE023 key_history_append_only` (`:84`); the client-facing guard "Refuses
   every UPDATE with EE023. Rows may be deleted only by the table owner (erasure path)" (`:93`).
5. **The message ledger is a different thing.** `public.mls_messages` is the ledger, `public.messages` is the
   projection every client reads, and `send_mls_message` was writing the projection *without ever reading the
   ledger* (`supabase/migrations/20270118130900_mls_projection_ledger_requirement.sql:1-13`, P03-097). That
   migration also records why the old check was not enough: `enforce_group_message_encryption` proves a row
   *looks* like an MLS message — "shape, not provenance".

## What this can prove

- A substitution at the same key version, because the fingerprint this device accepted is different.
- A rollback, because the version offered is lower than the one already accepted.
- An unapproved rotation — and, because the trigger copies transitions, the *previous* entries can be shown to a
  person rather than having been overwritten in place.

## What this cannot prove

- That the server is honest to everyone. It holds one installation's memory; there is no cross-view diff.
- Anything at all to a client that has not seen the key before: `FirstSeen` is trust-on-first-use, and a device
  that was wiped and signed in again starts there. The local erase path clears the database wholesale
  (`core/database/src/commonMain/kotlin/com/metoly/metochat/core/database/LocalTransactions.kt:46-48`), so the
  checkpoint's durability is exactly the durability of one preferences string on that installation.
- Anything after a rewrite by the operator, because the operator holds both tables. The migration states the
  boundary rather than leaving it to be inferred: "There is no independent publisher, no Merkle tree, no
  external witness, and no promise that a compromised server cannot rewrite this table… A client that needs more
  than that needs an external witness, which does not exist here and is not claimed here"
  (`supabase/migrations/20270118124000_mls_device_key_history.sql:19-26`).

## DS equivocation and split-view limits

The Delivery Service is strongly consistent and orders commits, and does not adjudicate cryptographic validity
(ADR 0077, Decision summary). Given that, the limits worth carrying into P02-053 are:

- **Fork detection needs an echo, not an error.** Members publish a commit-hash / epoch-authenticator echo so
  divergence becomes visible, complemented by the user-facing verification path; treating every undecryptable
  message as a fork signal is "explicitly rejected as the sole signal"
  (`docs/adr/0077-mls-as-ds-split-and-commit-ordering.md:87-95`).
- **Silence is not detectable.** A DS can refuse to relay to or from a client and other clients generally cannot
  detect it; it can withhold proposals and commits indefinitely, surfacing divergence but never forcing delivery
  (`docs/adr/0077-mls-as-ds-split-and-commit-ordering.md:97-101`).
- **Consistency is bought with availability.** During a backend incident commits are rejected rather than
  accepted divergently (`docs/adr/0077-mls-as-ds-split-and-commit-ordering.md:106`).
- **The cross-group check is a heuristic — and it is not shipped yet.** Cross-conversation client-set consistency,
  the RFC 9750 §4.8 malicious-AS heuristic, is roadmap **P02-063** and still open. So today's equivocation signal
  is checkpoint-local: strong for the device that made the comparison, silent for one that did not.
- **Metadata is not hidden.** Group identifiers, membership leaves, sizes and commit timing are visible to the DS
  (`docs/adr/0064-e2ee-protocol-and-library-selection.md:229`, "MLS is not a metadata-hiding system"), and the
  same file's residual-risk list already names "split-view attempts that require client detection"
  (`docs/security/e2ee-threat-model.md:51`).

## What P02-053 chose

The trade was recorded before the choice was made, and no option was recommended by this file; the owner chose
**option A** on 2026-11-16. Its one cost is copy, and that cost is now paid: the phrase is pinned by a rule in
`tools/verify-product-claims.py` (`key-transparency`) and listed in `docs/security/product-claims-policy.md`
§5, so the level cannot be over-claimed by a future release note.

| Option | What it adds | What it still cannot do | What it costs |
| --- | --- | --- | --- |
| **A — keep this level**, enforce the wording (what ships today) | Nothing new; the checkpoint already catches same-version substitution and rollback | Detect a history rewritten for everyone by the operator, or a targeted non-delivery | A copy rule, not code. P02-053's acceptance is exactly this: operator-controlled append-only history must not be marketed as independent key transparency |
| **B — operator-published, signed checkpoints** over the history table | After-the-fact auditability, and a stable artefact a user can export and somebody else can re-check | Independence: the operator is still the publisher, so a lying operator publishes consistent lies until two views are diffed | A signing key to manage, a retention policy, and a new surface that must not be described as C |
| **C — independent witnesses** (P11-004, "if triggered") | Detection that does not depend on the writer, which is what the word transparency normally means | Nothing in principle — but it covers only what witnesses publish, so partial coverage must be stated per group and epoch | New infrastructure, and the witness learns key-record metadata for the groups it witnesses |

## Recorded limits (what a reader must not take from this file)

- This draft **did not approve** anything, and still does not: the approval is the owner's recorded decision on
  P02-053 (option A, 2026-11-16). ADR 0064 §"Security properties and limits" remains the citation of record for
  the wording itself — this file explains why that wording is what the mechanism can support.
- Every line reference above points at the tree as of the commit that added this file.
  `tools/verify-key-history-adr.py` exists so the document cannot drift into prose: it requires the sections
  listed here, re-reads every quoted sentence from its source file, requires this file to carry the owner's
  recorded choice once the roadmap records it, and refuses a draft that quietly upgrades itself into an approval.
- The enforcement under option A sees the copy that lives **in this repository**: the 12 shipped string files and
  `README.md`, which is what `tools/verify-product-claims.py` walks. Store-listing text is not in the tree, so it
  is bound by the decision rather than by the lint — a listing sentence would need the same disclaimer written
  into it by whoever edits the console, and that edit is not verifiable from here.
- Nothing measured here says this level is *sufficient* for any threat model. It says what the level **is**,
  which is the only claim the copy is allowed to make.
