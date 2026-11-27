# MLS group-lifecycle witness (PGlite)

`mls-group-lifecycle.test.mjs` is a fresh PostgreSQL execution test, not a mock parser: it replays the additive
MLS group-lifecycle migrations into a local PGlite instance with only the columns and relations those migrations
require, and asserts the invariants they claim. PGlite does not ship `pgcrypto`, so the fixture provides
deterministic hash helpers — that substitution is inside the *fixture*, never inside a migration, and it is the
reason this directory can assert structure and sequence but not cryptographic strength.

Run `npm ci && npm test` in this directory. The result is the process's exit status, not just the printed line:
a witness that leaves the PGlite instance open returns non-zero with no message, which is why the file closes its
handle and why `tools/verify-witness-hygiene.py` checks that it does.

## Replayed chain — what this directory can and cannot measure

Every migration this witness replays, per file, with full timestamps. The list is the boundary of the claim:
a number quoted in a roadmap or handoff that depends on a file **not** named here was measured on a tree that
does not contain it — which is how AUDIT-374's `mls_devices_user_triggers = 0` was produced against a
three-file fixture and then contradicted by the live database. `tools/verify-witness-hygiene.py` reads both
sides of this table, so a chain that drifts without it goes red.

| file | count | migrations replayed, in the order the file lists them | run by |
|---|---|---|---|
| `mls-group-lifecycle.test.mjs` | 8 | `20261114143539_mls_key_package_mailbox.sql`, `20261114143610_mls_group_lifecycle.sql`, `20261114143626_mls_group_welcome_acknowledgements.sql`, `20261114144144_mls_group_lifecycle_runtime_hardening.sql`, `20270118124900_mls_canonical_messages.sql`, `20270118131700_mls_group_commit_sequence.sql`, `20270118131800_mls_group_state_echoes.sql`, `20270118131900_mls_group_state_echo_reads.sql` | `npm test` |

The fixture checks exact ordinary accept replay and its active-device, participation and current-ID
prerequisites. It also creates an opaque echo and tests each history/echo foreign key independently.
A rollback-only thought experiment temporarily drops both FKs inside the isolated database, changes
the binding, and checks old receipt replay, historical echo reads and old epoch/sequence cursors. It
also checks the split-operation gap after a failed acceptance and carried-over leaf count, without
asserting the real MLS roster or modeling concurrent transactions.
Those deliberate fixture changes are **not a migration or rotation proposal**. They do not test
concurrency, process crashes, real OpenMLS, cryptographic echo verification, real Supabase permissions
or production deployment. The rolled-back hypothetical is not an assertion that such a transition is
possible under the unmodified schema.

### Receipt lookup prototype (not a migration)

The same fixture additionally executes `p04-059-receipt-lookup-draft.sql` **only in its isolated
PGlite database**. The draft exposes an exact-match, sender-account-scoped lookup of an ordinary
accepted Commit receipt. It compares stored group, sender account/device field, epoch/prior/supersede,
serialized Commit/hash, Welcome and KeyPackage array, and returns the original receipt. Hash case
is normalized, null packages equal an empty array, and the caller must supply the prior epoch even
when the original call omitted it. The tests exercise
altered requests, account/device authorization, a same-device-ID cross-account collision, anonymous
access, removal/revocation, a rolled-back acceptance and a historical lookup in the existing
rollback-only FK experiment. A zero-row lookup is always **unknown**, not proof of rejection: a
submission could still be in flight. Device IDs are caller-supplied, not a device authentication
credential; another session of the same authorized account can assert the same active device ID.
The fixture does not validate a policy for lookup after revocation, true concurrent sessions, native
candidate durability or real Supabase authentication/RLS. This prototype is not wired, is not a
production migration, and does not perform or authorize rotation, recovery, or native flush.
