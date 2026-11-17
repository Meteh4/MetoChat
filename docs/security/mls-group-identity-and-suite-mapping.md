# MLS group identity, the suite mapping, and why a legacy row cannot be relabelled

**Box:** P04-002. **Written:** 2026-11-17. **Owned by:** `tools/verify-mls-group-identity-mapping.py`, which
re-derives every count here from `supabase/migrations/`, `native/mls-core/src/` and
`core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/MlsTransportEnvelope.kt`. The lifecycle those rows
sit inside is ADR 0068; who may submit a commit is `tools/verify-admin-sql-authority.py`; the KeyPackage mailbox's own
suite handling is `tools/verify-key-package-claim-semantics.py` and `tools/verify-directory-fetch-bound.py`. This page
defines the **identity and format mapping** and cites those instead of restating them.

MEASURED: attempt-binding CHECK branches on public.messages = 3; client-callable functions that can flip a
conversation's MLS flag = 0; statements that clear a bound mls_transport without tombstoning = 0; ciphersuite values
named in the migration tree = 1; length-prefixed fields in the version-2 envelope = 6; envelope refusal kinds = 6

## 1. What "confusing the two formats" would actually mean

There are two ciphertexts in `public.messages`: the legacy static-epoch sender-key blob, and an MLS application
message carried in `mls_transport`. Confusing them is not a UI bug — it is a decryption attempt against the wrong key
schedule, and the failure modes are the silent ones: a legacy row decrypted as MLS yields garbage, and an MLS row
pushed through the legacy decoder yields a *plausible-looking* refusal that a caller may retry.
`MlsTransportEnvelope`'s own contract closes the retry door — *"Typed parse/encode refusal; callers must not retry
these bytes through the legacy decoder"* — and the receive path obeys it structurally:
`MlsIncomingMessageProcessor` branches on the **row's** `mlsTransport` column, and a row whose transport is present but
whose GroupId/epoch are absent is kept sealed rather than guessed
(`"A historical/unbound row is never guessed into this receive path: it cannot prove the same GroupId and epoch that
the sender bound"`). The branch is per row, never per conversation flag.

## 2. Group identity: a binding, not a derivation

`mls_conversation_groups` maps one conversation UUID to one opaque `group_id`, and the GroupId is generated as
`encode(uuid_send(gen_random_uuid()), 'base64')` — **not** the conversation id, **not** derived from it, so no client
holding a conversation UUID can name a group it was not granted. The table's own comment says the GroupId "is not the
conversation UUID and is never derived" from it. The DS then refuses any commit that names a different GroupId than
the conversation's binding: `accept_mls_group_commit` reads the binding row `for update`, compares, and raises
`EM017 wrong_mls_group` — the six checks of that body belong to `tools/verify-admin-sql-authority.py`, and the
identity claim is theirs to keep.

On the wire the same bytes appear again, as a length-prefixed field bounded to 1–255 bytes, and the row stores its own
copy under `mls_group_id ~ '^[A-Za-z0-9_-]{2,340}$'`. Three encodings of one value, in three layers: that is what makes
a substituted identity visible rather than silently decrypted.

The envelope also keeps its two lists honest: the six fields `encode()` writes are the same six the
authenticated-data projection serializes — *"Every field is serialized into the authenticated-data projection"* — and
measuring both is the point, because a seventh wire byte that the AAD does not name is a byte that can be rewritten
in transit without any MAC noticing. The gate counts the two lists separately (`fields = listOf(` appears twice in
that file, once as an argument and once as a `val`, and the first match is the projection rather than the layout).

## 3. The suite mapping: one value, three places, three bytes in front

The project speaks exactly one ciphersuite. Measured across every migration file, comment-stripped, **1** distinct
`MLS_*` value appears — `MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519` — and it is pinned twice at the table level
(`mls_key_packages_ciphersuite_selected` in `20261114143539`, `mls_devices_ciphersuite_selected` in `20270118123800`),
so the mailbox and the directory refuse a foreign suite before any client code runs. The gate requires the native
constant to equal it: `SUPPORTED_CIPHERSUITE` in `native/mls-core/src/lifecycle.rs` is that string, `CIPHERSUITE` is that enum
variant, and the vault record, the device binding and the KeyPackage decode each refuse anything else. Envelope-side
the mapping is three bytes: `VERSION_AND_CIPHERSUITE: [u8; 3] = [2, 0, 1]` — version 2, then the two-byte suite ID —
*in front of* every length-prefixed field, and `MlsTransportEnvelopeFailure.UnsupportedCiphersuite` is a refusal, not
a negotiation. There is no suite negotiation anywhere in the group path, and that is deliberate: the group's
`group_id` is opaque bytes, so the DS could not adjudicate a suite even if a client tried to propose one. A second
suite would therefore not be a feature flag; it would be a second protocol, and per §4 a row written under one could
not be told from a row written under the other by anything but its own bytes.

## 4. The row-level discriminator: three shapes, and no fourth transition

`messages_mls_attempt_binding` is the CHECK that decides what a message row may be. Measured, it has **3** branches:

| branch | shape | meaning |
| --- | --- | --- |
| unbound-legacy | all four `mls_*` columns null | the row is not MLS: legacy static-epoch ciphertext, or any non-E2EE message |
| historical-opaque | `mls_transport` set, `mls_group_id`/`mls_epoch`/`mls_message_digest` null | rows stored by `20270118124100` before the attempt binding existed; a compatibility shape, never a target |
| bound-attempt | `mls_transport` set, GroupId matching `^[A-Za-z0-9_-]{2,340}$`, `mls_epoch >= 0`, digest matching `^[A-Za-z0-9_-]{43}$` | a version-2 MLS attempt whose epoch and digest the server can name |

The middle row exists so history is representable, not so it can be promoted: the migration's own comment says the
historical shape "must not be bindable later or have its opaque transport relabelled", and that is enforced by
`enforce_mls_attempt_binding_update`, a `before update` trigger that refuses any distinct change to those four columns
on a live row with `EE008`. Measured: **0** statements in the migration tree clear a bound `mls_transport` without
tombstoning — the only one that nulls those columns is `delete_message_for_everyone`, and it sets `deleted_at = now()`
in the same statement. So the transition graph is:

```
unbound-legacy ──(insert, new row only)──▶ bound-attempt ──(tombstone)──▶ cleared
        └─────────────── no edge between these two shapes on an existing row ───────────────┘
```

A legacy conversation therefore cannot be *relabelled as* an MLS group in the sense that matters — its existing rows
keep their shape and their decoder. What can change is which shape the **next** row takes.

That last sentence is the whole reach of the constraint, and it is written into the DDL rather than assumed: the
CHECK is added `not valid`, and **0** migrations in the tree say `validate constraint`, so history was never
re-examined against it. New and updated rows are constrained; a row stored before 2027-01-18 is permitted to sit in
whatever shape it was written in. This is not a hole in the acceptance — the acceptance is that a row is not
*converted*, and grandfathering is the opposite of conversion — but it is the reason this page says "no edge between
the shapes" rather than "every row satisfies the shape".

## 5. Why a client cannot perform the relabelling either

The conversation-level flag `conversations.group_e2ee_enabled` selects the send path, not the format of anything
already stored. Measured, **0** client-callable functions can flip it: the only mutator in the whole migration tree is
`set_group_e2ee_enabled(uuid, boolean)` — defined with a bare `create function`, not `create or replace`, and named
with digits in it, which is why a scanner keyed on the longer form (or one whose identifier class is `[a-z_]+`)
reports "no mutator exists" and is wrong in the *reassuring* direction: the first tool written for this page did
exactly that, and found three fewer function definitions in the tree than the fixed one does — and
it is `security definer` with `revoke execute … from public, anon, authenticated` and no grant to either client role.
Its own header says the reason: *"Only the service role (a migration, the dashboard, an admin job) may call this:
clients get no grant, so an app can never turn encryption on for a group by itself."* New groups start encrypted
because the column default was set to `true` in `20270118120000`, which is a creation-time fact, not a conversion.

Two more edges of the same guarantee, both per-row and both cheap to check: the envelope must begin with the four-byte
magic `MTCM` and version 2 is "intentionally incompatible with the earlier five-field projection", so an old
transport cannot be reinterpreted as a version-2 attempt; and `MessageSendConfirmation` compares the server's stored
row against the exact envelope the client submitted (`mlsTransport != envelope.transport`), so a write that silently
retyped an attempt is caught at confirmation rather than at first read.

## 6. What would make this page wrong

| Change in the tree | What this page then says, and must be rewritten to |
| --- | --- |
| A second `MLS_*` literal appears in the migrations, or native's constant diverges | §3's "one suite, three places" is false; the mapping becomes a negotiation problem and needs a decision, not an edit |
| `set_group_e2ee_enabled` gains a grant to `authenticated`/`anon` | §5 is void: a client could then turn encryption on for a legacy group, and the per-row argument has to be re-argued against the UI |
| The attempt-binding CHECK loses a branch, or a fourth appears | §4's shape list and the transition graph are both wrong |
| A statement clears `mls_transport` on a live row without setting `deleted_at` | the immutability claim dies, and relabelling becomes possible for the first time |
| The envelope grows or drops a field without a version bump | the "intentionally incompatible" sentence is the one to delete, and old rows become ambiguous |

**Live read-back (2026-11-17, `select`-only, project `wflcfgmqwymgqnuuxwqc`).** Three catalog reads, no DDL and no
row contents: `pg_constraint` returned `messages_mls_attempt_binding` with **3** branches, `convalidated = false`, the
regexes intact (`^[A-Za-z0-9_-]{2,340}$`, `^[A-Za-z0-9_-]{43}$`) and the trailing `NOT VALID` present — the deployed
constraint is the migration's text, not a drifted descendant; `pg_trigger` shows `enforce_mls_attempt_binding_update`
on `public.messages` with `tgenabled = O`, and `pg_proc` shows that trigger function with `prosecdef = true` and
neither `authenticated` nor `anon` able to execute it. `set_group_e2ee_enabled(uuid, boolean)` is deployed
`prosecdef = true` with `auth_exec = false` and `anon_exec = false` — §5's "0 client-callable functions" is a fact
about the running database, not only about the files — while `commit_mls_message` and `confirm_mls_message` are
executable by `authenticated` with exactly the six-argument signature the binding was written for. Both suite
constraints are live and validated, and `conversations.group_e2ee_enabled` carries default `true`
(`group_sender_key_version` default **1**), which is §5's "new groups start encrypted" read from the other side.

## Layer status

**Layer status.** `gradle`: none for this box — no Kotlin changed, and the counts above are tree counts. `cargo`: no
run; there is no `cargo` on `PATH` in this environment, so §3's native sentence is read from
`native/mls-core/src/lifecycle.rs` and `transport_aad.rs` source, and no other box's test figure is borrowed as
support for it — except as a pointer: the crate's own run landed on 2026-11-17 (`native/mls-core` → `./validate.sh`,
`36 passed; 0 failed`) and is recorded on `docs/security/mls-membership-policy-carriers.md`; it covers that
`transport_aad.rs` compiles and its tests pass, which is not a claim of this box. `unit-test`: the tools suite ran on 2026-11-17 (`Ran 766 tests`, OK), the same run that carries this gate's 23
cases; it covers the gates, not the protocol. `device`: none; whether a client *displays* a sealed legacy row honestly is
P04-044/P04-046's observation. `probe`: not run; the experiment that would bear on §4 is to take a historical-opaque row and attempt the bound-attempt update through the definer path, expecting `EE008` — a claim read from the trigger's body and from its live `prosecdef`/privilege rows, not from a transaction log.

## What is deliberately not claimed

No claim that the two formats are equally safe: only that they are *distinct at the row*, and that the distinction is
enforced by constraints rather than by a client remembering. No claim that no code path can write `mls_*` columns —
`commit_mls_message` and the attempt-binding RPC can, and §4 describes the shapes they may produce, not their
authorization, which ADR 0068 and P04-012's gate own. The catalog reads above confirm **schema** — the constraint's branches, the trigger's presence, the absent grants —
and nothing about behaviour: no row was counted, so this page does not know whether any pre-2027-01-18 row actually
violates the shape it was grandfathered into, and `convalidated = false` is precisely why that question cannot be
answered from the constraint. No claim that a migration could not add a fourth shape tomorrow — B5 of the gate fails
if one does, and the page is then wrong until it is rewritten. No claim about `is_encrypted` being anything more than a flag, and no claim of a build, device run
or migration.
