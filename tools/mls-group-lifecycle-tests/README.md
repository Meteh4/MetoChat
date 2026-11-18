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
| `mls-group-lifecycle.test.mjs` | 6 | `20261114143539_mls_key_package_mailbox.sql`, `20261114143610_mls_group_lifecycle.sql`, `20261114143626_mls_group_welcome_acknowledgements.sql`, `20261114144144_mls_group_lifecycle_runtime_hardening.sql`, `20270118124900_mls_canonical_messages.sql`, `20270118131700_mls_group_commit_sequence.sql` | `npm test` |
