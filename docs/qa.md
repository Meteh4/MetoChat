# QA & verification

The single distilled QA document. It replaces the former dated runbooks under `docs/qa/`
(removed 2026-12-27; full texts in git history). Sections that describe a procedure to
follow are kept; dated measurements and one-off evidence are not repeated here — they
belong to the pull request that produced them.

## Verification checks

There is no CI in this repository: **git push deploys nothing and runs nothing**. The
owner runs the checks. The living machine gates are listed in
[DOCUMENTATION.md](../DOCUMENTATION.md#verification-tooling); the everyday subset is:

```bash
python3 tools/verify-product-claims.py        # public claims lint (README + UI strings)
python3 tools/verify-readme-functions.py      # README function names exist in migrations
python3 tools/verify-witness-hygiene.py       # PGlite replay tables vs the migration chain
python3 tools/verify-migration-schemas.py     # migration chain integrity
python3 tools/verify-room-schemas.py          # committed Room schema exports
bash scripts/verify-widgets.sh                # widget snapshot contract (structural, toolchain-free)
python3 tools/verify-documentation.py        # doc links, anchors, hub reachability, ADR index
bash scripts/selftest                         # owner-run Gradle module sweep
python3 -m unittest discover -s tools -p 'test_verify_*.py'   # gate mutation suites
```

Notes:

- Run the mutation suite of any gate you touch (`tools/test_verify_<gate>.py`).
- `scripts/selftest` intentionally uses `cleanJvmTest --no-build-cache`: a sweep whose
  tasks are all `UP-TO-DATE` must never be readable as a test run.
- When the schema changes, `tools/verify-operator-boundary-doc.py` goes red by design: fix it
  by re-running `--emit-table` and re-reading the live project (SELECT-only), updating the gate's
  pinned live values and `supabase/operations.md` together — never by editing the gate to match drift.

## Isolated test environment

Retention, erasure and push-cleanup SQL can be rehearsed locally against PGlite before
they touch the live project:

- [tools/retention-tests/README.md](../tools/retention-tests/README.md) — retention,
  storage-deletion journal, account-deletion queue rehearsals (`npm test` in that dir).
- [tools/p02-028-tests/README.md](../tools/p02-028-tests/README.md) — push-cleanup and
  device-session binding rehearsals (`npm test` in that dir).

Each README carries a *replayed chain* table naming every migration its witness replays.
`tools/verify-witness-hygiene.py` fails when the tree and those tables drift, so a number
quoted from a rehearsal always says which files it was measured on.

What a rehearsal **cannot** prove: ACL strings (PGlite resolves grants against locally
created roles), any production row count, `pg_cron`, live Vault rows or deployed secrets.
Rehearsal is not acceptance — it only means the first time the statements touch the live
project, the remaining surprises are about the data.

## Deployment order

`supabase/README.md` owns the one-line rule — **migrations before functions** — and the
per-feature commands. The full order, with the check that proves each step landed:

| # | Step | Owner verification point |
|---|---|---|
| 1 | `supabase db push --linked` (schema + functions) | Migration ledger count/head matches the tree; no `42P07 already exists` in Dashboard logs |
| 2 | `supabase config push` (auth configuration) | Re-read the live auth values in the dashboard; local `config.toml` silence proves nothing |
| 3 | `supabase secrets set …` per function | `supabase secrets list` names every required value; a cold start without `SUPABASE_URL` must throw (proves values are read live, not from files) |
| 4 | `supabase functions deploy <name>`, one per function | Each function's latest defining migration is at or below the applied ledger head; one real trigger per function returns 2xx |
| 5 | Vault rows the SQL looks up (first time only) | All six names present: `notification_push_url`, `data_export_worker_url`, `link_preview_worker_url`, `attachment_deletion_worker_url`, `notification_push_secret`, `attachment_deletion_worker_secret`. A missing pair is a **log warning, not an error** — look for the `push: … are missing in Vault` warning being gone |
| 6 | Client builds (owner-signed upload) | Install both builds; the new build's `device_sessions.app_version` row appears and the previous build still reads history. The database records `app_version` but never enforces a floor — there is no gate to catch an old build, so this check is manual by necessity |

Two orderings are forced, not preferred: step 4 cannot precede step 1 (a function deployed
before its migration fails per-request, looking like a client bug), and step 5 cannot
precede step 1 (the dispatch functions are created by migrations). An optional env value
never set disables a feature silently (`FCM_SERVICE_ACCOUNT` is the standing example) —
step 3's checklist is the only defence.

## Rollback limits

Read this **before** deciding how a migration gets undone.

**Standing rule: no procedure drops the migration ledger or conversation history to
simulate rollback** — no `truncate`/`delete` against `supabase_migrations.schema_migrations`
or the evidence journals, no `drop schema public`. An emptied evidence table proves a
migration ran twice; it does not prove the schema can go back.

"Replay the previous migration" is usually unavailable: most function redefinitions in the
tree are births (no earlier body exists in the repository to restore), apply-time DML
writes rows no later DDL undoes, and dropped columns take their contents with them. The
honest classification is *what kind of undo exists*:

| Change class | Undo that actually works |
|---|---|
| `create table` / `add column` / `create policy` / `create index` | Drop the object in a new migration (loses rows written since; additive changes are normally left in place) |
| `create or replace function` with an earlier body in the tree | New migration re-applying the old body verbatim — the only true rollback |
| `create or replace function` with no earlier body | `drop function`, or edit forward; old behaviour is unrecoverable from git |
| `revoke` / `grant` | Re-grant — both directions are one statement |
| `create trigger` guard | `drop trigger` (drops the protection; data written under it remains) |
| Apply-time `insert`/`update`/`delete` | Data fix forward; pre-change values are stored nowhere |
| `drop column` / `drop table` | PITR restore of the project — no migration can do it |
| Migration already in the ledger | `supabase migration repair`, or an operator-issued revert; the ledger row is the record, not the undo |

One scoped exception exists in history and must not be copied:
`20270118120000_restore_qr_e2ee.sql` deletes ledger rows for the removed MLS experiment's
files (named version range + name pattern, never a truncate) because those files were
deleted from the repository and the ledger had to stop naming ghosts. If a migration needs
the ledger to agree with git, the fix is `supabase migration repair` by the owner — never a
`delete` inside applied SQL.

For class-D changes (dropped objects/data) the rollback path is a PITR restore of the whole
project, and nothing in this repository provides it. Say so plainly in any go/no-go decision
instead of implying a migration-level undo exists.

## Release checklists

Run on the exact release commit, with the commit SHA and toolchain versions recorded in
the release evidence. Physical-device items cannot be proven by unit tests.

### Home-screen widgets ([ADR 0049](../docs/adr/0049-home-screen-widgets.md))

- Build gates: `bash scripts/verify-widgets.sh` (structural contract), signed release build.
- Hardware matrix: Android picker previews (`previewImage`/`previewLayout`, API 31+) and
  iOS WidgetKit placeholders render on real devices.
- First install and picker: add widget, pick scope, previews show; reconfigure changes content.
- Data correctness: unread counts honour scope and the unread-only filter; signed-out state
  shows no message data (snapshots are plaintext JSON in app-private storage and are scrubbed
  on sign-out — see `PROJECT_RULES.md` R-WIDGET).
- Previous/next paging and tap-to-message: tap opens the chat at the exact message.
- Configuration options: scope, previews, unread filter and theme each take effect.
- Refresh and reliability: background refresh updates counts; killed-app state stays coherent.
- Accessibility: content descriptions and scalable text on both platforms.

### QR user invites ([ADR 0047](../docs/adr/0047-qr-user-invites.md))

Safety invariants first:

- The only encoded/shared URL is `metochat://user/<normalized-lowercase-handle>`.
- A scanned QR must contain that complete URL; bare handles are accepted only in the
  labelled paste field.
- Opening a QR/link shows avatar, display name and handle **before** any write.
- No scan or deep link sends a friend request automatically — **Send request** is a
  separate tap. The QR contains only the public handle; keep real test links out of
  screenshots and logs outside the test team.

Then, on physical hardware: build gates (`./gradlew check`, Android release assembly, iOS
simulator framework + Xcode build), display/optical reliability at arm's length and in low
light, Android scanner and iPhone/iPad scanner permission lifecycle (deny → explain → grant),
confirmation/request/failure states, deep links across process death, and share presentation.

### Rich push notifications

Plaintext-era behaviour (`PROJECT_RULES.md` §11.10; the former locally-decrypted design,
ADR 0050, was superseded by ADR 0087):

- Previews **on** (server-confirmed local preference): notification shows sender name and
  message text from the local store; nothing is decrypted because nothing is sealed.
- Previews **off**: generic kind-only wording, on every surface, never an error state.
- Sign-out scrub: cached previews are cleared with the session.
- Login permission regression on Android and iOS: first-login prompt behaviour unchanged.

## Retention and storage safety

> **STOP — read before touching retention or erasure.** Deleting rows from
> `storage.objects` with SQL does **not** remove the object from the bucket; it orphans the
> bytes while destroying the path index. This caused INC-001 (live media lost) and INC-002
> (erasure that did not erase) — see [docs/security/incidents.md](security/incidents.md).
> Physical deletion must go through the registry/journal-backed paths
> (`2027011812xx` migrations, `storage_deletion_journal`); `tools/verify-storage-erasure.py`
> is the regression ratchet.

Physical-state caveats that still stand:

- The project's S3-compatible listing is **not** established as an independent inventory of
  underlying blob storage (upstream Storage routes S3 listing through the catalog). An
  empty catalog-vs-listing diff does not prove bytes are absent, and listing an object does
  not prove its bytes are downloadable. Until Supabase documents an independent physical
  inventory method, physical status for affected objects is **Unknown**, not zero.
- Preserve reconciliation outputs privately, outside git. Never send credentials or object
  paths in chat.
- Any recovery, deletion or deployment action directed by such an inventory still needs
  separate explicit owner approval.
- Rehearse retention/erasure SQL in the isolated environment above before live runs, and
  keep the worker switches in `retention_config` read-only for clients
  (`tools/verify-retention-config-privileges.py`).

## Build stability

`tools/verify-build-up-to-date-stability.sh` checks that Gradle tasks reach a stable
up-to-date state (no perpetual re-execution, no history-hash churn). Run it when touching
build logic; its report block is the evidence to record with the change. There is no other
build-stability procedure — the former dated checklists added nothing beyond this script
and the `cleanJvmTest` pattern in `scripts/selftest`.
