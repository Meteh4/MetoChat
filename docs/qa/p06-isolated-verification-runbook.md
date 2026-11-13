# P06 verification runbook — single project (agent-run by owner decision)

> **The filename still says "isolated" and this runbook was written for a second, disposable project. That
> project no longer exists.** On 2026-11-10 the owner restated the 2026-11-09 production-only decision in
> stronger terms: *"Metochat dev kullanılmayacak. Dev diye bir şey yok... uygulama henüz yayınlanmadığı için
> ana proje zaten dev görevi görüyor. İçerisindeki tüm veri vazgeçilebilir test verileri."* Read-only
> confirmation the same day: `jvgmwgzewzoruiesfqdn` returns **`404 Resource has been removed`** and
> `list_projects` returns exactly one project. The filename is kept only because a dozen documents link to
> it; every target below is now the single project **`wflcfgmqwymgqnuuxwqc`**.

> **On the catalog deletes in this document (P06-042).** Every `delete from storage.objects` below removes
> **throwaway probe fixtures only** — rows named `p06-probe-*` that this runbook itself created, inside the
> single project where all data is disposable by owner decision. It is **not an erasure path**: it removes
> metadata and leaves bytes, which is precisely the failure recorded in
> `docs/security/incident-storage-erasure-failure.md`. It must never be used on a real object, and it is not
> what production erasure does — that is the worker in `supabase/README.md`, which deletes through the Storage
> API and confirms the physical result. The one exception in behaviour is also stated below: it needs
> `storage.allow_delete_query` set transaction-locally, because the catalog protects its own rows.

**Who runs this:** the **agent**, through the Supabase connector's `execute_query`, by the owner's explicit
decision of 2026-11-10. Three disciplines replace the "owner runs it by hand" rule, and they are what make an
agent-run probe trustworthy:

1. **Every expected value is pre-registered in this file before the step is executed**, so a result cannot be
   fitted to an expectation afterwards. Where a number depends on existing data, the expectation is written as
   a **delta against a baseline JSON** captured read-only first.
2. **Raw output is pasted verbatim into the audit entry** (AUDIT-079 onward), including failures. A FAIL is a
   result; nothing is patched in place to make a probe pass.
3. **Destructive steps are not covered by the decision to run the probes.** Each delete — the §7/§7a cleanup,
   any catalog removal — is presented with its exact target, affected rows and consequences, and waits for its
   own approval. Expendable data is not blanket authorization to delete it.

**Who applies the migrations:** the **owner**, with `supabase db push` (§2). The agent does not apply them and
must not use the connector's `create_migration` for them: that API generates its own timestamp, so the ledger
would stop matching the repository's filenames and a later `db push` would retry all seven and fail on
`create constraint trigger`, which has no `IF NOT EXISTS` form.
It exists because six P06 artifacts are written and statically parsed but have never executed anywhere,
and because a parse is structurally unable to answer the questions that decide whether they work. Each
question is listed in `docs/qa/sql-static-parse-check.md` §5 and in the headers of
`20270118120700_attachment_reference_capture.sql` (AUDIT-075),
`20270118120800_attachment_registry_backfill.sql` (AUDIT-076),
`20270118120900_group_photo_registration.sql` (AUDIT-077) and
`20270118121000_remaining_media_class_registration.sql` (AUDIT-078). This procedure turns them into
observations.

**What it is not:** it is not a Storage test, not a concurrency test, not a volume test, and not a
substitute for P00-099 (which is about a trigger on the platform-owned `storage.objects` table — probe A
below uses a table we own, so it cannot answer that question). Nothing here erases, restores or reconciles
a byte.

**Approvals.** The owner's narrow P06 exception of 2026-11-09 covers *writing code only*; the 2026-11-10
decision covers *running these probes against the single project*. Applying the seven migrations is the
owner's own action (§2). Running the three backfills is part of the probes the owner assigned to the agent
(§5.3, §6a.6, §6b.9) — they are data writes, so their output is recorded as evidence and never as a claim
that bytes exist. There is no second project any more: `wflcfgmqwymgqnuuxwqc` **is** the target of every
step, its data is expendable test data, and it is also the database the deployed application talks to, so the
least-impact rules in §5.1 and §6b.2 are requirements and not preferences.

---

## 0. Preconditions

| # | Precondition | How to check |
| --- | --- | --- |
| 1 | Target is the single project **`wflcfgmqwymgqnuuxwqc`** (there is no other) | §1 |
| 2 | Ledger before §2 is **77**, head `20270118120300` — verified read-only on 2026-11-10 | §1 |
| 3 | Checkout is on `arena/39eca1a8-metochat` at or after the P06-006 commit and `git status` is clean | `git log --oneline -1` |
| 4 | The tree holds **84** migration files; before §2, seven of them are unapplied | `ls supabase/migrations/*.sql \| wc -l` |
| 5 | The retention guard `20270118120300` is applied and the cron `0 3 * * *` still calls `retention_run()` | §1 |
| 6 | The baseline JSONs (F0/E0/C2 and §1's data census) were captured **before** any write | §1, §5, §6a, §6b |

> **Dated note, 2026-11-10 (AUDIT-090): the ninth file is now APPLIED.** The owner ran §2b: the dry run
> listed **exactly one** file, `supabase db push --linked` applied
> `20270118121200_promote_reserved_uploads.sql`, and `git status --porcelain supabase/migrations/` printed
> nothing. The live ledger is therefore **86** with head `20270118121200`, the tree holds **86** files, and
> **nothing is unapplied any more**. §2b is history now; every expected value in it matched, including the
> pre-apply check (`'false'`, **0**, **0**). The agent then verified the result **read-only** — §6d.0's
> H0a–H0g and §6d.1's H1–H7/H13/H14 — and ran Probe H's write-free half, H8–H12; all are recorded as
> observations in §6d. **H15 onward is still UNRUN and still needs its own approval**, because it writes
> fixtures, and §7d with it. One deploy-day fact worth keeping: the owner's `git fetch` **worked** this time
> (their checkout showed the AUDIT-089 commit before pushing), so the stale-checkout risk that AUDIT-086
> recorded did not materialise — it is still unfixed as a standing risk, just not exercised here.

> **Dated note, 2026-11-10 (AUDIT-089): there is now a NINTH unapplied file.** The live ledger is **85**
> with head `20270118121100` and the tree holds **86** migration files. The new one is
> `20270118121200_promote_reserved_uploads.sql` (P06-008, the `reserved` → `uploaded` transition and the
> narrowing `20270118120700:299-301` assigned to it). It is **not** part of §2 — that section is history —
> and is applied separately, under its own owner approval, by **§2b**, immediately before §6d. Rows 2 and 4
> of the table above stay as they were written (ledger 77, tree 84): they describe the state the recorded
> run started from, not the current one.

> **Dated note, 2026-11-10 (AUDIT-086): the eighth file is now APPLIED.** The owner ran the pre-checks, the dry
> run listed exactly one file, and `supabase db push --linked` applied `20270118121100_upload_reservation.sql`.
> The live ledger is therefore **85** with head `20270118121100`, the tree holds **85** files, and **nothing is
> unapplied any more**. Two consequences for anybody running this runbook from the top: §2's "ledger before" and
> "ledger after" rows are history (77 → 84), not the current state, and §6c no longer has an apply step — it starts
> at 6c.0(c), because 6c.0(a)'s pre-apply check was already read (**0**) and 6c.0(b) is done. The agent verified the
> result read-only; nine of §6c's checks are recorded as observations in its banner. Note also that the owner's
> `git fetch` **failed** on GitHub authentication that day, so the pushed checkout was one commit behind — the
> difference was comment-only and verified as such, but a stale checkout is a deploy risk until that auth is fixed.

> **Dated note, 2026-11-10 (AUDIT-085): there is now an eighth unapplied file.** Rows 2 and 4 above describe
> the state the recorded run started from (ledger 77, tree 84) and are kept as history, not edited. Since then
> §2's seven files were applied and cleaned up, so the live ledger is **84** with head `20270118121000`, and the
> tree holds **85** migration files. The new one is `20270118121100_upload_reservation.sql` (P06-007). It is
> **not** part of §2 and must not be pushed with the seven: it is applied separately, under its own owner
> approval, immediately before §6c, and its own pre-apply check (6c.0(a)) must return 0 rows first. It is
> additive and inert while the gate is closed, so probes A–F's recorded results stay valid at ledger 85.

`docs/qa/isolated-test-environment-runbook.md` is **retired** (N/A banner): it builds a second project that no
longer exists, and its Stage A/B split, its `EXPECTED_TOTAL`/held-file machinery and its
"never link production" guard all describe a world with two projects. What survives from it is one fact that
still matters here: the six P06 files are **order-dependent** (P06-003's foreign key targets P06-002's table;
P06-009 and P06-004 reference both; P06-005 and P06-006 each need all four), so a partial application fails on
unresolved relations, functions or columns — which is why §2 pushes all seven at once and checks the dry run
first.

## 1. Verify the target and the ledger (read-only)

> **Every shell block in this runbook is comment-free on purpose.** Interactive **zsh** does not treat `#` as
> a comment unless `setopt interactive_comments` is set, so a pasted comment becomes an extra argument and the
> command aborts. This is not hypothetical: on 2026-11-10 the owner pasted §2 with inline comments and both
> `supabase db push` calls died with `Unexpected positional arguments: "#", "beklenen:", …`, printing help
> instead of running. **Nothing was applied** — verified read-only afterwards (ledger still 77, zero P06
> tables or functions). Expected values therefore live in the prose and tables beside each block, never inside
> it. If you prefer commented blocks, run `setopt interactive_comments` first; bash and sh already treat `#` as
> a comment.

```bash
cat supabase/.temp/project-ref
supabase projects list
```

| Command | Expected |
| --- | --- |
| `cat supabase/.temp/project-ref` | prints **`wflcfgmqwymgqnuuxwqc`** — the only project that exists |
| `supabase projects list` | **exactly one row**; if a second project reappears, stop and report it |

The old rule at this point was "**STOP if the ref is `wflcfgmqwymgqnuuxwqc`** — that is production". It is
**reversed by the owner's 2026-11-10 decision**: that ref is now the only permitted target, because the app is
unreleased and its data is expendable. What replaces the rule is not "anything goes" but three concrete
constraints: the migration push stays the owner's (§2), destructive steps keep their own approval (§7/§7a),
and the probes must not needlessly modify rows that already exist (§5.1, §6b.2 pick empty columns and new rows
rather than overwriting data).

Then in the dashboard **SQL Editor**, or through the connector, read-only:

```sql
select count(*) as applied, max(version) as head
from supabase_migrations.schema_migrations;

select version();
select current_setting('server_version') as server_version;
```

Expected before §2: `applied = 77`, `head = 20270118120300` — the state read on 2026-11-10. **Record the two
version strings**; every conclusion below is only as strong as the server version recorded here. If the ledger
is not 77/head, stop and report it rather than continuing: something else was applied, and the deltas below
would be measured against an unknown base.

Also capture the **data census** read-only before any write, because the probes' expectations are deltas
against it. The 2026-11-10 reading, kept here as the reference baseline:

```sql
select (select count(*) from auth.users)                                   as auth_users,      -- 5
       (select count(*) from public.profiles)                              as profiles,        -- 5
       (select count(*) from public.profiles where avatar_url is null)     as avatar_null,     -- 3
       (select count(*) from public.profiles
         where avatar_url like '%/storage/v1/object/public/avatars/%')     as avatar_ours,     -- 2
       (select count(*) from public.conversations)                         as conversations,   -- 5
       (select count(*) from public.conversations
         where group_photo_path is not null)                               as group_photos,    -- 0
       (select count(*) from public.messages)                              as messages,        -- 370
       (select count(*) from public.messages
         where link_preview is not null)                                   as previews,        -- 0
       (select count(*) from public.message_attachments)                   as attachments,     -- 0
       (select count(*) from public.sticker_pack_items)                    as sticker_items,   -- 20
       (select count(*) from public.sticker_pack_items where is_deleted)   as stickers_tombstoned, -- 4
       (select count(*) from public.dsar_export_jobs)                      as dsar_jobs,       -- 1
       (select count(*) from public.link_preview_cache)                    as preview_cache,   -- 0
       (select count(*) from storage.objects)                              as catalog_objects; -- 37
```

Three facts in that census shape the probes, and each is worth stating because it changes what a PASS means:

- **0 attachments, 0 previews, 0 group photos.** The relational holders P06-004/005/006 exist to protect are
  empty, so those probes' evidence comes entirely from their own fixtures. That is not a weakness of the
  probes, but it does mean a PASS here says nothing about volume: the un-indexed message-side backfill loop
  scans **370** rows in this project, which is trivial, and the same loop at a real message volume is still
  unmeasured.
- **13 of 13 `chat-media` catalog objects are claimed by no relational row**, and **2 of 4** avatars are
  unclaimed. `retention_run()`'s sweep deletes `chat-media` objects that `message_attachments` and
  `sticker_pack_items` do not claim (`20261108120000_retention_job.sql:165-177`), so those 13 are precisely
  what the sweep would remove — and the deployed guard `20270118120300` is the only thing stopping it. This is
  INC-001 §2.7 live in the database, and P00-088's expected `storage_orphans_deleted = 0` is the observation
  that the guard holds.
- **The one DSAR job is `status = 'expired'`, has a `storage_path`, and its archive bytes are gone**
  (`dsar-exports` holds 0 catalog objects). That is exactly the case P06-006 decided must still be registered,
  because `reconcile_user_data_export_jobs` deletes the bytes and leaves the path set
  (`20261031120000_dsar_data_export.sql:212-229`): after the backfill the registry will hold a `dsar_export`
  object with `physical_state = 'unknown'` whose bytes demonstrably do not exist. Expected, and the point.

## 2. Apply all seven unapplied files — the journal included (owner-run)

**This section is the owner's, not the agent's.** By the 2026-11-10 decision the journal
(`20270118120400_storage_deletion_journal.sql`) is applied **together** with the six P06 files: holding it out
was only ever a way to keep a second project byte-identical to production, and there is no second project.
That means this push also performs **P00-099's deploy step** — while P00-099's three runtime/privilege
observations (can the trigger be created on the platform-owned `storage.objects`; does it fire for client-role
deletions despite revoked `EXECUTE`; does a forced journal failure abort the delete) remain **owed** and are
not settled by the push itself.

No file is moved out of the tree, so there is no restore step. **Run these one at a time, or paste the whole
block — it contains no comments, so it is safe in zsh** (see §1's note):

```bash
pwd
git remote
git log --oneline -1
ls supabase/migrations/*.sql | wc -l
supabase link --project-ref wflcfgmqwymgqnuuxwqc
cat supabase/.temp/project-ref
supabase db push --linked --dry-run
```

**Stop here and send the dry-run output.** Only after it matches, run the push:

```bash
supabase db push --linked
git status --porcelain supabase/migrations/
```

| Step | Expected | If it differs |
| --- | --- | --- |
| `pwd` | the repository root — the directory that holds `supabase/`. No `cd` line is given on purpose: a placeholder path aborts the whole paste, as `cd: no such file or directory: /path/to/MetoChat` did on 2026-11-10 | `cd` into the checkout first; every later step depends on it |
| `git remote` | the name of the fetch remote. On the owner's Mac it is **`main`**, not `origin` | use the printed name in any fetch — `git fetch origin …` fails there with `'origin' does not appear to be a git repository` |
| `git log --oneline -1` | a commit whose subject is `docs(qa): make every owner-pasteable shell block comment-free (AUDIT-080)`, or any later one | **`69539f9` is the paste-trap version** — its §2 still has inline `#` comments that abort in interactive zsh (AUDIT-080). Update the checkout before pasting anything below |
| `ls supabase/migrations/*.sql \| wc -l` | **84** | a file is missing or extra; do not push |
| `cat supabase/.temp/project-ref` | **`wflcfgmqwymgqnuuxwqc`** | re-link; never push to an unknown ref |
| `supabase db push --linked --dry-run` | `DRY RUN: migrations will *not* be pushed to the database.`, then **exactly seven**, in this order: `20270118120400` storage_deletion_journal · `20270118120500` attachment_object_registry · `20270118120600` attachment_object_references · `20270118120700` attachment_reference_capture · `20270118120800` attachment_registry_backfill · `20270118120900` group_photo_registration · `20270118121000` remaining_media_class_registration | **do not push**; send the listing |
| `supabase db push --linked` | applies exactly those seven and records them in the ledger | send the output verbatim, including any error |
| `git status --porcelain supabase/migrations/` | **prints nothing** | a file was moved or edited; restore it before anything else |

Fewer than seven means the ledger already has rows the repository does not explain; more means a file was added
that nobody reviewed; a different version means the checkout is not this branch.

`--linked` is passed explicitly because CLI v2.122.0 prints *"Warning: supabase db push will target the local
database by default in the next major version. Pass --linked to keep targeting the linked project."* Pinning the
target removes that ambiguity instead of relying on today's default. Two lines in the output are
**informational, not errors**: that warning, and the notice that a newer CLI is available (v3.1.0 against the
installed v2.122.0). No upgrade is required or requested, and `--dry-run` and `db push` behave the same on
v2.122.0.

**Recorded pre-check run, 2026-11-10 (owner).** The pre-check block was pasted into interactive zsh and every
step matched: `git log --oneline -1` showed `5de96978` with this runbook's commit subject, the file count was
**84**, `supabase link` finished, `cat supabase/.temp/project-ref` printed `wflcfgmqwymgqnuuxwqc`, and the dry
run listed **exactly the seven** files in the order above. Two failures in that same paste were harmless and
are the reason the first two rows exist: `cd /path/to/MetoChat` (a placeholder I should never have handed over)
and `git fetch origin …`, because the checkout's remote is named `main`. The agent then re-read the target
read-only before approving: ledger **77**, head `20270118120300`, **0** rows ≥ `20270118120400`, **0** P06
tables, **0** P06 functions, **0** P06 triggers, and `storage.objects` still **37** (chat-media 13, avatars 4,
sticker-library 16, dsar-exports 0, link-previews 4) — unchanged from the baseline, so the 03:00 UTC
`retention_run()` cron had deleted nothing and the 13 unclaimed chat-media objects were still present
(P00-088's live observation). The push was approved on that evidence.

**Recorded push, 2026-11-10 (owner).** `supabase db push --linked` applied all seven in order and finished
without error; `git status --porcelain supabase/migrations/` printed nothing. The agent then verified
read-only: ledger **84**, head **`20270118121000`**, exactly **7** rows ≥ `20270118120400` whose names match
the file stems, **4** P06 tables, **19** P06 functions, **9** P06 triggers, `attachment_lifecycle_config`
**1** row with `attachment_reference_guard_enabled = false` (gate **closed**), and `attachment_objects`,
`attachment_object_references` and `storage_deletion_journal` all at **0** rows. The data census was unchanged
by the push — 5 auth users, 5 profiles (3 with no avatar), 5 conversations, 370 messages, 0
`message_attachments`, 20 sticker items (4 tombstoned), 1 DSAR job, 0 `link_preview_cache`, 37
`storage.objects` (AUDIT-081).

> **Do not let the agent apply these through the connector instead.** `create_migration` generates its own
> timestamp as the ledger version, so the ledger would stop matching the repository's filenames, and the next
> `supabase db push` would try to apply all seven again and fail on `create constraint trigger` /
> `alter table … add constraint`, neither of which has an `IF NOT EXISTS` form. Repairing that means editing
> ledger rows by hand — the one thing the roadmap forbids.

Then re-read the ledger:

```sql
select count(*) as applied, max(version) as head
from supabase_migrations.schema_migrations;   -- expected 84 / 20270118121000
select count(*) from public.attachment_objects;             -- 0 at push time on 2026-11-10; after probes A-F it holds the backfills' real-data rows (see §7)
select count(*) from public.attachment_object_references;   -- 0 at push time on 2026-11-10; ditto
select key, value from public.attachment_lifecycle_config;  -- expected 1 row, value 'false'
select count(*) from public.storage_deletion_journal;       -- expected 0 (the journal is empty until an erasure runs)
```

The ledger count is **84**, not 83: the single project's 77 plus all seven, journal included.

> **Do not paste the seven files into the SQL Editor instead.** Manual execution applies the objects but
> writes no ledger rows, so the next `db push` would try to apply them again and fail: neither
> `create constraint trigger` nor `alter table … add constraint` has an `IF NOT EXISTS` form. If you ever
> do paste them, insert the seven version rows into `supabase_migrations.schema_migrations` yourself, with
> `name` set to the filename stem exactly as the CLI would (`20270118121000_remaining_media_class_registration`
> → version `20270118121000`, name `remaining_media_class_registration`).

Five consequences to note now rather than discover later, all of them about the database the unreleased app
actually talks to:

1. **The ledger becomes 84 and the repository and the database agree.** There is no "parity with production"
   to lose any more — this *is* the only project — but the divergence risk moves instead to the checkout: an
   agent or owner working from `main` (76 files) would see eight pending migrations and must not push them.
2. **The journal is live.** From this push on, every storage deletion that goes through the instrumented paths
   writes a row into `storage_deletion_journal`. It is an observation mechanism, not a fix: INC-002's three
   erasure paths are still unfixed, so the journal records losses rather than preventing them.
3. **P06-009's two triggers** are attached to the live `message_attachments` table with the gate closed, so
   every attachment insert registers a deferred event and every delete fires the cleanup trigger.
4. **P06-005's trigger** is attached to the live `conversations` table, reading the same closed gate on every
   conversation INSERT — direct chats included — and on every `group_photo_path` UPDATE.
5. **P06-006 attaches five more triggers** to the two hottest tables in the schema, so every `messages`
   INSERT/UPDATE/DELETE and every `profiles` INSERT/UPDATE now performs one extra indexed lookup of the closed
   gate. §6b.3 is the step that proves the gate really silences all five, and with the gate closed the total
   added cost of all seven files is one indexed lookup per row event.

The retention cron `0 3 * * *` keeps calling `retention_run()` throughout, and the guard `20270118120300` is
still what stops its sweep — none of the seven files changes `retention_run()`. So the next 03:00 UTC run
after this push is also **P00-088's observation window**: with the journal installed, `storage_orphans_deleted`
should be **0** and the 13 unclaimed `chat-media` objects should still be there.

## 2b. Apply the ninth file — P06-008 (owner-run)

> **RECORDED 2026-11-10 (AUDIT-090): this push is DONE and every expectation below matched.** Kept as the
> procedure of record, not as something still to run. Observed: `git remote` → the owner's fetch remote,
> `ls supabase/migrations/*.sql | wc -l` → **86**, project-ref `wflcfgmqwymgqnuuxwqc`, dry run → the `DRY RUN`
> banner plus **exactly one** file (`20270118121200_promote_reserved_uploads.sql`), push → `Applying migration
> 20270118121200_promote_reserved_uploads.sql... Finished supabase db push.`, and
> `git status --porcelain supabase/migrations/` → **no output**. Live afterwards: ledger **86**, head
> `20270118121200 promote_reserved_uploads`. The CLI also reported that v3.1.0 is available against the
> installed v2.122.0; that is a notice, not a failure, and upgrading mid-verification would change the tool
> under test, so it was left alone.

**This section is the owner's, not the agent's.** It applies exactly one file,
`supabase/migrations/20270118121200_promote_reserved_uploads.sql`, under its own approval. §2 above is
history: its seven files and the eighth (`20270118121100`) are already applied and the live ledger is
**85**.

Two properties make this push safer than the P06-007 one, and both are worth stating before the commands
rather than after a failure. The file contains **no `create trigger` and no `add constraint`** — only four
`create or replace function` statements, one `do` assertion and six `revoke`/`grant` statements — so every
statement is idempotent and a push that fails part-way may be re-run after reading the error. And its §0
**fails closed**: if `attachment_reference_guard_enabled` reads `'true'` the file refuses to apply at all,
because narrowing a live guard would start refusing message commits the instant the migration lands.

### 2b.1 Pre-apply check (read-only, agent or owner)

All three name only objects that already exist. Expected on 2026-11-10: `'false'`, **0**, **0**.

```sql
reset role;
select value from public.attachment_lifecycle_config
 where key = 'attachment_reference_guard_enabled';
select count(*) from public.attachment_objects where lifecycle_state = 'reserved';
select count(*) from public.message_attachments;
```

A `'true'` gate means the guard is live: do not push, and report it instead. A non-zero `reserved` count
does not block the push — nothing in the file touches an existing row — but it must be reported, because it
means something created a reservation since probe G's cleanup restored the count to zero.

### 2b.2 The push

Run these one at a time, or paste the whole block — it contains no comments, so it is safe in zsh:

```bash
pwd
git remote
git log --oneline -1
ls supabase/migrations/*.sql | wc -l
supabase link --project-ref wflcfgmqwymgqnuuxwqc
cat supabase/.temp/project-ref
supabase db push --linked --dry-run
```

**Stop here and send the dry-run output.** Only after it matches, run the push:

```bash
supabase db push --linked
git status --porcelain supabase/migrations/
```

| Step | Expected | If it differs |
| --- | --- | --- |
| `pwd` | the repository root — the directory that holds `supabase/`. No `cd` line is given on purpose: a placeholder path aborts the whole paste | `cd` there yourself, then re-paste |
| `git remote` | the fetch remote's name. On the owner's Mac it is **`main`**, not `origin` | use the printed name in any fetch — `git fetch origin …` fails there |
| `git log --oneline -1` | the AUDIT-089 commit, subject starting `feat(db): P06-008` | **a stale checkout.** `git fetch` has been failing on GitHub authentication since AUDIT-086; fix that first (`gh auth login`, or move the remote to SSH) and never push from a checkout that does not show this commit |
| `ls supabase/migrations/*.sql \| wc -l` | **86** | a file is missing or extra; do not push |
| `cat supabase/.temp/project-ref` | **`wflcfgmqwymgqnuuxwqc`** | re-link; never push to an unknown ref |
| `supabase db push --linked --dry-run` | the `DRY RUN` banner, then **exactly one** file: `20270118121200_promote_reserved_uploads.sql` | **zero** means the ledger already holds a row the repository does not explain; **more than one** means a file nobody reviewed. Stop in both cases and send the output |
| `supabase db push --linked` | applies that one file and records it, ledger **85 → 86** | send the output verbatim, including any error; the file is idempotent, so a re-run is safe **after** the error is read |
| `git status --porcelain supabase/migrations/` | **prints nothing** | a file was moved or edited; restore it before anything else |

### 2b.3 What to report back, and what happens next

Send: the dry-run listing, the push output, and `select count(*) from supabase_migrations.schema_migrations;`
(expected **86**). The agent then re-reads the live database **read-only** — the four definitions, their
`prosecdef`/`proconfig`/`provolatile`, the two new ACLs, the deployed bodies of the narrowed guard and of
`attach_object_reference`, the absence of any new trigger on `attachment_objects`, the unchanged 19 columns
and 8 CHECKs, and the full census against BASE-H — before anything is written. That read-only pass is §6d.1.

**Probe H itself (§6d.3 onward) writes fixtures and needs its own separate approval**, as does §7d's
cleanup. Deploying this file changes no observable behaviour: the gate stays closed, there are no
`reserved` rows for §3 to act on, and no client calls `reserve_upload_path` yet.

## 2c. Apply the tenth file — P06-009 capture (owner-run)

> **RECORDED 2026-11-10 (AUDIT-093): this push is DONE and every expectation below matched.** The owner ran
> §2c: the dry run listed exactly `20270118121300_message_attachment_capture.sql`, the push applied it
> (`Applying migration …Finished supabase db push.`), `git status --porcelain supabase/migrations/` was empty, and
> the ledger went **86 → 87** (head `20270118121300`). The agent then verified the result **read-only** (§6e.0/§6e.1,
> BASE-I): the capture is present, hardened (definer, `search_path=""`, EXECUTE revoked), correctly wired (three
> triggers on `message_attachments`), and **INERT** (gate `'false'`), and it changed no data (census unchanged,
> `rows_touched_20min` 0). §2c is history now. **Probe I (§6e) is designed and pre-registered but UNRUN, and needs
> its own explicit approval** because it writes fixtures, opens the gate and cleans up (§7e). One deploy-day fact:
> the CLI v3.1.0 upgrade notice is benign and was not acted on.

**This section is the owner's, not the agent's.** It applies exactly one file,
`supabase/migrations/20270118121300_message_attachment_capture.sql`, under its own approval. §2 and §2b above are
history: their nine files are already applied and the live ledger is **86**.

Two properties are worth stating before the commands rather than after a failure. Unlike `20270118121200`, this
file **does** contain a `create trigger` — but it is preceded by `drop trigger if exists
message_attachment_reference_capture`, so the file is still re-runnable, and its `create or replace function`,
`comment` and `revoke` are idempotent. And its §0 **fails closed**: if `attachment_reference_guard_enabled` reads
`'true'` the file refuses to apply at all, because the capture must be deployed **inert** and verified before the
guard it feeds is switched on. With the gate closed, deploying this file changes **no observable behaviour** — the
capture function returns null on every insert until the gate is opened.

### 2c.1 Pre-apply check (read-only, agent or owner)

All four name only objects that already exist. Expected on 2026-11-10: `'false'`, **0**, **0**, **0**.

```sql
reset role;
select value from public.attachment_lifecycle_config
 where key = 'attachment_reference_guard_enabled';
select count(*) from public.attachment_objects where lifecycle_state = 'reserved';
select count(*) from public.message_attachments;
select count(*) from pg_trigger tr join pg_class c on c.oid = tr.tgrelid
 where c.relname = 'message_attachments' and tr.tgname = 'message_attachment_reference_capture';
```

A `'true'` gate means the guard is live: do not push (§0 would abort anyway), and report it instead. The last
count must be **0** — the capture trigger does not exist yet; if it is 1, this file was already applied.

### 2c.2 The push

Run these one at a time, or paste the whole block — it contains no comments, so it is safe in zsh:

```bash
pwd
git remote
git log --oneline -1
ls supabase/migrations/*.sql | wc -l
supabase link --project-ref wflcfgmqwymgqnuuxwqc
cat supabase/.temp/project-ref
supabase db push --linked --dry-run
```

**Stop here and send the dry-run output.** Only after it matches, run the push:

```bash
supabase db push --linked
git status --porcelain supabase/migrations/
```

| Step | Expected | If it differs |
| --- | --- | --- |
| `pwd` | the repository root — the directory that holds `supabase/`. No `cd` line is given on purpose: a placeholder path would abort the paste | confirm before continuing |
| `git remote` | the fetch remote's name. On the owner's Mac it is **`main`**, not `origin` | use the printed name in the fetch below |
| `git log --oneline -1` | the AUDIT-092 commit, subject starting `feat(db): P06-009` | **a stale checkout.** `git fetch <remote> arena/39eca1a8-metochat`, then `git merge --ff-only <remote>/arena/39eca1a8-metochat`; re-check before pushing |
| `ls supabase/migrations/*.sql \| wc -l` | **87** | a file is missing or extra; do not push |
| `cat supabase/.temp/project-ref` | **`wflcfgmqwymgqnuuxwqc`** | re-link; never push to an unknown ref |
| `supabase db push --linked --dry-run` | the `DRY RUN` banner, then **exactly one** file: `20270118121300_message_attachment_capture.sql` | more than one file means the checkout is ahead of the live ledger; stop and report |
| `supabase db push --linked` | applies that one file and records it, ledger **86 → 87** | send the output verbatim; do not retry blindly |
| `git status --porcelain supabase/migrations/` | **prints nothing** | a file was moved or edited; restore it before any re-push |

### 2c.3 What to report back, and what happens next

Send: the dry-run listing, the push output, and `select count(*) from supabase_migrations.schema_migrations;`
(expected **87**). The agent then re-reads the live database **read-only** — the capture function's
`prosecdef`/`proconfig`/`provolatile` and deployed body, the new trigger's timing and `tgenabled`, the revoked
EXECUTE, and the full census against a fresh BASE-I — and **writes the probe I section (planned as §6e) with every
expected value pre-registered before running it**, because probe I exercises the capture through `send_message`
itself and needs its own separate approval, as does its cleanup. Deploying this file changes no observable
behaviour while the gate stays closed: there are no `message_attachments` rows for the capture to act on, and no
client send is refused by a mechanism that returns null.

## 2d. Apply the eleventh file — P06-022 candidate predicate (owner-run)

> **RECORDED 2026-11-10 (AUDIT-097): this push is DONE and every expectation below matched.** The owner ran
> `supabase db push` for `20270118121400_attachment_deletion_candidates.sql` and reported success ("pushladım
> başarıyla"); the agent then verified the result **read-only** (§6f.0/§6f.1, BASE-J): the ledger went **87 → 88**
> (head `20270118121400 attachment_deletion_candidates`), `pg_get_functiondef` matches the file (`LANGUAGE sql
> STABLE SECURITY DEFINER`, `SET search_path TO ''`, the `uploaded` / `<> 'unknown'` / `NOT EXISTS` reference body),
> `prosecdef=true`, `provolatile='s'`, owner `postgres`, ACL `{postgres=X/postgres,service_role=X/postgres}`
> (EXECUTE for owner + service_role only; `has_function_privilege` false for anon and authenticated), running it
> returns **0** candidates, and it changed **no data** (registry 23, references 23, catalog 37, journal 24, gate
> still `'true'`). §2d is history now. **Probe J (§6f) is designed and pre-registered but UNRUN, and needs its own
> explicit approval** because it writes registry/reference fixtures and cleans them up (§7f) — though it opens no
> gate, touches no `storage.objects` and grows no journal.

**This section is the owner's, not the agent's.** It applies exactly one file,
`supabase/migrations/20270118121400_attachment_deletion_candidates.sql`, under its own approval. §2, §2b and §2c
above are history: their ten files are already applied and the live ledger was **87** before this push.

This is the smallest of the P06 artifacts: one `create or replace function` (idempotent), one `comment`, a
`revoke`/`grant` pair and a `notify`. It creates **no table, no trigger, no constraint** and modifies **no existing
object**, so it is re-runnable and — because the contained `retention_run()` (20270118120300) has no sweep left to
call it — deploying it changes **no observable behaviour at all**. There is no §0 gate check: the function is
read-only and inert until P06-023 wires it into a marking step.

### 2d.1 Pre-apply check (read-only, agent or owner)

Expected before the push: ledger **87**, the function **absent** (0).

```sql
reset role;
select count(*) from supabase_migrations.schema_migrations;
select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace
 where n.nspname = 'public' and p.proname = 'attachment_deletion_candidates';
```

If the second count is **1**, this file was already applied; do not push, report it instead.

### 2d.2 The push

```bash
pwd
git remote
git log --oneline -1
ls supabase/migrations/*.sql | wc -l
supabase link --project-ref wflcfgmqwymgqnuuxwqc
cat supabase/.temp/project-ref
supabase db push --linked --dry-run
```

**Stop here and send the dry-run output.** Only after it matches, run the push:

```bash
supabase db push --linked
git status --porcelain supabase/migrations/
```

| Step | Expected | If it differs |
| --- | --- | --- |
| `git log --oneline -1` | the AUDIT-096 commit, subject starting `feat(p06): P06-022 artifact` | **a stale checkout.** `git fetch <remote> arena/39eca1a8-metochat`, then `git merge --ff-only <remote>/arena/39eca1a8-metochat`; re-check |
| `ls supabase/migrations/*.sql \| wc -l` | **88** | a file is missing or extra; do not push |
| `cat supabase/.temp/project-ref` | **`wflcfgmqwymgqnuuxwqc`** | re-link; never push to an unknown ref |
| `supabase db push --linked --dry-run` | the `DRY RUN` banner, then **exactly one** file: `20270118121400_attachment_deletion_candidates.sql` | more than one file means the checkout is ahead of the live ledger; stop and report |
| `supabase db push --linked` | applies that one file, ledger **87 → 88** | send the output verbatim; do not retry blindly |
| `git status --porcelain supabase/migrations/` | **prints nothing** | a file was moved or edited; restore it before any re-push |

### 2d.3 What to report back, and what happens next

Send the dry-run listing, the push output, and `select count(*) from supabase_migrations.schema_migrations;`
(expected **88**). The agent then re-reads the live database **read-only** against a fresh BASE-J (§6f.0/§6f.1) and
pre-registers probe J (§6f) with every expected value before running it, because probe J writes fixtures and needs
its own separate approval, as does its cleanup (§7f). Deploying this file changes no observable behaviour: nothing
calls `attachment_deletion_candidates()` yet, and it returns 0 on the live data (all 23 registry objects are
referenced).


## 2e. Apply the P06-023 marking step (owner-run, its own approval)

> **Owner-only, one file, and it is NOT as inert as §2d was.** It extends the retention config's
> allowed-key list, inserts one fail-closed knob, creates the marking function, and **replaces the live
> `retention_run()`** that pg_cron calls every day at 03:00 UTC.

**This section is the owner's, not the agent's.** It applies exactly one file,
`supabase/migrations/20270118121500_retention_mark_deletion_candidates.sql`, under its own approval. §2–§2d are
history: their files are applied and the live ledger was **88** before this push.

What the file changes, and why deploying it is still behaviour-preserving:

| Change | Blast radius | Why it is safe closed |
| --- | --- | --- |
| `retention_config_key_check` dropped and re-added with a 4th key | catalog-only, on a 3-row table | the new list is a strict **superset** of the old, so no existing row can violate it; `retention_hidden_ttl_days` stays excluded exactly as 20270118120300 left it |
| `insert … 'retention_attachment_marking_enabled' = 'false'` | one new config row | shipped **closed**; read as `is distinct from 'true'`, so missing/NULL/typo all mean closed |
| `create function mark_attachment_deletion_candidates(integer)` | new object | marks nothing while the knob is closed; deletes no row, never reads or writes `storage.objects` |
| `create or replace function retention_run()` | **replaces the daily cron body** | the diff against the live 20270118120300 body is exactly three additive lines (one `jsonb` variable, one call, one result key); with the knob closed the call returns immediately having marked 0, and pg_cron discards the jsonb anyway |

Two caveats to read before pushing. **(1)** If a PL/pgSQL body did not compile, the push would fail on that
statement — Postgres validates function bodies at `CREATE` (`check_function_bodies`), so a syntax error cannot
silently deploy. **(2)** The knob insert is `on conflict … do update set value = 'false'`, so **re-pushing this
file closes the knob again** even if an owner had enabled it. That is the fail-safe direction, but it means an
enablement is not idempotent across re-deploys and must be re-checked after any push.

There is no §0 gate check for this file: the P06-009 guard (`attachment_reference_guard_enabled`, live `'true'`)
is untouched by it, and the P00 safety guard (`retention_storage_reference_model_verified`) stays `'false'`.

### 2e.1 Pre-apply check (read-only, agent or owner)

Expected before the push: ledger **88** head `20270118121400`, marking function **absent** (0), retention config
**3** keys with no marking key, live `retention_run()` **not** calling the predicate.

```sql
reset role;
select count(*)                                            as ledger,
       (select version from supabase_migrations.schema_migrations
         order by version desc limit 1)                    as head,
       (select count(*) from public.retention_config)      as cfg_rows,
       (select count(*) from public.retention_config
         where key = 'retention_attachment_marking_enabled') as marking_key,
       (select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace
         where n.nspname = 'public'
           and p.proname = 'mark_attachment_deletion_candidates') as marking_fn,
       (select prosrc like '%attachment_deletion_candidates%'
          from pg_proc p join pg_namespace n on n.oid = p.pronamespace
         where n.nspname = 'public' and p.proname = 'retention_run') as run_calls_predicate;
```

If `marking_fn` is **1**, this file was already applied; do not push, report it instead.

### 2e.2 The push

```bash
pwd
git remote
git log --oneline -1
ls supabase/migrations/*.sql | wc -l
supabase link --project-ref wflcfgmqwymgqnuuxwqc
cat supabase/.temp/project-ref
supabase db push --linked --dry-run
```

**Stop here and send the dry-run output.** Only after it matches, run the push:

```bash
supabase db push --linked
git status --porcelain supabase/migrations/
```

| Step | Expected | If it differs |
| --- | --- | --- |
| `git log --oneline -1` | the AUDIT-099 commit, subject starting `feat(p06): P06-023 artifact` | **a stale checkout.** `git fetch <remote> arena/39eca1a8-metochat`, then `git merge --ff-only <remote>/arena/39eca1a8-metochat`; re-check |
| `ls supabase/migrations/*.sql \| wc -l` | **89** | a file is missing or extra; do not push |
| `cat supabase/.temp/project-ref` | **`wflcfgmqwymgqnuuxwqc`** | re-link; never push to an unknown ref |
| `supabase db push --linked --dry-run` | the `DRY RUN` banner, then **exactly one** file: `20270118121500_retention_mark_deletion_candidates.sql` | more than one file means the checkout is ahead of the live ledger; stop and report |
| `supabase db push --linked` | applies that one file, ledger **88 → 89** | send the output verbatim; do not retry blindly |
| `git status --porcelain supabase/migrations/` | **prints nothing** | a file was moved or edited; restore it before any re-push |

### 2e.3 What to report back, and what happens next

Send the dry-run listing, the push output, and `select count(*) from supabase_migrations.schema_migrations;`
(expected **89**). The agent then re-reads the live database **read-only** against a fresh BASE-K (§6g.0/§6g.1) and
pre-registers probe K (§6g) with every expected value before running it. Probe K's marking step writes fixtures and
flips the knob inside a self-rolling-back transaction, so it needs its own separate approval, as does its cleanup
(§7g) and the optional end-to-end retention call (K4). Deploying this file changes no observable behaviour on the
live data: the knob is closed, the predicate returns **0** rows anyway (all 23 registry objects are referenced), and
nothing is queued for a worker because no worker exists yet.


## 2f. Apply the P06-033 run-log counters (owner-run, its own approval)

> **Owner-only, one file, ALTER-only.** It adds seven columns to `retention_run_log`, comments all
> fifteen of them, and replaces `retention_run()` so the marking counters are persisted instead of
> returned into jsonb that pg_cron discards.

**This section is the owner's, not the agent's.** It applies exactly one file,
`supabase/migrations/20270118121600_retention_run_log_lifecycle_counts.sql`, under its own approval.
§2–§2e are history: their files are applied and the live ledger was **89** before this push.

| Change | Blast radius | Why it is safe |
| --- | --- | --- |
| 7 × `add column if not exists … not null default <constant>` | `retention_run_log` (18 rows) | PostgreSQL 11+ records a constant default in the catalog **without rewriting the table**; the 18 historical rows keep their values and read as 0/false, which is true — no run before this one marked anything |
| 15 column comments + table comment | catalog only | documentation; the point of the box is that no reader has to guess which number means what |
| `create or replace function retention_run()` | **replaces the daily cron body** | the diff against 20270118121500 is 4 variables, the counter extraction, 7 columns in the existing UPDATE and 3 jsonb keys; the tombstone TTL cleanup, the absent Storage sweep, MC031 and owner-only EXECUTE are untouched |

Unlike §2e, re-pushing this file is harmless: every `add column` is `if not exists`, and it writes **no
config row**, so it cannot reset the marking knob. The knob stays exactly as P06-023 shipped it —
`'false'` — and this file does not open it.

There is a **client half to this box** in the same commit (DTO, mapper, domain model, the repository's
explicit column list, and the two `commonTest` suites). **This sandbox has no JDK**, so the Kotlin is
not compiled or unit-tested here; the owner's build is the evidence for that half, and the box must not
be closed on the SQL alone.

### 2f.1 Pre-apply check (read-only, agent or owner)

Expected before the push: ledger **89** head `20270118121500`, `retention_run_log` **8** columns,
**18** rows, and the live `retention_run()` **not** yet persisting the counters.

```sql
reset role;
select (select count(*) from supabase_migrations.schema_migrations)             as ledger,
       (select version from supabase_migrations.schema_migrations
          order by version desc limit 1)                                        as head,
       (select count(*) from information_schema.columns
          where table_schema = 'public' and table_name = 'retention_run_log')    as log_columns,
       (select count(*) from public.retention_run_log)                          as runlog,
       (select count(*) from information_schema.columns
          where table_schema = 'public' and table_name = 'retention_run_log'
            and column_name = 'attachments_physically_deleted')                  as erasure_column,
       (select prosrc like '%attachments_physically_deleted%'
          from pg_proc p join pg_namespace n on n.oid = p.pronamespace
         where n.nspname = 'public' and p.proname = 'retention_run')             as run_persists_counters;
```

If `erasure_column` is **1**, this file was already applied; do not push, report it instead.

### 2f.2 The push

```bash
pwd
git remote
git log --oneline -1
ls supabase/migrations/*.sql | wc -l
supabase link --project-ref wflcfgmqwymgqnuuxwqc
cat supabase/.temp/project-ref
supabase db push --linked --dry-run
```

**Stop here and send the dry-run output.** Only after it matches, run the push:

```bash
supabase db push --linked
git status --porcelain supabase/migrations/
```

| Step | Expected | If it differs |
| --- | --- | --- |
| `git log --oneline -1` | the AUDIT-101 commit, subject starting `feat(p06): P06-033 artifact` | **a stale checkout.** `git fetch <remote> arena/39eca1a8-metochat`, then `git merge --ff-only <remote>/arena/39eca1a8-metochat`; re-check |
| `ls supabase/migrations/*.sql \| wc -l` | **90** | a file is missing or extra; do not push |
| `cat supabase/.temp/project-ref` | **`wflcfgmqwymgqnuuxwqc`** | re-link; never push to an unknown ref |
| `supabase db push --linked --dry-run` | the `DRY RUN` banner, then **exactly one** file: `20270118121600_retention_run_log_lifecycle_counts.sql` | more than one file means the checkout is ahead of the live ledger; stop and report |
| `supabase db push --linked` | applies that one file, ledger **89 → 90** | send the output verbatim; do not retry blindly |
| `git status --porcelain supabase/migrations/` | **prints nothing** | a file was moved or edited; restore it before any re-push |

Then the client half, on the owner's build machine (no JDK exists in the agent sandbox):

```bash
./gradlew :core:network:allTests :core:data:allTests --console=plain
```

### 2f.3 What to report back, and what happens next

**Observed (2026-11-09, owner-run):** the dry run listed exactly `20270118121600_retention_run_log_lifecycle_counts.sql`,
the push applied it, the ledger went **89 → 90**, and `git status --porcelain supabase/migrations/` printed nothing.
`:core:network:allTests :core:data:allTests` ended **BUILD FAILED**, and `:core:data:jvmTest` then ended
**BUILD SUCCESSFUL in 39s**. Read that pair as guidance for the next box, not as a contradiction: `core:data`'s
`commonTest` cannot compile for Kotlin/Native targets at all (a JVM-only `toSortedMap()` in
`FakeLocalDatabase.kt:189`, plus commas in backtick test names that K/N rejects), so **`allTests` on `core:data`
can never pass today** — use `:core:data:jvmTest` when the evidence you need is a common test suite, and see
AUDIT-102 for the three pre-existing defects and AUDIT-103 for why a green `jvmTest` is sufficient evidence.
`core:network`'s failure is likewise pre-existing and unrelated (`SendGroupEncryptedMessageRequestDtoTest`).



Send the dry-run listing, the push output, `select count(*) from supabase_migrations.schema_migrations;`
(expected **90**), and the Gradle result. The agent then re-reads the live database **read-only** against a
fresh BASE-L (§6h.0/§6h.1) and pre-registers probe L (§6h) with every expected value before running it.
Probe L's L2 and L3 steps invoke `retention_run()`, which appends audit rows, so each needs its own
explicit approval; L3 is self-rolling-back and leaves nothing behind. Deploying this file changes no
observable behaviour: the knob is closed, the predicate returns **0** rows on live data, and the three
worker counters are hard zeros that no code path can make non-zero.


## 2g. Apply the P06-031 dry-run report (owner-run, its own approval)

> **Owner-only, one file, one function.** It creates a read-only reporting function. It changes no
> table, no column, no config row and no existing function.

**This section is the owner's, not the agent's.** It applies exactly one file,
`supabase/migrations/20270118121700_attachment_deletion_dry_run_report.sql`, under its own approval.
§2–§2f are history: their files are applied and the live ledger was **90** before this push.

| Change | Blast radius | Why it is safe |
| --- | --- | --- |
| `create or replace function attachment_deletion_dry_run_report()` | a new catalog entry, nothing else | `LANGUAGE sql STABLE`, no `insert`/`update`/`delete` anywhere in the body, no `storage.objects` reference, no config read that it can write |
| `revoke`/`grant execute` | the new function only | same shape as the predicate and the marking step: revoked from `public`, `anon`, `authenticated`; granted to `service_role` |

**Nothing calls this function.** It is not wired into `retention_run()`, not scheduled by pg_cron, and
not reachable from any client (`rpc()` as `authenticated` fails with `42501`). Deploying it therefore
changes no behaviour at all — it adds a read the owner can choose to make. There is **no client half
to this box**: the repository has no admin surface, so the owner reviews the report by calling the
function directly.

Re-pushing the file is harmless (`create or replace`), and it writes no config row, so it cannot
disturb the marking knob.

### 2g.1 Pre-apply check (read-only)

Expected before the push: ledger **90** head `20270118121600`, and **no** report function yet.

```sql
reset role;
select (select count(*) from supabase_migrations.schema_migrations)             as ledger,
       (select version from supabase_migrations.schema_migrations
          order by version desc limit 1)                                        as head,
       (select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace
         where n.nspname = 'public'
           and p.proname = 'attachment_deletion_dry_run_report')                 as report_fn,
       (select count(*) from public.attachment_objects)                          as registry,
       (select count(*) from public.retention_run_log)                           as runlog;
```

If `report_fn` is **1**, this file was already applied; do not push, report it instead.

### 2g.2 The push

```bash
pwd
git log --oneline -1
ls supabase/migrations/*.sql | wc -l
supabase link --project-ref wflcfgmqwymgqnuuxwqc
cat supabase/.temp/project-ref
supabase db push --linked --dry-run
```

**Stop here and send the dry-run output.** Only after it matches, run the push:

```bash
supabase db push --linked
git status --porcelain supabase/migrations/
```

| Step | Expected | If it differs |
| --- | --- | --- |
| `git log --oneline -1` | the AUDIT-104 commit, subject starting `feat(p06): P06-031 artifact` | **a stale checkout.** `git fetch <remote> arena/39eca1a8-metochat`, then `git merge --ff-only <remote>/arena/39eca1a8-metochat`; re-check |
| `ls supabase/migrations/*.sql \| wc -l` | **91** | a file is missing or extra; do not push |
| `cat supabase/.temp/project-ref` | **`wflcfgmqwymgqnuuxwqc`** | re-link; never push to an unknown ref |
| `supabase db push --linked --dry-run` | the `DRY RUN` banner, then **exactly one** file: `20270118121700_attachment_deletion_dry_run_report.sql` | more than one file means the checkout is ahead of the live ledger; stop and report |
| `supabase db push --linked` | applies that one file, ledger **90 → 91** | send the output verbatim; do not retry blindly |
| `git status --porcelain supabase/migrations/` | **prints nothing** | a file was moved or edited; restore it before any re-push |

There is no Gradle step for this box — it touches no Kotlin. `tools/retention-tests` covers it with
PGlite (`npm test`, four suites).

### 2g.3 What to report back, and what happens next

Send the dry-run listing, the push output and `select count(*) from supabase_migrations.schema_migrations;`
(expected **91**). The agent then re-reads the live database **read-only** against a fresh BASE-M
(§6i.0/§6i.1) and runs probe M. **M0, M1, M2 and M4 are read-only** — M2 calls the report, which
writes nothing. **M3 is a write** (one throwaway registry fixture inside a self-rolling-back
transaction) and needs its own explicit approval, because live data has zero candidates and the
report's candidate branch cannot otherwise be exercised.


### 2h. Deploy the P06-024 worker — migration first, then secrets, then the function (owner-run)

This box is the first one that ships an **Edge Function** as well as a migration, so the repository's
standing order matters: `supabase db push` **before** `supabase functions deploy` (`supabase/README.md`).
The function calls `claim_queued_attachment_deletions` and `record_attachment_deletion_outcome`; if it is
deployed first it answers `502` until the migration exists.

**Deploying is not enabling.** The migration inserts `retention_attachment_worker_enabled = 'false'` and
every read is `is distinct from 'true'`, so after this section the worker still erases nothing: it claims
zero rows and returns `{"worker_enabled": false, "reason": "knob_closed"}`. Nothing here schedules it
either — no `pg_cron` job is created and `retention_run()` does not call it. Opening the knob is a
separate owner decision (ADR 0070 lists production enablement as open, and P06-030 keeps the P00 safety
guard closed until the whole path is validated).

#### 2h.1 Pre-apply check (read-only)

Expected before the push: ledger **91** head `20270118121700`, **no** worker function yet, and **4**
config keys.

```sql
reset role;
select (select count(*) from supabase_migrations.schema_migrations)             as ledger,
       (select version from supabase_migrations.schema_migrations
          order by version desc limit 1)                                        as head,
       (select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace
         where n.nspname = 'public'
           and p.proname in ('claim_queued_attachment_deletions',
                             'record_attachment_deletion_outcome',
                             'dispatch_attachment_deletion_worker'))            as worker_fns,
       (select count(*) from public.retention_config
         where key = 'retention_attachment_worker_enabled')                      as worker_knob,
       (select count(*) from public.retention_config)                            as cfg_keys,
       (select count(*) from public.attachment_objects)                          as registry,
       (select count(*) from public.retention_run_log)                           as runlog;
```

If `worker_fns` is **3**, this file was already applied; do not push, report it instead.

#### 2h.2 The push, the secret, and the function

```bash
pwd
git log --oneline -1
ls supabase/migrations/*.sql | wc -l
supabase link --project-ref wflcfgmqwymgqnuuxwqc
cat supabase/.temp/project-ref
supabase db push --linked --dry-run
```

**Stop here and send the dry-run output.** Only after it matches, run the push:

```bash
supabase db push --linked
git status --porcelain supabase/migrations/
```

| Step | Expected | If it differs |
| --- | --- | --- |
| `git log --oneline -1` | the P06-024 artifact commit, subject starting `feat(p06): P06-024 artifact` | **a stale checkout.** `git fetch <remote> arena/39eca1a8-metochat`, then `git merge --ff-only <remote>/arena/39eca1a8-metochat`; re-check |
| `ls supabase/migrations/*.sql \| wc -l` | **92** | a file is missing or extra; do not push |
| `cat supabase/.temp/project-ref` | **`wflcfgmqwymgqnuuxwqc`** | re-link; never push to an unknown ref |
| `supabase db push --linked --dry-run` | the `DRY RUN` banner, then **exactly one** file: `20270118121800_attachment_deletion_worker.sql` | more than one file means the checkout is ahead of the live ledger; stop and report |
| `supabase db push --linked` | applies that one file, ledger **91 → 92** | send the output verbatim; do not retry blindly |
| `git status --porcelain supabase/migrations/` | **prints nothing** | a file was moved or edited; restore it before any re-push |

Then the function. Generate the shared secret **once** and keep it out of this conversation — it is a
credential, and pasting it into chat would defeat the box's own acceptance ("credentials remain
server-only"):

```bash
deno check supabase/functions/delete-queued-attachments/index.ts
deno test supabase/functions/delete-queued-attachments/index_test.ts
openssl rand -hex 32 > /tmp/adw-secret.txt
supabase secrets set ATTACHMENT_DELETION_WORKER_SECRET="$(cat /tmp/adw-secret.txt)"
supabase functions deploy delete-queued-attachments
```

| Step | Expected | If it differs |
| --- | --- | --- |
| `deno check` | no output, exit 0 | send the errors verbatim; do not deploy an unchecked entrypoint |
| `deno test` | **14 passed**, 0 failed | a failure means the classification rule or the credential-hygiene assertions changed; send it verbatim |
| `supabase secrets set` | `Updating function secrets... done` | without this secret the function answers `500 Not configured` to everything |
| `supabase functions deploy` | `Deployed Function delete-queued-attachments` | send the output verbatim |

Send back **only**: the `deno check` result, the `deno test` summary line, the deploy line, and whether
the secret was set — never its value.

**Keep `/tmp/adw-secret.txt` until probe N has run** (§6j.3.6 needs it to invoke the function), then delete
it with §7j.3. Keep it off the repository and out of chat:

```bash
chmod 600 /tmp/adw-secret.txt
git check-ignore -v /tmp/adw-secret.txt || echo "outside the working tree, so untracked by construction"
```

Optional, only if the SQL dispatch path is wanted (`dispatch_attachment_deletion_worker()`); probe N
invokes the function directly and does not need it. The value must be **the same** secret as above, so
keep `/tmp/adw-secret.txt` until this is done:

```sql
select vault.create_secret('https://wflcfgmqwymgqnuuxwqc.supabase.co/functions/v1/delete-queued-attachments', 'attachment_deletion_worker_url');
select vault.create_secret('<the same value as ATTACHMENT_DELETION_WORKER_SECRET>', 'attachment_deletion_worker_secret');
select name from vault.decrypted_secrets where name like 'attachment_deletion_worker%' order by name;
```

Expected: two names. Without them the dispatch function raises a warning and returns
`{"dispatched": false, "reason": "vault_secrets_missing"}` instead of failing its caller. **Never select
`decrypted_secret` itself** — the name list is the check.

There is no Gradle step for this box: it touches no Kotlin.

#### 2h.3 What to report back, and what happens next

Send the dry-run listing, the push output, `select count(*) from supabase_migrations.schema_migrations;`
(expected **92**), the `deno check`/`deno test` results and the deploy line. The agent then re-reads the
live database **read-only** against a fresh BASE-N (§6j.0/§6j.1).

Your report is **not** the only evidence for the function half, and the agent must not treat it as such. Two
Management API calls reach what SQL cannot: `list_edge_functions` shows whether `delete-queued-attachments`
exists, is `ACTIVE`, and carries the `verify_jwt = false` that `supabase/config.toml` declares; `list_secrets`
shows whether `ATTACHMENT_DELETION_WORKER_SECRET` is present and when it was set. Both return **digests**, not
secret values, so nothing sensitive is transcribed into the runbook — and the agent must never ask for, or
record, a value. What neither call can prove is that the deployed bundle matches the repository's `index.ts`
(the API returns `body: null` and a digest of the compressed bundle), nor that the secret's value matches
`/tmp/adw-secret.txt`. Those two are settled only by N3.6 answering instead of returning `401`/`500`. **N0, N1 and N4 are read-only.**
**N2 calls a write-capable function** in its closed state and needs its own approval. **N3 is the only
step in this entire audit that erases a byte**, and it erases a throwaway fixture the owner uploaded for
that purpose — it needs its own explicit approval and it is the last step, not the first.


## 3. Probe A — deferred constraint trigger, definer rollback, revoked EXECUTE

The cheapest and most decisive test, and it needs **no** message data. It builds a throwaway table that
mirrors P06-009's construction exactly — `create constraint trigger … deferrable initially deferred`,
`security definer`, `set search_path = ''`, EXECUTE revoked from every role — and then writes to it as a
client role.

```sql
create table public.p06_probe (id int primary key, note text);

create or replace function public.p06_probe_guard()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    raise exception 'p06_probe fired: current_user=% session_user=%', current_user, session_user;
    return null;
end;
$$;

create constraint trigger p06_probe_trg
    after insert on public.p06_probe
    deferrable initially deferred
    for each row execute function public.p06_probe_guard();

revoke all on function public.p06_probe_guard() from public, anon, authenticated, service_role;

alter table public.p06_probe enable row level security;
grant select, insert on public.p06_probe to authenticated;
create policy p06_probe_all on public.p06_probe
    for all to authenticated using (true) with check (true);
```

Now the observation, as one session:

```sql
begin;
set role authenticated;
insert into public.p06_probe values (1, 'deferred probe');   -- A1: expected to SUCCEED (1 row)
commit;                                                      -- A2: expected to RAISE here
```

```sql
select count(*) from public.p06_probe;                       -- A3: expected 0
```

| # | Expected on PostgreSQL 17 | What a PASS proves |
| --- | --- | --- |
| A1 | the insert itself succeeds and reports 1 row | the check is genuinely deferred, not immediate |
| A2 | `commit` raises `p06_probe fired: current_user=postgres session_user=postgres`. **`session_user` stays `postgres`** — `SET ROLE` changes only `current_user`, so a dashboard/connector session can never show `session_user=authenticated`; only a genuine PostgREST connection would | a deferred constraint trigger fires **at commit**, and it fires for a client role even though EXECUTE was revoked from that role (AUDIT-075 assumptions (a) and (b)) |
| A3 | 0 rows | the commit-time failure rolled back the **whole** transaction, including the row the client role had already inserted |
| A2 detail | `current_user` is the definer (`postgres`); `session_user` is the **login** role — `postgres` through the connector, `authenticated` only on a real client connection | the trigger body runs in definer context — which is why the rollback question matters for P06-009's primitives |

Two two-minute variants make "deferred" distinguishable from "broken":

```sql
-- A4: same insert, but immediate in this transaction -> the error must move to the INSERT
begin;
set role authenticated;
set constraints p06_probe_trg immediate;
insert into public.p06_probe values (2, 'immediate');   -- expected: RAISES here
rollback;

-- A5: deferred and rolled back -> the trigger must NOT fire at all
begin;
set role authenticated;
insert into public.p06_probe values (3, 'rolled back');
rollback;                                                -- expected: no exception anywhere
select count(*) from public.p06_probe;                   -- expected 0
```

**Recorded run, 2026-11-10 — agent, through the Supabase connector (AUDIT-081): PASS.** Construction verified
first: trigger present, `prosecdef = true`, `proconfig = {"search_path=\"\"}"`, **0** EXECUTE grants left to
`public/anon/authenticated/service_role`, RLS enabled, `tgdeferrable/tginitdeferred = true/true`. A1 the insert
succeeded inside the transaction (1 row visible, `current_user=authenticated`, `session_user=postgres`); A2
`commit` raised `ERROR: P0001: p06_probe fired: current_user=postgres session_user=postgres`, CONTEXT
`PL/pgSQL function public.p06_probe_guard() line 3 at RAISE`; A3 count **0** — the commit-time failure rolled
back the whole transaction; A4 with `set constraints p06_probe_trg immediate` the same exception moved to the
INSERT and no row persisted; A5 deferred + `rollback` raised nothing. The connector cannot produce a genuine
`session_user=authenticated` session, so that half of assumption (b) remains untested by this probe.

**Record verbatim:** whether the SQL Editor surfaces the commit-time error or reports success and swallows
it. Some consoles do swallow it, which is exactly why A3 exists — and if your console swallows it, say so,
because then "no error shown" is not evidence of anything.

If `set role authenticated` fails with `permission to set role "authenticated"`, record that instead and
stop probe A: it means the dashboard role is not a member of the client roles, and the client-role half of
assumption (b) then needs a real PostgREST call (an insert through the API with a dev JWT) rather than
`set role`.

## 4. Probe B — constraint-name conflict targets resolve, and the FK fails closed

This exercises P06-009's primitives and therefore both named conflict targets, with no message data:

```sql
-- B1: first registration
select public.register_attachment_object(
    'chat-media', 'p06-probe/b/object.bin', 'message_attachment', null,
    'application/octet-stream', 1) as first_id;

-- B2: the same call again -> must return the SAME uuid, not an error and not a second row
select public.register_attachment_object(
    'chat-media', 'p06-probe/b/object.bin', 'message_attachment', null,
    'application/octet-stream', 1) as second_id;

select count(*) from public.attachment_objects
 where bucket_id = 'chat-media' and object_path = 'p06-probe/b/object.bin';   -- B3: expected 1
```

```sql
-- B4: idempotent reference insert (run twice)
select public.attach_object_reference(
    (select id from public.attachment_objects where object_path = 'p06-probe/b/object.bin'),
    'message_attachment', 'p06-probe/b');
select public.attach_object_reference(
    (select id from public.attachment_objects where object_path = 'p06-probe/b/object.bin'),
    'message_attachment', 'p06-probe/b');

select count(*) from public.attachment_object_references
 where reference_id = 'p06-probe/b';                                          -- B5: expected 1
```

```sql
-- B6: a reference to an object that does not exist must RAISE (this is the fail-closed part)
select public.attach_object_reference(gen_random_uuid(), 'message_attachment', 'p06-probe/dangling');

-- B7: a client role must not be able to call any of this
begin;
set role authenticated;
select public.register_attachment_object(
    'chat-media', 'p06-probe/b/denied.bin', 'message_attachment', null, null, null);
rollback;                                                                     -- expected: permission denied
```

A PASS on B1–B5 means `on conflict on constraint attachment_objects_bucket_path_key` and
`on conflict on constraint attachment_object_references_key` **resolve on PostgreSQL 17** (AUDIT-075
assumption (c), and P06-004's first unknown, since its backfill uses both). The failure shape to record if
it does not resolve is `there is no unique or exclusion constraint matching the ON CONFLICT specification`.

**Record B6's exact exception text and `SQLSTATE`.** P06-010 has to turn that into a typed client failure, so
what a client will actually see through PostgREST is an input to that task. B6 does **not** test the
reason-token privacy claim: that claim (`20270118120700_attachment_reference_capture.sql:355`) is about
**trigger** exception text, while B6 exercises the foreign key. The claim is checked at **D1** (§6) and **F13**
(§6b). What B6 does establish — recorded 2026-11-10, AUDIT-081 — is SQLSTATE **23503**, message `insert or
update on table "attachment_object_references" violates foreign key constraint
"attachment_object_references_object_id_fkey"`, DETAIL `Key (object_id)=(<the caller's own uuid>) is not
present in table "attachment_objects".` The DETAIL echoes only the uuid the caller supplied and never the
`reference_id`, which is the field that carries a message id or an account id.

**Recorded run, 2026-11-10 — agent, through the connector (AUDIT-081): B1–B7 all PASS.** B1 and B2 returned
the *same* uuid and B3 found one row, so `on conflict on constraint attachment_objects_bucket_path_key`
resolves on PostgreSQL **17.11**; B4/B5 gave one reference row for two calls, so
`attachment_object_references_key` resolves too; B7 as `authenticated` gave **42501** `permission denied for
function register_attachment_object` and the same for `attach_object_reference`, with no rows created.

## 5. Probe C — the backfill selects, progresses and reports honestly

This is the probe that produces P06-004's acceptance evidence ("live synthetic references are preserved").

### 5.1 Two throwaway identities

`public.profiles.id` is a foreign key into `auth.users(id)`, so synthetic identities need real auth users —
a profile row cannot be invented on its own. The single project has **5** profiles (read 2026-11-10), so
there are two options, and the choice is recorded rather than left implicit:

```sql
select count(*) from public.profiles;                 -- 5 on 2026-11-10
select id, created_at, avatar_url is null as no_avatar
from public.profiles order by created_at limit 2;     -- RECORD which two ids the probes will anchor to
```

**Option A — anchor to two existing profiles (what §5.2 and §6a do).** This writes **nothing** to the profile
rows: the fixtures only insert new `conversations`, `messages`, `message_attachments`, `sticker_packs`,
`sticker_pack_items` and `dsar_export_jobs` rows that *reference* those ids, and §7 deletes exactly those new
rows. The cost is that synthetic rows are briefly associated with real (expendable) user ids. **The pair must be
chosen collision-safely:** on 2026-11-10 the two oldest profiles already had a direct conversation between
them, so §5.2's insert died on `conversations_direct_key_key` (23505). §5.2 now takes the first pair, in
`created_at` order, that has **no** existing direct conversation — that day
`6e80c3c9-49f0-4964-8de1-58c44f528e01` and `c00236e8-8cfb-49b7-a55c-ab8b8f2c9542` (AUDIT-081).

**Option B — create two throwaway users** in the dashboard (**Authentication → Users → Add user**, e.g.
`p06-probe-1@metochat.invalid` and `p06-probe-2@metochat.invalid`, no confirmation email); the
`handle_new_user` trigger on `auth.users` creates their `profiles` rows, and §7 deletes both users. This is
the lower-association option and is preferred if the owner wants no synthetic row touching a real identity.
The agent cannot perform it through the connector: creating an auth user by direct SQL insert bypasses
GoTrue, so it is a dashboard step.

Whichever is chosen, **record the two ids in the reply**, because every later expectation is a delta against
them. Probe F (§6b) deliberately does **not** reuse the same selection rule — see §6b.2, which picks profiles
whose `avatar_url` is NULL so that no existing avatar is overwritten.

### 5.2 Synthetic relational rows

Run this as the dashboard's `postgres` role, **not** as a client role: `message_attachments` has RLS
enabled with a SELECT policy for participants and **no INSERT policy**, so an `authenticated` insert would
silently affect 0 rows and the probe would look like a backfill bug.

Three BEFORE INSERT triggers on `public.messages` shape what a legal synthetic row is, and they were read
rather than assumed:

- `messages_qr_ciphertext_guard` (`20270118120000_restore_qr_e2ee.sql`) rejects any row that is not
  `is_encrypted = true` (unless `kind = 'system'` or `deleted_at` is set) — **so a plaintext synthetic
  message is impossible**, which is itself worth knowing;
- `messages_group_encryption_guard` (`20261122120000_group_message_acceptance.sql`) additionally requires
  `signature` and `group_epoch` for a **group** conversation with `group_e2ee_enabled` — and new groups
  default to enabled, so the probe uses a **direct** conversation to stay out of that path;
- `messages_refuse_blocked` (`20261025120000_user_relationships.sql`) refuses a direct message between
  users who block each other — two fresh users pass trivially.

`e2ee_content_exclusivity` then requires `body is null` with non-empty `ciphertext`, `nonce` and
`sender_key_id`, and `messages_body_by_kind` agrees. The values below are **fake ciphertext** — they only
have to be non-empty, and nothing decrypts them.

```sql
do $$
declare
    v_a    uuid;
    v_b    uuid;
    v_conv uuid;
    v_msg  uuid;
begin
    select p.id, q.id into v_a, v_b
    from public.profiles p
    join public.profiles q on q.created_at > p.created_at
    where not exists (
        select 1 from public.conversations c
        where c.kind = 'direct'
          and c.direct_key = least(p.id, q.id)::text || ':' || greatest(p.id, q.id)::text)
    order by p.created_at, q.created_at
    limit 1;
    if v_a is null or v_b is null then
        raise exception 'probe C needs two profiles with no direct conversation between them';
    end if;

    insert into public.conversations (kind, direct_key, created_by)
    values ('direct', least(v_a, v_b)::text || ':' || greatest(v_a, v_b)::text, v_a)
    returning id into v_conv;

    insert into public.messages (
        conversation_id, sender_id, client_id, kind,
        is_encrypted, ciphertext, nonce, sender_key_id
    ) values (
        v_conv, v_a, gen_random_uuid(), 'image',
        true, 'p06-probe-fake-ciphertext', 'p06-probe-fake-nonce', 'p06-probe-fake-sender-key'
    ) returning id into v_msg;

    insert into public.message_attachments
        (message_id, position, storage_path, mime_type, size_bytes, thumbnail_path)
    values
        (v_msg, 0, 'p06-probe/c/primary.bin', 'application/octet-stream', 1, 'p06-probe/c/poster.bin'),
        (v_msg, 1, 'p06-probe/c/second.bin',  'application/octet-stream', 2, null);

    raise notice 'probe C: conversation=% message=%', v_conv, v_msg;
end $$;
```

**Running this through the connector rather than the SQL Editor:** `raise notice` is not returned by the API,
so the ids have to be captured another way — add
`perform set_config('p06.c1_conv', v_conv::text, true);` (and the same for `v_msg`) inside the block and read
them back with `current_setting('p06.c1_conv')` in a later statement **of the same call**. Two connector facts
make that work and shape every probe below: each call is wrapped in **one transaction**, so `set local role`
lasts to the end of that call, and a multi-statement call returns only its **last** result set — which is why
the probes collect intermediate results into a `create temp table … on commit drop` and select from it last.
Plain `set role` is *session*-scoped and can survive into a pooled connection, so every probe call starts with
`reset role;`.

**C1 — record that this insert succeeded with the gate closed.** P06-009's deferred guard is attached to
`message_attachments` right now, so a successful insert is an observation: a closed gate does not
interfere with the existing write path. Note the deferred event it registered anyway.

If any statement is rejected, **record the exception verbatim and stop** — a guard you did not expect is a
finding, not an obstacle to paper over.

### 5.3 The backfill, one row at a time

```sql
select public.attachment_backfill_status();                 -- C2: expect rows_incomplete = 2
select public.backfill_message_attachment_objects(1);       -- C3: batch of ONE attachment row
select public.backfill_message_attachment_objects(1);       -- C4: second batch
select public.backfill_message_attachment_objects(500);     -- C5: must now be a no-op
select public.attachment_backfill_status();                 -- C6: expect rows_incomplete = 0
```

| # | Expected | What a PASS proves |
| --- | --- | --- |
| C2 | `attachment_rows_total = 2`, `rows_complete = 0`, `rows_incomplete = 2`, `rows_missing_primary_object = 2`, `rows_missing_primary_reference = 0`, `rows_with_thumbnail = 1`, `rows_missing_thumbnail_object = 1`, `rows_missing_thumbnail_reference = 0`; and `registry_objects_total = 1` / `registry_physical_state_unknown = 1` — that one row is probe B's, since the report counts the whole registry, not just probe C's paths | the four-gap predicate really enumerates the incomplete rows (P06-004's second unknown) |
| C3 | `attachment_rows_processed = 1`, `objects_registered = 1` (the primary), `references_written = 1`, `thumbnail_objects_registered = 1` (the poster), `thumbnail_references_written = 1`, `batch_limit = 1`, `rows_still_incomplete = 1`, `physical_state_written = "unknown"`, `completed = false` | one batch does exactly one row's worth of work, and the poster is counted as a thumbnail rather than folded into the primary counters |
| C4 | `attachment_rows_processed = 1`, `objects_registered = 1`, `references_written = 1`, thumbnail counts 0, `rows_still_incomplete = 0`, `completed = true` | **the cursor makes progress** instead of re-selecting the first row forever (P06-004's third unknown). If C4 reports `attachment_rows_processed = 0` while C6 still shows incomplete rows, the cursor is stuck — that is a FAIL, record both JSON documents |
| C5 | `attachment_rows_processed = 0`, all counters 0, `completed = true` | idempotency: re-running is a no-op, not a duplicate |
| C6 | `attachment_rows_total = 2`, `rows_complete = 2`, `rows_incomplete = 0`, all four `rows_missing_*` counters 0, `registry_objects_total = 4` (probe B's one row plus probe C's three) and `registry_physical_state_unknown = 4` | "is the backfill finished?" is now a query, and every registered object still says the bytes are unverified |

Then check **what** was written, not just how much:

```sql
select object_path, object_class, lifecycle_state, physical_state,
       content_type, size_bytes, owner_uuid is not null as has_owner, uploaded_at
from public.attachment_objects
where object_path like 'p06-probe/c/%'
order by object_path;                                       -- C7: expect exactly 3 rows

select reference_class, reference_id
from public.attachment_object_references
where object_id in (select id from public.attachment_objects where object_path like 'p06-probe/c/%')
order by reference_class, reference_id;                     -- C8: expect exactly 3 rows
```

C7 must show: three rows, all `object_class = 'message_attachment'`, all `lifecycle_state = 'uploaded'`,
all **`physical_state = 'unknown'`**, `has_owner = true` for all three, and for `poster.bin`
`content_type` and `size_bytes` **NULL** while the other two carry the values from `message_attachments`.
C8 must show `message_attachment` for `…/0` and `…/1`, plus `message_attachment_thumbnail` for `…/0` only.

```sql
-- C9: uploaded_at must equal the MESSAGE timestamp, not the backfill time
select m.created_at as message_created_at, o.object_path, o.uploaded_at,
       o.uploaded_at = m.created_at as matches_message
from public.attachment_objects o
join public.message_attachments a on a.storage_path = o.object_path or a.thumbnail_path = o.object_path
join public.messages m on m.id = a.message_id
where o.object_path like 'p06-probe/c/%';                   -- expect matches_message = true everywhere
```

```sql
-- C10: SECURITY DEFINER with an empty search_path, called by the role that will really call it
begin;
set role service_role;
select public.backfill_message_attachment_objects(10);      -- expected: succeeds, all counters 0
select public.attachment_backfill_status();                 -- expected: succeeds
commit;

-- C11: a client role must be refused outright
begin;
set role authenticated;
select public.attachment_backfill_status();                 -- expected: permission denied for function
rollback;
```

A failure in C10 shaped like `relation "public.message_attachments" does not exist` or any `search_path`
error means the schema qualification inside the function is wrong — record it verbatim; that is P06-004's
fourth unknown failing.

**Recorded run, 2026-11-10 — agent, through the connector (AUDIT-081): C1–C11 all PASS**, every counter
matching the table above, including C4's `attachment_rows_processed = 1` with `rows_still_incomplete = 0` and
`completed = true` (the cursor progresses — P06-004's third unknown closed) and C10 succeeding as
`service_role` with all counters 0 (schema qualification is correct — P06-004's fourth unknown closed). C11 as
`authenticated` gave **42501** `permission denied for function attachment_backfill_status`. C9 confirmed
`uploaded_at` equals the **message** timestamp on all three objects, not the backfill time. One observation
beyond the table: C1 left the registry at its pre-existing **1** row, so a closed gate registers nothing —
the two new attachments stayed unregistered until the backfill ran, which is exactly the gap §9 describes.

### 5.4 Preservation, stated plainly

C3–C9 together are the observation P06-004's acceptance asks for: two live synthetic attachment rows
existed, the backfill ran, and afterwards both rows are still there (`select count(*) from
public.message_attachments where storage_path like 'p06-probe/c/%';` → 2) with their references
represented. Nothing was deleted, and no object that lacks a relational reference was registered — the
bucket was never enumerated, so `p06-probe/b/object.bin` from probe B is the only other registry row and it
got there through an explicit call, not through a guess.

## 6. Probe D — the guard in force (optional, and it does not close P06-009)

Only in the single project, and revert the gate afterwards. This observes the mechanism P06-009 wrote; it does
**not** satisfy P06-009's acceptance, because that is about `public.send_message` capturing in the same
transaction, which still does not happen.

```sql
update public.attachment_lifecycle_config
   set value = 'true', updated_at = now()
 where key = 'attachment_reference_guard_enabled';
select key, value from public.attachment_lifecycle_config;   -- D0: expected 'true'
```

```sql
-- D1: an UNREGISTERED path must be refused at commit
begin;
insert into public.message_attachments (message_id, position, storage_path, mime_type, size_bytes)
select id, 2, 'p06-probe/d/unregistered.bin', 'application/octet-stream', 3
from public.messages where is_encrypted and ciphertext = 'p06-probe-fake-ciphertext';
commit;                                                      -- expected: RAISES at commit

select count(*) from public.message_attachments
 where storage_path = 'p06-probe/d/unregistered.bin';        -- D2: expected 0
```

```sql
-- D3: a REGISTERED + REFERENCED path must be accepted
begin;
select public.register_attachment_object(
    'chat-media', 'p06-probe/d/registered.bin', 'message_attachment', null,
    'application/octet-stream', 4);
select public.attach_object_reference(
    (select id from public.attachment_objects where object_path = 'p06-probe/d/registered.bin'),
    'message_attachment',
    (select id::text || '/4' from public.messages
      where is_encrypted and ciphertext = 'p06-probe-fake-ciphertext'));
insert into public.message_attachments (message_id, position, storage_path, mime_type, size_bytes)
select id, 4, 'p06-probe/d/registered.bin', 'application/octet-stream', 4
from public.messages where is_encrypted and ciphertext = 'p06-probe-fake-ciphertext';
commit;                                                      -- expected: succeeds

select count(*) from public.message_attachments
 where storage_path = 'p06-probe/d/registered.bin';          -- D4: expected 1
```

**Record D1's exception text and `SQLSTATE` verbatim.** The header claims it contains a reason token
(`missing_registry`, `deletable_state`, `missing_reference`) and never a path, message id or account id,
because a trigger's `raise` reaches the client through PostgREST — D1 is where that privacy claim is
checked, and P06-010 needs the exact string.

Then put the gate back and prove it:

```sql
update public.attachment_lifecycle_config
   set value = 'false', updated_at = now()
 where key = 'attachment_reference_guard_enabled';
select key, value from public.attachment_lifecycle_config;   -- D5: expected 'false'
```

Note also that D1 shows the *deferred* trigger refusing at commit, which is the behaviour probe A
established in isolation — so if A passed and D1 fails, the difference is in P06-009's function body, not
in the deferral mechanism.

**Recorded run, 2026-11-10 — agent, through the connector (AUDIT-081): D0–D5 all PASS.** D1 refused at commit
with SQLSTATE **P0001** and the message `attachment guard: missing_registry (message_attachment)`, CONTEXT
`PL/pgSQL function public.enforce_message_attachment_registration() line 29 at RAISE`, and **no DETAIL** — so
the reason-token claim holds: a token and a class, never a path, message id or account id. D2 found 0 rows.
D3/D4 committed with the gate open and left 1 row, registry 4→5, references 4→5. D5 restored `'false'`; the
gate was open for **57.5 seconds** (12:18:45.861763 → 12:19:43.349594 UTC). Reading `pg_trigger` afterwards
also answered **P00-099's first runtime observation**: `journal_objects_delete` *is* attached to the
platform-owned `storage.objects` (AFTER DELETE, enabled `'O'`), and
`message_attachment_registration_guard` is AFTER INSERT with `tgdeferrable/tginitdeferred = true/true`.
P00-099's other two observations — whether the journal trigger fires for a **client-role** delete despite
revoked EXECUTE, and whether a forced journal failure aborts the delete — both need a real delete on
`storage.objects` and therefore stay **owed** pending their own approval.

## 6a. Probe E — group-photo capture and backfill (P06-005)

This is the probe that produces P06-005's acceptance evidence ("group photos no longer depend on an
unrelated message-attachment row for lifetime"). It observes four things a parser cannot: that a
`SECURITY DEFINER` **trigger** with an empty `search_path` may read `storage.objects` and call
`storage.foldername`; that P06-009's two primitives are callable from inside it although EXECUTE was
revoked from every client role; that an `AFTER` trigger on `conversations` fires at all for a row updated
by the dashboard role; and that the drop-then-attach ordering really leaves one reference per
conversation.

Run it **after** §6, so the gate is closed again when you start. Everything here runs as the dashboard
`postgres` role unless a step says otherwise, because `conversations` has RLS and an `authenticated`
update from a session that is not a participant would silently affect 0 rows.

### 6a.1 Baseline, before any fixture

```sql
select key, value from public.attachment_lifecycle_config;  -- expected 'false' (§6 D5 closed it)
select public.group_photo_backfill_status();                -- E0: RECORD THIS JSON as BASE
```

The single project may already contain real group conversations with photos (it had **0** on 2026-11-10, but
that is a reading, not a guarantee), so **every expectation below is
a delta against BASE**, not an absolute. Paste E0's JSON verbatim.

### 6a.2 Fixtures, created with the gate CLOSED

Three group conversations, two participants each (the two profiles from §5.1), and four catalog rows in
`chat-media`. The paths follow the real format `set_group_photo` enforces —
`<conversation_id>/<user_id>/<photo_id>/group-photo.jpg`, three folder segments — so segment 2 is the
uploader, which is where the trigger derives `owner_uuid` from.

```sql
do $$
declare
    v_a uuid; v_b uuid;
    v_g uuid; v_g1 uuid; v_g2 uuid; v_g3 uuid;
    v_i int;
    v_paths text[] := array[null,null,null,null];
begin
    select id into v_a from public.profiles order by created_at limit 1;
    select id into v_b from public.profiles order by created_at offset 1 limit 1;
    if v_a is null or v_b is null then
        raise exception 'probe E needs the two profiles from section 5.1';
    end if;

    for v_i in 1..3 loop
        insert into public.conversations (kind, title, created_by)
        values ('group', 'p06-probe-e' || v_i, v_a)
        returning id into v_g;
        -- There is no admins table: `role` is a column on conversation_participants with
        -- check (role in ('admin','member')), default 'member'
        -- (20261015120400_group_conversations.sql:12-14), and set_group_photo requires 'admin'
        -- (20261015120800_group_photos_and_membership_events.sql:31-37).
        insert into public.conversation_participants (conversation_id, user_id, role)
        values (v_g, v_a, 'admin'), (v_g, v_b, 'member');
        if v_i = 1 then v_g1 := v_g; elsif v_i = 2 then v_g2 := v_g; else v_g3 := v_g; end if;
    end loop;

    -- Four catalog rows, owned by v_a, image metadata, sizes set_group_photo would accept.
    v_paths[1] := v_g1::text || '/' || v_a::text || '/p06-probe-e1/group-photo.jpg';
    v_paths[2] := v_g2::text || '/' || v_a::text || '/p06-probe-e2/group-photo.jpg';
    v_paths[3] := v_g3::text || '/' || v_a::text || '/p06-probe-e3/group-photo.jpg';
    v_paths[4] := v_g3::text || '/' || v_a::text || '/p06-probe-e4/group-photo.jpg';

    for v_i in 1..4 loop
        insert into storage.objects (bucket_id, name, owner_id, metadata)
        values ('chat-media', v_paths[v_i], v_a::text,
                jsonb_build_object('mimetype', 'image/png', 'size', 1000 + v_i));
    end loop;

    -- Two photos set WITH THE GATE CLOSED: these are the backfill's targets.
    update public.conversations set group_photo_path = v_paths[1] where id = v_g1;
    update public.conversations set group_photo_path = v_paths[2] where id = v_g2;

    raise notice 'probe E: g1=% g2=% g3=% owner=%', v_g1, v_g2, v_g3, v_a;
end $$;
```

**E1 — if any of those inserts is refused, record the message verbatim.** `storage.objects` is a
platform-owned table with its own policies; the SQL Editor role normally writes it, but if a policy or
trigger refuses, the fallback is to run the rest of probe E with **no** catalog rows at all. Then E4
legitimately expects `content_type` and `size_bytes` NULL and `uploaded_at = now()` — the trigger's
metadata read is written to tolerate absence. That fallback still proves capture, ordering, owner
derivation and the gate; it does not prove the metadata copy, and you should say which of the two you ran.

### 6a.3 The closed gate is a closed gate

```sql
select count(*) from public.attachment_objects
 where object_path like '%p06-probe-e%';                       -- E2: expected 0
select count(*) from public.attachment_object_references
 where reference_class = 'conversation_group_photo'
   and object_id in (select id from public.attachment_objects
                      where object_path like '%p06-probe-e%'); -- E3: expected 0
```

**E2/E3 are the most important numbers in this probe.** The two `UPDATE`s above are exactly what
`set_group_photo` does to the column, and nothing was registered — that is the claim in the file header
that applying it changes no behaviour until the gate is opened. If either count is non-zero, the gate is
not closed or the trigger is not gated, and that is a finding: stop and report it.

### 6a.4 Live capture, gate open

```sql
update public.attachment_lifecycle_config
   set value = 'true', updated_at = now()
 where key = 'attachment_reference_guard_enabled';
select key, value, updated_at from public.attachment_lifecycle_config;   -- E4: expected 'true'
```

**Read `updated_at` here and paste it.** §6a.8 overwrites it, so this is the only chance to measure how long
the gate stayed open — the 2026-11-10 run captured the value but not the timestamp, and that window is
therefore unmeasured for probe E (probe D's was 57.5 seconds because it was read immediately).

```sql
-- E5: first photo on G3, captured live
update public.conversations
   set group_photo_path = (select name from storage.objects
                            where bucket_id = 'chat-media' and name like '%p06-probe-e3%')
 where title = 'p06-probe-e3';

select o.object_path, o.object_class, o.lifecycle_state, o.physical_state,
       o.content_type, o.size_bytes, o.owner_uuid,
       o.uploaded_at = so.created_at as uploaded_matches_catalog
from public.attachment_objects o
join storage.objects so on so.bucket_id = o.bucket_id and so.name = o.object_path
where o.object_path like '%p06-probe-e3%';
```

| # | Expected | What a PASS proves |
| --- | --- | --- |
| E5 row | `object_class = 'group_photo'`, `lifecycle_state = 'uploaded'`, `physical_state = 'unknown'`, `content_type = 'image/png'`, `size_bytes = 1003`, `uploaded_matches_catalog = true` | the definer trigger may read `storage.objects` metadata and `created_at` with `search_path = ''`, and a catalog row is still **not** treated as proof of bytes |
| E5 owner | `owner_uuid` equals the §5.1 first profile's id | segment 2 of the path is the uploader, derived without a catalog lookup and without the session |

```sql
-- E6: replacement. The old reference must be dropped, the old OBJECT must survive.
update public.conversations
   set group_photo_path = (select name from storage.objects
                            where bucket_id = 'chat-media' and name like '%p06-probe-e4%')
 where title = 'p06-probe-e3';

select o.object_path, o.lifecycle_state,
       (select count(*) from public.attachment_object_references r
         where r.object_id = o.id) as reference_count
from public.attachment_objects o
where o.object_path like '%p06-probe-e%'
order by o.object_path;
```

| # | Expected | What a PASS proves |
| --- | --- | --- |
| E6 rows | two rows: `…e3` with `reference_count = 0` and `lifecycle_state = 'uploaded'`; `…e4` with `reference_count = 1` | dropping a reference is **not** deletion permission: the replaced object keeps its registry row and its state, and only this class+subject was touched |
| E6 ordering | exactly one reference for G3, pointing at `…e4` | the drop runs before the attach — both share the subject `<conversation_id>`, so the reverse order would have deleted the reference just written |

### 6a.5 Optional: the real writer path

E5/E6 update the column directly, which is what `set_group_photo` ends up doing; the trigger sees the same
row transition either way. Driving the RPC as a client role additionally proves the capture happens inside
the same transaction as a real group-photo change:

```sql
begin;
set role authenticated;
-- `SET x = <expression>` is not valid SQL (SET takes a literal), so this uses set_config with
-- is_local = true: the claim lives only inside this transaction.
select set_config('request.jwt.claims', json_build_object(
    'sub', (select id::text from public.profiles order by created_at limit 1),
    'role', 'authenticated')::text, true);
select public.set_group_photo(
    (select id from public.conversations where title = 'p06-probe-e3'),
    (select name from storage.objects where name like '%p06-probe-e4%'));
commit;
select count(*) from public.attachment_object_references
 where reference_class = 'conversation_group_photo'
   and reference_id = (select id::text from public.conversations
                        where title = 'p06-probe-e3');   -- E7: expected 1 (unchanged, idempotent)
```

Setting the **same** path again is the point: the trigger's `is distinct from` test means no churn, and the
reference count stays 1. If `set role authenticated` is refused (as §3 warns it may be), record that and
skip E7 — E5/E6 already cover the mechanism.

### 6a.6 The backfill, one conversation at a time

```sql
select public.group_photo_backfill_status();          -- E8: rows_incomplete = BASE + 2, rows_missing_object = BASE + 2
select public.backfill_group_photo_objects(1);        -- E9: batch of ONE conversation
select public.backfill_group_photo_objects(1);        -- E10: second batch
select public.backfill_group_photo_objects(500);      -- E11: must now be a no-op
select public.group_photo_backfill_status();          -- E12: rows_incomplete = BASE
```

| # | Expected | What a PASS proves |
| --- | --- | --- |
| E8 | `group_conversations_with_photo = BASE + 3`, `rows_complete = BASE_complete + 1`, `rows_incomplete = BASE + 2`, `rows_missing_object = BASE + 2`, `rows_missing_reference = 0` | the two-gap predicate really enumerates the conversations whose photo was never captured |
| E9 | `conversations_processed = 1`, `objects_registered = 1`, `references_written = 1`, `rows_still_incomplete = BASE + 1`, `physical_state_written = 'unknown'`, `catalog_read = false`, `completed = false` | the cursor takes exactly one row and reports honestly |
| E10 | `rows_still_incomplete = BASE`, and `completed = true` **only if BASE was 0** — otherwise `false`, which is correct and not a defect | progress, not re-selection of the same row |
| E11 | `conversations_processed = 0`, `objects_registered = 0`, `references_written = 0`, `rows_still_incomplete = BASE` | idempotency: a completed backfill does nothing |
| E12 | `rows_incomplete = BASE`, `registry_group_photo_objects = BASE_objects + 4`, `registry_group_photo_references = BASE_refs + 3`, `registry_group_photo_physical_unknown` up by 4 | the report counts the whole class, and every registered photo is `unknown` — no Storage call was made anywhere in this probe |

### 6a.7 Provenance: the two paths must differ

```sql
select o.object_path,
       o.content_type, o.size_bytes, o.owner_uuid,
       o.uploaded_at = c.created_at          as uploaded_equals_conversation_created,
       o.uploaded_at = so.created_at         as uploaded_equals_catalog_created
from public.attachment_objects o
join public.conversations c on c.group_photo_path = o.object_path
left join storage.objects so on so.bucket_id = o.bucket_id and so.name = o.object_path
where o.object_path like '%p06-probe-e%'
order by o.object_path;
```

**E13:** the two backfilled rows (`…e1`, `…e2`) must show `content_type`/`size_bytes` NULL and
`uploaded_equals_conversation_created = true`; the live-captured row (`…e4`) must show `image/png`, a size,
and `uploaded_equals_catalog_created = true`. That single query separates the two design decisions the
header argues for: the capture path copies what `set_group_photo` already validated, the backfill admits it
knows nothing about metadata and uses `conversations.created_at` as a **lower bound** rather than `now()`,
which would fabricate a date.

**Only the metadata half of E13 discriminates as §6a.2 is written.** The fixture creates the conversations and
the `storage.objects` rows inside **one** transaction, and PostgreSQL's `now()` is the *transaction* timestamp,
so `conversations.created_at` and `storage.objects.created_at` come out **identical** — on 2026-11-10 both
booleans were `true` on all three rows, which satisfies the wording above and still proves nothing about
provenance (AUDIT-082). The `content_type`/`size_bytes` contrast (NULL/NULL against `image/png`/1004) *is*
discriminating and is the half to rely on. To make the timestamp half informative, create the catalog rows in a
**separate** transaction from the conversations, or insert them with an explicit earlier `created_at`, and say
which of the two the run used.

### 6a.8 Close the gate

```sql
update public.attachment_lifecycle_config
   set value = 'false', updated_at = now()
 where key = 'attachment_reference_guard_enabled';
select key, value from public.attachment_lifecycle_config;      -- E14: expected 'false'
```

### 6a.9 The gap this probe will NOT show, and you should still record

Nothing here registers a photo that was **replaced before the gate was ever opened**: once the conversation
row points elsewhere, no relational row mentions the old path, so the backfill cannot see it. In the dev
project that is harmless; in this database it is not hypothetical at all — 13 of 13 `chat-media` catalog
objects and 2 of 4 avatars are already claimed by no relational row (§1's census), which is precisely
INC-001 §2.7's category. Say so in the reply rather than letting a full PASS imply otherwise.

## 6b. Probe F — the four remaining media classes (P06-006)

This is the probe that produces P06-006's acceptance evidence ("each class has a reference owner and a
cleanup rule"). It is deliberately **not** a repeat of probe E: P06-005 answered whether a gated definer
trigger can register an object on a live table. Probe F answers four questions that only execution can
answer, because P06-006's five triggers sit on the two hottest tables in the schema and because two of its
classes hold the object identity **inside a URL** rather than in a path column:

1. Does the URL discriminator recognise *this* project's public URL shape, and does it correctly refuse to
   invent an object identity for a URL that is not ours (F9)? This is the most important observation here:
   if the marker string is wrong, nothing is ever registered and P06-006 is silently useless; if it is too
   loose, a third-party image gets a registry row nobody can ever delete.
2. Do the five AFTER triggers fire at all for the columns production actually writes — `messages.link_preview`
   is written by the `unfurl-link` worker through a **service-role UPDATE**
   (`supabase/functions/unfurl-link/index.ts:1958,1971`), and `dsar_export_jobs.storage_path` by the
   `export-user-data` function (`supabase/functions/export-user-data/index.ts:814`), never by a DB function?
3. Does the drop-then-attach ordering hold on **five** holders at once, including the case where one object
   has two holders (`link_preview_cache` and `link_preview_message`) — the situation
   `purge_expired_link_previews` handles today with two hand-written `not exists` guards
   (`20261106120100_link_preview_hardening.sql:79-93`)?
4. Does the deliberately **asymmetric** failure behaviour hold: a hard error for avatar / sticker / DSAR when
   the object is already in a deletable state, and a silent skip for both link-preview holders, so a
   decorative thumbnail can never fail a message send (F10)?

Run it **after** §6a, so the gate is closed again when you start. Everything runs as the dashboard `postgres`
role: `profiles`, `messages`, `sticker_pack_items` and `link_preview_cache` all have RLS, and an
`authenticated` write from a session that is not a participant would silently affect 0 rows.

> **Fixtures are shaped by constraints that were read, not guessed**, and two of them are worth knowing
> before you run anything: a synthetic message must be **encrypted** (`messages_qr_ciphertext_guard` rejects
> any row that is not `is_encrypted = true`, and `e2ee_content_exclusivity` then requires `body is null` with
> non-empty `ciphertext`, `nonce` and `sender_key_id` — §5.2 already records this); and a `link_preview`
> additionally requires `kind = 'text'`, `deleted_at is null`, `link_preview_suppressed = false` and both a
> `url` and a `domain` key (`messages_link_preview_shape`). `sticker_pack_items.storage_path` is CHECKed to
> be exactly `<user_id>/<pack_id>/<item_id>.png|.webp`
> (`20261015120300_sticker_library_backup.sql:53-56`), and a DSAR `storage_path` is
> `<user_id>/<job_id>/<file_name>` (`supabase/functions/export-user-data/index.ts:814`), so neither fixture
> can carry a `p06-probe-f` marker in its path — cleanup in §7 therefore matches those two by their holder
> rows instead.

### 6b.1 Baseline, before any fixture

```sql
select key, value from public.attachment_lifecycle_config
 where key = 'attachment_reference_guard_enabled';   -- expected 'false' (§6a.8 closed it)
select public.remaining_media_class_backfill_status();   -- F0: RECORD THIS JSON as BASE-F
```

The single project already contains real data — 5 profiles (2 with a first-party avatar), 20 sticker items
(4 of them tombstoned), 1 `expired` DSAR job whose bytes are gone, 0 cached previews — so **every
expectation below is a delta against BASE-F**, not an absolute. Paste F0's JSON verbatim. The two keys that
matter most as a baseline are `avatar.holder_rows_with_external_url` and
`link_preview_message.holder_rows_with_external_url`: they count rows whose URL is **not** ours, and they
must never turn into registry rows.

### 6b.2 Fixtures, created with the gate CLOSED

Two throwaway identities from §5.1, two catalog rows so the avatar/preview captures have metadata to copy,
six holder rows written while the gate is closed (these are the backfill's targets), and two external-URL
controls.

```sql
create table if not exists public.p06_probe_f (k text primary key, v text);

do $$
declare
    v_a uuid; v_b uuid; v_conv uuid; v_msg uuid; v_msg2 uuid;
    v_pack uuid; v_item uuid; v_job uuid;
    v_old_avatar text; v_now_millis bigint;
    v_base text;      -- the project's public storage base URL, e.g. https://<ref>.supabase.co
    v_av1 text; v_av2 text; v_thumb text; v_zip text;
    v_preview jsonb;
begin
    -- Least-impact selection: probe F is the only place in this runbook that MODIFIES an existing row
    -- (profiles.avatar_url), so it targets profiles whose avatar_url is currently NULL. The single project
    -- had 3 such profiles on 2026-11-10, and restoring them means writing NULL back — no real avatar is
    -- overwritten and nothing can be lost even if cleanup never runs.
    -- COLLISION-SAFE, like 5.2: picking the two oldest NULL-avatar profiles is not enough, because the
    -- fixture below also creates a direct conversation between them and conversations_direct_key_key is
    -- UNIQUE. Probe C already consumed the oldest such pair, and the 2026-11-10 run reproduced the failure
    -- verbatim: 23505, DETAIL 'Key (direct_key)=(6e80c3c9-49f0-4964-8de1-58c44f528e01:c00236e8-8cfb-49b7-
    -- a55c-ab8b8f2c9542) already exists.' So select the oldest pair that has NO direct conversation yet.
    -- Never invent a direct_key: the canonical form is least:greatest, as the client writes it.
    select p1.id, p2.id into v_a, v_b
      from public.profiles p1
      join public.profiles p2 on p2.id <> p1.id
     where p1.avatar_url is null and p2.avatar_url is null
       and not exists (select 1 from public.conversations c
                        where c.kind = 'direct'
                          and c.direct_key = least(p1.id, p2.id)::text || ':'
                                             || greatest(p1.id, p2.id)::text)
     order by p1.created_at, p2.created_at
     limit 1;
    if v_a is null or v_b is null then
        raise exception 'probe F needs two profiles whose avatar_url IS NULL and no direct conversation between them; if none is left, create a throwaway user (section 5.1 option B) instead of overwriting a real avatar';
    end if;
    insert into public.p06_probe_f (k, v) values ('a', v_a::text), ('b', v_b::text)
    on conflict (k) do update set v = excluded.v;

    -- EDIT THIS to the project's public URL: select current_setting('request.headers', true) is not reliable in the
    -- SQL Editor, so read it from any existing avatar_url, or paste it from the dashboard (Project Settings
    -- -> API -> Project URL). Everything below derives from it.
    v_base := coalesce(
        (select left(avatar_url, position('/storage/v1/object/public/' in avatar_url) - 1)
           from public.profiles where avatar_url like '%/storage/v1/object/public/%' limit 1),
        'https://REPLACE-ME.supabase.co');
    if v_base like '%REPLACE-ME%' then
        raise exception 'probe F: set v_base to the project public URL (no avatar_url in this project to copy)';
    end if;
    insert into public.p06_probe_f (k, v) values ('base', v_base)
    on conflict (k) do update set v = excluded.v;

    -- Keep the real avatar so §7 can restore it: this probe overwrites v_a's and v_b's avatar_url.
    select avatar_url into v_old_avatar from public.profiles where id = v_a;
    insert into public.p06_probe_f (k, v) values ('avatar_old_a', coalesce(v_old_avatar, ''))
    on conflict (k) do update set v = excluded.v;
    select avatar_url into v_old_avatar from public.profiles where id = v_b;
    insert into public.p06_probe_f (k, v) values ('avatar_old_b', coalesce(v_old_avatar, ''))
    on conflict (k) do update set v = excluded.v;
    -- the probe conversation gets no marker of its own, so §7 needs its id

    -- Client avatar format is '<user id>/<photo id>.jpg' (core/data/.../user/AvatarPathTest.kt:12-21),
    -- so the marker goes in the file name, which keeps both realism and cleanup possible.
    v_av1   := v_a::text || '/p06-probe-f-avatar-1.jpg';
    v_av2   := v_a::text || '/p06-probe-f-avatar-2.jpg';
    v_thumb := 'p06-probe-f-thumb-1.png';

    -- Two catalog rows: avatars metadata is read from here (the trigger copies mimetype/size/created_at),
    -- the preview thumbnail likewise. If these inserts are refused, see the note after this block.
    insert into storage.objects (bucket_id, name, owner_id, metadata)
    values ('avatars', v_av1, v_a::text, jsonb_build_object('mimetype', 'image/jpeg', 'size', 1100)),
           ('avatars', v_av2, v_a::text, jsonb_build_object('mimetype', 'image/jpeg', 'size', 1200)),
           ('link-previews', v_thumb, null, jsonb_build_object('mimetype', 'image/png', 'size', 900));

    -- (1) avatar holder row, gate closed -> backfill target
    update public.profiles
       set avatar_url = v_base || '/storage/v1/object/public/avatars/' || v_av1
     where id = v_a;

    -- (2) sticker pack + item, gate closed. storage_path is CHECKed to <user>/<pack>/<item>.png
    v_now_millis := (extract(epoch from now()) * 1000)::bigint;
    insert into public.sticker_packs (id, user_id, name, created_at_millis, updated_at_millis)
    values (gen_random_uuid(), v_a, 'p06-probe-f-pack', v_now_millis, v_now_millis)
    returning id into v_pack;
    v_item := gen_random_uuid();
    insert into public.sticker_pack_items
        (id, user_id, pack_id, name, storage_path, mime_type, size_bytes, position, updated_at_millis)
    values (v_item, v_a, v_pack, 'p06-probe-f sticker',
            v_a::text || '/' || v_pack::text || '/' || v_item::text || '.png',
            'image/png', 4096, 0, v_now_millis);
    insert into storage.objects (bucket_id, name, owner_id, metadata)
    values ('sticker-library', v_a::text || '/' || v_pack::text || '/' || v_item::text || '.png',
            v_a::text, jsonb_build_object('mimetype', 'image/png', 'size', 4096));

    -- (3) DSAR job, gate closed. status must be one of pending/processing/ready/expired/failed —
    --     there is no 'completed' in this schema (20261031120000_dsar_data_export.sql:37).
    v_job := gen_random_uuid();
    insert into public.dsar_export_jobs
        (id, user_id, delivery_method, status, storage_path, file_name, size_bytes, completed_at, expires_at)
    values (v_job, v_a, 'in_app', 'ready',
            v_a::text || '/' || v_job::text || '/p06-probe-f-export.zip',
            'p06-probe-f-export.zip', 2048,
            now() - interval '1 hour', now() + interval '6 days');

    -- (4) an encrypted text message carrying our thumbnail, and (5) the cache row for the same URL:
    --     one object, two holders. link_preview requires kind='text' and both 'url' and 'domain'.
    insert into public.conversations (kind, direct_key, created_by)
    values ('direct', least(v_a, v_b)::text || ':' || greatest(v_a, v_b)::text, v_a)
    returning id into v_conv;
    insert into public.p06_probe_f (k, v) values ('conv', v_conv::text)
    on conflict (k) do update set v = excluded.v;

    v_preview := jsonb_build_object(
        'url', 'https://example.com/p06-probe-f',
        'domain', 'example.com',
        'title', 'p06 probe f',
        'image_url', v_base || '/storage/v1/object/public/link-previews/' || v_thumb);

    insert into public.messages
        (id, conversation_id, sender_id, client_id, kind, is_encrypted,
         ciphertext, nonce, sender_key_id, link_preview)
    values (gen_random_uuid(), v_conv, v_a, gen_random_uuid(), 'text', true,
            'p06-probe-f-fake-ciphertext', 'p06-probe-f-fake-nonce', 'p06-probe-f-fake-sender-key',
            v_preview)
    returning id into v_msg;

    insert into public.link_preview_cache (url_hash, normalized_url, status, preview, expires_at)
    values (encode(extensions.digest(convert_to('https://example.com/p06-probe-f', 'UTF8'), 'sha256'), 'hex'),
            'https://example.com/p06-probe-f', 'ready', v_preview, now() + interval '7 days');

    -- (6) external-URL controls: an OAuth avatar and a third-party preview image. Both pass their own
    --     column CHECKs, so only the discriminator keeps them out of the registry.
    update public.profiles set avatar_url = 'https://lh3.googleusercontent.com/a/p06-probe-f-external'
     where id = v_b;

    insert into public.messages
        (id, conversation_id, sender_id, client_id, kind, is_encrypted,
         ciphertext, nonce, sender_key_id, link_preview)
    values (gen_random_uuid(), v_conv, v_a, gen_random_uuid(), 'text', true,
            'p06-probe-f-external-ciphertext', 'p06-probe-f-external-nonce', 'p06-probe-f-external-key',
            jsonb_build_object('url', 'https://example.org/p06-probe-f-external',
                               'domain', 'example.org',
                               'image_url', 'https://example.org/p06-probe-f-external.png'))
    returning id into v_msg2;

    raise notice 'probe F: base=% a=% b=% conv=% msg=% msg2=% pack=% item=% job=%',
        v_base, v_a, v_b, v_conv, v_msg, v_msg2, v_pack, v_item, v_job;
end $$;
```

**F1 — if any of those inserts is refused, record the message verbatim.** The `storage.objects` inserts are
the same risk probe E documented (§6a.2): a platform-owned table with its own policies. If they are refused,
the fallback is to continue **without** catalog rows — the avatar and preview captures are written to
tolerate absence, so F5 then legitimately expects `content_type`/`size_bytes` NULL and `uploaded_at = now()`
instead of the catalog values. That still proves the discriminator, the ordering, the owner derivation and
the gate; it does not prove the metadata copy, and you should say which of the two you ran. If instead a
**holder** insert is refused (the sticker path CHECK, the `link_preview` shape, the encrypted-message
guards), stop and send the message: that means a constraint was read wrongly here, and the rest of the probe
would be measuring the wrong thing.

### 6b.3 The closed gate is a closed gate

```sql
select count(*) from public.attachment_objects
 where object_class in ('avatar', 'sticker', 'dsar_export', 'link_preview')
   and (object_path like '%p06-probe-f%' or object_path like '%/p06-probe-f-export.zip');
                                                              -- F2: expected 0
select count(*) from public.attachment_object_references
 where reference_class in ('profile_avatar', 'sticker_pack_item', 'dsar_export_job',
                           'link_preview_cache', 'link_preview_message')
   and object_id in (select id from public.attachment_objects
                      where object_class in ('avatar', 'sticker', 'dsar_export', 'link_preview')
                        and object_path like '%p06-probe-f%');   -- F3: expected 0
```

**F2/F3 are the most important numbers in this probe before the gate opens.** Six holder rows were written
across five triggers on five live tables — including an INSERT into `messages` and an UPDATE of
`profiles.avatar_url`, the two hottest paths in the product — and nothing was registered. That is the claim
in the file header: applying P06-006 changes no behaviour until the gate is opened. If either count is
non-zero, the gate is not closed or a trigger is not gated: stop and report it.

### 6b.4 Open the gate, and capture an avatar

```sql
update public.attachment_lifecycle_config
   set value = 'true', updated_at = now()
 where key = 'attachment_reference_guard_enabled';
select key, value from public.attachment_lifecycle_config;      -- F4: expected 'true'
```

The second avatar, written with the `?v=2` cache-busting suffix the client really uses
(`core/data/.../user/AvatarPathTest.kt:19`), so the same query proves capture **and** query stripping:

```sql
do $$
declare v_base text; v_a uuid; v_av2 text;
begin
    select v into v_base from public.p06_probe_f where k = 'base';
    select v::uuid into v_a from public.p06_probe_f where k = 'a';
    v_av2 := v_a::text || '/p06-probe-f-avatar-2.jpg';
    update public.profiles
       set avatar_url = v_base || '/storage/v1/object/public/avatars/' || v_av2 || '?v=2'
     where id = v_a;
end $$;

select o.object_class, o.bucket_id, o.object_path, o.content_type, o.size_bytes,
       o.lifecycle_state, o.physical_state,
       (o.uploaded_at is not null) as has_uploaded_at,
       o.owner_uuid is not null as object_has_owner,
       r.reference_class, r.reference_id, r.created_by_role
from public.attachment_objects o
left join public.attachment_object_references r on r.object_id = o.id
where o.object_class = 'avatar' and o.object_path like '%p06-probe-f-avatar-2.jpg';
                                                                -- F5: expected ONE row
```

| Column | Expected |
| --- | --- |
| `bucket_id` / `object_path` | `avatars` / `<user id>/p06-probe-f-avatar-2.jpg` — **no `?v=2`**, no leading `/`, folder prefix kept |
| `content_type` / `size_bytes` | `image/jpeg` / `1200` if the catalog row exists, else NULL/NULL (see F1's fallback) |
| `lifecycle_state` / `physical_state` | `uploaded` / `unknown` — **never** `present`; P06-008, which would set that, is unapplied |
| `object_has_owner` | `t`, and `o.owner_uuid` equals that user's id (`profiles.id` **is** the `auth.users` id — a relational fact, not a guess). Ownership lives **only** on `attachment_objects`: `attachment_object_references` has exactly `id, object_id, reference_class, reference_id, created_at, created_by_role`, so `r.owner_uuid` does not exist and selecting it fails with `42703` (observed 2026-11-10) |
| `created_by_role` | `postgres` through the connector; `authenticated` for a real PostgREST write |
| `reference_class` / `reference_id` | `profile_avatar` / `<user id>` |

Then the cleanup rule for this class, observed: the **previous** avatar's reference must be gone while its
object row survives.

```sql
select (select count(*) from public.attachment_object_references r
         join public.attachment_objects o on o.id = r.object_id
        where o.object_class = 'avatar' and o.object_path like '%p06-probe-f-avatar-1.jpg')
                                                                 as references_to_avatar_1,
       (select count(*) from public.attachment_objects
         where object_class = 'avatar' and object_path like '%p06-probe-f-avatar-1.jpg')
                                                                 as objects_for_avatar_1,
       (select lifecycle_state from public.attachment_objects
         where object_class = 'avatar' and object_path like '%p06-probe-f-avatar-1.jpg')
                                                                 as state_of_avatar_1;
                                              -- F6: expected 0 / 0 / NULL as this section is ordered
```

**F6 reads as: dropping a reference is not deleting an object.** P06-006 never marks anything eligible and
never deletes; the client already deletes the previous avatar object itself
(`20261019120000_profile_details.sql:52-55`), which is exactly why `physical_state` stays `unknown` — a
registry row may legitimately outlive its bytes.

**Corrected expectation (2026-11-10, AUDIT-083): `0 / 0 / NULL`, not `0 / 1 / 'uploaded'`.** Avatar 1 is
written in 6b.2 with the gate **closed**, so nothing registers it; and `capture_profile_avatar_reference()`
never registers the URL it is replacing — `20270118121000_remaining_media_class_registration.sql:306-315` reads
`v_previous` only to detect a no-op update (`:306`), then calls `drop_object_references('profile_avatar', v_subject)` (`:315`)
("dropping is not deletion permission"). So when avatar 2 is captured there is no avatar-1 object row to
survive. The observed `0 / 0 / NULL` is itself a live instance of 6b.10's gap (a path replaced before the
gate opened is invisible). The property F6 meant to prove — *an object row survives losing its last
reference* — is proven twice elsewhere and both observations are real: **E6** (the replaced group photo kept
its row with `reference_count 0`) and **F11** (the thumbnail kept its row at 0 references). To observe it
for the avatar class specifically, register avatar 1 first, exactly as 6b.8(a) now does.

### 6b.5 Sticker and DSAR capture: metadata from the row, and `expired` is not the end

```sql
do $$
declare v_a uuid; v_pack uuid; v_item uuid; v_now bigint;
begin
    select v::uuid into v_a from public.p06_probe_f where k = 'a';
    select id into v_pack from public.sticker_packs where name = 'p06-probe-f-pack';
    v_item := gen_random_uuid();
    v_now  := (extract(epoch from now()) * 1000)::bigint;
    insert into public.sticker_pack_items
        (id, user_id, pack_id, name, storage_path, mime_type, size_bytes, position, updated_at_millis)
    values (v_item, v_a, v_pack, 'p06-probe-f sticker 2',
            v_a::text || '/' || v_pack::text || '/' || v_item::text || '.webp',
            'image/webp', 8192, 1, v_now);
end $$;

select o.object_path, o.content_type, o.size_bytes, o.lifecycle_state, o.physical_state,
       o.owner_uuid is not null as has_owner, r.reference_class, r.reference_id
from public.attachment_objects o
join public.attachment_object_references r on r.object_id = o.id
where o.object_class = 'sticker' and r.reference_class = 'sticker_pack_item'
  and o.object_path like '%.webp'
order by o.uploaded_at desc limit 1;                             -- F7: expected ONE row
```

| Column | Expected |
| --- | --- |
| `content_type` / `size_bytes` | `image/webp` / `8192` — taken from the **holder row**, whose columns are `not null` and CHECKed (`image/png`/`image/webp`, 1..5242880), so it is stronger evidence than a catalog read |
| `has_owner` | `t` (the uploader, from the row) |
| `reference_class` | `sticker_pack_item`, `reference_id` = the item's uuid as text |

Now the DSAR rule that is easiest to get wrong: `reconcile_user_data_export_jobs` moves a job to `expired`
and deletes the archive bytes but **leaves `storage_path` set**
(`20261031120000_dsar_data_export.sql:212-229`). So expiring a job must **not** drop its reference — the row
still points at an object that may already be gone, and registering that is the point: it makes the loss
visible instead of silent.

```sql
do $$
declare v_a uuid; v_job uuid;
begin
    select v::uuid into v_a from public.p06_probe_f where k = 'a';
    select id into v_job from public.dsar_export_jobs where file_name = 'p06-probe-f-export.zip';
    insert into public.dsar_export_jobs
        (id, user_id, delivery_method, status, storage_path, file_name, size_bytes, completed_at, expires_at)
    values (gen_random_uuid(), v_a, 'in_app', 'ready',
            v_a::text || '/' || v_job::text || '/p06-probe-f-export-2.zip',
            'p06-probe-f-export-2.zip', 3072, now(), now() + interval '7 days');
end $$;

update public.dsar_export_jobs
   set status = 'expired', expires_at = now() - interval '1 second'
 where file_name like 'p06-probe-f-export%';

select o.object_path, o.lifecycle_state, o.physical_state, r.reference_class, r.reference_id
from public.attachment_objects o
join public.attachment_object_references r on r.object_id = o.id
where o.object_class = 'dsar_export'
order by o.uploaded_at;                             -- F8: expected ONE row here, TWO after 6b.9
```

**F8 corrected expectation (2026-11-10, AUDIT-083): ONE row here, both `uploaded` / `unknown`,
`dsar_export_job`.** Job 1 was written in 6b.2 with the gate **closed** and the DSAR capture fires only on
the holder row's INSERT/UPDATE, so at this point only job 2 (inserted with the gate open) is registered;
job 1 arrives with 6b.9's backfill, which is precisely what that section exists to show. Expiring both
removed nothing: both holder rows kept `storage_path` and the registered job kept its reference.

`uploaded_at` is derived from `coalesce(completed_at, requested_at)`, so a job completed before
registration still gets a real floor rather than "now" — worth recording, because a false `now()` would make
every backfilled object look freshly uploaded. **Job 2 alone cannot show this** (its `completed_at` *is*
`now()`), so read the discriminating row after 6b.9: on 2026-11-10 the backfilled job 1 came out with
`uploaded_at = 2026-11-10 11:35:28.335418+00` (its `completed_at`, one hour earlier) while
`state_changed_at = 12:43:46.401725+00` (when the backfill ran) — a real floor, not `now()`.

### 6b.6 Two holders, one thumbnail, and the order in which they let go

The cache row for the same URL was already inserted in 6b.2 with the gate closed, so register it live by
re-fetching — the same write the unfurl worker makes:

```sql
do $$
declare v_base text; v_thumb text; v_preview jsonb;
begin
    select v into v_base from public.p06_probe_f where k = 'base';
    v_thumb := 'p06-probe-f-thumb-1.png';
    v_preview := jsonb_build_object(
        'url', 'https://example.com/p06-probe-f-2',
        'domain', 'example.com',
        'title', 'p06 probe f 2',
        'image_url', v_base || '/storage/v1/object/public/link-previews/' || v_thumb);
    insert into public.link_preview_cache (url_hash, normalized_url, status, preview, expires_at)
    values (encode(extensions.digest(convert_to('https://example.com/p06-probe-f-2', 'UTF8'), 'sha256'), 'hex'),
            'https://example.com/p06-probe-f-2', 'ready', v_preview, now() + interval '7 days');
end $$;

-- The message side needs a LIVE write too, or F9's "two holders at once" is unreachable: 6b.2 wrote the
-- message preview with the gate closed, so it registered nothing. It must be an INSERT, not an UPDATE —
-- enforce_message_security_on_update() refuses a new non-NULL link_preview on an encrypted row with
-- EE008 'invalid_message' (20261130120000_message_security_write_guard.sql:86-95; reproduced live on
-- 2026-11-10). Setting the column to NULL is allowed, which is what F10 relies on.
do $$
declare v_base text; v_conv uuid; v_thumb text; v_msg uuid;
begin
    select v into v_base from public.p06_probe_f where k = 'base';
    select conversation_id into v_conv from public.messages
     where ciphertext = 'p06-probe-f-fake-ciphertext' limit 1;
    v_thumb := 'p06-probe-f-thumb-1.png';
    insert into public.messages
        (id, conversation_id, sender_id, client_id, kind, is_encrypted,
         ciphertext, nonce, sender_key_id, link_preview)
    values (gen_random_uuid(), v_conv,
            (select v::uuid from public.p06_probe_f where k = 'a'),
            gen_random_uuid(), 'text', true,
            'p06-probe-f-second-holder-ciphertext', 'p06-probe-f-second-holder-nonce',
            'p06-probe-f-second-holder-key',
            jsonb_build_object('url', 'https://example.com/p06-probe-f',
                               'domain', 'example.com',
                               'title', 'p06 probe f (second holder, written with the gate open)',
                               'image_url', v_base ||
                                   '/storage/v1/object/public/link-previews/' || v_thumb))
    returning id into v_msg;
    insert into public.p06_probe_f (k, v) values ('msg_second_holder', v_msg::text)
    on conflict (k) do update set v = excluded.v;
end $$;

select r.reference_class, count(*) as reference_count,
       bool_and(o.owner_uuid is null) as owner_is_null
from public.attachment_object_references r
join public.attachment_objects o on o.id = r.object_id
where o.object_class = 'link_preview' and o.object_path = 'p06-probe-f-thumb-1.png'
group by r.reference_class
order by r.reference_class;
-- F9: expected link_preview_cache 1 / link_preview_message 1, owner_is_null = t for BOTH
```

**F9 has two claims in it.** One object, two holders, both references live at once — which is exactly the
situation `purge_expired_link_previews` guards with two `not exists` subqueries today. And
`attachment_objects.owner_uuid` is **NULL on both sides** (the references table has no owner column — see
F5): a cached thumbnail belongs to no user, `link_preview_cache` has no user column, and
the message-side thumbnail is not the sender's property either. If you see an owner id here, the trigger is
attributing someone else's bytes to a user, and that is a finding.

Then the two ways the reference ends, in order — edit-away first, then the cache row:

```sql
update public.messages
   set link_preview = null, link_preview_suppressed = true
 where ciphertext = 'p06-probe-f-fake-ciphertext';

select (select count(*) from public.attachment_object_references r
         join public.attachment_objects o on o.id = r.object_id
        where o.object_class = 'link_preview' and o.object_path = 'p06-probe-f-thumb-1.png')
       as references_left,
       (select lifecycle_state from public.attachment_objects
         where object_class = 'link_preview' and object_path = 'p06-probe-f-thumb-1.png')
       as object_state;                        -- F10: expected 1 / 'uploaded'

delete from public.link_preview_cache
 where normalized_url in ('https://example.com/p06-probe-f', 'https://example.com/p06-probe-f-2');

select (select count(*) from public.attachment_object_references r
         join public.attachment_objects o on o.id = r.object_id
        where o.object_class = 'link_preview' and o.object_path = 'p06-probe-f-thumb-1.png')
       as references_left,
       (select count(*) from public.attachment_objects
         where object_class = 'link_preview' and object_path = 'p06-probe-f-thumb-1.png')
       as objects_left,
       (select count(*) from public.storage_deletion_journal
         where object_name = 'p06-probe-f-thumb-1.png')
       as journal_rows;                        -- F11: expected 0 / 1 / 0
```

**F11 reads as: losing every reference is not a deletion decision.** The object row survives with no
references and nothing is queued in the journal — that transition belongs to P06-007 (eligibility) and
P06-008 (physical state), both unapplied. The DELETE on `link_preview_cache` is also the observation that
the cache-side trigger can drop a reference at all, which is the definer-privilege question P00-099 left
open: `attachment_object_references` has no client grants, so only the definer's own rights make that work.

### 6b.7 The discriminator's negative control

F9's two external-URL controls were written in 6b.2 — an OAuth avatar on `v_b` and a third-party preview
image on a second message. Both rows exist, both pass their own column CHECKs, and **neither may have
produced a registry row**:

```sql
select (select count(*) from public.attachment_objects
         where object_class in ('avatar', 'link_preview')
           and object_path like '%p06-probe-f-external%')          as external_paths_registered,
       (select count(*) from public.profiles
         where avatar_url like 'https://lh3.googleusercontent.com/%') as external_avatar_rows,
       (select count(*) from public.messages
         where link_preview ->> 'image_url' like 'https://example.org/%')
                                                                   as external_preview_rows;
                                          -- F12: expected 0 / >=1 / >=1
```

**F12 expected: `external_paths_registered` = 0 while the other two are non-zero.** The rows are there; the
registry is not. That asymmetry is the whole point of the helper: `avatar_url` may legitimately hold an
OAuth `picture` URL (`core/data/.../auth/UserInfoMapper.kt:18`) and `image_url` may legitimately hold the
origin site's own image, and neither is an object this project can delete. A registry row for either would
be an undeletable lie.

Also record that the external preview **did not block the send**: the 6b.2 message with
`ciphertext = 'p06-probe-f-external-ciphertext'` exists, which it only can if the trigger returned without
raising.

### 6b.8 The asymmetry, observed on both sides

Three classes fail hard, two fail soft, and the difference is deliberate: an avatar, sticker or export path
is written fresh on every change, so a path the registry refuses would never be revisited and the loss would
be invisible — while a preview thumbnail is decorative, and no message send may ever fail because of one.
Prove both halves by putting one object of each into a state the triggers treat as deletable. Only the table
owner can do this (`attachment_objects` has no UPDATE or DELETE grant for any application role), which is
itself worth recording.

Avatar 1 was never registered (see F6's corrected expectation), so an UPDATE keyed on its path would match
**zero rows** and the capture below would have nothing to refuse. Register it explicitly first — which also
demonstrates two facts worth having: `register_attachment_object()` leaves the row `reserved` with
`uploaded_at` NULL (it does not read the catalog), and `attachment_objects_uploaded_at_check`
(`20270118120500_attachment_object_registry.sql:138-140`) then forbids moving it to any non-`reserved`
state until `uploaded_at` is supplied. Reproduced 2026-11-10: SQLSTATE **23514** on the bare UPDATE.

```sql
do $$
declare v_a uuid; v_path text; v_oid uuid; v_up timestamptz;
begin
    select v::uuid into v_a from public.p06_probe_f where k = 'a';
    v_path := v_a::text || '/p06-probe-f-avatar-1.jpg';
    v_oid  := public.register_attachment_object('avatars', v_path, 'avatar', v_a, 'image/jpeg', 1100);
    insert into public.p06_probe_f (k, v) values ('avatar1_object', v_oid::text)
    on conflict (k) do update set v = excluded.v;
    select created_at into v_up from storage.objects where bucket_id = 'avatars' and name = v_path;
    update public.attachment_objects
       set uploaded_at = coalesce(v_up, now()), lifecycle_state = 'deletion_eligible'
     where id = v_oid;
end $$;

-- (a) hard: the avatar capture must REFUSE the row
do $$
declare v_base text; v_a uuid;
begin
    select v into v_base from public.p06_probe_f where k = 'base';
    select v::uuid into v_a from public.p06_probe_f where k = 'a';
    begin
        update public.profiles
           set avatar_url = v_base || '/storage/v1/object/public/avatars/'
                            || v_a::text || '/p06-probe-f-avatar-1.jpg'
         where id = v_a;
        raise notice 'F13 UNEXPECTED: avatar capture did not raise';
    exception when others then
        raise notice 'F13 expected exception: %', sqlerrm;
    end;
end $$;
```

**F13 expected: `avatar capture: deletable_state (profile_avatar)`**, and — because the statement ran inside
a subtransaction — the profile row still points at avatar 2. Verify that, because "the trigger raised" and
"the trigger raised without corrupting the row" are different claims:

```sql
select right(avatar_url, 24) as avatar_tail from public.profiles
 where id = (select v::uuid from public.p06_probe_f where k = 'a');
                                    -- F14: expected to end with 'p06-probe-f-avatar-2.jpg'
```

```sql
-- (b) soft: the preview capture must SKIP, not raise
update public.attachment_objects
   set lifecycle_state = 'deletion_eligible'
 where object_class = 'link_preview' and object_path = 'p06-probe-f-thumb-1.png';

do $$
declare v_base text; v_conv uuid; v_msg uuid;
begin
    select v into v_base from public.p06_probe_f where k = 'base';
    select conversation_id into v_conv from public.messages
     where ciphertext = 'p06-probe-f-external-ciphertext' limit 1;
    insert into public.messages
        (id, conversation_id, sender_id, client_id, kind, is_encrypted,
         ciphertext, nonce, sender_key_id, link_preview)
    values (gen_random_uuid(), v_conv,
            (select v::uuid from public.p06_probe_f where k = 'a'),
            gen_random_uuid(), 'text', true,
            'p06-probe-f-soft-ciphertext', 'p06-probe-f-soft-nonce', 'p06-probe-f-soft-key',
            jsonb_build_object('url', 'https://example.com/p06-probe-f-soft',
                               'domain', 'example.com',
                               'image_url', v_base ||
                                   '/storage/v1/object/public/link-previews/p06-probe-f-thumb-1.png'))
    returning id into v_msg;
    raise notice 'F15: message inserted, no exception, id=%', v_msg;
end $$;

select (select count(*) from public.messages
         where ciphertext = 'p06-probe-f-soft-ciphertext')          as message_inserted,
       (select count(*) from public.attachment_object_references r
         join public.attachment_objects o on o.id = r.object_id
        where o.object_path = 'p06-probe-f-thumb-1.png'
          and r.reference_class = 'link_preview_message')           as references_attached;
                                          -- F16: expected 1 / 0
```

**F16 expected: the send succeeded (`1`) and no reference was attached (`0`).** That is the soft skip. Restore
both objects before continuing, so the backfill in 6b.9 sees the honest state:

```sql
update public.attachment_objects set lifecycle_state = 'uploaded'
 where object_path like '%p06-probe-f%' and lifecycle_state = 'deletion_eligible';
select count(*) from public.attachment_objects
 where object_path like '%p06-probe-f%' and lifecycle_state <> 'uploaded';
                                          -- F17: expected 0
```

### 6b.9 Close the gate, then let the backfill cover what it missed

```sql
update public.attachment_lifecycle_config
   set value = 'false', updated_at = now()
 where key = 'attachment_reference_guard_enabled';
select key, value from public.attachment_lifecycle_config;      -- F18: expected 'false'

select public.remaining_media_class_backfill_status();          -- F19: RECORD THIS JSON
select public.backfill_remaining_media_class_objects(2);        -- F20: RECORD THIS JSON
select public.backfill_remaining_media_class_objects();         -- F21: RECORD THIS JSON
select public.remaining_media_class_backfill_status();          -- F22: RECORD THIS JSON
```

| Step | Expected |
| --- | --- |
| F19 vs BASE-F | the classes touched live in 6b.4–6b.6 show `rows_complete` up; the rows written with the gate closed in 6b.2 (sticker item 1, DSAR job 1, the deleted cache row) are still **incomplete** |
| F20 (`p_batch_limit = 2`) | `batch_limit_per_class` = **2**, and **per class** at most 2 rows `processed` — one call touches at most 5 × 2 rows, which is the point of a per-class limit |
| F21 (default 200) | everything left is now covered; `rows_still_incomplete` = **0**, `completed` = **true**, `physical_state_written` = **`unknown`**, `catalog_read_for_content_metadata` = **false**, `catalog_read_for_uploaded_at` = **true** |
| F22 vs **F19** | `avatar.holder_rows_with_external_url` **unchanged between F19 and F22**, and still no registry rows for external paths — the backfill must exclude external URLs forever, not just on the first pass. Comparing against BASE-F is wrong: 6b.2 *creates* the external controls, so the count is BASE-F + 1 by construction (0 -> 1 on 2026-11-10). Note also that `remaining_media_class_backfill_status()` has **no** `link_preview_message.holder_rows_with_external_url` field — its keys per class are `rows_complete`, `registry_objects`, `registry_references` and the class-specific `holder_rows_*`; the external-preview control is counted by F12 instead |

Two honest caveats to write into the reply rather than let a PASS imply:

- F20's `avatar.processed` counts **rows**, and one row can produce both an object and a reference, so a
  first pass over an untouched class shows `processed = objects_registered = references_written`. On a second
  pass over the same class all three drop to 0 with `still_incomplete` 0 — that is idempotency, and it is
  what F21 demonstrates.
- The backfill's message-side loop reads `messages.link_preview` with **no index to use**: a partial index on
  that jsonb expression would need `CREATE INDEX CONCURRENTLY`, which cannot run inside a migration
  transaction, so none was added. In this project `messages` holds **370** rows, so the loop is trivially
  fast and F20/F21 will not measure anything interesting; at a real message volume the same loop is still
  unmeasured, which is why the file recommends off-peak execution with a small `p_batch_limit` and why F20
  exists at all. Record F21's wall-clock time anyway — it is the only timing evidence available.

### 6b.10 The gap this probe will NOT show, and you should still record

- **Nothing here deletes a byte or proves one exists.** Every object row this probe creates says
  `physical_state = 'unknown'`, including for paths that have no catalog row at all. P06-006 registers; it
  never erases.
- **Soft-deleted stickers stay referenced, deliberately.** `sticker_pack_items.is_deleted = true` does not end
  the reference, because the item row is a permanent tombstone and `authenticated` has no DELETE grant on the
  table (`20261015120300_sticker_library_backup.sql:65`). This probe never flips that flag; if you want the
  observation, set `is_deleted = true` on one item and confirm the reference count does not change — and say
  in the reply that you did.
- **A path replaced before the gate was ever opened is invisible**, exactly as in probe E (§6a.9): once the
  holder row points elsewhere, no relational row mentions the old path. In this database that is INC-001
  §2.7's category and it is already populated — §1's census found 13 unclaimed `chat-media` objects and 2
  unclaimed avatars — and P06-006 does not address it.
- **`retention_run` still does not see any of these classes.** Its comment counts `profiles.avatar_url` as
  protected (`20261108120000_retention_job.sql:9-11`) but its predicate only covers `message_attachments` and
  `sticker_pack_items`, and its delete is limited to `bucket_id = 'chat-media'`
  (`20261108120000_retention_job.sql:165-177`), so `avatars`, `sticker-library`, `dsar-exports` and
  `link-previews` are outside the sweep entirely. That mismatch is recorded in the migration header and is
  P06-036/038/061's work; this probe does not test it and does not fix it.

**Recorded run, 2026-11-10 — agent, through the Supabase connector (AUDIT-083): F0–F22 all PASS**, with the
nine corrections above applied to this section as a result. The gate was open for **414.6 s**
(`12:36:51.781272+00` -> `12:43:46.401725+00`, read at F18 because closing the gate destroys the opening
timestamp) and was verified closed afterwards; `storage_deletion_journal` stayed at **0** rows throughout.
Headline observations: F2/F3 = 0/0 with the gate closed across six holder rows on five triggers; F5 stripped
`?v=2` and kept the folder prefix, taking `image/jpeg`/`1200` from the catalog; F7 took `image/webp`/`8192`
from the **holder row**, not the catalog; F9 held one thumbnail with two live references and
`owner_uuid` NULL; F10 -> F11 walked 2 -> 1 -> 0 references with the object row surviving and the journal
empty; F12 registered **0** external paths while both external holder rows existed; F13 raised
`P0001: avatar capture: deletable_state (profile_avatar)` and F14 showed the profile row still pointing at
avatar 2 (the subtransaction rolled back cleanly), while F15/F16 showed the preview capture **skipping
silently** (message inserted, 0 references) — the asymmetry is real and it is intentional; F20 honoured
`batch_limit_per_class = 2` (at most 2 `processed` per class, 19 sticker rows left), F21 finished them
(`rows_still_incomplete = 0`, `completed = true`) with `physical_state_written = 'unknown'`,
`catalog_read_for_uploaded_at = true`, `catalog_read_for_content_metadata = false`. The backfill also closed
6a.9's gap for the avatar class additively: all **3** profiles holding a first-party avatar URL now have a
registry row and a reference (registry 39 objects / 38 references at the end of the run, every
`physical_state` still `unknown`). Two residue facts to carry into §7: the explicitly registered avatar-1
object has **0** references, and 8 registry rows have `content_type` NULL — including the two *real*
avatars, whose catalog rows exist, which is the direct evidence for
`catalog_read_for_content_metadata = false`.

## 6c. Probe G — upload reservation with expiry and owner-bound paths (P06-007)

> **WRITTEN 2026-11-10; PARTIALLY RUN THE SAME DAY.** The owner deployed the file on 2026-11-10 (ledger
> **84 → 85**, head `20270118121100`) and the agent then re-read the live database **read-only**. The whole probe
> was run the same day — part (a) (the write-free half) and then part (b) with §7c, after the owner delegated the
> choice — so **50 of the 51** checks are observations, recorded under 6c.5 and 6c.8. The single exception is
> **G32**, the primitive's `unique_violation` race branch, which is **unobservable by design** in a
> single-threaded probe and stays recorded as read-from-file. Everything below that still says "expected" now also
> has an observed value beside it. The rest of this banner is kept as it was written, because it needs
> two client identities, real reservations, an open gate, one catalog row and deletions; every "expected" in those
> rows is still a prediction from the file's text. It is the probe for
> `supabase/migrations/20270118121100_upload_reservation.sql` and the only probe in this runbook that **needs two
> client identities**: roadmap :859's acceptance is "another account cannot claim or reference the reservation",
> which one identity cannot express. Running the rest needs its own explicit owner approval, and §7c deletes rows
> afterwards.
>
> **Recorded 2026-11-10 (agent, read-only, immediately after the owner's push).**
>
> | Check | Observed |
> | --- | --- |
> | G1 | **0** `reserved` rows — read **before** the push, so the new CHECK validated every existing row cleanly |
> | G2 | 7 definitions, all `prosecdef = true` with `proconfig = {search_path=""}`; volatility `i` (TTL), `s` (status), `v` (the rest). `authenticated` EXECUTE on **only** `reserve_upload_path` and `release_upload_reservation`; `service_role` on those two plus `register_attachment_object`, `upload_reservation_status`, `sweep_expired_upload_reservations`; the TTL and the trigger function on **nobody**; `anon` on nothing |
> | G3 | 1 trigger row: `deferrable=false initdeferred=false enabled=O is_constraint=false tgtype=5` — ROW + INSERT, AFTER, an ordinary trigger |
> | G4 | `CREATE INDEX attachment_objects_reserved_expiry_idx ON public.attachment_objects USING btree (reservation_expires_at) WHERE (lifecycle_state = 'reserved'::text)` |
> | G5 | `CHECK (((lifecycle_state <> 'reserved'::text) OR (reservation_expires_at IS NOT NULL)))` |
> | G6 BASE-G | `{"active":0,"expired":0,"by_class":{},"by_bucket":{},"missing_expiry":0,"expired_sweepable":0,"registry_rows_total":23,"reserved_rows_total":0,"expired_with_reference":0,"expired_with_catalog_row":0,"expiring_within_5_minutes":0}` |
> | G7 | **37** catalog rows |
> | G8 | gate `'false'` |
> | G11 | **`01:00:00`** — the owner-ratified hour, live, read as the function owner |
> | extra | ledger **85** / head `20270118121100` / name `upload_reservation`; `reservation_expires_at` = `timestamp with time zone`, nullable; `register_attachment_object` has exactly **1** definition and its body mentions `reservation_expires_at`; `attachment_objects_state_check` still does **not** contain `expired`; registry **23/23**, journal **8**, auth users 5, profiles 5, conversations 5, messages 370, `message_attachments` 0, sticker items 20 — **the push changed no data** |
>
> **G12 has since been observed as a real refusal** — see the part-(a) record below.

**Recorded 2026-11-10, part (a) — the write-free checks, run by the agent through the connector after the owner
approved continuing.** No fixture, no scratch table, no gate change, no reservation, no deletion. Each refusal was
produced inside one transaction by a `DO` block that switched to `authenticated`, set `request.jwt.claims` for A,
called the function inside a nested `begin … exception` block and captured `returned_sqlstate`, `message_text`,
`pg_exception_detail` and `pg_exception_hint`. **All fifteen came back exactly as this section predicts:**

| # | Observed SQLSTATE | Observed message text (verbatim) |
| --- | --- | --- |
| G12 | **42501** | `permission denied for function upload_reservation_ttl` |
| G17 | P0001 | `reserve_upload_path: class_not_reservable` |
| G18 | P0001 | `reserve_upload_path: content_type_not_allowed (avatars)` |
| G19 | P0001 | `reserve_upload_path: size_exceeds_bucket_limit (avatars)` |
| G20 | P0001 | `reserve_upload_path: size_negative` |
| G21 | P0001 | `reserve_upload_path: file_name_invalid (message_attachment)` |
| G22 | P0001 | `reserve_upload_path: file_name_invalid (message_attachment)` — the `../escape.png` traversal attempt |
| G23 | P0001 | `reserve_upload_path: not_a_participant (message_attachment)` |
| G24 | P0001 | `reserve_upload_path: conversation_required (message_attachment)` |
| G25 | P0001 | `reserve_upload_path: ttl_out_of_range` — **twice**, for 59 and for 86401 |
| G26 | **MC401** | `reserve_upload_path: not_authenticated` — with **no** claim set at all |
| G29 | **42501** | `permission denied for function register_attachment_object` |
| G34 | **42501** | `permission denied for function attach_object_reference` |
| G44 | **MC401** | `release_upload_reservation: not_authenticated` |

**`pg_exception_detail` and `pg_exception_hint` were empty on every one** (captured explicitly for G18, G22 and
G23). So the privacy rule is now an observation rather than a claim: a refused client learns a reason token and at
most a bucket id or an object class — never a path, an object id, a conversation id or a user id, and nothing in a
DETAIL or HINT either. `auth.uid()` read **after** `reset role` was NULL, i.e. no claim leaked into the session.

Three checks came out **stronger than this section's own script**, because real rows already existed and no fixture
was needed: **G21/G22** ran against a conversation A really is in (`102e2fa3-848a-4289-b9a3-1fe3f99b7fa1`),
**G23** against a conversation A really is *not* in (`d5488914-b250-4b37-8408-627a278fa103`), and **G29/G34** named
a real registry object (`47dc666e-13a7-41c9-80ae-a564feda6065`, an avatar row belonging to A). All were refused
before touching anything.

**Post-run proof that nothing was written** (read-only, after every call): registry **23** objects / **23**
references, `reserved` rows **0**, `storage.objects` **37**, journal **8**, conversations **5**, participants **10**,
messages **370**, profiles **5**, gate `'false'`, `p06%` scratch tables **0**, `p06%` object paths **0**, `manual`
references **0**, `upload_reservation_status()` still every counter **0** with `registry_rows_total = 23`, ledger
still **85**. **BASE-G is therefore still valid for whoever runs part (b)** — nothing was consumed or dirtied.

> **⚠ Two checks were mis-filed as write-free and are NOT: G10 and G27.** G10 reads the two fixture conversations
> 6c.2 creates, so it cannot run before them; and G27 is not a refusal at all — it is a **successful** reservation
> with `ttl_seconds = 60`, i.e. it creates the row `r0` that 6c.8 lets expire. Both belong to part (b). Recorded
> here because the mistake was made in the approval request the owner answered, and anybody reusing that split
> would have believed two writes were reads.

**What it would establish if it passes:** that the TTL is a single owner-ratified value and the new CHECK is
one-directional; that a reservation's authoritative path segments are built server-side and would satisfy the
**deployed** Storage policy for the same account; that a second account can neither name the first account's
folder, nor move its ownership, nor reference its `reserved` object while the gate is open; that release is
owner-bound and not an existence oracle; and that expiry is real (a row reserved for 60 seconds is expired 61
seconds later) and that the sweeper deletes registry rows only, keeping anything a reference or a catalog row
still points at.

**What it cannot establish** is listed in 6c.7 — read that before running anything, because two of its items
change what a PASS is worth.

### 6c.0 Preconditions

| # | Precondition | How to check |
| --- | --- | --- |
| 1 | §1–§6b have run and been cleaned up (§7/§7a executed): registry **23** objects / **23** references, `storage.objects` **37**, gate `'false'` | §1, §7 |
| 2 | The migration ledger is **84** with head `20270118121000`, i.e. `20270118121100` is still unapplied | §1 |
| 3 | The **pre-apply check** in the file's header returned **0** rows — no `reserved` row lacks an expiry | 6c.0(a) |
| 4 | The two identities from §5.1 still exist, and both are in `auth.users` (`profiles.id` **is** the `auth.users` id) | 6c.0(b) |
| 5 | Applying the file is an owner-approved deploy step (owner-run `supabase db push --linked`, never the SQL Editor, never `create_migration`) | §2's rules |

**(a) The pre-apply check, read-only, and it must return 0 before the file is applied** — the CHECK added in
§1 of the migration validates every existing row:

```sql
select count(*) as reserved_rows from public.attachment_objects
 where lifecycle_state = 'reserved';                                     -- G1: expected 0
```

**G1 must not mention `reservation_expires_at`.** That column does not exist until the file is applied, so the
stricter form (`… and reservation_expires_at is null`) fails with **42703** at exactly the moment it is needed.
It only becomes valid *after* the push, when it must also return 0 — that is the same fact
`upload_reservation_status()` reports as `missing_expiry` (G6). The first draft of this section put the
post-apply form here, which would have made the very first step of the probe unrunnable.

If it returns anything but 0, **stop**: applying the file would fail part-way, and `create trigger` and
`add constraint` have no `IF NOT EXISTS`, so a push that fails half-way must not simply be re-run. On
2026-11-10 the value was 0 (after the AUDIT-084 cleanup there were no `reserved` rows at all).

**(b) Apply the file** the same way §2 applied the seven: `supabase db push --linked`, owner-run, then re-read
the ledger — expected **85**, head `20270118121100`. Record both. Probes A–F's results were obtained at 84 and
stay valid: this file is additive, replaces one function body without changing its behaviour, and its only new
trigger is gated **closed**.

**(c) The catalog facts, read-only** — these are the shapes the file claims, and the probe should not take them
on faith:

```sql
select p.proname, p.prosecdef, p.proconfig, p.provolatile,
       has_function_privilege('authenticated', p.oid, 'EXECUTE') as authenticated_execute,
       has_function_privilege('service_role',  p.oid, 'EXECUTE') as service_execute
from pg_proc p
join pg_namespace n on n.oid = p.pronamespace
where n.nspname = 'public'
  and p.proname in ('upload_reservation_ttl', 'register_attachment_object', 'reserve_upload_path',
                    'release_upload_reservation', 'enforce_reservation_reference_owner',
                    'upload_reservation_status', 'sweep_expired_upload_reservations')
order by p.proname;                                                     -- G2: expected 7 rows

select tgname, tgenabled, tgdeferrable, tginitdeferred, tgconstraint
from pg_trigger
where tgname = 'attachment_object_references_reservation_owner_guard';  -- G3: expected 1 row

select indexname, indexdef from pg_indexes
where indexname in ('attachment_objects_reserved_expiry_idx');          -- G4: expected 1 partial index

select conname, pg_get_constraintdef(oid)
from pg_constraint
where conname = 'attachment_objects_reservation_expiry_check';          -- G5: expected the one-directional CHECK
```

| # | Expected | What a PASS proves |
| --- | --- | --- |
| G2 `reserve_upload_path` / `release_upload_reservation` | `prosecdef = true`, `proconfig = {search_path=""}`, `authenticated_execute = true`, `service_execute = true` | the two client entry points are definer with an empty path and reachable by a signed-in client |
| G2 `upload_reservation_status` / `sweep_expired_upload_reservations` | `authenticated_execute = false`, `service_execute = true` | operator calls are not client-callable |
| G2 `upload_reservation_ttl` / `enforce_reservation_reference_owner` | `authenticated_execute = false`, `service_execute = false`; the TTL is `provolatile = 'i'` (immutable) | the policy value and the trigger body are callable from inside definer bodies only, and the TTL is folded by the planner rather than re-evaluated |
| G2 `register_attachment_object` | `prosecdef = true`, `authenticated_execute = false` | unchanged from P06-009 — the replacement did not widen the primitive's reach |
| G3 | `tgenabled = 'O'`, `tgdeferrable = false`, `tginitdeferred = false`, `tgconstraint = 0` | an ordinary `AFTER INSERT` trigger: it fires on the row that was just written, with no COMMIT-time attribution problem (compare probe A's deferrable trigger and probe D1) |
| G4 | `create index … on public.attachment_objects using btree (reservation_expires_at) where ((lifecycle_state = 'reserved'::text))` | the sweep and the status read are indexed over `reserved` rows only, not over the whole registry |
| G5 | `CHECK (((lifecycle_state <> 'reserved'::text) OR (reservation_expires_at IS NOT NULL)))` | **one-directional**: a reservation cannot outlive its window, while a promoted row may keep the record of when it was reserved — this is what keeps P06-008 free to promote without clearing the column |

### 6c.1 Baseline, before any fixture (read-only)

```sql
select public.upload_reservation_status();                              -- G6: paste the JSON (BASE-G)
select count(*) as catalog_rows from storage.objects;                   -- G7: expected 37 (BASE)
select key, value from public.attachment_lifecycle_config
 where key = 'attachment_reference_guard_enabled';                      -- G8: expected 'false'
```

**G6 BASE-G must show `reserved_rows_total = 0`, `active = 0`, `expired = 0`, `missing_expiry = 0`,
`registry_rows_total = 23`, and `expired_with_reference = expired_with_catalog_row = expired_sweepable = 0`.**
`missing_expiry = 0` is the interesting one: it is the same fact G1 checked, now read through the file's own
reporting function. Every later count in this probe is BASE-G plus a number.

### 6c.2 Fixtures, created with the gate CLOSED

Two conversations: one that A is in (so a chat-media reservation is legal) and one that A is **not** in (the
`not_a_participant` control). Nothing else is created here — reservation paths contain a fresh uuid, so no
fixture can know them in advance, which is why every reservation this probe makes is recorded into the scratch
table the moment it is made.

```sql
create table if not exists public.p06_probe_g (k text primary key, v text);

do $$
declare v_a uuid; v_b uuid; v_conv uuid; v_out uuid;
begin
    select id into v_a from public.profiles order by created_at limit 1;
    select id into v_b from public.profiles order by created_at offset 1 limit 1;
    if v_a is null or v_b is null then
        raise exception 'probe G needs the two identities from section 5.1';
    end if;
    insert into public.p06_probe_g (k, v) values ('a', v_a::text), ('b', v_b::text)
    on conflict (k) do update set v = excluded.v;

    insert into public.conversations (kind, title, created_by)
    values ('group', 'p06-probe-g-conv', v_a) returning id into v_conv;
    insert into public.conversation_participants (conversation_id, user_id, role)
    values (v_conv, v_a, 'admin'), (v_conv, v_b, 'member');

    insert into public.conversations (kind, title, created_by)
    values ('group', 'p06-probe-g-out', v_b) returning id into v_out;
    insert into public.conversation_participants (conversation_id, user_id, role)
    values (v_out, v_b, 'admin');

    insert into public.p06_probe_g (k, v)
    values ('conv', v_conv::text), ('out', v_out::text)
    on conflict (k) do update set v = excluded.v;
end $$;

select k, v from public.p06_probe_g order by k;                         -- G9: a, b, conv, out
select public.is_conversation_participant((select v::uuid from public.p06_probe_g where k='conv')) as a_in_conv,
       public.is_conversation_participant((select v::uuid from public.p06_probe_g where k='out'))  as a_in_out;
                                                                        -- G10: expected t / f
```

**G10 is the precondition for the whole `not_a_participant` control**: the second query runs as the dashboard
role, whose `auth.uid()` is NULL, so both columns being `t`/`f` also confirms the helper reads the JWT claim and
not the SQL role. If G10 comes back `f`/`f`, the fixture did not land and nothing below means anything.

### 6c.3 The TTL is one value in one place

```sql
select public.upload_reservation_ttl();                                 -- G11: expected 01:00:00

begin;
set role authenticated;
select set_config('request.jwt.claims', json_build_object(
    'sub', (select v from public.p06_probe_g where k = 'a'),
    'role', 'authenticated')::text, true);
select public.upload_reservation_ttl();
commit;                                                                 -- G12: expected 42501 permission denied
```

**G11/G12 together are the owner decision made executable.** One hour is the owner's value (ADR 0070:168 makes
expiry an owner decision), it is readable by the definer bodies that need it, and no client can call it, change
it or read a second copy — because there is no second copy. If G11 returns anything other than `01:00:00`,
somebody changed the decision without recording it; stop and say so.

### 6c.4 A reserves: the path is server-built and the deployed policy would accept it

Each call is its own transaction, because a refused call aborts it. **A is `authenticated` with A's claim in
every one of them.**

```sql
begin;
set role authenticated;
select set_config('request.jwt.claims', json_build_object(
    'sub', (select v from public.p06_probe_g where k = 'a'),
    'role', 'authenticated')::text, true);
select public.reserve_upload_path('avatar', null, null, 'image/png', 1024, null);
commit;                                                                 -- G13: paste the JSON
```

| Field | Expected | What a PASS proves |
| --- | --- | --- |
| `bucket_id` | `avatars` | the class decided the bucket; no parameter chose it |
| `object_path` | `<A uuid>/<a fresh uuid>.png` — segment 1 **is** A, and the extension follows the content type (`image/png` → `.png`, `image/webp` → `.webp`, anything else → `.jpg`) | the authoritative segments are server-built and match `20261019120000:69-78`, so the same account may already write there |
| `owner_uuid` | A | the owner came from `auth.uid()`, never from a parameter |
| `ttl_seconds` / `reservation_expires_at` | `3600` / between `now() + 59 minutes` and `now() + 61 minutes` | the TTL default is the function's value, and the window is stamped at reserve time |
| `allowed_content_types` / `max_size_bytes` | `["image/jpeg","image/png","image/webp"]` / `2097152` | **read from `storage.buckets` at call time**, not copied into the file |
| `object_class` | `avatar` — the class the object **will** have, not `'upload_reservation'` | every capture trigger and status function groups by `object_class`, so a reservation filed under its own class would be referenced as a foreign class |

**Record this row's `object_id` and `object_path` into the scratch table immediately** — an avatar path has no
marker in it (its leaf is a generated uuid), so §7c can only find it through the scratch table:

```sql
insert into public.p06_probe_g (k, v)
values ('g13_id',   '<paste object_id>'),
       ('g13_path', '<paste object_path>')
on conflict (k) do update set v = excluded.v;
```

Then the chat-media shape, whose leaf *can* carry the marker:

```sql
begin;
set role authenticated;
select set_config('request.jwt.claims', json_build_object(
    'sub', (select v from public.p06_probe_g where k = 'a'),
    'role', 'authenticated')::text, true);
select public.reserve_upload_path('group_photo', null,
                                  (select v::uuid from public.p06_probe_g where k = 'conv'),
                                  'image/png', 1003, null);
commit;                                                                 -- G14: paste the JSON
```

**G14 expects `bucket_id = 'chat-media'`, `object_path = '<conv uuid>/<A uuid>/<a fresh uuid>/group-photo.jpg'`**
(the leaf defaults to `group-photo.jpg` for a `group_photo` with no file name, which is the name
`OfflineFirstGroupRepository.kt:273` really writes), `allowed_content_types` = the five **wildcards**
`["image/*","video/*","audio/*","application/*","text/*"]`, and `max_size_bytes = 52428800`.

**Record `g14_id` and `g14_path` in the scratch table too.** Its leaf is the default `group-photo.jpg`, so
§7c cannot find this row by marker — only through the id recorded here.

**G15 — the strongest single assertion in this probe.** Take G14's path and put it through the predicates of the
*deployed* Storage policy (`20270118120000:606-613`), unchanged:

```sql
select array_length(storage.foldername(v_path), 1) = 3                     as three_folder_segments,
       (storage.foldername(v_path))[2] =
           (select v from public.p06_probe_g where k = 'a')                as uploader_is_segment_two,
       public.is_conversation_participant(
           public.chat_media_conversation_id(v_path))                      as participant_check_passes
from (select '<paste G14 object_path>' as v_path) as t;
                                                                            -- G15: expected t / t / t
```

A PASS here means a reservation is not a parallel idea about paths: it hands back exactly what the live bucket
policy will accept from this account. A FAIL means the file invents paths clients cannot write, and P06-008
would inherit that.

**G16 — the wildcard branch, the most likely place the file is wrong.** `chat-media`'s list is wildcarded, so a
naive `= any(allowed_mime_types)` would refuse every real upload to it:

```sql
begin;
set role authenticated;
select set_config('request.jwt.claims', json_build_object(
    'sub', (select v from public.p06_probe_g where k = 'a'),
    'role', 'authenticated')::text, true);
select public.reserve_upload_path('message_attachment', 'p06-probe-g-1.mp4',
                                  (select v::uuid from public.p06_probe_g where k = 'conv'),
                                  'video/mp4', 1048576, null);
commit;                                                                 -- G16: expected a JSON document, NOT a refusal
```

`video/mp4` is in no bucket list literally; it is accepted only because `video/*` matches it. Record the
`object_id` as `g16_id` in the scratch table.

### 6c.5 The refusals, each in its own call as A

Run each as one transaction (`begin; set role authenticated; set_config(…); select …; commit;`) and record the
**SQLSTATE and the message text verbatim**. Every message must carry a reason token and at most a bucket id or
object class — never a path, object id, conversation id or user id — because a definer function's `raise`
reaches the client verbatim through PostgREST (the rule `20270118120700:355` states, which probe D1 confirmed:
there was no DETAIL).

| # | Call | Expected | What a PASS proves |
| --- | --- | --- | --- |
| G17 | `reserve_upload_path('sticker', 'x.png', null, 'image/png', 10, null)` | `reserve_upload_path: class_not_reservable` | the owner's scope decision (chat-media + avatars) is **enforced**, not merely documented in a comment |
| G18 | `reserve_upload_path('avatar', null, null, 'application/x-msdownload', 10, null)` | `reserve_upload_path: content_type_not_allowed (avatars)` | the bucket's own MIME list is the authority, and the token names the bucket but nothing about the caller |
| G19 | `reserve_upload_path('avatar', null, null, 'image/png', 2097153, null)` | `reserve_upload_path: size_exceeds_bucket_limit (avatars)` | the size limit is the bucket's, read at call time — 2097152 + 1 is refused |
| G20 | `reserve_upload_path('avatar', null, null, 'image/png', -1, null)` | `reserve_upload_path: size_negative` | a negative size is not a limit question |
| G21 | `reserve_upload_path('message_attachment', null, <conv>, 'image/png', 10, null)` | `reserve_upload_path: file_name_invalid (message_attachment)` | a chat-media leaf is required (only `group_photo` has a default) |
| G22 | `reserve_upload_path('message_attachment', '../escape.png', <conv>, 'image/png', 10, null)` | `reserve_upload_path: file_name_invalid (message_attachment)` | the leaf regex `^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$` refuses a traversal attempt and a leading dot |
| G23 | `reserve_upload_path('message_attachment', 'p06-probe-g-2.png', <out>, 'image/png', 10, null)` | `reserve_upload_path: not_a_participant (message_attachment)` | the same participant rule the Storage policy enforces is enforced before a path is handed out |
| G24 | `reserve_upload_path('message_attachment', 'p06-probe-g-2.png', null, 'image/png', 10, null)` | `reserve_upload_path: conversation_required (message_attachment)` | a chat-media path cannot be built without a conversation |
| G25 | `reserve_upload_path('avatar', null, null, 'image/png', 10, 59)` and again with `86401` | `reserve_upload_path: ttl_out_of_range` twice | the bounds are 60..86400 s; the owner's hour is the default, not the only value |
| G26 | the same call as G13 but with **no** `set_config` line | `reserve_upload_path: not_authenticated`, SQLSTATE **MC401** | the project-wide idiom for "no identity", and the reason an anonymous caller cannot reserve |
| G27 | `reserve_upload_path('avatar', null, null, 'image/png', 10, 60)` | a JSON document with `ttl_seconds = 60` — **record it as `r0_id` / `r0_path`** | the short-window row 6c.7 lets expire naturally |

**`path_too_long` is deliberately not tested: it is unreachable.** The leaf regex caps a file name at 128
characters and the other segments are uuids, so the longest path this function can build is
36 + 1 + 36 + 1 + 36 + 1 + 128 = **239** characters against a 1024 bound. Say that in the reply rather than
inventing a call that cannot fail — the bound exists because `object_path` is declared bare `text not null`
(`20270118120500:79`) with no length CHECK anywhere.

**Recorded 2026-11-10, part (b) and §7c — the whole probe, run by the agent through the connector after the owner
delegated the choice.** Fixtures, eight reservations, one catalog row, one `uploaded` control row, three `manual`
references, an open gate and two sweep-deletions were all created and then removed by §7c. The database ended
exactly at BASE-G. One transaction per call, `reset role;` first, role switches and claims inside `DO` blocks, and
results carried out through transaction-local GUCs because only the last result set returns.

| # | Observed |
| --- | --- |
| G9 | scratch rows `a`, `b`, `conv` = `f5a83752-618a-429d-9174-f04e5ac1d83a`, `out` = `f0bdb1d3-f0e2-4b25-821b-f91280e624a9` |
| G10 | `a_in_conv=true a_in_out=false` |
| G13 | `avatars` · path `3d0398f2-…/7936b143-….png` — segment 1 is A, extension follows `image/png` · owner A · `ttl_seconds 3600` · `max_size_bytes 2097152` · `allowed_content_types ["image/jpeg","image/png","image/webp"]` |
| G14 | `chat-media` · path `<conv>/<A>/c019ed0a-…/group-photo.jpg` — the **default leaf** · `max_size_bytes 52428800` · the five **wildcards** |
| G15 | `three_folder_segments=true uploader_is_segment_two=true participant_check_passes=true` |
| G16 | `video/mp4` **accepted** through `video/*`; leaf `p06-probe-g-1.mp4`; class `message_attachment` |
| G27 | `ttl_seconds = 60`, expiry exactly reserve + 60 s |
| r1/r2/r3 | paths as designed; r2's extension followed `image/jpeg` → `.jpg`; r3 `ttl_seconds = 3600` |
| G28 | B's reservation: `segment_one_is_B=true owner_is_B=true differs_from_A_path=true` |
| G30 | `returned_is_A_row=true owner_before_is_A=true owner_after_is_A=true owner_moved_to_B=false expiry_unchanged=true rows_for_that_path=1` |
| G31 | `23505 attachment_objects_bucket_path_key` |
| G33/G51 | gate `'true'` then `'false'` — both inside **one** transaction, see the window caveat below |
| G35 | allowed, `refs_on_r1 = 1` |
| **G36** | **`P0001 reservation guard: owner_mismatch (manual)` and `refs_on_r1` still `1`** — roadmap :859's acceptance |
| G37 | allowed with `request.jwt.claims` set to `''` (so `auth.uid()` is NULL), `refs_on_g13 = 1` |
| G38a | an `uploaded` row **keeping** an expiry was accepted — the CHECK is one-directional |
| G38 | B referencing A's **`uploaded`** object was allowed — the guard skips non-`reserved` rows |
| G38b | `23514 attachment_objects_reservation_expiry_check` |
| G39 | `active = 8`, `expired = 0`, `missing_expiry = 0` |
| G40 | `3 expired, 5 active, missing_expiry 0`, and all three still `lifecycle_state = 'reserved'`. **Natural** expiry: no UPDATE touched them and no `pg_sleep` was needed — 104 s elapsed between the calls |
| G41 | `{"released": true, "object_id": …}`; the row survives, state still `reserved`, expiry = `now()` |
| G42/G43 | both `P0001 release_upload_reservation: unknown_or_not_yours`, and **identical = true** |
| G45 | `examined 4, rows_deleted 2, kept_with_reference 1, kept_with_catalog_row 1, expired_remaining 2, physical_state_written 'none', storage_api_called false` |
| G46 | `examined 2, rows_deleted 0`, kept 1/1 — idempotent |
| G47 | `examined 1` at `batch_limit 1`; the first row in `(expiry, id)` order was the referenced one |
| G48 | **both** `0` and `5001` refused with `p_batch_limit must be between 1 and 5000` |
| G49 | `registry_rows_total 30`, `reserved_rows_total 6`, `active 4`, `expired 2`, `missing_expiry 0`, `expired_sweepable 0`, `by_class {avatar 3, group_photo 1, message_attachment 2}`, `by_bucket {avatars 3, chat-media 3}` |
| G50 | catalog **38** = BASE 37 + r2's row, so the sweep deleted no catalog row; rows with `physical_state <> 'unknown'` = **0** |
| §7c | references **3**, registry rows **7**, catalog rows **1**, conversations **2** (3 participants cascaded), scratch table dropped |
| after | registry **23/23**, `reserved` **0**, `manual` refs **0**, catalog **37** (avatars 4, chat-media 13, link-previews 4, sticker-library 16), conversations 5, participants 10, messages 370, profiles 5, `message_attachments` 0, sticker items 20, auth users 5, gate `'false'`, ledger **85**, status all zeros with `registry_rows_total 23` |
| journal | **9** rows, not 8: §7c.3's catalog delete fired the P00-099 trigger and wrote `avatars` / r2's path / `deleted_by_role 'postgres'` / `mime_type 'image/jpeg'` copied / `object_created_at` = the insert time / `physical_state 'unknown'` / `physical_checked_at` NULL / `owner_uuid` NULL with `owner_id_text` filled. **Append-only by design — not residue, and not to be deleted** |

> **⚠ Two probe-design defects found by running it, both of which would have produced a wrong result.**
> **(1) A cross-account reference test must use a distinct `reference_id`.** `attach_object_reference` inserts
> `on conflict on constraint attachment_object_references_key do nothing`, so if B had used the same
> `(object_id, reference_class, reference_id)` triple as A, the conflict would have swallowed the INSERT, the
> `AFTER INSERT` trigger would never have fired, and **G36 would have reported a false PASS** — the single most
> dangerous failure mode in this probe, because it fails in the direction of "looks fine". This run used A's uuid
> as G35's reference id and B's uuid as G36's.
> **(2) Measuring the gate window inside one transaction is degenerate.** `now()` is the *transaction* timestamp, so
> opening and closing the gate in the same transaction wrote the **same** `updated_at` twice and G51 reported
> `window_seconds = 0.000`. Use `clock_timestamp()` for a wall-clock window, or open and close in separate calls as
> §6a.4/§6a.8 do. The single-transaction form was chosen deliberately here to keep the gate open for about one
> second instead of minutes — a good trade, but it costs the measurement. This is the third window lesson in this
> runbook: probe E's window is unmeasurable, D's was 57.5 s, F's was 414.6 s.

### 6c.6 B cannot claim A's reservation

This is the first half of roadmap :859's acceptance, and it needs both identities.

```sql
begin;
set role authenticated;
select set_config('request.jwt.claims', json_build_object(
    'sub', (select v from public.p06_probe_g where k = 'b'),
    'role', 'authenticated')::text, true);
select public.reserve_upload_path('avatar', null, null, 'image/png', 1024, null);
commit;                                                                 -- G28: paste the JSON
```

**G28 expects a valid reservation whose `object_path` starts with B's uuid and whose `owner_uuid` is B.** The
point is not that the call fails — it is that **there is no parameter through which B could name A's folder**:
`reserve_upload_path` takes a class, a file name, a conversation, a content type, a size and a TTL, and builds
the authoritative segments itself. Record `g28_id` in the scratch table.

```sql
begin;
set role authenticated;
select set_config('request.jwt.claims', json_build_object(
    'sub', (select v from public.p06_probe_g where k = 'b'),
    'role', 'authenticated')::text, true);
select public.register_attachment_object('avatars',
       (select v from public.p06_probe_g where k = 'g13_path'), 'avatar',
       (select v::uuid from public.p06_probe_g where k = 'b'), null, null);
commit;                                                                 -- G29: expected 42501 permission denied
```

G29 is the grant boundary: P06-009's primitive is not client-callable, so a client cannot even attempt a
takeover through it (the same shape probe B7 observed).

**G30 — what happens if an operator tries anyway, and this is the corrected expectation.** As `service_role`
with B's claim, call the primitive on **A's** reserved path. The first draft of this probe expected `23505`;
re-reading `register_attachment_object`'s idempotent branch (`20270118121100:190-201`) shows it returns the
**existing row's id without raising**, provided the row is not in a deletion or held state:

```sql
do $$
declare v_id uuid;
begin
    set_config('request.jwt.claims', json_build_object(
        'sub', (select v from public.p06_probe_g where k = 'b'),
        'role', 'authenticated')::text, true);
    v_id := public.register_attachment_object('avatars',
        (select v from public.p06_probe_g where k = 'g13_path'), 'avatar',
        (select v::uuid from public.p06_probe_g where k = 'b'), null, null);
    insert into public.p06_probe_g (k, v) values ('g30_returned_id', v_id::text)
    on conflict (k) do update set v = excluded.v;
    execute 'reset role';
end $$;

select (select v from public.p06_probe_g where k = 'g30_returned_id')
     = (select v from public.p06_probe_g where k = 'g13_id')             as returned_a_row_not_b,
       (select owner_uuid::text from public.attachment_objects
         where id = (select v::uuid from public.p06_probe_g where k = 'g13_id'))
     = (select v from public.p06_probe_g where k = 'a')                  as owner_is_still_a,
       (select count(*) from public.attachment_objects
         where object_path = (select v from public.p06_probe_g where k = 'g13_path'))
                                                                         as rows_for_that_path;
                                                                        -- G30: expected t / t / 1
```

**G30 reads as: the claim attempt returns somebody else's row, moves nothing, and creates nothing.** Ownership
is never a writable parameter of the primitive, and `attachment_objects_bucket_path_key` (`20270118120500:111`)
makes a second row for that path impossible. **G31** proves that second half directly — a raw INSERT must fail
where the function declined to:

```sql
do $$
declare v_state text; v_con text; v_msg text;
begin
    begin
        insert into public.attachment_objects
            (bucket_id, object_path, object_class, owner_uuid, lifecycle_state, reservation_expires_at)
        values ('avatars', (select v from public.p06_probe_g where k = 'g13_path'), 'avatar',
                (select v::uuid from public.p06_probe_g where k = 'b'), 'reserved', now() + interval '1 hour');
        v_msg := 'NO EXCEPTION';
    exception when unique_violation then
        get stacked diagnostics v_state = returned_sqlstate, v_con = constraint_name;
        v_msg := v_state || ' ' || coalesce(v_con, '(none)');
    end;
    insert into public.p06_probe_g (k, v) values ('g31', v_msg)
    on conflict (k) do update set v = excluded.v;
end $$;
select v from public.p06_probe_g where k = 'g31';
                                    -- G31: expected '23505 attachment_objects_bucket_path_key'
```

**G32 — and if `reserve_upload_path` itself ever got back a row it did not own**, it would refuse rather than
adopt it: the post-insert re-read raises `reserve_upload_path: path_not_reservable (<class>)`. That branch
cannot be reached through a client call (a fresh uuid segment makes the collision practically impossible), so
record it as **read from the file, not observed**, and do not invent a way to force it.

### 6c.7 The reference guard — the acceptance's second half (gate OPEN)

> The gate must be open for the new trigger to fire at all, and **`updated_at` has to be read in the same call
> that opens it**: §6a.8's lesson is that the step which closes the gate destroys the timestamp that would
> measure the window.

```sql
update public.attachment_lifecycle_config
   set value = 'true', updated_at = now()
 where key = 'attachment_reference_guard_enabled';
select key, value, updated_at from public.attachment_lifecycle_config
 where key = 'attachment_reference_guard_enabled';      -- G33: expected 'true' + PASTE the timestamp
```

**G34 — a client cannot write a reference at all**, whatever the guard does:

```sql
begin;
set role authenticated;
select set_config('request.jwt.claims', json_build_object(
    'sub', (select v from public.p06_probe_g where k = 'a'),
    'role', 'authenticated')::text, true);
select public.attach_object_reference(
    (select v::uuid from public.p06_probe_g where k = 'g13_id'), 'manual',
    (select v from public.p06_probe_g where k = 'a'));
commit;                                                 -- G34: expected 42501 permission denied
```

The reference functions are `service_role`-only (P06-009), so the guard is a second wall behind the grant, not
the only one. Everything below therefore drives the reference through `service_role` and varies **the claim**,
which is exactly what the trigger reads: `auth.uid()`, not the SQL role.

| # | Claim on the call | Reference target | Expected | What a PASS proves |
| --- | --- | --- | --- | --- |
| G35 | A | A's `reserved` object (`g13_id`), class `manual` | allowed — 1 reference | the owner may reference its own reservation |
| G36 | **B** | A's `reserved` object (`g13_id`), class `manual` | **refused**: `reservation guard: owner_mismatch (manual)`, SQLSTATE **P0001**, and the reference count stays **1** | **roadmap :859's acceptance: another account cannot reference the reservation** |
| G37 | none (`auth.uid()` NULL) | A's `reserved` object, class `manual` | allowed — count becomes 2 | server-side writes (capture triggers, backfills, operators) are not blocked by a guard that only knows about accounts |
| G38 | **B** | an **`uploaded`** object owned by A, class `manual` | allowed | the guard skips anything past `reserved`, so **no existing capture path changes behaviour** — this is the compatibility claim, and it is the reason the file is inert until a client calls it |

For G38 use a probe row, not one of the 23 real registry objects — 6c.2's positive control is created here so
that G38 has an `uploaded` object owned by A:

```sql
insert into public.attachment_objects
    (bucket_id, object_path, object_class, owner_uuid, lifecycle_state, uploaded_at, reservation_expires_at)
values ('avatars', 'p06-probe-g/uploaded-with-expiry.jpg', 'avatar',
        (select v::uuid from public.p06_probe_g where k = 'a'), 'uploaded', now(), now() - interval '1 hour');
                                                                        -- G38a: expected 1 row inserted
```

**G38a is also the CHECK's one-directional proof:** an `uploaded` row that *keeps* an expiry is accepted, so
P06-008's promotion will not have to clear the column, and the record of when a path was reserved survives
promotion. Its counterpart, the negative control, is G38b:

```sql
do $$
declare v_state text; v_con text; v_msg text;
begin
    begin
        insert into public.attachment_objects
            (bucket_id, object_path, object_class, owner_uuid, lifecycle_state)
        values ('avatars', 'p06-probe-g/reserved-without-expiry.jpg', 'avatar',
                (select v::uuid from public.p06_probe_g where k = 'a'), 'reserved');
        v_msg := 'NO EXCEPTION';
    exception when check_violation then
        get stacked diagnostics v_state = returned_sqlstate, v_con = constraint_name;
        v_msg := v_state || ' ' || coalesce(v_con, '(none)');
    end;
    insert into public.p06_probe_g (k, v) values ('g38b', v_msg)
    on conflict (k) do update set v = excluded.v;
end $$;
select v from public.p06_probe_g where k = 'g38b';
        -- G38b: expected '23514 attachment_objects_reservation_expiry_check'
```

Together G38a/G38b say: **a reservation always has a window, and a promoted row may keep it.** After G35–G38,
drop the two `manual` references G35/G37 created (they are probe rows on a probe object, and §7c deletes them
anyway — but if you keep them, say so, because the sweep's `kept_with_reference` count depends on it).

### 6c.8 Expiry is real, release is owner-bound, and the sweeper deletes rows — never bytes

Three more rows with the shortest legal window (`ttl_seconds = 60`), so expiry can be observed rather than
asserted. Create them as A, then let them age.

| Row | Class | Fixture | Purpose |
| --- | --- | --- | --- |
| `r0` | `avatar` | G27's row, `ttl_seconds = 60`, untouched | expires naturally, unreferenced, no catalog row → **sweepable** |
| `r1` | `message_attachment` in `conv` | leaf `p06-probe-g-3.png`, `ttl_seconds = 60`, then a `manual` reference attached with **A's** claim while the gate is open | expires naturally but is referenced → **kept** |
| `r2` | `avatar` | `ttl_seconds = 60`, then one `storage.objects` catalog row inserted at its exact path | expires naturally but bytes may exist behind it → **kept** |
| `r3` | `avatar` | `ttl_seconds = 3600`, then **released by A** | release is not deletion; it shortens the window to `now()` → **sweepable** |

**Record every id this step creates — `r0_id` (G27's row), `r1_id`, `r1_path`, `r2_id`, `r2_path`, `r3_id`,
`r3_path` — into the scratch table the moment each call returns**, and insert `r2`'s catalog row using the exact
path from `r2_path`. §7c can only delete an **avatar** reservation through the scratch table: its leaf is a
generated uuid and carries no marker, so there is no pattern that finds it afterwards.

```sql
select public.upload_reservation_status();                  -- G39: active = BASE-G.active + 4, expired = 0
select pg_sleep(61);
select public.upload_reservation_status();                  -- G40: expired = 3 (r0, r1, r2), active = BASE + 1 (r3)
```

**G40 is the step that makes "with expiry" an observation instead of a claim:** three rows reserved for 60
seconds are expired 61 seconds later, with nothing done to them, and no state value changed — there is no
`'expired'` lifecycle state, because `'expired'` is not in `attachment_objects_state_check`
(`20270118120500:122-131`) and adding a value would mean operating a constraint another migration created. An
expired reservation is still `reserved`, and only the timestamp says otherwise.

Then release, as A and as B:

```sql
begin;
set role authenticated;
select set_config('request.jwt.claims', json_build_object(
    'sub', (select v from public.p06_probe_g where k = 'a'),
    'role', 'authenticated')::text, true);
select public.release_upload_reservation(
    (select v::uuid from public.p06_probe_g where k = 'r3_id'));
commit;                                                     -- G41: expected {"released": true, "object_id": …}

begin;
set role authenticated;
select set_config('request.jwt.claims', json_build_object(
    'sub', (select v from public.p06_probe_g where k = 'b'),
    'role', 'authenticated')::text, true);
select public.release_upload_reservation(
    (select v::uuid from public.p06_probe_g where k = 'r3_id'));
commit;                                                     -- G42: expected refusal, token below

begin;
set role authenticated;
select set_config('request.jwt.claims', json_build_object(
    'sub', (select v from public.p06_probe_g where k = 'b'),
    'role', 'authenticated')::text, true);
select public.release_upload_reservation(gen_random_uuid());
commit;                                                     -- G43: expected the SAME refusal
```

| # | Expected | What a PASS proves |
| --- | --- | --- |
| G41 | `released = true`, and the row **survives** with `lifecycle_state = 'reserved'` and `reservation_expires_at <= now()` | release shortens the window instead of deleting, so the record that a path was handed out survives — and it does not change state, because this file owns no transition |
| G42 | `release_upload_reservation: unknown_or_not_yours` | B cannot release A's reservation |
| G43 | **byte-identical text to G42** | the function is not an existence oracle: "does not exist", "is not yours" and "is no longer a reservation" are one answer, so a caller cannot enumerate registry ids |
| G44 | the same call as G42 with **no** `set_config` line → `release_upload_reservation: not_authenticated`, **MC401** | no identity, no reservation API |

Finally the sweep, as `service_role` (it is revoked from `authenticated`, which G2 already showed):

```sql
select public.sweep_expired_upload_reservations(200);       -- G45: paste the JSON
select public.sweep_expired_upload_reservations(200);       -- G46: paste the JSON
select public.sweep_expired_upload_reservations(1);         -- G47: batch limit honoured
select public.sweep_expired_upload_reservations(0);         -- G48: refusal
select public.upload_reservation_status();                  -- G49: paste the JSON
select count(*) as catalog_rows from storage.objects;       -- G50: expected BASE + 1 (r2's row only)
```

| Field | G45 expected | What a PASS proves |
| --- | --- | --- |
| `rows_deleted` | **2** (`r0` and `r3`) | only expired rows go, and only when nothing points at them |
| `kept_with_reference` | **1** (`r1`) | a referenced row is kept — a reference means some holder row may still name it |
| `kept_with_catalog_row` | **1** (`r2`) | a row with a `storage.objects` row is kept, because bytes may exist behind it and **only the P06 worker may act on bytes** |
| `expired_remaining` | **2** | the two kept rows are still expired and still present — the sweep does not pretend to have cleared them |
| `physical_state_written` / `storage_api_called` | `'none'` / `false` | no physical state was written and no Storage API was called; `storage.objects` was only **read** |
| `examined` | ≥ 4 | the cursor really looked at the rows |
| G46 | `rows_deleted = 0`, `kept_with_reference = 1`, `kept_with_catalog_row = 1` | idempotent: a second sweep finds nothing new to take |
| G47 | `examined <= 1` | the batch limit is a limit, not a hint |
| G48 | `sweep_expired_upload_reservations: p_batch_limit must be between 1 and 5000` | the bounds are enforced, so an operator cannot pass 0 or a number that stalls the call |
| G49 | `reserved_rows_total` down by 2 from G40, `expired = 2`, `missing_expiry = 0`, `registry_rows_total = BASE-G + 2` (G38a's row and whatever survives) | the report agrees with the sweep |
| G50 | BASE + 1 | **not one byte and not one catalog row was deleted by anything in this probe** except the two registry rows the sweep took |

### 6c.9 Close the gate

```sql
update public.attachment_lifecycle_config
   set value = 'false', updated_at = now()
 where key = 'attachment_reference_guard_enabled';
select key, value, updated_at from public.attachment_lifecycle_config
 where key = 'attachment_reference_guard_enabled';      -- G51: expected 'false' + PASTE the timestamp
```

Subtract G33's timestamp from G51's and record the window. Probe D's was 57.5 s and probe F's 414.6 s; probe E's
is unmeasurable because the run read `updated_at` after the closing step had overwritten it. Do not repeat that.

### 6c.10 The gap this probe will NOT show, and you should still record

1. **No byte is ever uploaded.** Nothing here proves a client can PUT ciphertext to the reserved path — that is
   the deployed bucket policy's job, unchanged by this file. G15 proves the path *would* be accepted; it does not
   perform an upload.
2. **No promotion.** There is no `reserved → uploaded` transition in this file (P06-008 owns it, and
   `20270118120700:299-301` already assigns the narrowing), so the probe cannot show an attachment committing
   against a reservation, nor the guard's behaviour at that moment.
3. **No client calls any of this.** Until an app build calls `reserve_upload_path`, the file is inert: this is the
   expand step of expand → compatible clients → controlled new writes → contract. A full PASS says the server
   side is correct, not that the product changed.
4. **Nothing is scheduled.** `sweep_expired_upload_reservations` is an operator call; a PASS does not mean expired
   rows disappear on their own, and no cron was added.
5. **Concurrency is untested.** Two simultaneous reserves for one account produce different uuid paths, so the
   primitive's `unique_violation` race branch is not exercised by a single-threaded probe.
6. **The identities are simulated.** `request.jwt.claims` plus a role switch through the connector is not two
   signed-in devices. If `set role authenticated` is refused (as §3 warns it may be), run 6c.4–6c.8 as
   `service_role` with the claim set and **record the weaker form**: that proves the definer logic and the trigger,
   but not the grant boundary at G12/G26/G29/G34/G44.
7. **The retention mismatch is untouched.** `retention_run()` still does not consult the registry, SR-21 is still
   unmet, ADR 0070 is still **Proposed**, and INC-002's three erasure paths are still unfixed. This probe is not
   evidence about any of them.

## 6d. Probe H — reserved to uploaded on confirmed completion, and the narrowed commit guard (P06-008)

> **STATUS, 2026-11-10 (AUDIT-091): the file is DEPLOYED (ledger 85 → 86) and ALL 47 checks below are now
> observations — H0a–H0g, H1–H7, H13, H14 and H8–H12 read-only (AUDIT-090), then H15–H40 and §7d under their own
> approval (AUDIT-091). The acceptance criterion itself — H30, a message commit refused because the upload was
> never confirmed — was OBSERVED live: `attachment guard: upload_not_confirmed (message_attachment)`, and the row
> did not commit. Every "Expected" below matched; the observed values are recorded verbatim in the tables that
> follow and in the "Recorded run — the fixture half" note at the end of §6d. P06-008 is closed.**

**Recorded 2026-11-10, deploy verification and the write-free half (read-only; no fixture, no write).**

| # | Observed |
| --- | --- |
| H0a | ledger **86**, head `20270118121200 promote_reserved_uploads` |
| H0b | gate `'false'` |
| H0c | registry **23**, `uploaded` **23**, `reserved` **0**, other states **0**, rows carrying an expiry **0** |
| H0d | catalog **37** — avatars 4, chat-media 13, link-previews 4, sticker-library 16 |
| H0e | journal **9** (probe G's §7c.3 row, append-only and expected) |
| H0f | `message_attachments` **0** |
| H0g | status = **BASE-H** exactly: all zeros, `registry_rows_total 23`, `reserved_rows_total 0` |
| — | references **23**, conversations **5**, participants **10**, messages **370**, profiles **5**, auth users **5**, scratch tables **0** |
| H1 | all four definitions `definer=true`, `cfg={search_path=""}`, `owner=postgres` |
| H2 | `upload_completion_confirmed` is **vol=s / lang=sql**; the other three are vol=v / plpgsql |
| H3 | guard body contains all seven tokens: `deletable_state`, `not_uploaded`, `upload_not_confirmed`, `missing_reference`, `missing_registry` for the object, and `not_uploaded`/`upload_not_confirmed` for the thumbnail |
| H4 | attach body contains `upload_not_confirmed (%)`, `promote_reserved_upload`, `upload_completion_confirmed`, the idempotent `on conflict ... do nothing` and the null-argument refusal |
| H5 | **`deletable_state` appears before `not_uploaded`** in the deployed body, so the older token still fires first |
| H6 | `authenticated` has EXECUTE on **only** `reserve_upload_path` and `release_upload_reservation`; `promote_reserved_upload` and `upload_completion_confirmed` are `{postgres, service_role}`; `has_function_privilege` returned **false** for authenticated→promote, authenticated→evidence and anon→promote |
| H7 | `attach_object_reference`'s ACL survived `create or replace` unchanged: `{postgres, service_role}`; `register_attachment_object` and `drop_object_references` likewise; the guard is `{postgres}` only |
| H13 | triggers on `attachment_objects` = **0** — the rejected blanket-evidence trigger did not slip in, and §2's UPDATE cannot re-enter §3 |
| — | the two neighbouring triggers are intact: `attachment_object_references_reservation_owner_guard` `deferrable=false/initdeferred=false`, and on `message_attachments` both `message_attachment_reference_cleanup` (false/false) and `message_attachment_registration_guard` (**true/true**, still DEFERRABLE INITIALLY DEFERRED) |
| H14 | **19** columns, **8** CHECKs, and `attachment_objects_state_check` still does **not** mention `expired` |
| — | `promote_reserved_upload`'s deployed body contains `unknown_or_not_yours`, `size_mismatch`, `already_uploaded`, `promoted_concurrently`, `deletable_state`, `upload_not_confirmed` and `reservation_expires_at_kept`, and **does not contain `object_generation`** — the promise not to guess that column, verified against the live definition rather than the file |
| — | `upload_completion_confirmed`'s body contains `archived_at`, `is_delete_marker` and the `^[0-9]+$` numeric guard |
| H37 (early) | rows created or modified in the 45 minutes around the deploy: **0**; `max(state_changed_at)` = `max(uploaded_at)` = `2026-11-10 12:43:46.401725+00` against `now()` = `15:24:38+00`, i.e. the 23 rows are the backfill's from 2h41m earlier and the deploy touched none of them. (All 23 have `state_changed_at` dated today because the backfills ran today — not because anything was rewritten.) |

| # | Observed (write-free predicate checks) |
| --- | --- |
| H8 | a real `chat-media` row with no expected size → **`true`** |
| H8 (generalised) | **37/37** — every live catalog row satisfies the predicate for its own bucket and path |
| H9 | the same row with its own observed size as the expected size → **`true`** |
| H10 | expected size = observed + 1 → **`false`**; expected size **0** → **`false`** |
| H11 | a path that does not exist → **`false`**; the same real path asked for in the **wrong bucket** → **`false`** (so the bucket is part of the object's identity, not decoration); NULL arguments → **`false`** rather than an exception, i.e. the function is total |
| H12 | as `authenticated`: **`42501 permission denied for function upload_completion_confirmed`**; as `authenticated` on promote: **`42501 permission denied for function promote_reserved_upload`**; as `anon`: **`42501`**. `pg_exception_detail` and `pg_exception_hint` **empty on all three**, so `20270118120700:355`'s privacy rule holds for the new surface too |
| — | after the whole block: registry **23**, references **23**, catalog **37**, journal **9**, gate `'false'`, `current_user` back to `postgres` — zero writes |

> **Privacy note on these records.** H8–H11 were run against a **real user's** catalog row, so the path and the
> object id are deliberately **not** written here — only the booleans and the counts. Probe G could record paths
> because every one of them was a fixture it had created; this half of Probe H could not, and a runbook that
> leaked a real object path into Git would be a small instance of exactly the problem P06 exists to fix.


Probe H verifies `supabase/migrations/20270118121200_promote_reserved_uploads.sql`, whose acceptance is
**a partial upload is not published as a complete attachment**. It cannot run before that file is
deployed by an owner-approved `supabase db push`, because a migration file in the repository is never
evidence of live state. Probe G's lessons are inherited wholesale and are not repeated here: one
transaction per connector call, `reset role;` first, results carried out through transaction-local
GUCs because only the last result set returns, `array_append` rather than `||` for text arrays, a
**distinct `reference_id`** for every cross-account reference test because `attach_object_reference`
is `on conflict do nothing` and a colliding id would swallow the INSERT before any trigger fires, and
`clock_timestamp()` — never `now()` — for a gate window, because `now()` is the transaction timestamp
and measuring inside one transaction reports `0.000`.

Two facts make this probe smaller than Probe G and must be re-verified, not assumed:

* **The file adds no trigger and no constraint.** It is 4 `create or replace function` statements, one
  `do` assertion and 6 `revoke`/`grant` statements, so H13 below is a *negative* structural check: the
  number of triggers on `public.attachment_objects` must still be **0**. A blanket evidence trigger was
  designed and rejected (it would have downgraded backfilled thumbnails to `reserved` and handed them
  to the sweeper, deleting registry rows against `20270118120500:143-149`), and H13 is what proves the
  rejected design did not slip in.
* **Nothing creates message-attachment registry rows yet.** There is no `message_attachment` capture —
  `20270118121000`'s five captures are avatar, sticker, DSAR export and the two link-preview classes,
  and `20270118120900` is the group photo — so the narrowed guard in §4 has no live producer. That is
  why the guard half of this probe needs fixtures written by hand, exactly as probe D did, and why a
  refusal observed here is not yet a refusal any client can hit. Building the capture is P06-009.

### 6d.0 Preconditions

| # | Check | Expected |
| --- | --- | --- |
| H0a | `select count(*) from supabase_migrations.schema_migrations;` | **86**, head `20270118121200` |
| H0b | `select value from public.attachment_lifecycle_config where key = 'attachment_reference_guard_enabled';` | `'false'` — §0 of the file refuses to apply otherwise |
| H0c | registry census | **23** rows, all `uploaded`, `reserved` **0** |
| H0d | `select count(*) from storage.objects;` | **37** |
| H0e | `select count(*) from public.storage_deletion_journal;` | **9** (the 9th is probe G's §7c.3 delete, append-only and expected) |
| H0f | `select count(*) from public.message_attachments;` | **0** |
| H0g | `select public.upload_reservation_status();` | all zeros, `registry_rows_total = 23` — this is **BASE-H** |

### 6d.1 Structure and grants, read-only (no fixture, no write)

| # | Check | Expected |
| --- | --- | --- |
| H1 | the four definitions exist and are hardened | `upload_completion_confirmed`, `promote_reserved_upload`, `attach_object_reference`, `enforce_message_attachment_registration` — all `prosecdef = true`, `proconfig = {search_path=""}` |
| H2 | `upload_completion_confirmed` is `STABLE` and SQL-language | `provolatile = 's'`, `prolang` = sql |
| H3 | the deployed guard body carries the narrowing | `pg_get_functiondef` contains `not_uploaded (message_attachment)` and `upload_not_confirmed (message_attachment)` **and** still contains `deletable_state` and `missing_reference` |
| H4 | the deployed attach body carries the publish gate | contains `upload_not_confirmed (%)` and `promote_reserved_upload` |
| H5 | token order is preserved | in the guard body, `deletable_state` appears **before** `not_uploaded` (so a deletion state still reports as itself) |
| H6 | grants: no client surface added | `authenticated` has EXECUTE on exactly `reserve_upload_path` and `release_upload_reservation`; **not** on `upload_completion_confirmed`, **not** on `promote_reserved_upload`; `service_role` has EXECUTE on both new functions and still on `attach_object_reference` |
| H7 | ACL survived `create or replace` | `attach_object_reference`'s grant set is unchanged from `20270118120700:412-420` |
| H13 | **negative** structural check | `select count(*) from pg_trigger tr join pg_class c on c.oid = tr.tgrelid where c.relname = 'attachment_objects' and not tr.tgisinternal;` = **0** (already 0 before the file is applied — measured live 2026-11-10 — so this check proves the rejected blanket-evidence trigger did not slip in, and that §2's UPDATE cannot re-enter §3) |
| H14 | no new column, no new state, no new CHECK | `attachment_objects` still has **19** columns ending in `reservation_expires_at`; `attachment_objects_state_check` still admits exactly the 7 published values and no `'expired'`; the constraint set is still the same **8** CHECKs (`class`, `confirmed_at`, `max_size`, `physical_state`, `reservation_expiry`, `size`, `state`, `uploaded_at`) |

```sql
reset role;
select p.proname,
       p.prosecdef,
       p.proconfig::text,
       p.provolatile,
       l.lanname,
       (select string_agg(r.rolname, ',' order by r.rolname)
          from pg_proc f
          join aclexplode(f.proacl) a on true
          join pg_roles r on r.oid = a.grantee
         where f.oid = p.oid and a.privilege_type = 'EXECUTE') as execute_grants
from pg_proc p
join pg_namespace n on n.oid = p.pronamespace
join pg_language l on l.oid = p.prolang
where n.nspname = 'public'
  and p.proname in ('upload_completion_confirmed', 'promote_reserved_upload',
                    'attach_object_reference', 'enforce_message_attachment_registration')
order by p.proname;
```

### 6d.2 The predicate, write-free — H8 to H12

`upload_completion_confirmed` is read-only, so it can be exercised against the 37 rows that already
exist before any fixture is created. Every one of them carries a numeric size > 0, a mimetype and a
`created_at`, none is archived or a delete marker, and there are no duplicate `(bucket_id, name)`
groups — measured 2026-11-10 — so each expectation below is a statement about real data.

| # | Call | Expected |
| --- | --- | --- |
| H8 | a real `chat-media` path, no expected size | `true` |
| H9 | the same path with its own observed size as the expected size | `true` |
| H10 | the same path with expected size = observed + 1 | `false` — a stated size the catalog contradicts is a partial upload |
| H11 | a path that does not exist | `false`, and no row is created anywhere |
| H12 | called as `anon` and as `authenticated` | `42501` both times, and `pg_exception_detail`/`hint` empty (privacy rule `20270118120700:355`) |

```sql
reset role;
do $do$
declare
    v_path text;
    v_size bigint;
    v_lines text[] := array[]::text[];
    v_state text;
    v_msg text;
begin
    select o.name, (o.metadata ->> 'size')::bigint into v_path, v_size
    from storage.objects o
    where o.bucket_id = 'chat-media'
      and coalesce(o.metadata ->> 'size', '') ~ '^[0-9]+$'
      and (o.metadata ->> 'size')::bigint > 0
    order by o.name
    limit 1;

    v_lines := array_append(v_lines, 'H8_real_path|' ||
        public.upload_completion_confirmed('chat-media', v_path)::text);
    v_lines := array_append(v_lines, 'H9_expected_matches|' ||
        public.upload_completion_confirmed('chat-media', v_path, v_size)::text);
    v_lines := array_append(v_lines, 'H10_expected_off_by_one|' ||
        public.upload_completion_confirmed('chat-media', v_path, v_size + 1)::text);
    v_lines := array_append(v_lines, 'H11_missing_path|' ||
        public.upload_completion_confirmed('chat-media', 'p06-probe-h/does-not-exist.bin')::text);

    begin
        perform public.upload_completion_confirmed('chat-media', v_path);
        v_msg := 'NO EXCEPTION';
    exception when others then
        get stacked diagnostics v_state = returned_sqlstate, v_msg = message_text;
        v_msg := v_state || '|' || v_msg;
    end;
    v_lines := array_append(v_lines, 'H12_service_role_may_call|' || v_msg);

    perform set_config('p06.h2', array_to_string(v_lines, ' ~~ '), true);
end $do$;
select current_setting('p06.h2', true) as results;
```

### 6d.3 Fixtures, created with the gate CLOSED

Same shape as probe G's §6c.2, new ids, new marker `p06-probe-h`. Scratch table
`public.p06_probe_h(k text primary key, v text)` holds every id and path, because avatar leaves carry
no marker and cleanup must key off the scratch table rather than off a path pattern.

| Fixture | Why |
| --- | --- |
| users A and B, already in `auth.users` | A owns the reservations; B is the other account |
| conversation `p06-probe-h-conv` with A and B, and `p06-probe-h-out` with B only | a reservable chat-media path needs a conversation A is in, and H24 needs one A is not in |
| one message in `p06-probe-h-conv` sent by A | the guard is `AFTER INSERT` on `message_attachments` and needs a real `message_id`/`position` subject key |
| reservations `h_no_ev` (no catalog row), `h_ev` (catalog row added later), `h_bad_size`, `h_quarantined`, `h_b` (reserved by B) | one per refusal branch, so a failure names its own branch |

### 6d.4 Promotion, and every way it must refuse — H15 to H23

| # | Act | Expected |
| --- | --- | --- |
| H15 | reserve `h_no_ev` as A, then `promote_reserved_upload` with no catalog row | `P0001 promote_reserved_upload: upload_not_confirmed`; the row is **still** `reserved`, `uploaded_at` still NULL |
| H16 | insert a `storage.objects` row for `h_ev`'s path (size 2048, mimetype `image/png`), then promote | `{"promoted": true, "lifecycle_state": "uploaded", "evidence_size_bytes": 2048, ...}`; `uploaded_at` is **the catalog's `created_at`**, not the promotion time; `size_bytes` 2048; `content_type` `image/png`; `physical_state` untouched at `'unknown'`; `object_generation` still NULL |
| H17 | `reservation_expires_at` after promotion | **kept**, and `reservation_expires_at_kept` in the result is that same value — the CHECK is one-directional (probe G's G38a) and the sweeper ignores non-`reserved` rows |
| H18 | promote `h_ev` again | `{"promoted": false, "reason": "already_uploaded"}` — idempotent, and `state_changed_at` does **not** move |
| H19 | promote with expected size 4096 against the 2048 catalog row | `P0001 promote_reserved_upload: size_mismatch`; the row stays `reserved` |
| H20 | promote as **B** on A's `h_ev2` reservation, and promote a random uuid | both `P0001 promote_reserved_upload: unknown_or_not_yours`, **byte-identical** — no existence oracle, the property G42=G43 established for release |
| H21 | promote a row flipped to `quarantined` | `P0001 promote_reserved_upload: deletable_state` |
| H22 | promote with `auth.uid()` NULL (empty claims) | succeeds — a server-side write is not an account action, the same three-way rule as `20270118121100:530-556` |
| H23 | `upload_reservation_status()` after H16/H18 | the promoted row is **gone** from `active`/`expired` and from `reserved_rows_total`, while `registry_rows_total` is unchanged — promotion leaves the reservation report without leaving the registry |

Unobservable by design, recorded rather than tested: `reason = 'promoted_concurrently'` needs two
transactions racing on the same row, which a single-threaded probe cannot produce. The mechanism is
read from the file instead — the UPDATE carries `and lifecycle_state = 'reserved'`, so the loser
updates zero rows and reports what it finds. This is the same class of gap as probe G's G32.

### 6d.5 Publishing: attach is the chokepoint — H24 to H28

| # | Act | Expected |
| --- | --- | --- |
| H24 | `attach_object_reference` on a `reserved` row **with** catalog evidence, as A | the reference exists **and** the row is now `uploaded` — promotion happened inside the publish step |
| H25 | the same on `h_no_ev` (no evidence) | `P0001 attach_object_reference: upload_not_confirmed (manual)`; **no** reference row was created |
| H26 | the same as **B** on A's `reserved` row, with a **distinct `reference_id`** | `P0001 reservation guard: owner_mismatch (manual)` — P06-007's own token, **not** `upload_not_confirmed`, so the two refusals stay distinguishable only in the way the deployed guard already allows and no new oracle appears |
| H27 | attach on an already-`uploaded` row that has **no** catalog row (one of the 5 such live rows, or a fixture) | **allowed** — §3 acts on `reserved` rows only, which is what keeps backfilled thumbnails publishable and undeleted |
| H28 | attach the same `(object_id, class, reference_id)` twice | one row, no error — idempotency preserved from `20270118120700:201-221` |

### 6d.6 The narrowed guard, gate OPEN — H29 to H36

One transaction: open the gate, run the whole block, close it, and measure the window with
`clock_timestamp()`. Every case needs a registry row and, where the guard is expected to pass, a
reference row written by `attach_object_reference` with the exact `<message_id>/<position>` subject key.

| # | Fixture state at commit | Expected |
| --- | --- | --- |
| H29 | attachment points at a `reserved` row | `P0001 attachment guard: not_uploaded (message_attachment)` — the narrowing `20270118120700:299-301` asked for |
| H30 | attachment points at an `uploaded` row with **no** catalog row | `P0001 attachment guard: upload_not_confirmed (message_attachment)` — **this is the acceptance**: a partial upload is not published |
| H31 | `uploaded` **with** a catalog row (size > 0) and a reference | the message and its attachment **commit** |
| H32 | as H31 but the thumbnail is `reserved` | `not_uploaded (message_attachment_thumbnail)` |
| H33 | as H31 but the thumbnail has no catalog row | `upload_not_confirmed (message_attachment_thumbnail)` |
| H34 | attachment row whose object is `quarantined` | `deletable_state (message_attachment)` — the older token still fires first, so no previously published message changes meaning |
| H35 | attachment with no registry row at all | `missing_registry (message_attachment)`, exactly as probe D observed |
| H36 | registry + object fine, reference missing | `missing_reference (message_attachment)` |

Because the guard is a DEFERRABLE INITIALLY DEFERRED constraint trigger, all of these surface **at
commit**, not at the INSERT — probe D measured 57.5 s between the INSERT and the refusal. Attribute
failures accordingly, and read the whole call's error rather than the statement's.

### 6d.7 No regression, then close the gate — H37 to H40

| # | Check | Expected |
| --- | --- | --- |
| H37 | the 23 pre-existing registry rows | still **23**, all still `uploaded`, `uploaded_at` and `state_changed_at` **unchanged** — nothing in this file touches a row it did not create |
| H38 | the 37 pre-existing catalog rows | still **37** plus the probe's own fixtures, none modified |
| H39 | gate closed again, window measured with `clock_timestamp()` | `'false'`, and a real number of seconds rather than `0.000` |
| H40 | `upload_reservation_status()` after §7d | **BASE-H** exactly: all zeros, `registry_rows_total = 23` |

**Recorded run, 2026-11-10 — the fixture half, H15 to H40 and §7d (AUDIT-091; gate closed for the fixtures,
opened for exactly one transaction).** Fixtures were created in two transactions with the gate closed, because a
deferred-trigger refusal rolls back its whole transaction and the fixtures must survive in their own call: a scratch
table `public.p06_probe_h`, a **group** conversation `p06-probe-h-conv` (A `admin`, B `member`), one group message
(fake `signature`, `group_epoch` 1, fake ciphertext), nine reservations via `reserve_upload_path` as A (registry
23 → 32), then catalog evidence for seven of them and nine guard-fixtures written straight into the registry
(registry **41**, `reserved` **10**, references **26**, catalog **48**).

| # | Observed |
| --- | --- |
| H15 | `P0001 promote_reserved_upload: upload_not_confirmed`, DETAIL/HINT empty; row still `reserved`, `uploaded_at` NULL |
| H16 | `{"promoted": true, "lifecycle_state": "uploaded", "evidence_size_bytes": 2048, "evidence_content_type": "image/png"}`; `uploaded_at` **= the catalog's `created_at`** (true); `physical_state` `'unknown'`; `object_generation` NULL |
| H17 | `reservation_expires_at` **kept**, equal to the result's `reservation_expires_at_kept` (true) |
| H18 | promote again → `{"promoted": false, "reason": "already_uploaded"}`, `state_changed_at` **unmoved** (true) |
| H18b | the **backdated-expired** reservation, which has evidence → `promoted = true` (the TTL bounds the sweeper, not the transition) |
| H19 | expected size 4096 against the 2048 catalog row → `P0001 promote_reserved_upload: size_mismatch`; row stays `reserved` |
| H20 | as **B**, and a random uuid → both `P0001 promote_reserved_upload: unknown_or_not_yours`, **byte-identical** (true) |
| H21 | the row flipped to `quarantined` (with evidence, so the reason is unambiguous) → `P0001 promote_reserved_upload: deletable_state` |
| H22 | empty claims (`auth.uid()` NULL) → **succeeds** (`promoted = true`, actor NULL) |
| H23 | `upload_reservation_status()` → `reserved_rows_total` 10 → **7**, `registry_rows_total` **41** unchanged |
| H24 | attach as A on `reserved` + evidence → row now `uploaded`, **1** reference (promotion inside the publish step) |
| H25 | attach as A on `reserved`, no evidence → `P0001 attach_object_reference: upload_not_confirmed (manual)`, **0** references, row stays `reserved` |
| H26 | (gate open) attach **as B** on A's `reserved` row, distinct `reference_id` → `P0001 reservation guard: owner_mismatch (manual)`, **0** references |
| H27 | attach on an `uploaded` row with no catalog row → **allowed** (1 reference) |
| H28 | the same triple twice → **1** row |
| H29 | (gate open) insert pointing at a `reserved` object → `P0001 attachment guard: not_uploaded (message_attachment)` |
| **H30** | insert pointing at an `uploaded` object with **no catalog row** → **`P0001 attachment guard: upload_not_confirmed (message_attachment)` — the acceptance; the row did not commit** |
| H31 | insert pointing at `uploaded` + catalog + reference → **COMMITTED** and persisted (the only surviving `message_attachments` row, position 0) |
| H32 | good primary, `reserved` thumbnail → `P0001 attachment guard: not_uploaded (message_attachment_thumbnail)` |
| H33 | good primary, thumbnail `uploaded` with no catalog row → `P0001 attachment guard: upload_not_confirmed (message_attachment_thumbnail)` |
| H34 | `quarantined` object → `P0001 attachment guard: deletable_state (message_attachment)` |
| H35 | no registry row → `P0001 attachment guard: missing_registry (message_attachment)` |
| H36 | `uploaded` + catalog, reference missing → `P0001 attachment guard: missing_reference (message_attachment)` |
| H37 | the 23 pre-existing registry rows still **23**, all `uploaded`, `max(state_changed_at)` `12:43:46.401725` **unchanged** |
| H38 | the 37 pre-existing catalog rows still **37**, none modified |
| H39 | gate closed `'false'`, window **0.209 s** by `clock_timestamp()` |
| H40 | after §7d, `upload_reservation_status()` = **BASE-H** exactly (all zeros, `registry_rows_total 23`) |

**Deviation recorded:** the DEFERRED guard was set IMMEDIATE (`set constraints message_attachment_registration_guard
immediate`) inside the one gate-open transaction, so each refusal fires at its own statement and is catchable in a
`BEGIN…EXCEPTION` savepoint instead of all eight surfacing at COMMIT — which would abort the whole connector call on
the first refusal and roll back its own fixtures (probe D measured the real 57.5 s deferral). IMMEDIATE changes only
**when** the guard fires, not **whether**; H31's good row still committed and persisted, so the immediate-mode guard
passes exactly what the deferred one passes.

**§7d cleanup (owner-approved), in the prescribed order, and the restoration read-back:** references **5**, registry
**18**, `message_attachments` **1**, messages **1**, catalog **11**, conversations **1** deleted, scratch table dropped
→ registry **23/23** all `uploaded`, `reserved` **0**, references **23**, catalog **37**, **journal 20** (9 + the 11
fixture catalog rows, append-only P00-099 evidence, not deleted afterwards), conversations **5**, participants **10**,
messages **370**, `message_attachments` **0**, scratch tables **0**, probe paths **0**, gate `'false'`, ledger **86**,
status **BASE-H**. The `message_attachment_reference_cleanup` AFTER DELETE trigger is gated and the gate was `'false'`,
so deleting the committed H31 row was a no-op.

### 6d.8 The gap this probe will NOT show, and you should still record

* **No byte is uploaded.** A fixture `storage.objects` row is *evidence about* an object, not an
  object. Nothing here proves a real client's ciphertext reaches Storage, and nothing proves the
  catalog row appears only after the last byte — that ordering is Storage's behaviour, assumed by this
  design and never tested by it.
* **No client calls any of this.** `reserve_upload_path` still has no caller, so the whole
  reserve-upload-promote-publish chain is exercised only by hand-written SQL.
* **The guard has no live producer.** With no `message_attachment` capture (P06-009), H29-H36 prove the
  guard's logic, not that a real message flow reaches it.
* **No digest, no chunk count, no finalization tag, no retry.** A truncated upload whose catalog row
  reports the *wrong* size is caught only if the caller states the expected size; a caller that states
  nothing gets "a catalog row exists with a positive size", which is weaker than P06-011/P06-012 will
  be. Do not report this probe as digest verification.
* **Concurrency is unobserved** (`promoted_concurrently`), identities are simulated with
  `request.jwt.claims` and `set role`, and `object_generation` is still unverified, so no worker may be
  enabled on the strength of this probe.
* **Nothing is scheduled.** An unpromoted, unreferenced reservation still only disappears when an
  operator calls `sweep_expired_upload_reservations`; retention, SR-21, ADR 0070 (**Proposed**) and
  INC-002 are untouched by P06-008.

## 6e. Probe I — the message_attachment capture is the live producer (P06-009)

> **Destructive, and it needs its own explicit approval.** Probe I writes fixtures, opens the gate for a measured
> window, and deletes everything it created (§7e). It runs **after** §2c (the capture is deployed, ledger 87) and
> after probe H's §7d restored BASE-H. Every expected value below is **pre-registered** — record the observed value
> beside it, and never relax a gate or a fixture to make a case pass.

**What probe I proves that probe H did not.** Probe H (§6d) tested the primitives and the guard by inserting
`message_attachments` rows **by hand** and, for the positive case, calling `register_attachment_object` +
`attach_object_reference` **manually** before the insert (D3/H31). §6d.8 named the gap: *"The guard has no live
producer."* Probe I closes it — it inserts through a **writer** and lets the **capture** (20270118121300) register
and attach automatically, so the deferred guard passes a row nobody hand-registered. That is P06-009's actual claim.

**Why a stand-in writer, not `send_message` (AUDIT-093).** The box originally named `send_message`, but it is refused
by the enabled `messages_qr_ciphertext_guard` (EE008) for every attachment-bearing kind (it inserts
`is_encrypted=false`), and the live E2EE path (`send_encrypted_message`/`send_group_encrypted_message`) never writes
`message_attachments` (media paths are sealed in the ciphertext, ADR 0070:75). So `message_attachments` has **no live
writer** and the capture is pre-positioned infrastructure. By owner decision probe I exercises assumption (b) through
a throwaway `SECURITY DEFINER` function `p06_probe_i_writer` that reproduces `send_message`'s definer context exactly
— postgres-owned, `search_path=''`, RLS-bypassing, EXECUTE granted to `authenticated` only — and is **called as
`authenticated`** with `auth.uid()` = the message sender, while the capture's own EXECUTE stays revoked from
`authenticated`. If the capture fires and registers under those conditions, assumption (b) holds for any definer
writer wired later. The orphaned chat-media objects this exposes (13, used by 40 sealed-path media messages) are
P06-036…P06-038 / P00-092 (ADR 0081:69), **not** P06-009.

Each SQL block below is **one connector call** (one transaction). The gate is opened in its own committed call
(I5.open) and closed in its own (I11), so a negative case that aborts cannot roll back the gate or a positive row.

### 6e.0 Preconditions (read-only) — I0

```sql
reset role;
select (select count(*) from supabase_migrations.schema_migrations) as ledger,
       (select max(version) from supabase_migrations.schema_migrations) as head,
       (select value from public.attachment_lifecycle_config
         where key = 'attachment_reference_guard_enabled') as gate,
       (select count(*) from public.attachment_objects) as registry_objects,
       (select count(*) from public.attachment_object_references) as registry_references,
       (select count(*) from public.attachment_objects where lifecycle_state = 'reserved') as reserved_rows,
       (select count(*) from storage.objects) as catalog_rows,
       (select count(*) from public.storage_deletion_journal) as journal_rows,
       (select count(*) from public.message_attachments) as message_attachments,
       (select count(*) from public.conversations) as conversations,
       (select count(*) from public.messages) as messages,
       (select count(*) from information_schema.tables
         where table_schema = 'public' and table_name like 'p06%') as scratch_tables,
       (select max(state_changed_at)::text from public.attachment_objects) as max_state_changed;
```

Expected (**BASE-I**): ledger **87**, head `20270118121300`, gate `'false'`, registry **23** (reserved **0**),
references **23**, catalog **37**, journal **20**, message_attachments **0**, conversations **5**, messages **370**,
scratch **0**, `max_state_changed` `2026-11-10 12:43:46.401725+00`. If any value differs, stop — the baseline moved.

### 6e.1 The capture, read-only (no fixture, no write) — I1

```sql
reset role;
select p.prosecdef as definer, p.provolatile::text as vol, l.lanname,
       p.proconfig::text as cfg, pg_get_userbyid(p.proowner) as owner,
       has_function_privilege('authenticated', 'public.capture_message_attachment_reference()', 'EXECUTE') as auth_exec,
       has_function_privilege('anon', 'public.capture_message_attachment_reference()', 'EXECUTE') as anon_exec,
       has_function_privilege('service_role', 'public.capture_message_attachment_reference()', 'EXECUTE') as svc_exec,
       (position('register_attachment_object' in pg_get_functiondef(p.oid)) > 0) as tok_register,
       (position('attach_object_reference' in pg_get_functiondef(p.oid)) > 0) as tok_attach,
       (position('message_attachment_thumbnail' in pg_get_functiondef(p.oid)) > 0) as tok_thumb,
       (position('sender_id' in pg_get_functiondef(p.oid)) > 0) as tok_sender,
       (position('is distinct from' in lower(pg_get_functiondef(p.oid))) > 0) as tok_gate
from pg_proc p join pg_language l on l.oid = p.prolang
where p.oid = 'public.capture_message_attachment_reference()'::regprocedure;

select t.tgname, (t.tgtype::int & 2) > 0 as is_before, t.tgdeferrable, t.tginitdeferred, t.tgenabled
from pg_trigger t
where t.tgrelid = 'public.message_attachments'::regclass and not t.tgisinternal
order by t.tgname;
```

Expected: `definer=true`, `vol=v`, `lanname=plpgsql`, `cfg={search_path=""}`, owner `postgres`, all three
`*_exec=false`, all five `tok_*=true`. Triggers: `message_attachment_reference_capture` (`is_before=false`,
`tgdeferrable=false`, `tginitdeferred=false`, `tgenabled=O`), `message_attachment_registration_guard`
(`is_before=false`, `tgdeferrable=true`, `tginitdeferred=true`, `O`), `message_attachment_reference_cleanup`
(`is_before=false`, `tgdeferrable=false`, `tginitdeferred=false`, `O`). This re-confirms BASE-I at probe time.

### 6e.2 Fixtures, created with the gate CLOSED — I2

Run as the dashboard `postgres` role. Mirrors §5.2: a **direct** conversation (stays out of
`messages_group_encryption_guard`) and one `is_encrypted=true` image message with fake ciphertext, so the row
satisfies `messages_qr_ciphertext_guard` and `e2ee_content_exclusivity`. Four chat-media catalog rows are the
attach-promotion evidence; three paths are deliberately left **without** a catalog row (`inert.bin` for the
closed-gate case, `noevidence.bin` and `poster-noev.bin` for the fail-closed cases); one registry row is pre-set
`quarantined` (the register-refuses-deletable case). The stand-in writer is created last.

```sql
reset role;
create table if not exists public.p06_probe_i (k text primary key, v text);

do $$
declare
    v_a uuid; v_b uuid; v_conv uuid; v_msg uuid;
begin
    select p.id, q.id into v_a, v_b
    from public.profiles p
    join public.profiles q on q.created_at > p.created_at
    where not exists (
        select 1 from public.conversations c
        where c.kind = 'direct'
          and c.direct_key = least(p.id, q.id)::text || ':' || greatest(p.id, q.id)::text)
    order by p.created_at, q.created_at
    limit 1;
    if v_a is null or v_b is null then
        raise exception 'probe I needs two profiles with no direct conversation between them';
    end if;

    insert into public.conversations (kind, direct_key, created_by)
    values ('direct', least(v_a, v_b)::text || ':' || greatest(v_a, v_b)::text, v_a)
    returning id into v_conv;

    insert into public.messages (
        conversation_id, sender_id, client_id, kind,
        is_encrypted, ciphertext, nonce, sender_key_id
    ) values (
        v_conv, v_a, gen_random_uuid(), 'image',
        true, 'p06-probe-i-fake-ciphertext', 'p06-probe-i-fake-nonce', 'p06-probe-i-fake-sender-key'
    ) returning id into v_msg;

    insert into storage.objects (bucket_id, name, owner_id, metadata) values
        ('chat-media', 'p06-probe-i/primary.bin',  v_a::text, jsonb_build_object('mimetype','image/png','size',2048)),
        ('chat-media', 'p06-probe-i/primary2.bin', v_a::text, jsonb_build_object('mimetype','image/png','size',3072)),
        ('chat-media', 'p06-probe-i/poster.bin',   v_a::text, jsonb_build_object('mimetype','image/png','size',1024)),
        ('chat-media', 'p06-probe-i/primary3.bin', v_a::text, jsonb_build_object('mimetype','image/png','size',4096));

    insert into public.attachment_objects
        (bucket_id, object_path, object_class, owner_uuid, content_type, size_bytes,
         lifecycle_state, uploaded_at)
    values ('chat-media', 'p06-probe-i/quarantined.bin', 'message_attachment', v_a,
            'application/octet-stream', 1, 'quarantined', now());

    insert into public.p06_probe_i (k, v) values
        ('a', v_a::text), ('b', v_b::text), ('conv', v_conv::text), ('msg', v_msg::text),
        ('primary_path',    'p06-probe-i/primary.bin'),
        ('primary2_path',   'p06-probe-i/primary2.bin'),
        ('poster_path',     'p06-probe-i/poster.bin'),
        ('primary3_path',   'p06-probe-i/primary3.bin'),
        ('inert_path',      'p06-probe-i/inert.bin'),
        ('noev_path',       'p06-probe-i/noevidence.bin'),
        ('poster_noev_path','p06-probe-i/poster-noev.bin'),
        ('quar_path',       'p06-probe-i/quarantined.bin')
    on conflict (k) do update set v = excluded.v;

    perform set_config('p06.i_fixture', 'conv=' || v_conv || ' msg=' || v_msg || ' a=' || v_a, true);
end $$;
select current_setting('p06.i_fixture', true) as fixture_ids;
select k, v from public.p06_probe_i order by k;
```

Then the stand-in writer — the only novel object, written out in full and dropped in §7e:

```sql
reset role;
create or replace function public.p06_probe_i_writer(
    p_message_id uuid, p_position smallint, p_storage_path text,
    p_mime text, p_size bigint, p_thumbnail_path text default null)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
    insert into public.message_attachments
        (message_id, position, storage_path, mime_type, size_bytes, thumbnail_path)
    values (p_message_id, p_position, p_storage_path, p_mime, p_size, p_thumbnail_path);
end;
$$;
revoke execute on function public.p06_probe_i_writer(uuid,smallint,text,text,bigint,text)
    from public, anon, service_role;
grant execute on function public.p06_probe_i_writer(uuid,smallint,text,text,bigint,text) to authenticated;
```

Expected after §6e.2 (gate still `'false'`): registry **24** (23 + the one `quarantined` fixture), references **23**,
catalog **41** (37 + 4), journal **20**, message_attachments **0**, conversations **6**, messages **371**, scratch
**1**, and `p06_probe_i_writer` definer with EXECUTE to `authenticated` only. The capture has **not** fired (gate
closed), so the four catalog rows are registered by nobody yet.

### 6e.3 The closed gate is a closed gate — I3, I4

With the gate `'false'`, both the capture and the deferred guard return null, so a writer insert commits **without**
any registration — the inert-deploy behaviour BASE-I claimed, now observed.

| # | Act | Expected |
| --- | --- | --- |
| I3 | as `postgres`, call `p06_probe_i_writer(msg, 0, inert_path, 'application/octet-stream', 1)` with the gate `'false'` | the row **commits**; registry stays **24** (no capture), references stay **23**; message_attachments **1** |
| I4 | delete that row (gate still `'false'`) | the AFTER DELETE cleanup is gated off, so references stay **23**; message_attachments back to **0** |

```sql
reset role;
select public.p06_probe_i_writer(
    (select v::uuid from public.p06_probe_i where k = 'msg'), 0,
    (select v from public.p06_probe_i where k = 'inert_path'),
    'application/octet-stream', 1);
select (select count(*) from public.message_attachments) as ma_rows,
       (select count(*) from public.attachment_objects) as registry_objects,
       (select count(*) from public.attachment_object_references) as registry_references;

delete from public.message_attachments
 where message_id = (select v::uuid from public.p06_probe_i where k = 'msg') and position = 0;
select (select count(*) from public.message_attachments) as ma_rows,
       (select count(*) from public.attachment_object_references) as registry_references;
```

Expected: first select `ma_rows 1, registry_objects 24, registry_references 23` (I3); second select
`ma_rows 0, registry_references 23` (I4).

### 6e.4 Gate OPEN — the acceptance, and assumptions (a)/(b)/(c) — I5, I6

Open the gate in its own committed call, then run each writer call as `authenticated` (JWT `sub` = the sender) in
its **own** call, so the positive case commits in **default DEFERRED** mode — the capture fires at the INSERT, the
guard at COMMIT, which is exactly assumption (a).

```sql
-- I5.open: open the gate (committed; the measured window starts here)
reset role;
update public.attachment_lifecycle_config
   set value = 'true', updated_at = now()
 where key = 'attachment_reference_guard_enabled';
select now()::text as gate_opened_at, value as gate
  from public.attachment_lifecycle_config
 where key = 'attachment_reference_guard_enabled';
```

Expected: `gate 'true'`; record `gate_opened_at`.

```sql
-- I5: THE ACCEPTANCE. Called AS authenticated, auth.uid() = sender = owner. The capture (EXECUTE revoked from
-- authenticated) must still fire, register primary_path (reserved), attach + promote it to uploaded on the catalog
-- evidence, and write the reference -- so the DEFERRED guard PASSES at commit and the row lands by itself.
reset role;
set role authenticated;
select set_config('request.jwt.claims', json_build_object(
    'sub', (select v from public.p06_probe_i where k = 'a'),
    'role', 'authenticated')::text, true);
select public.p06_probe_i_writer(
    (select v::uuid from public.p06_probe_i where k = 'msg'), 0,
    (select v from public.p06_probe_i where k = 'primary_path'),
    'application/octet-stream', 2048);
```

```sql
-- I5.verify (read-only, gate still open): the row committed AND the capture registered + referenced it
reset role;
select (select count(*) from public.message_attachments
         where storage_path = 'p06-probe-i/primary.bin') as ma_row,
       (select lifecycle_state from public.attachment_objects
         where object_path = 'p06-probe-i/primary.bin') as obj_state,
       (select uploaded_at is not null from public.attachment_objects
         where object_path = 'p06-probe-i/primary.bin') as has_uploaded_at,
       ((select owner_uuid::text from public.attachment_objects
          where object_path = 'p06-probe-i/primary.bin')
         = (select v from public.p06_probe_i where k = 'a')) as owner_is_sender,
       (select count(*) from public.attachment_object_references r
         join public.attachment_objects o on o.id = r.object_id
         where o.object_path = 'p06-probe-i/primary.bin'
           and r.reference_class = 'message_attachment'
           and r.reference_id = (select v || '/0' from public.p06_probe_i where k = 'msg')) as ref_row;
```

| # | Act | Expected |
| --- | --- | --- |
| I5 | writer as `authenticated`, evidenced `primary_path`, gate open, **deferred** | `ma_row 1`, `obj_state 'uploaded'`, `has_uploaded_at true`, `owner_is_sender true`, `ref_row 1`. **This is the acceptance**, and it proves (a) capture-before-guard, (b) a definer RPC's insert fires the capture despite revoked EXECUTE, (c) in-transaction promotion to `uploaded` |
| I6 | writer as `authenticated`, `primary2_path` + `thumbnail_path = poster_path` (both evidenced), position 1 | row commits; **2** objects `uploaded` (primary2 + poster); **2** references at `<msg>/1` — class `message_attachment` for primary2, `message_attachment_thumbnail` for poster |

```sql
-- I6: thumbnail branch (own call, gate open, as authenticated)
reset role;
set role authenticated;
select set_config('request.jwt.claims', json_build_object(
    'sub', (select v from public.p06_probe_i where k = 'a'),
    'role', 'authenticated')::text, true);
select public.p06_probe_i_writer(
    (select v::uuid from public.p06_probe_i where k = 'msg'), 1,
    (select v from public.p06_probe_i where k = 'primary2_path'),
    'application/octet-stream', 3072,
    (select v from public.p06_probe_i where k = 'poster_path'));
```

```sql
-- I6.verify
reset role;
select (select count(*) from public.message_attachments
         where storage_path = 'p06-probe-i/primary2.bin') as ma_row,
       (select string_agg(o.object_path || '=' || o.lifecycle_state, ', ' order by o.object_path)
          from public.attachment_objects o
         where o.object_path in ('p06-probe-i/primary2.bin', 'p06-probe-i/poster.bin')) as obj_states,
       (select count(*) from public.attachment_object_references r
         join public.attachment_objects o on o.id = r.object_id
         where r.reference_id = (select v || '/1' from public.p06_probe_i where k = 'msg')
           and r.reference_class = 'message_attachment'
           and o.object_path = 'p06-probe-i/primary2.bin') as primary_ref,
       (select count(*) from public.attachment_object_references r
         join public.attachment_objects o on o.id = r.object_id
         where r.reference_id = (select v || '/1' from public.p06_probe_i where k = 'msg')
           and r.reference_class = 'message_attachment_thumbnail'
           and o.object_path = 'p06-probe-i/poster.bin') as thumb_ref;
```

Expected (I6): `ma_row 1`, `obj_states 'p06-probe-i/poster.bin=uploaded, p06-probe-i/primary2.bin=uploaded'`,
`primary_ref 1`, `thumb_ref 1`.

### 6e.5 Gate OPEN — the capture fails closed — I7, I8, I9

Each call aborts its own transaction (the capture raises inside the AFTER INSERT trigger), so the writer call
returns the error and **no** row commits. The gate, opened at I5.open, stays open across these calls. Record each
exception's SQLSTATE and message verbatim — they carry a reason token and a class, never a path or an id.

| # | Act | Expected |
| --- | --- | --- |
| I7 | writer, `noev_path` (no catalog row), position 2 | `P0001 attach_object_reference: upload_not_confirmed (message_attachment)`; **0** message_attachments rows; the `reserved` row register created rolls back with the transaction |
| I8 | writer, `primary3_path` (evidenced) + `thumbnail_path = poster_noev_path` (no catalog row), position 3 | `P0001 attach_object_reference: upload_not_confirmed (message_attachment_thumbnail)`; **0** rows |
| I9 | writer, `quar_path` (the pre-`quarantined` registry fixture), position 4 | `P0001 register_attachment_object: path is in a deletion or held state`; **0** rows — the capture refuses a deletable path at register, earlier than the guard's `deletable_state` |

```sql
-- I7 (own call; expected to RAISE, so the call returns the error and rolls back)
reset role;
set role authenticated;
select set_config('request.jwt.claims', json_build_object(
    'sub', (select v from public.p06_probe_i where k = 'a'),
    'role', 'authenticated')::text, true);
select public.p06_probe_i_writer(
    (select v::uuid from public.p06_probe_i where k = 'msg'), 2,
    (select v from public.p06_probe_i where k = 'noev_path'),
    'application/octet-stream', 999);
```

```sql
-- I8 (own call; expected to RAISE on the thumbnail)
reset role;
set role authenticated;
select set_config('request.jwt.claims', json_build_object(
    'sub', (select v from public.p06_probe_i where k = 'a'),
    'role', 'authenticated')::text, true);
select public.p06_probe_i_writer(
    (select v::uuid from public.p06_probe_i where k = 'msg'), 3,
    (select v from public.p06_probe_i where k = 'primary3_path'),
    'application/octet-stream', 4096,
    (select v from public.p06_probe_i where k = 'poster_noev_path'));
```

```sql
-- I9 (own call; expected to RAISE at register on the quarantined path)
reset role;
set role authenticated;
select set_config('request.jwt.claims', json_build_object(
    'sub', (select v from public.p06_probe_i where k = 'a'),
    'role', 'authenticated')::text, true);
select public.p06_probe_i_writer(
    (select v::uuid from public.p06_probe_i where k = 'msg'), 4,
    (select v from public.p06_probe_i where k = 'quar_path'),
    'application/octet-stream', 1);
```

```sql
-- I7/I8/I9 verify (read-only, one call): nothing committed beyond I5 + I6
reset role;
select (select count(*) from public.message_attachments) as ma_rows,
       (select count(*) from public.attachment_objects
         where object_path like 'p06-probe-i/%') as probe_registry_rows,
       (select count(*) from public.attachment_objects
         where object_path in ('p06-probe-i/noevidence.bin', 'p06-probe-i/primary3.bin',
                               'p06-probe-i/poster-noev.bin')) as aborted_paths_registered;
```

Expected: `ma_rows 2` (I5 + I6 only), `probe_registry_rows 4` (primary, primary2, poster, quarantined),
`aborted_paths_registered 0`.

### 6e.6 Gate OPEN — the AFTER DELETE cleanup drops the references — I10

| # | Act | Expected |
| --- | --- | --- |
| I10 | as `postgres`, delete the I5 + I6 `message_attachments` rows (gate open) | the cleanup trigger drops **all** references for subjects `<msg>/0` and `<msg>/1` (both classes); the **registry rows survive** (cleanup never deletes registry or changes state) |

```sql
reset role;
delete from public.message_attachments
 where message_id = (select v::uuid from public.p06_probe_i where k = 'msg')
   and position in (0, 1);
select (select count(*) from public.message_attachments) as ma_rows,
       (select count(*) from public.attachment_object_references r
         where r.reference_id in (select v || '/0' from public.p06_probe_i where k = 'msg')
            or r.reference_id in (select v || '/1' from public.p06_probe_i where k = 'msg')) as probe_refs_left,
       (select count(*) from public.attachment_objects
         where object_path in ('p06-probe-i/primary.bin', 'p06-probe-i/primary2.bin',
                               'p06-probe-i/poster.bin')) as probe_objs_left;
```

Expected (I10): `ma_rows 0`, `probe_refs_left 0`, `probe_objs_left 3` (registry survives, references gone).

### 6e.7 Close the gate, then prove no regression — I11, I12

```sql
reset role;
update public.attachment_lifecycle_config
   set value = 'false', updated_at = now()
 where key = 'attachment_reference_guard_enabled';
select now()::text as gate_closed_at, value as gate
  from public.attachment_lifecycle_config
 where key = 'attachment_reference_guard_enabled';
```

```sql
reset role;
select (select count(*) from public.attachment_objects
         where object_path not like 'p06-probe-i/%') as real_registry_rows,
       (select count(*) from public.attachment_objects
         where object_path not like 'p06-probe-i/%' and lifecycle_state <> 'uploaded') as real_not_uploaded,
       (select max(state_changed_at)::text from public.attachment_objects
         where object_path not like 'p06-probe-i/%') as real_max_state_changed,
       (select count(*) from storage.objects
         where bucket_id <> 'chat-media' or name not like 'p06-probe-i/%') as real_catalog_rows;
```

| # | Check | Expected |
| --- | --- | --- |
| I11 | gate closed | `'false'`; the open window = `gate_closed_at − gate_opened_at` (I5.open), a real number of seconds across the calls, reported |
| I12 | the pre-existing rows | `real_registry_rows 23`, `real_not_uploaded 0`, `real_max_state_changed '2026-11-10 12:43:46.401725+00'`, `real_catalog_rows 37` — nothing the probe did not create was touched |

**Recorded run, 2026-11-10 — agent, through the connector (AUDIT-094; gate closed for the fixtures, opened for one
measured window of 216.035 s, then closed). All of I0–I12 and §7e PASSED; the acceptance I5 was observed live.**
Fixtures (gate closed): a direct conversation (direct_key from two profiles with no prior direct conversation), one
`is_encrypted=true` image message (fake ciphertext/nonce/sender_key), four chat-media catalog rows, one `quarantined`
registry fixture, and the stand-in `SECURITY DEFINER` writer `p06_probe_i_writer` (EXECUTE to `authenticated` only).
Sender/owner A = `6e80c3c9-49f0-4964-8de1-58c44f528e01`, message = `52b9349c-11e6-451e-a3bb-ccab542a8bdc`.

| # | Observed |
| --- | --- |
| I0 | **BASE-I** exactly: ledger 87 head `20270118121300`, gate `'false'`, registry 23 (reserved 0), references 23, catalog 37, journal 20, message_attachments 0, conversations 5, messages 370, scratch 0, `max_state_changed` 12:43:46.401725 |
| I1 | capture definer / `v` / plpgsql / `{search_path=""}` / owner postgres, EXECUTE false×3, all five tokens true; triggers `…reference_capture[before=false,def=false/false,en=O]`, `…reference_cleanup[before=false,def=false/false,en=O]`, `…registration_guard[before=false,def=true/true,en=O]` |
| I2 | registry 24 (quarantined 1, reserved 0), references 23, catalog 41 (probe 4), journal 20, message_attachments 0, conversations 6, messages 371, scratch 1; writer definer, EXECUTE authenticated=true / anon=false / service_role=false |
| I3 | gate `'false'`, writer(inert.bin, pos 0) as postgres → committed; ma 1, registry 24, references 23, inert_registered 0 — the closed gate silences the capture |
| I4 | delete → ma 0, references 23 (cleanup no-op, gate closed) |
| **I5** | **THE ACCEPTANCE** — writer as `authenticated` (jwt sub=A), evidenced primary.bin, pos 0, **default deferred**: the call **committed** (no error); ma_row 1, obj_state `uploaded`, has_uploaded_at true, owner_is_sender true, ref_row 1 (`message_attachment` at `<msg>/0`), registry 24→25, references 23→24. Proves (a) capture-before-guard, (b) a definer RPC's insert fires the capture despite revoked EXECUTE, (c) in-transaction promotion to `uploaded`. Observed detail: `content_type` stayed `application/octet-stream` (register passed the row's `mime_type`; promotion's coalesce does not overwrite a set value), size 2048 |
| I6 | writer as authenticated, primary2.bin pos 1 + thumbnail poster.bin → committed; both objects `uploaded`, primary_ref 1 (`message_attachment`) + thumb_ref 1 (`message_attachment_thumbnail`) at `<msg>/1`, registry 25→27, references 24→26 |
| I7 | writer noevidence.bin pos 2 → `P0001 attach_object_reference: upload_not_confirmed (message_attachment)`, CONTEXT attach line 36, rolled back |
| I8 | writer primary3.bin pos 3 + thumbnail poster-noev.bin → `P0001 attach_object_reference: upload_not_confirmed (message_attachment_thumbnail)`, rolled back |
| I9 | writer quarantined.bin pos 4 → `P0001 register_attachment_object: path is in a deletion or held state`, CONTEXT register line 21 + `capture_message_attachment_reference`, rolled back |
| I7–I9 verify | ma_rows 2 (pos 0 primary.bin, pos 1 primary2.bin only), probe_registry_rows 4, aborted_paths_registered 0 — the three refusals committed nothing |
| I10 | delete pos 0,1 (gate open) → ma 0, probe_refs_left 0 (both classes dropped), probe_objs_left 3 (registry survives), references 26→23 |
| I11 | gate closed `'false'` at 21:02:47.13949; window **216.035 s** (20:59:11.104441 → 21:02:47.13949) |
| I12 | real_registry_rows 23, real_not_uploaded 0, real_max_state_changed 12:43:46.401725 **unchanged**, real_catalog_rows 37 — no regression |
| 7e | references 0 (I10 already dropped them), registry 4, message_attachments 0, participants 0, messages 1, conversations 1, catalog 4 deleted, writer dropped, scratch dropped → restoration **BASE-I**: registry 23/23, reserved 0, references 23, catalog 37, journal **24** (20 + the 4 fixture catalog rows, append-only P00-099 evidence, not deleted), conversations 5, messages 370, message_attachments 0, scratch 0, probe paths 0, writer fn 0, gate `'false'`, ledger 87, `max_state_changed` 12:43:46.401725, status **BASE-I** |

**Deviations recorded (the SQL above is the pre-registration; these are what the run actually needed — none changes
an expected value):**
1. **The generated ids had to be resolved as `postgres`, not read inside the `authenticated` call.** The writer-call
   arguments and the jwt `sub` were first written as `(select v from public.p06_probe_i where k = …)`; evaluated after
   `set role authenticated` those subqueries returned **NULL** (the scratch table is not visible to `authenticated`), so
   the first I5 attempt failed `23502 null value in column "message_id"`. The run passed the literal uuids from §6e.2's
   scratch output instead. A re-run must resolve `msg`/`a` as `postgres` first (literals, or txn-local GUCs via
   `set_config` read back with `current_setting`) before `set role authenticated`.
2. **`position`/`size` needed explicit casts.** Bare integer literals (`0`, `2048`) inferred as `integer` and did not
   resolve against the writer's `(uuid, smallint, text, text, bigint, text)` signature with a defaulted 6th parameter →
   `42883`. The run used `0::smallint`, `2048::bigint`, etc.
3. **§7e added a `conversation_participants` delete (7e.3b)** before the conversation delete, defensively; it removed
   **0** rows (the fixture direct conversation had no participants — none were created and none were auto-added).

Every I0–I12 expectation matched and §7e restored BASE-I, so the capture is verified as the live producer the deferred
guard depends on — **for a SECURITY DEFINER writer**. It remains pre-positioned: `message_attachments` still has no
production writer (§6e.8), and the gate is closed again.

### 6e.8 The gap probe I will NOT show, and you should still record

* **No live writer.** `message_attachments` still has no production writer: `send_message` is qr-blocked and the E2EE
  path seals media. Probe I proves the capture works **for a definer writer**, not that any live message flow reaches
  it. Wiring an E2EE media writer is future work; the 13 orphaned chat-media objects are P06-036…P06-038 / P00-092
  (ADR 0081:69), not P06-009.
* **No byte is uploaded.** A fixture `storage.objects` row is *evidence about* an object, not an object; nothing proves
  a real client's ciphertext reaches Storage, nor that the catalog row appears only after the last byte.
* **The deletable-between-register-and-commit race is unobserved.** I9 shows register refusing an already-held path;
  the deferred guard's `deletable_state` branch (an object that becomes deletable *after* the capture registers it,
  caught at commit) needs two racing transactions and is read from the file, not produced — the same class of gap as
  probe H's `promoted_concurrently`.
* **Identities are simulated** with `request.jwt.claims` + `set role`, and concurrency is unobserved, so no worker may
  be enabled on the strength of this probe.


## 6f. Probe J — the deletion-candidate predicate returns exactly the unreferenced uploaded objects (P06-022)

> Probe J verifies `public.attachment_deletion_candidates()` (20270118121400), the registry-backed replacement for
> the old retention orphan predicate. It is **read-only plus throwaway registry/reference fixtures**: it opens **no
> gate** (the predicate reads `attachment_objects` / `attachment_object_references` directly; the captures are not
> involved), inserts **no `storage.objects` row** (so the journal does **not** grow), and fires **no trigger**
> (`attachment_objects` has 0 triggers). It is destructive only in that it creates and then deletes fixture rows in
> the registry and reference tables, **so it needs its own explicit approval**. On live data the predicate already
> returns 0 (all 23 registry objects are referenced), so the positive case — an unreferenced uploaded object IS a
> candidate — can only be shown with a fixture.

### 6f.0 Preconditions (read-only) — J0

BASE-J, before any fixture. Expected: ledger **88** head `20270118121400`, gate `'true'` (left open by the P06-009
go-live, AUDIT-095), registry **23** all `uploaded` (reserved **0**, unreferenced **0**), references **23**, catalog
**37**, journal **24**, predicate **0**.

```sql
reset role;
select (select count(*) from supabase_migrations.schema_migrations) as ledger_rows,
       (select value from public.attachment_lifecycle_config
         where key = 'attachment_reference_guard_enabled') as gate,
       (select count(*) from public.attachment_objects) as registry_rows,
       (select count(*) from public.attachment_objects where lifecycle_state = 'uploaded') as uploaded_rows,
       (select count(*) from public.attachment_objects where lifecycle_state = 'reserved') as reserved_rows,
       (select count(*) from public.attachment_objects o
         where not exists (select 1 from public.attachment_object_references r
                            where r.object_id = o.id)) as unreferenced_rows,
       (select count(*) from public.attachment_object_references) as reference_rows,
       (select count(*) from storage.objects) as catalog_rows,
       (select count(*) from public.storage_deletion_journal) as journal_rows,
       (select count(*) from public.attachment_deletion_candidates()) as predicate_candidates;
```

### 6f.1 The function, read-only (no fixture, no write) — J1

Expected: `security_definer=true`, `volatility='s'` (STABLE), `language='sql'`, `proconfig='search_path=""'`, owner
`postgres`, ACL `{postgres=X/postgres,service_role=X/postgres}`, EXECUTE **false** for anon and authenticated and
**true** for service_role, and the deployed body carrying all three predicates.

```sql
reset role;
select p.prosecdef as security_definer,
       p.provolatile as volatility,
       l.lanname as language,
       array_to_string(p.proconfig, ',') as proconfig,
       r.rolname as owner,
       p.proacl::text as acl,
       has_function_privilege('service_role', 'public.attachment_deletion_candidates()', 'execute') as exec_service_role,
       has_function_privilege('anon', 'public.attachment_deletion_candidates()', 'execute') as exec_anon,
       has_function_privilege('authenticated', 'public.attachment_deletion_candidates()', 'execute') as exec_authenticated,
       (pg_get_functiondef(p.oid) like '%lifecycle_state = ''uploaded''%') as body_has_uploaded,
       (pg_get_functiondef(p.oid) like '%object_class <> ''unknown''%') as body_has_not_unknown,
       (pg_get_functiondef(p.oid) like '%not exists%') as body_has_not_exists
from pg_proc p
join pg_language l on l.oid = p.prolang
join pg_roles r on r.oid = p.proowner
where p.oid = 'public.attachment_deletion_candidates()'::regprocedure;
```

### 6f.2 Fixtures — six registry rows and three references, created as `postgres` — J2

Six throwaway registry rows under the `p06-probe-j/` path marker, each differing in exactly the one property its case
tests, plus three references. No `storage.objects` row is created (the predicate never consults the catalog), so the
journal stays **24**. The `reserved` fixture carries `reservation_expires_at` because
`attachment_objects_reservation_expiry_check` forbids a reservation with no window; the `uploaded` fixtures carry
`uploaded_at` because `attachment_objects_uploaded_at_check` forbids an uploaded row without one.

| Fixture | class | state | reference | must the predicate return it? |
| --- | --- | --- | --- | --- |
| `cand.bin` | message_attachment | uploaded | none | **YES** — the positive case |
| `ma-ref.bin` | message_attachment | uploaded | message_attachment | no — the acceptance (active attachment) |
| `gp-ref.bin` | group_photo | uploaded | conversation_group_photo | no — the acceptance (group photo) |
| `thumb-ref.bin` | message_attachment | uploaded | message_attachment_thumbnail | no — a thumbnail reference also protects |
| `unknown.bin` | unknown | uploaded | none | no — quarantined, never a candidate |
| `reserved.bin` | message_attachment | reserved | none | no — incomplete fails closed (the sweep's domain) |

`cand.bin` and `ma-ref.bin` are identical except for the reference, so their pair is the controlled experiment proving
that reference presence — not class, state or bucket — is the discriminator.

```sql
reset role;
insert into public.attachment_objects
    (bucket_id, object_path, object_class, lifecycle_state, uploaded_at)
values
    ('chat-media', 'p06-probe-j/cand.bin',      'message_attachment', 'uploaded', now()),
    ('chat-media', 'p06-probe-j/ma-ref.bin',    'message_attachment', 'uploaded', now()),
    ('chat-media', 'p06-probe-j/gp-ref.bin',    'group_photo',        'uploaded', now()),
    ('chat-media', 'p06-probe-j/thumb-ref.bin', 'message_attachment', 'uploaded', now()),
    ('chat-media', 'p06-probe-j/unknown.bin',   'unknown',            'uploaded', now());
insert into public.attachment_objects
    (bucket_id, object_path, object_class, lifecycle_state, reservation_expires_at)
values
    ('chat-media', 'p06-probe-j/reserved.bin',  'message_attachment', 'reserved', now() + interval '1 day');
insert into public.attachment_object_references (object_id, reference_class, reference_id)
select o.id, v.reference_class, v.reference_id
from public.attachment_objects o
join (values
    ('p06-probe-j/ma-ref.bin',    'message_attachment',           'p06-probe-j/ma-ref/0'),
    ('p06-probe-j/gp-ref.bin',    'conversation_group_photo',     'p06-probe-j/gp-ref'),
    ('p06-probe-j/thumb-ref.bin', 'message_attachment_thumbnail', 'p06-probe-j/thumb-ref/0')
) as v(object_path, reference_class, reference_id) on v.object_path = o.object_path;
select (select count(*) from public.attachment_objects where object_path like 'p06-probe-j/%') as probe_registry_rows,
       (select count(*) from public.attachment_object_references r
         where r.object_id in (select id from public.attachment_objects
                                where object_path like 'p06-probe-j/%')) as probe_reference_rows,
       (select count(*) from public.attachment_objects) as registry_rows,
       (select count(*) from public.attachment_object_references) as reference_rows,
       (select count(*) from public.storage_deletion_journal) as journal_rows;
```

Expected after J2: `probe_registry_rows` **6**, `probe_reference_rows` **3**, `registry_rows` **29** (23 + 6),
`reference_rows` **26** (23 + 3), `journal_rows` **24** (unchanged — no catalog row was touched).

### 6f.3 The predicate — the acceptance — J3

```sql
reset role;
select (select count(*) from public.attachment_deletion_candidates()) as total_candidates,
       (select count(*) from public.attachment_deletion_candidates()
         where object_path = 'p06-probe-j/cand.bin') as cand_is_candidate,
       (select count(*) from public.attachment_deletion_candidates()
         where object_path = 'p06-probe-j/ma-ref.bin') as ma_ref_is_candidate,
       (select count(*) from public.attachment_deletion_candidates()
         where object_path = 'p06-probe-j/gp-ref.bin') as gp_ref_is_candidate,
       (select count(*) from public.attachment_deletion_candidates()
         where object_path = 'p06-probe-j/thumb-ref.bin') as thumb_ref_is_candidate,
       (select count(*) from public.attachment_deletion_candidates()
         where object_path = 'p06-probe-j/unknown.bin') as unknown_is_candidate,
       (select count(*) from public.attachment_deletion_candidates()
         where object_path = 'p06-probe-j/reserved.bin') as reserved_is_candidate;
```

| # | Expected | What a PASS proves |
| --- | --- | --- |
| J3 `total_candidates` | **1** | the live 23 referenced objects contribute 0; only the one unreferenced fixture is a candidate |
| J3 `cand_is_candidate` | **1** | an uploaded, known-class object with NO reference IS a candidate (the positive case, untestable on live data) |
| J3 `ma_ref_is_candidate` | **0** | **the acceptance** — an active message attachment is never a candidate while referenced |
| J3 `gp_ref_is_candidate` | **0** | **the acceptance** — an active group photo is never a candidate while referenced |
| J3 `thumb_ref_is_candidate` | **0** | a thumbnail reference protects the object too |
| J3 `unknown_is_candidate` | **0** | an `unknown`-class object is quarantined, never a candidate |
| J3 `reserved_is_candidate` | **0** | an incomplete (`reserved`) object fails closed; it belongs to `sweep_expired_upload_reservations`, not here |

`cand_is_candidate = 1` against `ma_ref_is_candidate = 0` — two rows identical except for the reference — is the
controlled proof that reference presence is the discriminator.

**Recorded run, 2026-11-10 — agent, through the connector (AUDIT-098). J0–J3 and §7f all PASSED; the acceptance was
observed live.** BASE-J held before and after; the predicate returned exactly the one unreferenced fixture and excluded
every referenced, `unknown` and `reserved` fixture; the journal never moved (probe J created no `storage.objects` row);
§7f restored BASE-J exactly. No deviation from the pre-registered values occurred.

| # | Observed (all PASS) |
| --- | --- |
| J0 | **BASE-J**: ledger 88 head `20270118121400`, gate `'true'`, registry 23 all `uploaded` (reserved 0, unreferenced 0), references 23, catalog 37, journal 24, predicate **0** |
| J1 | definer `true`, volatility `s`, language `sql`, proconfig `search_path=""`, owner `postgres`, ACL `{postgres=X/postgres,service_role=X/postgres}`, exec service_role `true` / anon `false` / authenticated `false`, body carries `uploaded` + `<> 'unknown'` + `not exists` (all `true`) |
| J2 | probe registry **6**, probe references **3**, registry **29** (23+6), references **26** (23+3), journal **24 unchanged** |
| J3 | `total_candidates` **1**; `cand` **1** (unreferenced uploaded IS a candidate); `ma_ref` **0**, `gp_ref` **0**, `thumb_ref` **0** (referenced → never a candidate — **the acceptance**); `unknown` **0**, `reserved` **0** |
| 7f | references deleted **3**, registry rows deleted **6**; restoration registry **23**, references **23**, reserved **0**, unreferenced **0**, catalog **37**, journal **24 unchanged**, probe paths **0**, gate `'true'`, ledger **88**, predicate **0** = **BASE-J** |

Every J0–J3 expectation matched and §7f restored BASE-J, so the registry-backed candidate predicate is verified: an
active message attachment or group photo is never a candidate while referenced (`ma_ref`/`gp_ref`/`thumb_ref` all 0),
an unreferenced uploaded object is (`cand` 1), and `unknown`/`reserved` fail closed (both 0). `cand.bin` versus
`ma-ref.bin` — identical but for the reference — is the controlled proof that reference presence is the discriminator.
**P06-022 is closed on this observed behaviour (AUDIT-098):** the predicate is deployed (ledger 88) and its acceptance
met live. What remains future work, NOT this box: wiring the predicate into retention's transactional marking
(P06-023), the queue/lease/worker and physical Storage-API deletion (P06-024/P06-029), and the grace/expiry policy
(an open ADR 0070 decision) — so the erasure half stays open and the P00 safety guard stays closed.

### 6f.4 The gap probe J will NOT show, and you should still record

Probe J verifies the PREDICATE only. It does **not** mark anything `deletion_eligible` (P06-023), does **not** queue,
lease or delete a byte (P06-024 / P06-029), and does **not** apply a grace/expiry policy (an open ADR 0070 decision,
and not derivable from this schema because reference rows are deleted, not tombstoned). It does not see the 13
unregistered chat-media orphans (no registry row → P06-035) and does not reconcile a registry row whose bytes are
already gone (P06-034). A candidate here means "an uploaded, known-class object nothing references" — **not** "an
object that may be deleted": turning candidacy into a physical deletion is the rest of the P06 lifecycle, still gated
behind the closed `retention_storage_reference_model_verified` flag and the P00 safety guard.


## 6g. Probe K — retention marks deletion candidates transactionally, and marks nothing else (P06-023)

Probe K verifies `public.mark_attachment_deletion_candidates(integer)` and its wiring into
`public.retention_run()` (20270118121500, deployed at ledger 89) against four throwaway registry fixtures plus one
reference, and it verifies the **closed knob** against the live registry. Like probe J it needs **no gate** (marking
reads the registry and references directly), creates **no `storage.objects` row** (so the journal never moves), fires
**no trigger** (`attachment_objects` has 0 triggers) and deletes **no byte**. Unlike probe J it performs a **state
transition** on registry rows, so its write step is a real write and needs its own approval.

The write step is designed to be **self-rolling-back**: fixtures, the local knob flip, the marking call and every
assertion all happen inside ONE `do` block that ends in an intentional `raise exception` carrying the observed
payload. A `do` block is a single statement, so its effects are atomic no matter how the client wraps the call — the
abort discards the fixtures, the knob change and the marking together, and the payload arrives as the error text.
**An error return from K2 is the expected result, not a failure.**

### 6g.0 Preconditions (read-only) — K0

Run first, and record verbatim. This is BASE-K, and §7g.1 must reproduce it exactly.

```sql
reset role;
select (select count(*) from supabase_migrations.schema_migrations)          as ledger,
       (select version from supabase_migrations.schema_migrations
          order by version desc limit 1)                                     as head,
       (select string_agg(key || '=' || value, ', ' order by key)
          from public.retention_config)                                      as retention_cfg,
       (select count(*) from public.retention_config)                        as cfg_rows,
       (select string_agg(key || '=' || value, ', ' order by key)
          from public.attachment_lifecycle_config)                           as lifecycle_cfg,
       (select count(*) from public.attachment_objects)                      as registry,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'uploaded')                                as uploaded,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_eligible')                        as eligible,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_queued')                          as queued,
       (select count(*) from public.attachment_object_references)             as refs,
       (select count(*) from public.attachment_deletion_candidates())         as predicate,
       (select count(*) from storage.objects)                                as catalog,
       (select count(*) from public.storage_deletion_journal)                as journal,
       (select count(*) from public.retention_run_log)                       as runlog,
       (select count(*) from public.message_tombstones)                      as tombstones,
       (select count(*) from public.attachment_objects
          where object_path like 'p06-probe-k/%')                            as probe_paths;
```

Expected **BASE-K**: ledger **89** head `20270118121500`; `retention_cfg` =
`retention_attachment_marking_enabled=false, retention_storage_orphan_cleanup_enabled=false,
retention_storage_reference_model_verified=false, retention_tombstone_ttl_days=30`; `cfg_rows` **4**;
`lifecycle_cfg` = `attachment_reference_guard_enabled=true`; registry **23**, uploaded **23**, eligible **0**,
queued **0**, refs **23**, predicate **0**, catalog **37**, journal **24**, runlog **17**, tombstones **0**,
probe_paths **0**.

If `cfg_rows` is 3 or the marking key is absent, §2e was not applied — stop and report.

### 6g.1 The functions, read-only (no fixture, no write) — K1

```sql
reset role;
select p.prosecdef                                                            as definer,
       p.provolatile                                                          as volatility,
       l.lanname                                                              as language,
       p.proconfig::text                                                      as proconfig,
       r.rolname                                                              as owner,
       p.proacl::text                                                         as acl,
       has_function_privilege('service_role', p.oid, 'EXECUTE')               as exec_service_role,
       has_function_privilege('anon', p.oid, 'EXECUTE')                       as exec_anon,
       has_function_privilege('authenticated', p.oid, 'EXECUTE')              as exec_authenticated,
       (p.prosrc like '%is distinct from ''true''%')                          as body_fail_closed_read,
       (p.prosrc like '%for update%')                                         as body_locks_row,
       (p.prosrc like '%set lifecycle_state = ''deletion_eligible''%')         as body_marks_eligible,
       -- NOT a `like '%storage.objects%'`: prosrc includes comments, and this body's only occurrence
       -- is the prose line "storage.objects was never read or written", which would read as a finding.
       -- Match an access pattern instead, the way tools/verify-storage-erasure.py does after stripping
       -- comments. Hit for real on 2026-11-10: the raw LIKE returned true, the pattern returns false.
       (p.prosrc ~* '(from|join|into|update)[[:space:]]+storage\.objects')    as body_touches_catalog,
       (p.prosrc ~* 'delete[[:space:]]+from[[:space:]]+storage\.objects')     as body_deletes_catalog,
       (p.prosrc like '%delete from%')                                        as body_deletes,
       (p.prosrc like '%deletion_queued%')                                    as body_mentions_queued
from pg_proc p
join pg_namespace n on n.oid = p.pronamespace
join pg_language  l on l.oid = p.prolang
join pg_roles     r on r.oid = p.proowner
where n.nspname = 'public' and p.proname = 'mark_attachment_deletion_candidates';
```

Expected: definer `true`, volatility `v` (plpgsql default — it writes), language `plpgsql`,
proconfig `search_path=""`, owner `postgres`, ACL `{postgres=X/postgres,service_role=X/postgres}`,
exec_service_role `true`, exec_anon `false`, exec_authenticated `false`, `body_fail_closed_read` `true`,
`body_locks_row` `true`, `body_marks_eligible` `true`, **`body_touches_catalog` `false`**,
**`body_deletes_catalog` `false`**, **`body_deletes` `false`**, **`body_mentions_queued` `false`**.

A raw `prosrc like '%storage.objects%'` is **not** a usable check and must not be substituted for the two
above: it returns `true` for this function, because `prosrc` retains comments and the body's single
occurrence is the prose line `-- Nothing here is a claim about bytes: storage.objects was never read or
written, no Storage API`. Verified explicitly on 2026-11-10 — one occurrence, matching line is a comment,
both access patterns `false` — which agrees with the comment-stripping ratchet in
`tools/verify-storage-erasure.py` (the function scans as `deletes 0, bypasses 0`).

Then the retention wiring, still read-only:

```sql
reset role;
select (p.prosrc like '%public.mark_attachment_deletion_candidates()%')       as run_calls_marking,
       -- Access pattern, not a raw LIKE: retention_run's body keeps 20270118120300's containment
       -- comment "No storage.objects DELETE is executed here", which a raw LIKE would report as a hit.
       (p.prosrc ~* '(from|join|into|update)[[:space:]]+storage\.objects')    as run_touches_catalog,
       (p.prosrc ~* 'delete[[:space:]]+from[[:space:]]+storage\.objects')     as run_deletes_catalog,
       (p.prosrc like '%delete from public.message_tombstones%')              as run_keeps_ttl_cleanup,
       (p.prosrc like '%MC031%')                                              as run_keeps_error_code,
       (select count(*) from pg_trigger t
          join pg_class c on c.oid = t.tgrelid
          where c.relname = 'attachment_objects' and not t.tgisinternal)       as registry_triggers
from pg_proc p join pg_namespace n on n.oid = p.pronamespace
where n.nspname = 'public' and p.proname = 'retention_run';
```

Expected: `run_calls_marking` `true`, **`run_touches_catalog` `false`**, **`run_deletes_catalog` `false`**,
`run_keeps_ttl_cleanup` `true`, `run_keeps_error_code` `true`, `registry_triggers` **0**. As above, a raw
`like '%storage.objects%'` returns `true` here and is not a finding: the one occurrence is the preserved
containment comment.

Finally the closed knob against live data. This EXECUTEs the function, and with the knob closed it writes
nothing at all — but it is still an execution of a definer function, so it belongs to the approved probe.
**Do not call `retention_run()` here**: that appends a row to `retention_run_log` and is K4's job, under its own
approval.

```sql
reset role;
select public.mark_attachment_deletion_candidates()                           as closed_knob_result,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_eligible')                         as eligible_after,
       (select count(*) from public.retention_run_log)                        as runlog_after;
```

Expected: `closed_knob_result` = `{"marking_enabled": false, "batch_limit": 200, "examined": 0, "marked": 0,
"skipped_referenced": 0, "skipped_state_changed": 0, "skipped_missing": 0, "reference_model_verified": "false",
"storage_objects_written": 0, "rows_deleted": 0, "storage_api_called": false, "queued_for_worker": 0,
"reason": "knob_closed"}` (key order may differ), `eligible_after` **0**, `runlog_after` **17 unchanged**.

### 6g.2 The marking, self-rolling-back — K2 (WRITE, its own approval)

Four fixtures under `p06-probe-k/`, the knob flipped **inside this transaction only**, one marking call, then an
intentional `raise` that rolls all of it back and returns the observations as the error message.

Fixture expectations, and note the asymmetry that makes this a controlled experiment: `mark.bin` and `ref.bin` are
identical registry rows except that `ref.bin` has one reference. Only `mark.bin` may be marked.

| Path | Class | State | Reference | Expect after the call |
| --- | --- | --- | --- | --- |
| `p06-probe-k/mark.bin` | `message_attachment` | `uploaded` | none | **`deletion_eligible`** — the only marked row |
| `p06-probe-k/ref.bin` | `message_attachment` | `uploaded` | 1 (`message_attachment`) | stays `uploaded` — never a candidate |
| `p06-probe-k/unknown.bin` | `unknown` | `uploaded` | none | stays `uploaded` — quarantined from the predicate |
| `p06-probe-k/reserved.bin` | `message_attachment` | `reserved` (+expiry) | none | stays `reserved` — incomplete fails closed |

Confirmed column facts carried over from probe J: an `uploaded` row needs `uploaded_at` NOT NULL; a `reserved` row
needs `reservation_expires_at` NOT NULL (CHECK `lifecycle_state <> 'reserved' OR reservation_expires_at IS NOT
NULL`, else `23514`); `physical_state` defaults to `'unknown'` and may be omitted; `object_class` has exactly 8
allowed values and `message_attachment_thumbnail` is a *reference* class, not an object class.

```sql
do $$
declare
    v_result jsonb;
begin
    -- The three `uploaded` fixtures. `uploaded_at` must be NOT NULL for them
    -- (attachment_objects_uploaded_at_check: lifecycle_state = 'reserved' OR uploaded_at IS NOT NULL).
    insert into public.attachment_objects
        (bucket_id, object_path, object_class, owner_uuid, content_type, size_bytes,
         lifecycle_state, uploaded_at)
    values
        ('chat-media', 'p06-probe-k/mark.bin',    'message_attachment', null, 'image/png', 1024,
         'uploaded', now()),
        ('chat-media', 'p06-probe-k/ref.bin',     'message_attachment', null, 'image/png', 1024,
         'uploaded', now()),
        ('chat-media', 'p06-probe-k/unknown.bin', 'unknown',            null, 'image/png', 1024,
         'uploaded', now());

    -- The `reserved` fixture MUST be a separate insert carrying its expiry inline, because
    -- attachment_objects_reservation_expiry_check -- CHECK (lifecycle_state <> 'reserved' OR
    -- reservation_expires_at IS NOT NULL) -- is evaluated PER ROW AT INSERT TIME. Inserting the row
    -- with a NULL expiry and patching it in a later statement raises 23514 and aborts the whole
    -- block; this was hit for real on 2026-11-10 and the block rolled back cleanly (see §8 K2).
    insert into public.attachment_objects
        (bucket_id, object_path, object_class, owner_uuid, content_type, size_bytes,
         lifecycle_state, reservation_expires_at)
    values
        ('chat-media', 'p06-probe-k/reserved.bin', 'message_attachment', null, 'image/png', 1024,
         'reserved', now() + interval '1 day');

    insert into public.attachment_object_references (object_id, reference_class, reference_id)
    select o.id, 'message_attachment', 'p06-probe-k/ma-ref/0'
    from public.attachment_objects o
    where o.object_path = 'p06-probe-k/ref.bin';

    -- Transaction-local enablement. It is rolled back with everything else below.
    update public.retention_config
       set value = 'true', updated_at = now()
     where key = 'retention_attachment_marking_enabled';

    v_result := public.mark_attachment_deletion_candidates();

    -- Compact, ordered text payload, NOT a jsonb document. Learned the hard way on 2026-11-10: the
    -- connector reports a failed statement through an HTTP error envelope that TRUNCATES the message at
    -- roughly 250 characters, and jsonb key ordering put `result` first and the fixture states last, so
    -- the first run returned "marked 1 ... storage_api_c..." and cut off exactly the evidence needed.
    -- A `format`-style message in the order you want to read it fits the window.
    raise exception 'PROBE-K2-ROLLBACK marked=% exam=% elignow=% del=% api=% q=% sref=% sstate=% smiss=% knob=% mark=% ref=% unk=% res=% pelig=% lelig=% cat=% jrnl=% rlog=% conf=%',
        v_result->>'marked', v_result->>'examined', v_result->>'eligible_now',
        v_result->>'rows_deleted', v_result->>'storage_api_called', v_result->>'queued_for_worker',
        v_result->>'skipped_referenced', v_result->>'skipped_state_changed',
        v_result->>'skipped_missing',
        (select value from public.retention_config
          where key = 'retention_attachment_marking_enabled'),
        (select lifecycle_state from public.attachment_objects
          where object_path = 'p06-probe-k/mark.bin'),
        (select lifecycle_state from public.attachment_objects
          where object_path = 'p06-probe-k/ref.bin'),
        (select lifecycle_state from public.attachment_objects
          where object_path = 'p06-probe-k/unknown.bin'),
        (select lifecycle_state from public.attachment_objects
          where object_path = 'p06-probe-k/reserved.bin'),
        (select count(*) from public.attachment_objects
          where object_path like 'p06-probe-k/%' and lifecycle_state = 'deletion_eligible'),
        (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_eligible' and object_path not like 'p06-probe-k/%'),
        (select count(*) from storage.objects),
        (select count(*) from public.storage_deletion_journal),
        (select count(*) from public.retention_run_log),
        (select count(*) from public.attachment_objects
          where object_path like 'p06-probe-k/%' and deletion_confirmed_at is not null);
end;
$$;
```

Expected inside the transaction, read off the error text: `result.marking_enabled` `true`, `result.examined` **1**,
`result.marked` **1**, `result.rows_deleted` **0**, `result.storage_objects_written` **0**,
`result.storage_api_called` `false`, `result.queued_for_worker` **0**, `result.eligible_now` **1**;
`knob_during_call` `true`; `mark_state` **`deletion_eligible`**; `ref_state` **`uploaded`**; `unknown_state`
**`uploaded`**; `reserved_state` **`reserved`**; `probe_eligible` **1**; **`live_eligible` 0** (no real object was
touched); `catalog` **37**; `journal` **24**; `runlog` **17**; `confirmed_at_set` **0**.

`examined` is **1**, not 4: the P06-022 predicate only ever returns `mark.bin`, because `ref.bin` is referenced and
`unknown.bin`/`reserved.bin` are excluded by class and state. The `skipped_*` counters are therefore all **0** in a
single-session probe — they exist for concurrent runs, where a reference commits between the snapshot and the lock,
and probe K does not and cannot exercise them (see §6g.5).

### 6g.3 Restoration is the point — K3 (read-only)

Re-run the §6g.0 query verbatim. Expected: **BASE-K exactly** — probe_paths **0**, `cfg_rows` **4** with
`retention_attachment_marking_enabled=false`, registry **23**, uploaded **23**, eligible **0**, queued **0**,
refs **23**, predicate **0**, catalog **37**, journal **24**, runlog **17**, tombstones **0**.

Any residue here means the client did not run the `do` block as one transaction. Do not continue: go to §7g.2.

### 6g.4 The transactional wiring, end to end — K4 (WRITE, its own separate approval)

K2 proves the marking function. K4 proves the box's actual wording — that **retention** marks, transactionally — by
calling the daily job itself. It appends exactly one row to `retention_run_log`, which is an audit log: the row is
intentional and must **never** be deleted afterwards (§7g.3).

Mandatory pre-check, immediately before the call, because `retention_run()` deletes messages whose tombstone has
passed the TTL:

```sql
reset role;
select (select count(*) from public.message_tombstones)                        as tombstones,
       (select count(*) from public.message_tombstones
          where deleted_at <= now() - ((select value::text
                from public.retention_config
                 where key = 'retention_tombstone_ttl_days')::integer
                 || ' days')::interval)                                       as expired_tombstones,
       (select count(*) from public.messages)                                  as messages,
       (select value from public.retention_config
          where key = 'retention_attachment_marking_enabled')                  as marking_knob;
```

**Only proceed if `tombstones` is 0, `expired_tombstones` is 0 and `marking_knob` is `false`.** With the knob closed
the job marks nothing; with zero tombstones it deletes no message. If `expired_tombstones` is not 0, do **not** run
K4 — the call would hard-delete live message rows, and that needs its own decision, not a probe.

```sql
reset role;
select public.retention_run()                                                  as run_result,
       (select count(*) from public.retention_run_log)                         as runlog_after,
       (select status from public.retention_run_log
          order by started_at desc limit 1)                                    as last_status,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_eligible')                         as eligible_after,
       (select count(*) from public.messages)                                  as messages_after,
       (select count(*) from storage.objects)                                  as catalog_after,
       (select count(*) from public.storage_deletion_journal)                  as journal_after;
```

Expected: `run_result.status` `completed`, `run_result.tombstones_deleted` **0**, `run_result.hidden_deleted` **0**,
`run_result.storage_orphans_deleted` **0**, `run_result.storage_cleanup_contained` `true`, and
`run_result.attachment_marking` equal to the closed-knob document from §6g.1 (`marked` **0**, `reason`
`knob_closed`); `runlog_after` **18** (17+1); `last_status` `completed`; `eligible_after` **0**;
`messages_after` **370 unchanged**; `catalog_after` **37**; `journal_after` **24**.

**`runlog_after` will read 17 in that statement, and that is the query's fault, not the job's.** In READ
COMMITTED a single `SELECT` takes its snapshot before it starts, so the scalar subselects cannot see the row
`retention_run()` inserted while the statement was running. Read the count in a **separate** statement:

```sql
reset role;
select (select count(*) from public.retention_run_log)                        as runlog_now,
       (select status from public.retention_run_log
          order by started_at desc limit 1)                                   as last_status,
       (select started_at from public.retention_run_log
          order by started_at desc limit 1)                                   as last_started,
       (select tombstones_deleted from public.retention_run_log
          order by started_at desc limit 1)                                   as last_tombstones,
       (select hidden_deleted from public.retention_run_log
          order by started_at desc limit 1)                                   as last_hidden,
       (select storage_orphans_deleted from public.retention_run_log
          order by started_at desc limit 1)                                   as last_orphans,
       (select error_message from public.retention_run_log
          order by started_at desc limit 1)                                   as last_error,
       (select count(*) from public.retention_run_log where status = 'failed') as failed_runs;
```

Expected: `runlog_now` **18**, `last_status` `completed`, `last_started` the timestamp of this call,
`last_tombstones` **0**, `last_hidden` **0**, `last_orphans` **0**, `last_error` **null**, `failed_runs` **0**.
The same snapshot rule applies to every post-call count in the K4 query above — `eligible_after`,
`messages_after`, `catalog_after` and `journal_after` are also read from the pre-call snapshot. They are
correct only because nothing changed; if a probe ever expects a change, read it in a later statement.
### 6g.5 The gap probe K will NOT show, and you should still record

* **No concurrency.** K2 runs in one session, so the `FOR UPDATE` claim and its collision with a reference insert's
  `FOR KEY SHARE` are **reasoned from PostgreSQL's lock matrix, not observed**. What IS observed is that all six
  deployed capture classes refuse a deletable state at commit time (23 refusal sites across
  20270118120700/120900/121000/121100/121200), which is the enforcement that actually protects a marked object.
* **No grace or expiry.** ADR 0070 step 3 requires the grace/expiry policy to permit marking; that policy is an open
  ADR decision and is **not implemented**, so the acceptance's "expired" half is unmet by design and the box is
  narrower than the ADR. Do not record probe K as evidence that a grace policy exists.
* **No generation match.** `object_generation` is nullable and its Storage API representation is unverified; marking
  does not consult it (P06-024).
* **No erasure.** Nothing is queued (`deletion_queued` is never written), no lease exists, no worker runs, no Storage
  API is called and no byte is deleted. A `deletion_eligible` mark is **not** an erasure and not evidence that erasure
  works; INC-002 and SR-21 remain unmet (P06-024/P06-029).
* **No persisted record of marking.** The counts are returned in jsonb and pg_cron discards them, because
  `retention_run_log` keeps its existing columns (P06-033). A scheduled run with the knob open would mark objects
  with no per-run record — which is exactly why the knob ships closed and must stay closed until P06-033 lands.
* **Production marking is not enabled and not proven enabled.** K2 flips the knob inside a transaction that rolls
  back; the live knob is `'false'` before and after. Opening it is an owner action gated on P06-031/P06-033 and the
  ADR grace decision, and the P00 safety guard (`retention_storage_reference_model_verified`) stays `'false'`.
* **Historical orphans are invisible here.** The 13 unregistered chat-media objects have no registry row, so neither
  the predicate nor marking can ever see them (P06-035).


### 6g.6 Recorded run, 2026-11-10 (AUDIT-100)

Probe K ran under the owner's approval (`deploy_then_k2_k4`), agent through the connector, after the owner
deployed 20270118121500 (`supabase db push`, dry run listing exactly that one file, ledger **88 → 89**).
**K0–K4 all PASSED.** Observed values:

| Step | Observed | Verdict |
| --- | --- | --- |
| K0 | **BASE-K**: ledger **89** head `20270118121500`; config **4** rows = `retention_attachment_marking_enabled=false, retention_storage_orphan_cleanup_enabled=false, retention_storage_reference_model_verified=false, retention_tombstone_ttl_days=30`; guard `attachment_reference_guard_enabled=true`; registry 23, uploaded 23, **eligible 0, queued 0**; refs 23; predicate **0**; catalog 37; journal 24; runlog 17; tombstones 0; probe_paths 0 | PASS |
| K1 | marking fn: definer `true`, volatility `v`, language `plpgsql`, proconfig `search_path=""`, owner `postgres`, ACL `{postgres=X/postgres,service_role=X/postgres}`, exec service_role `true` / anon `false` / authenticated `false`, fail-closed read `true`, locks row `true`, marks eligible `true`, catalog access pattern **`false`**, catalog delete pattern **`false`**, `delete from` **`false`**, mentions `deletion_queued` **`false`**, guards `deletion_confirmed_at is null` `true`. `retention_run`: calls marking `true`, catalog access **`false`**, keeps tombstone+message TTL `true`, keeps MC031 `true`, keeps `storage_cleanup_contained` `true`, reports `attachment_marking` `true`, registry triggers **0**. Closed-knob call returned `marked 0, examined 0, reason knob_closed, rows_deleted 0, storage_objects_written 0, storage_api_called false, queued_for_worker 0`, eligible 0, runlog 17 | PASS |
| K2 | `marked=1 exam=1 elignow=1 del=0 api=false q=0 sref=0 sstate=0 smiss=0 knob=true mark=deletion_eligible ref=uploaded unk=uploaded res=reserved pelig=1 lelig=0 cat=37 jrnl=24 rlog=17 conf=0` | PASS |
| K3 | **BASE-K exactly** — probe_paths 0, probe_refs 0, knob `false`, config 4, registry 23, uploaded 23, eligible 0, queued 0, refs 23, predicate 0, catalog 37, journal 24, runlog 17, messages 370, tombstones 0 | PASS |
| K4 | pre-check `tombstones 0`, `expired_tombstones 0`, knob `false`, orphan knob `false`, guard `false`; `retention_run()` returned `status completed`, `tombstones_deleted 0`, `hidden_deleted 0`, `storage_orphans_deleted 0`, `storage_cleanup_contained true`, `attachment_marking` = the closed-knob document (`marked 0`, `reason knob_closed`); separate-statement read: runlog **18**, last status `completed`, last started `2026-11-10 22:19:00.985114+00`, tombstones/hidden/orphans **0**, error **null**, failed_runs **0**; eligible 0, messages 370, catalog 37, journal 24, registry 23, refs 23 | PASS |

**The acceptance, observed.** With the knob open inside a transaction that then rolled back, retention's marking
step examined **1** candidate and marked exactly **1**: the unreferenced uploaded fixture went to
`deletion_eligible`, while the byte-identical fixture carrying one reference stayed `uploaded`, the `unknown`-class
fixture stayed `uploaded`, and the incomplete `reserved` fixture stayed `reserved`. `live_eligible` was **0** — no
real object moved — and `rows_deleted 0`, `storage_api_called false`, `queued_for_worker 0`, catalog 37 and journal
24 unchanged prove no Storage metadata was touched. K4 then proved the box's actual wording: calling
`retention_run()` itself ran the marking step **inside the retention transaction** and reported it under
`attachment_marking`, appending exactly one audit row and deleting nothing.

**Four probe defects were found at execution time and corrected; all four are recorded so nobody repeats them.**

1. **K2 fixture, first attempt aborted with `23514`.** The `reserved` fixture was inserted with a NULL
   `reservation_expires_at` and patched by a later `UPDATE`, but `attachment_objects_reservation_expiry_check`
   (`CHECK (lifecycle_state <> 'reserved' OR reservation_expires_at IS NOT NULL)`, name confirmed from the live
   error) is evaluated **per row at insert time**. The fix is §6g.2's separate insert carrying the expiry inline.
   The abort was clean: the whole `do` block rolled back and §7g.1 confirmed **zero residue** (probe_paths 0,
   probe_refs 0, knob `false`, registry 23) before the corrected attempt.
2. **K2 payload truncated.** The connector's error envelope cut the jsonb payload at ~250 characters, hiding the
   fixture states. Fixed by emitting a compact ordered `format`-style message (§6g.2).
3. **K1 catalog check was comment-blind.** `prosrc like '%storage.objects%'` returned **`true`** for BOTH
   functions and is not a finding: each body has exactly one occurrence and in each it is a `--` comment (the
   marking body's "storage.objects was never read or written", and `retention_run`'s containment comment preserved
   from 20270118120300). Verified by extracting the matching lines and by access-pattern regexes, both `false` —
   which agrees with `tools/verify-storage-erasure.py`, which strips comments and scans this function as
   `deletes 0, bypasses 0`. §6g.1 now uses the pattern checks.
4. **K4 runlog read 17, not 18.** Not a job failure: a single `SELECT`'s READ COMMITTED snapshot predates the row
   the called function inserts, so post-call counts in the same statement cannot see it. Read in a separate
   statement it is **18** (§6g.4).

**What probe K does NOT establish** — §6g.5 stands unchanged, and the closure of P06-023 does not weaken it: the
`FOR UPDATE` / `FOR KEY SHARE` claim was **not** exercised concurrently (single session), the grace/expiry half of
the acceptance is **unimplemented** pending the open ADR 0070 decision, no generation match, nothing queued, no
worker, **no byte erased**, no persisted marking record (P06-033), and production marking is **disabled** — the
live knob is `'false'` and stays `'false'`.


## 6h. Probe L — the run log distinguishes marking from erasure, and never conflates them (P06-033)

Probe L verifies `retention_run_log`'s seven new columns and the `retention_run()` that writes them
(20270118121600, deployed at ledger 90). The question it answers is narrow and deliberate: **when a run
marks something, does the log say "marked" — or does it say "deleted"?** A SQL row count presented as
physical erasure is the defect this box exists to end.

Like probes J and K it needs **no gate** and creates **no `storage.objects` row**. Unlike them it invokes
`retention_run()`, which appends a row to an audit log, so L2 and L3 are writes and each needs approval.
L3 is **self-rolling-back**: everything happens inside one `do` block that ends in an intentional `raise`,
so the fixture, the knob flip, the marking and the audit row are all discarded and the observations come
back as the error text. **An error return from L3 is the expected result, not a failure.** Two lessons
from probe K are baked in below: a `reserved` fixture carries its expiry inline (the CHECK is evaluated
per row at insert time), and a `raise` payload must be compact because the client's error envelope
truncates at roughly 250 characters.

### 6h.0 Preconditions (read-only) — L0

```sql
reset role;
select (select count(*) from supabase_migrations.schema_migrations)             as ledger,
       (select version from supabase_migrations.schema_migrations
          order by version desc limit 1)                                        as head,
       (select count(*) from information_schema.columns
          where table_schema = 'public' and table_name = 'retention_run_log')    as log_columns,
       (select count(*) from pg_description d
          join pg_class c on c.oid = d.objoid
          join pg_namespace n on n.oid = c.relnamespace
         where n.nspname = 'public' and c.relname = 'retention_run_log'
           and d.objsubid > 0)                                                  as commented_columns,
       (select count(*) from public.retention_run_log)                          as runlog,
       (select count(*) from public.retention_run_log
          where attachments_marking_enabled
             or attachments_marked_eligible <> 0
             or attachments_marking_examined <> 0
             or attachments_marking_skipped <> 0
             or attachments_queued_for_worker <> 0
             or attachments_physically_deleted <> 0
             or attachments_deletion_failed <> 0)                               as history_nonzero,
       (select string_agg(key || '=' || value, ', ' order by key)
          from public.retention_config)                                         as retention_cfg,
       (select count(*) from public.attachment_objects)                         as registry,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_eligible')                          as eligible,
       (select count(*) from public.attachment_deletion_candidates())           as predicate,
       (select count(*) from storage.objects)                                   as catalog,
       (select count(*) from public.storage_deletion_journal)                   as journal,
       (select count(*) from public.messages)                                   as messages,
       (select count(*) from public.message_tombstones)                         as tombstones,
       (select count(*) from public.attachment_objects
          where object_path like 'p06-probe-l/%')                               as probe_paths;
```

Expected **BASE-L**: ledger **90** head `20270118121600`; `log_columns` **15**; `commented_columns`
**15**; `runlog` **18**; **`history_nonzero` 0** (every pre-existing audit row reads 0/false for the new
counters — correctly, because no earlier run marked anything); `retention_cfg` = the four keys with
`retention_attachment_marking_enabled=false`; registry **23**; eligible **0**; predicate **0**; catalog
**37**; journal **24**; messages **370**; tombstones **0**; probe_paths **0**.

If `log_columns` is 8, §2f was not applied — stop and report.

### 6h.1 The definition, read-only (no fixture, no write) — L1

```sql
reset role;
select (p.prosrc like '%attachments_marking_enabled = v_marking_enabled%')      as persists_enabled,
       (p.prosrc like '%attachments_marked_eligible = v_marked%')               as persists_marked,
       (p.prosrc like '%attachments_marking_examined = v_examined%')            as persists_examined,
       (p.prosrc like '%attachments_marking_skipped = v_skipped%')              as persists_skipped,
       (p.prosrc like '%attachments_queued_for_worker = 0%')                    as queued_hard_zero,
       (p.prosrc like '%attachments_physically_deleted = 0%')                   as erased_hard_zero,
       (p.prosrc like '%attachments_deletion_failed = 0%')                      as failed_hard_zero,
       (p.prosrc like '%storage_orphans_deleted = v_storage_orphans_deleted%')  as legacy_still_own_var,
       (p.prosrc like '%attachments_physically_deleted = v_storage_orphans_deleted%') as conflated,
       (p.prosrc ~* '(from|join|into|update)[[:space:]]+storage\.objects')       as touches_catalog,
       (length(p.prosrc) - length(replace(p.prosrc, 'get diagnostics', '')))
           / length('get diagnostics')                                          as row_count_captures,
       (p.prosrc like '%MC031%')                                                as keeps_error_code,
       (p.prosrc like '%public.mark_attachment_deletion_candidates()%')          as still_calls_marking,
       p.proacl::text                                                           as acl
from pg_proc p join pg_namespace n on n.oid = p.pronamespace
where n.nspname = 'public' and p.proname = 'retention_run';
```

Expected: the four `persists_*` all `true`; the three `*_hard_zero` all `true`;
`legacy_still_own_var` `true`; **`conflated` `false`** — the legacy row count is never written into the
erasure column, which is the acceptance at the source level; **`touches_catalog` `false`**;
`row_count_captures` **1** (only the tombstone count comes from `get diagnostics`; the marking counters
come from the marking function's jsonb, never from a row count); `keeps_error_code` `true`;
`still_calls_marking` `true`; `acl` `{postgres=X/postgres,service_role=X/postgres}`.

Then the comments, which are the human-readable half of the box:

```sql
reset role;
select a.attname                                                                as column_name,
       col_description(a.attrelid, a.attnum) is not null                        as has_comment,
       (col_description(a.attrelid, a.attnum) like '%SQL ROW COUNT%'
        or col_description(a.attrelid, a.attnum) like '%LEGACY%')               as says_row_count_or_legacy,
       (col_description(a.attrelid, a.attnum) like '%STORAGE API%')              as says_storage_api
from pg_attribute a
join pg_class c on c.oid = a.attrelid
join pg_namespace n on n.oid = c.relnamespace
where n.nspname = 'public' and c.relname = 'retention_run_log' and a.attnum > 0
  and not a.attisdropped
order by a.attnum;
```

Expected: `has_comment` `true` for all **15** rows; `says_row_count_or_legacy` `true` for
`storage_orphans_deleted`, `tombstones_deleted` and `hidden_deleted` (the three SQL row counts, each
labelled as such); `says_storage_api` `true` for `attachments_physically_deleted` and for nothing else.

### 6h.2 A real run with the knob CLOSED — L2 (WRITE, its own approval)

This appends exactly one audit row. Mandatory pre-check immediately before, because `retention_run()`
hard-deletes messages whose tombstone passed the TTL:

```sql
reset role;
select (select count(*) from public.message_tombstones)                         as tombstones,
       (select count(*) from public.message_tombstones
          where deleted_at <= now() - ((select value::text
                from public.retention_config
                 where key = 'retention_tombstone_ttl_days')::integer
                 || ' days')::interval)                                         as expired_tombstones,
       (select count(*) from public.messages)                                   as messages,
       (select value from public.retention_config
          where key = 'retention_attachment_marking_enabled')                    as marking_knob;
```

**Only proceed if `tombstones` is 0, `expired_tombstones` is 0 and `marking_knob` is `false`.**

```sql
reset role;
select public.retention_run() as run_result;
```

Then read the persisted row in a **separate statement** — probe K proved that a single `SELECT`'s READ
COMMITTED snapshot predates the row the called function inserts, so post-call counts in the same
statement silently read the pre-call value:

```sql
reset role;
select (select count(*) from public.retention_run_log)                          as runlog_now,
       (select status from public.retention_run_log
          order by started_at desc, id desc limit 1)                            as last_status,
       (select error_message from public.retention_run_log
          order by started_at desc, id desc limit 1)                            as last_error,
       (select attachments_marking_enabled from public.retention_run_log
          order by started_at desc, id desc limit 1)                            as marking_enabled,
       (select attachments_marked_eligible from public.retention_run_log
          order by started_at desc, id desc limit 1)                            as marked_eligible,
       (select attachments_marking_examined from public.retention_run_log
          order by started_at desc, id desc limit 1)                            as examined,
       (select attachments_marking_skipped from public.retention_run_log
          order by started_at desc, id desc limit 1)                            as skipped,
       (select attachments_queued_for_worker from public.retention_run_log
          order by started_at desc, id desc limit 1)                            as queued,
       (select attachments_physically_deleted from public.retention_run_log
          order by started_at desc, id desc limit 1)                            as physically_deleted,
       (select attachments_deletion_failed from public.retention_run_log
          order by started_at desc, id desc limit 1)                            as deletion_failed,
       (select storage_orphans_deleted from public.retention_run_log
          order by started_at desc, id desc limit 1)                            as legacy_orphans,
       (select tombstones_deleted from public.retention_run_log
          order by started_at desc, id desc limit 1)                            as tombstones_deleted,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_eligible')                          as eligible,
       (select count(*) from public.messages)                                   as messages,
       (select count(*) from storage.objects)                                   as catalog,
       (select count(*) from public.storage_deletion_journal)                   as journal;
```

Expected: `runlog_now` **19** (18+1); `last_status` `completed`; `last_error` **null**;
`marking_enabled` **false**; `marked_eligible` **0**; `examined` **0**; `skipped` **0**; `queued` **0**;
`physically_deleted` **0**; `deletion_failed` **0**; `legacy_orphans` **0**; `tombstones_deleted` **0**;
eligible **0**; messages **370 unchanged**; catalog **37**; journal **24**. That row is an intentional
audit record and must **never** be deleted (§7h.3).

### 6h.3 A run that MARKS, and what the log says about it — L3 (WRITE, self-rolling-back, its own approval)

This is the discriminating test. One unreferenced uploaded fixture, the knob opened inside the
transaction, one real `retention_run()`, then an intentional `raise` that discards all of it and returns
the observations. If the log conflates states, `physically_deleted` or `legacy_orphans` comes back
non-zero here; if it distinguishes them, `marked_eligible` is **1** and every erasure counter is **0**.

```sql
do $$
declare
    v_result jsonb;
    v_row    record;
begin
    insert into public.attachment_objects
        (bucket_id, object_path, object_class, owner_uuid, content_type, size_bytes,
         lifecycle_state, uploaded_at)
    values ('chat-media', 'p06-probe-l/mark.bin', 'message_attachment', null, 'image/png', 1024,
            'uploaded', now());

    update public.retention_config
       set value = 'true', updated_at = now()
     where key = 'retention_attachment_marking_enabled';

    v_result := public.retention_run();

    select * into v_row
    from public.retention_run_log
    order by started_at desc, id desc
    limit 1;

    -- ::text on the boolean is load-bearing: raise formats a boolean as t/f, so without the cast the
    -- payload reads `enabled=t` and looks nothing like the expected value below.
    raise exception 'PROBE-L3-ROLLBACK enabled=% marked=% exam=% skip=% queued=% erased=% failed=% legacy=% tomb=% state=% cat=% jrnl=% msgs=%',
        v_row.attachments_marking_enabled::text,
        v_row.attachments_marked_eligible,
        v_row.attachments_marking_examined,
        v_row.attachments_marking_skipped,
        v_row.attachments_queued_for_worker,
        v_row.attachments_physically_deleted,
        v_row.attachments_deletion_failed,
        v_row.storage_orphans_deleted,
        v_row.tombstones_deleted,
        (select lifecycle_state from public.attachment_objects
          where object_path = 'p06-probe-l/mark.bin'),
        (select count(*) from storage.objects),
        (select count(*) from public.storage_deletion_journal),
        (select count(*) from public.messages);
end;
$$;
```

Expected in the error text: `enabled=true marked=1 exam=1 skip=0 queued=0 erased=0 failed=0 legacy=0
tomb=0 state=deletion_eligible cat=37 jrnl=24 msgs=370`. Read that as the acceptance: **the run marked
one object and the log recorded one mark — and recorded zero queued, zero physically deleted, zero
failed and zero legacy orphans.** A mark was never reported as a deletion.

Pre-check `message_tombstones = 0` immediately before L3 as well: the call runs the TTL delete inside
the transaction. It would be rolled back, but a probe should not rely on its own rollback to avoid
touching live messages.

### 6h.4 Restoration — L4 (read-only)

Re-run the §6h.0 query verbatim. Expected: **BASE-L, except `runlog` is 19** because L2's audit row is
kept on purpose. Specifically probe_paths **0**, `retention_cfg` still showing the knob `false`, registry
**23**, eligible **0**, predicate **0**, catalog **37**, journal **24**, messages **370**, tombstones
**0**, `log_columns` **15**, `commented_columns` **15**, and **`history_nonzero` 0**.

`history_nonzero` stays **0** even though L2 added a row: that query counts only rows with a non-zero
counter or a true `marking_enabled`, and L2 ran with the knob closed, so its row is all zeros and false.
It is the sharpest residue detector in this probe — if it reads **1** or more after L3, the rollback did
not happen and a marked row or an enabled knob survived: go to §7h.2.

### 6h.5 The gap probe L will NOT show, and you should still record

* **No UI was exercised.** The acceptance names the UI, and no UI consumes these columns: `ProfileRetentionSheet`
  renders three static tiles and no counts, `ObserveRetentionRunsUseCase` has no caller, and
  `RunRetentionJobUseCase` is fail-closed on the client. What probe L proves is the server half — that the
  log *can* distinguish the states and *does*. The client half (DTO, mapper, domain model, column list)
  is verified by the owner's Gradle run and by `tools/retention-tests`, not by this probe.
* **Nothing was erased.** `attachments_physically_deleted` is 0 because no worker exists, not because a
  worker succeeded. A zero here is not evidence that erasure works, and INC-002/SR-21 stay unmet
  (P06-024/P06-029).
* **No failed-deletion path was exercised.** `attachments_deletion_failed` is a column, not a mechanism;
  retry, backoff and dead-letter are P06-027, and partial bulk results are P06-025.
* **Marking is still disabled in production.** L3 opens the knob inside a transaction that rolls back; the
  live value is `'false'` before and after. Opening it for real is an owner action gated on P06-031, the
  ADR 0070 grace/expiry decision and the enablement boxes (P06-030/P06-056/P06-058).
* **The counters are aggregate only.** No path, object id, owner id or content is recorded, which is
  required because every authenticated account can SELECT this table. A per-object audit trail belongs in
  the registry and the journal.


### 6h.6 The probe SQL was rehearsed locally before it was ever sent to production

Every block in §6h and §7h is executed by `tools/retention-tests/rehearse-probe-l.mjs`, which lifts the
SQL **verbatim out of this file** (no copy-paste drift), applies the real twelve-file migration chain to
PGlite and runs it: **56 checks, 0 failures**. Structural expectations are asserted; live-data values
(ledger, registry 23, catalog 37, journal 24, messages 370, runlog 18/19) are printed only, because
PGlite holds none of them. Run it with `npm test` in `tools/retention-tests`, or directly with
`node rehearse-probe-l.mjs`.

The rehearsal caught three defects that would otherwise have been discovered against production:

1. **`enabled=t`, not `enabled=true`.** `raise exception` formats a boolean through `boolout`, so §6h.3's
   payload came back as `enabled=t marked=1 …` and did not match the documented expected value. The probe
   would have *passed* and looked like it *failed*. Fixed at the source with `::text`; the payload is now
   140 characters, inside the ~250-character envelope truncation that probe K hit.
2. **`42601 cannot insert multiple commands into a prepared statement`.** Each probe block is
   multi-statement (`reset role;` then the query). That is fine for the connector, which uses the simple
   query protocol, but it means the blocks must be sent as one payload — which is also exactly why
   §7h.2's transaction-local GUC survives to the following `select`. The rehearsal now uses `exec` and
   keeps only the **last** result set, mirroring the connector.
3. **`supabase_migrations.schema_migrations` and `storage_deletion_journal` must exist** for L0/L3 to run.
   The rehearsal emulates the ledger and applies `20270118120400`; production has both, and L0's
   `ledger`/`head` assertions are the check that §2f actually landed.

What the rehearsal deliberately does **not** prove: the ACL string (PGlite resolves grants against locally
created roles, so it is not comparable — L1 asserts the real `{postgres=X/postgres,service_role=X/postgres}`
live), any production row count, and anything about pg_cron. **Rehearsal is not acceptance.** It exists so
that the first time these statements touch the live project, the only surprises left are about the data.


## 6i. Probe M — the owner can review what would be deleted, redacted, before enabling anything (P06-031)

Probe M verifies `public.attachment_deletion_dry_run_report()` (20270118121700, deployed at ledger 91).
The box's acceptance is that **the owner can review what would be deleted before enabling it**, and ADR
0070 step 5 asks for **redacted** dry-run counts. So the probe asks three questions, not one:

* **Is it right?** Does the classification agree with the P06-022 predicate it describes?
* **Is it redacted?** Does the output leak a path, an owner id, or any uuid?
* **Is it honest?** Does it claim erasure that cannot happen, or a grace policy that was never decided?

M0/M1/M2/M4 are read-only. **M3 writes** one throwaway registry row inside a self-rolling-back `do`
block, because live data has **0** candidates — every one of the 23 registry rows is referenced — so the
report's candidate branch is otherwise unexercised. As with probes K2 and L3, **an error return from M3
is the expected result, not a failure**: the block ends in an intentional `raise` whose message carries
the observations, and the fixture is discarded with the transaction. The payload is kept near 115
characters because the client's error envelope truncates at roughly 250 (probe K's lesson), and booleans
are cast `::text` because `raise` renders them as `t`/`f` (probe L's lesson, caught in rehearsal).

### 6i.0 Preconditions (read-only) — M0

```sql
reset role;
select (select count(*) from supabase_migrations.schema_migrations)             as ledger,
       (select version from supabase_migrations.schema_migrations
          order by version desc limit 1)                                        as head,
       (select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace
         where n.nspname = 'public'
           and p.proname = 'attachment_deletion_dry_run_report')                 as report_fn,
       (select count(*) from public.attachment_objects)                          as registry,
       (select count(*) from public.attachment_deletion_candidates())             as predicate,
       (select count(*) from public.attachment_object_references)                 as refs,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_eligible')                           as eligible,
       (select count(*) from public.retention_run_log)                           as runlog,
       (select string_agg(key || '=' || value, ', ' order by key)
          from public.retention_config)                                          as retention_cfg,
       (select count(*) from storage.objects)                                    as catalog,
       (select count(*) from public.storage_deletion_journal)                    as journal,
       (select count(*) from public.messages)                                    as messages,
       (select count(*) from public.message_tombstones)                          as tombstones,
       (select count(*) from public.attachment_objects
          where object_path like 'p06-probe-m/%')                                as probe_paths;
```

Expected **BASE-M**: ledger **91** head `20270118121700`; `report_fn` **1**; registry **23**;
predicate **0**; refs **23**; eligible **0**; runlog **19**; `retention_cfg` = the four keys with
`retention_attachment_marking_enabled=false`; catalog **37**; journal **24**; messages **370**;
tombstones **0**; probe_paths **0**.

If `report_fn` is 0, §2g was not applied — stop and report.

### 6i.1 The definition, read-only — M1

```sql
reset role;
select p.prosecdef                                                              as definer,
       p.provolatile                                                            as volatility,
       l.lanname                                                                as language,
       p.proconfig                                                              as search_path_cfg,
       p.proacl::text                                                           as acl,
       has_function_privilege('anon',
           'public.attachment_deletion_dry_run_report()', 'execute')             as anon_exec,
       has_function_privilege('authenticated',
           'public.attachment_deletion_dry_run_report()', 'execute')             as auth_exec,
       has_function_privilege('service_role',
           'public.attachment_deletion_dry_run_report()', 'execute')             as svc_exec,
       (p.prosrc ~* '(insert|update|delete)[[:space:]]+(into|from)?[[:space:]]*public\.') as body_writes,
       (p.prosrc ~* '(from|join|into|update)[[:space:]]+storage\.objects')        as body_reads_catalog,
       (p.prosrc like '%public.attachment_deletion_candidates()%')                as calls_predicate,
       (p.prosrc like '%classification_agrees_with_predicate%')                   as self_checks,
       (p.prosrc like '%object_path%')                                            as selects_path_column,
       (p.prosrc like '%reference_id%')                                           as selects_reference_id
from pg_proc p
join pg_namespace n on n.oid = p.pronamespace
join pg_language l on l.oid = p.prolang
where n.nspname = 'public' and p.proname = 'attachment_deletion_dry_run_report';
```

Expected: `definer` **true**; `volatility` **`s`** (STABLE); `language` **`sql`**; `search_path_cfg`
**`{search_path=""}`**; `acl` **`{postgres=X/postgres,service_role=X/postgres}`**; `anon_exec` **false**;
`auth_exec` **false**; `svc_exec` **true**; **`body_writes` false** (no DML at all — the words
`rows_deleted` and `deleted_confirmed` appear only as jsonb key names and never as a statement);
**`body_reads_catalog` false**; `calls_predicate` **true**; `self_checks` **true**;
**`selects_path_column` false** and **`selects_reference_id` false** — redaction enforced at the source
level, because a column the body never names cannot reach the output.

### 6i.2 The report on live data, read-only — M2

This is the owner's actual review document, produced against real data. It writes nothing.

```sql
reset role;
select r.report ->> 'scope'                                                     as scope,
       r.report ->> 'writes_performed'                                          as writes_performed,
       (r.report -> 'storage_objects_read')::text                               as storage_objects_read,
       r.report ->> 'registry_total'                                            as registry_total,
       r.report -> 'classification' ->> 'candidate'                             as c_candidate,
       r.report -> 'classification' ->> 'excluded_not_uploaded'                 as c_not_uploaded,
       r.report -> 'classification' ->> 'excluded_unknown_class'                as c_unknown_class,
       r.report -> 'classification' ->> 'excluded_referenced'                   as c_referenced,
       r.report -> 'candidates' ->> 'count'                                     as cand_count,
       r.report -> 'candidates' ->> 'predicate_count'                           as cand_predicate,
       r.report -> 'candidates' ->> 'classification_agrees_with_predicate'      as agrees,
       (r.report -> 'candidates' -> 'by_bucket')::text                          as cand_by_bucket,
       (r.report -> 'candidates' ->> 'distinct_owners')                         as cand_owners,
       (r.report -> 'candidates' ->> 'null_owner')                              as cand_null_owner,
       r.report -> 'candidates' ->> 'total_size_bytes'                          as cand_bytes,
       (r.report -> 'by_lifecycle_state')::text                                 as by_state,
       (r.report -> 'by_object_class')::text                                    as by_class,
       (r.report -> 'references')::text                                         as refs_block,
       r.report -> 'already_marked' ->> 'deletion_eligible'                     as marked_eligible,
       r.report -> 'already_marked' ->> 'deletion_queued'                       as marked_queued,
       r.report -> 'knobs' ->> 'retention_attachment_marking_enabled'            as knob_marking,
       r.report -> 'knobs' ->> 'retention_storage_orphan_cleanup_enabled'        as knob_orphan,
       r.report -> 'knobs' ->> 'retention_storage_reference_model_verified'      as knob_refmodel,
       r.report -> 'if_marking_were_enabled_now' ->> 'rows_transitioned_to_deletion_eligible' as would_mark,
       r.report -> 'if_marking_were_enabled_now' ->> 'rows_deleted'              as would_delete_rows,
       r.report -> 'if_marking_were_enabled_now' ->> 'objects_queued_for_worker' as would_queue,
       r.report -> 'if_marking_were_enabled_now' ->> 'objects_physically_deleted' as would_erase,
       r.report -> 'if_marking_were_enabled_now' ->> 'bytes_erased'              as would_erase_bytes,
       r.report -> 'if_marking_were_enabled_now' ->> 'storage_api_called'        as would_call_api,
       r.report -> 'if_marking_were_enabled_now' ->> 'grace_or_expiry_applied'   as grace_applied,
       r.report -> 'if_marking_were_enabled_now' ->> 'grace_policy_status'       as grace_status,
       r.report -> 'if_marking_were_enabled_now' ->> 'physical_deletion_reason'  as erase_reason,
       r.report -> 'not_visible_to_this_report' ->> 'unregistered_catalog_objects' as blind_orphans,
       r.report -> 'not_visible_to_this_report' ->> 'physical_state_reconciliation' as blind_recon,
       r.report -> 'not_visible_to_this_report' ->> 'storage_objects_catalog'    as blind_catalog,
       (select count(*) from public.attachment_objects o
          where position(o.object_path in r.report::text) > 0)                   as leaked_paths,
       (select count(*) from public.attachment_objects o
          where o.owner_uuid is not null
            and position(o.owner_uuid::text in r.report::text) > 0)               as leaked_owner_uuids,
       (select count(*) from public.attachment_object_references ref
          where position(ref.reference_id in r.report::text) > 0)                 as leaked_reference_ids,
       (r.report::text ~ '[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}') as contains_a_uuid,
       length(r.report::text)                                                    as report_chars
from (select public.attachment_deletion_dry_run_report() as report) r;
```

Expected, from the live distribution read during reconnaissance: `scope` **`registry_only`**;
`writes_performed` **0**; `storage_objects_read` **false**; `registry_total` **23**; classification
`candidate` **0**, `excluded_not_uploaded` **0**, `excluded_unknown_class` **0**, `excluded_referenced`
**23** (all four keys always present, so a zero is visibly a zero); `cand_count` **0**; `cand_predicate`
**0**; **`agrees` true**; `cand_by_bucket` **`{}`** (an empty object, never `null`); `cand_owners` **0**;
`cand_null_owner` **0**; `cand_bytes` **0**; `by_state` **`{"uploaded": 23}`**; `by_class` = avatar **2**,
dsar_export **1**, sticker **20**; `refs_block` = total **23**, distinct_objects **23**;
`marked_eligible` **0**; `marked_queued` **0**; all three knobs **`false`**; `would_mark` **0**;
`would_delete_rows` **0**; `would_queue` **0**; **`would_erase` 0**; `would_erase_bytes` **0**;
`would_call_api` **false**; `grace_applied` **false**; `grace_status`
**`open_adr_0070_decision_not_implemented`**; `erase_reason`
**`no_worker_exists_see_p06_024_and_p06_029`**; `blind_orphans` **`not_counted_see_p06_035`**;
`blind_recon` **`not_consulted_see_p06_034`**; `blind_catalog` **`not_read`**; and the redaction trio
**`leaked_paths` 0**, **`leaked_owner_uuids` 0**, **`leaked_reference_ids` 0**, with
**`contains_a_uuid` false**.

The three `leaked_*` columns are the strongest form of this check: they test the report against **every
real path, owner id and reference id in the registry**, not against a list the probe chose. jsonb orders
its own keys, so compare `by_state`/`by_class`/`refs_block` by value, not by key order.

Read the honest answer this produces: **if marking were enabled today, zero rows would move and zero
bytes would be erased** — the first because every registry object is still referenced, the second
because no worker exists. That is the review the owner needs before opening anything.

### 6i.3 The candidate branch, exercised — M3 (WRITE, self-rolling-back, its own approval)

One unreferenced `uploaded` fixture, so the report has something to describe. Everything happens inside
one `do` block that ends in an intentional `raise`, so the fixture and every observation are discarded.

```sql
do $$
declare
    v_report jsonb;
    v_text   text;
begin
    insert into public.attachment_objects
        (bucket_id, object_path, object_class, owner_uuid, content_type, size_bytes,
         lifecycle_state, uploaded_at, state_changed_at)
    values ('chat-media', 'p06-probe-m/cand.bin', 'message_attachment',
            '33333333-3333-3333-3333-333333333333', 'image/png', 2048,
            'uploaded', now() - interval '5 days', now() - interval '5 days');

    v_report := public.attachment_deletion_dry_run_report();
    v_text   := v_report::text;

    raise exception 'PROBE-M3-ROLLBACK tot=% cand=% nu=% uk=% rf=% pred=% ag=% own=% byt=% bkt=% ers=% gr=% lp=% lo=% rl=%',
        (v_report ->> 'registry_total'),
        (v_report -> 'classification' ->> 'candidate'),
        (v_report -> 'classification' ->> 'excluded_not_uploaded'),
        (v_report -> 'classification' ->> 'excluded_unknown_class'),
        (v_report -> 'classification' ->> 'excluded_referenced'),
        (v_report -> 'candidates' ->> 'predicate_count'),
        (v_report -> 'candidates' ->> 'classification_agrees_with_predicate')::text,
        (v_report -> 'candidates' ->> 'distinct_owners'),
        (v_report -> 'candidates' ->> 'total_size_bytes'),
        (select count(*) from jsonb_object_keys(v_report -> 'candidates' -> 'by_bucket')),
        (v_report -> 'if_marking_were_enabled_now' ->> 'objects_physically_deleted'),
        (v_report -> 'if_marking_were_enabled_now' ->> 'grace_or_expiry_applied')::text,
        (select count(*) from public.attachment_objects o
          where position(o.object_path in v_text) > 0),
        (select count(*) from public.attachment_objects o
          where o.owner_uuid is not null and position(o.owner_uuid::text in v_text) > 0),
        (select count(*) from public.retention_run_log);
end;
$$;
```

Expected in the error text:
`PROBE-M3-ROLLBACK tot=24 cand=1 nu=0 uk=0 rf=23 pred=1 ag=true own=1 byt=2048 bkt=1 ers=0 gr=false lp=0 lo=0 rl=19`.

Read that as the acceptance: with one unreferenced object present, the report says **one candidate**,
in **one bucket**, spanning **one account** and **2048 bytes**, the classification still **agrees** with
the predicate, and — unchanged — **`ers=0`** objects physically deleted and **`gr=false`** grace applied.
**`lp=0 lo=0`** is the redaction holding on a fixture whose path and owner id are known to the probe:
the report describes the candidate without naming it. **`rl=19`** proves the report appended no audit
row. `state_changed_at` is set five days back deliberately, so the report's oldest/newest candidate
timestamps are meaningful rather than two identical `now()` defaults.

### 6i.4 Restoration — M4 (read-only)

Re-run the §6i.0 query with a discriminator column so it is a distinct payload:

```sql
reset role;
select 'M4-restoration'                                                         as step,
       (select count(*) from supabase_migrations.schema_migrations)              as ledger,
       (select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace
         where n.nspname = 'public'
           and p.proname = 'attachment_deletion_dry_run_report')                 as report_fn,
       (select count(*) from public.attachment_objects)                          as registry,
       (select count(*) from public.attachment_deletion_candidates())             as predicate,
       (select count(*) from public.attachment_object_references)                 as refs,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_eligible')                           as eligible,
       (select count(*) from public.retention_run_log)                           as runlog,
       (select value from public.retention_config
          where key = 'retention_attachment_marking_enabled')                     as marking_knob,
       (select count(*) from storage.objects)                                    as catalog,
       (select count(*) from public.storage_deletion_journal)                    as journal,
       (select count(*) from public.messages)                                    as messages,
       (select count(*) from public.attachment_objects
          where object_path like 'p06-probe-m/%')                                as probe_paths;
```

Expected: **BASE-M exactly** — ledger 91, report_fn 1, registry **23**, predicate **0**, refs **23**,
eligible **0**, runlog **19** (probe M appends nothing; L2's kept row is still the newest), knob
`false`, catalog **37**, journal **24**, messages **370**, probe_paths **0**.

### 6i.5 The gap probe M will NOT show, and you should still record

* **The owner's "review" is a SQL result set, not a screen.** There is no admin surface in this
  repository, so satisfying "the owner can review" means the owner can obtain and read a redacted
  document on demand. Building a UI for it is not this box.
* **Nothing would be deleted.** `objects_physically_deleted` is 0 because no worker exists
  (P06-024/P06-029), and `rows_transitioned_to_deletion_eligible` is 0 on live data because all 23
  registry objects are still referenced. A dry run reporting zero is a true answer, not an empty test.
* **No grace or expiry judgement is offered.** Whether a candidate must also be expired is an open
  ADR 0070 decision; the report says so instead of guessing.
* **The 13 unregistered `chat-media` catalog orphans are invisible to it.** They have no registry row,
  so a registry-only report cannot count them; that is P06-035, and the report names the blind spot
  rather than implying full coverage.
* **`physical_state` is not consulted** (P06-034), so the report cannot say whether a candidate's bytes
  are actually still present.
* **Enabling marking is still not this box.** The knob stays `'false'`; opening it remains gated on the
  ADR 0070 grace/expiry decision and the enablement boxes (P06-030/P06-032/P06-056/P06-058).


## 6j. Probe N — the worker erases a byte through the Storage API, and every result is checked (P06-024)

Probe N verifies `20270118121800_attachment_deletion_worker.sql` plus the Edge Function
`delete-queued-attachments`. The box's acceptance is that **service credentials remain server-only and
every result is checked**, and ADR 0070 step 4 adds the constraints that matter here: ambiguous, partial,
unauthorized or failed responses are not success, and a not-found response requires a documented
reconciliation policy rather than an unconditional claim that the intended generation was erased.

So the probe asks four questions:

* **Is it closed?** With the knob at `'false'`, does the worker claim nothing and touch nothing (N2)?
* **Is it contained?** Are the only rows it can reach the two hand-placed fixture rows (N3.4)?
* **Does it check every result?** Does each object get its own outcome, its own status, and does a
  not-found become `missing` rather than a claim of erasure (N3.6–N3.8)?
* **Are the credentials server-only?** Does the response and the log stay free of the key, the secret and
  the paths (N3.6, plus `index_test.ts` which asserts it structurally)?

**N0, N1, N3.1, N3.3, N3.4, N3.8 and N4 are read-only. N2 calls a write-capable function in its closed
state. N3.2 inserts two fixture rows, N3.5 opens the worker knob, N3.6 erases one byte, N3.7 closes the
knob again.** Each of those needs its own explicit approval, and **N3.6 is the only step in this entire
audit that has ever deleted a physical object.** It deletes `p06-probe-n/throwaway-a.bin`, a file the
owner uploads for exactly this purpose — no real user data is in scope, and the marking knob
(`retention_attachment_marking_enabled`) is **never** opened, because it is gated on the ADR 0070
grace/expiry decision. The fixtures are placed in `deletion_eligible` by hand precisely so that marking
does not have to be.

Two numbers are the deliverable of this probe and nobody knows them yet: **the status the Storage API
returns for deleting an object that exists, and the status it returns for deleting one that does not.**
Everything else in P06-024 was written without them, deliberately, so that a wrong guess is safe: only an
explicit 2xx is ever recorded as `confirmed`.

> **Read this before N3.6.** If the never-uploaded fixture B comes back with a **2xx**, that is a
> **finding, not a pass**: it would mean the Storage API reports success for an absent object, so a 2xx
> does *not* prove the intended generation was erased — exactly the unconditional claim ADR 0070 step 4
> forbids. In that case the classifier in `delete-queued-attachments/index.ts` must change before the
> worker is ever enabled, and the box stays open. Record the number either way.

### 6j.0 Preconditions (read-only) — N0

```sql
reset role;
select (select count(*) from supabase_migrations.schema_migrations)             as ledger,
       (select version from supabase_migrations.schema_migrations
          order by version desc limit 1)                                        as head,
       (select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace
         where n.nspname = 'public'
           and p.proname in ('claim_queued_attachment_deletions',
                             'record_attachment_deletion_outcome',
                             'dispatch_attachment_deletion_worker'))            as worker_fns,
       (select count(*) from public.attachment_objects)                          as registry,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_eligible')                           as eligible,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_queued')                             as queued,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'deleted_confirmed')                           as confirmed,
       (select count(*) from public.attachment_objects
          where object_generation is not null)                                   as generation_set,
       (select count(*) from public.attachment_objects
          where physical_state <> 'unknown')                                     as physical_known,
       (select count(*) from public.attachment_object_references)                 as refs,
       (select count(*) from public.attachment_deletion_candidates())             as predicate,
       (select count(*) from public.retention_run_log)                           as runlog,
       (select string_agg(key || '=' || value, ', ' order by key)
          from public.retention_config)                                          as retention_cfg,
       (select count(*) from storage.objects)                                    as catalog,
       (select count(*) from storage.objects where version is not null)           as catalog_versioned,
       (select string_agg(distinct coalesce(versioning_status, 'NULL'), ',')
          from storage.buckets)                                                  as bucket_versioning,
       (select count(*) from public.storage_deletion_journal)                    as journal,
       (select count(*) from public.storage_deletion_journal
          where physical_state = 'unknown')                                      as journal_unknown,
       (select count(*) from public.messages)                                    as messages,
       (select count(*) from public.message_tombstones)                          as tombstones,
       (select count(*) from public.attachment_objects
          where object_path like 'p06-probe-n/%')                                as probe_paths;
```

Expected **BASE-N**: ledger **92** head `20270118121800`; `worker_fns` **3**; registry **23**; eligible
**0**; queued **0**; confirmed **0**; `generation_set` **0**; `physical_known` **0**; refs **23**;
predicate **0**; runlog **20**; `retention_cfg` = **five** keys — `retention_attachment_marking_enabled=false`,
`retention_attachment_worker_enabled=false`, `retention_storage_orphan_cleanup_enabled=false`,
`retention_storage_reference_model_verified=false`, `retention_tombstone_ttl_days=<n>`; catalog **37**;
`catalog_versioned` **37**; `bucket_versioning` **`DISABLED`**; journal **24**; `journal_unknown` **24**;
messages **370**; tombstones **0**; `probe_paths` **0**.

If `worker_fns` is 0, §2h was not applied — stop and report. If `probe_paths` is not 0, a previous probe N
left fixtures behind — stop and report before adding more.

**`runlog` is a moving baseline and this was measured, not assumed.** BASE-N was first written expecting
**19**, from the count probes L and M had both observed. The read-only verification after §2h found **20**:
the extra row is `started_at = 2026-11-11 03:00:00.022539+00`, `status = 'completed'`, `error_message`
null, and **every counter zero** — `tombstones_deleted`, `hidden_deleted`, `storage_orphans_deleted`,
`attachments_marked_eligible`, `attachments_marking_examined`, `attachments_marking_skipped`,
`attachments_queued_for_worker`, `attachments_physically_deleted`, `attachments_deletion_failed` all `0`
with `attachments_marking_enabled = false`. That is the **daily 03:00 UTC pg_cron `retention_run()`**,
which fired between the two reads. So:

* `20270118121800` appended nothing — the deploy changed no data beyond the knob row (`retention_config`
  4 → 5), and every other BASE-N value matched the pre-deploy read exactly.
* The row is itself **evidence for P06-033**: a scheduled run with the marking knob closed recorded
  `marked_eligible 0` and `physically_deleted 0` rather than claiming work it did not do.
* **If probe N spans 03:00 UTC, N4 legitimately shows `runlog` one higher than N0.** That row is the cron
  job's, never the worker's — the worker writes no run-log row at all. Distinguish it by `started_at`
  (`03:00:00.0xx`) and by all counters being zero, and record it rather than treating it as residue.
* Read `runlog` from **N0 as you actually ran it**, not from the number printed here.

`catalog_versioned` **37** with `bucket_versioning` **`DISABLED`** is the measurement that settles ADR
0070's "verify the deployed Storage API representation" item: a per-object generation token does exist
(`storage.objects.version`, text, 36 characters, UUID-shaped, distinct on every row) even though no bucket
is versioned. It is still not *used* here, because the registry's `object_generation` column is unfilled
and the journal's 24 rows all have `object_version` NULL — so the token is not universal and no format is
assumed. Filling that column is P06-034.

### 6j.1 The definitions, read-only — N1

```sql
reset role;
select p.proname                                                                as fn,
       p.prosecdef                                                              as definer,
       l.lanname                                                                as language,
       p.proconfig                                                              as search_path_cfg,
       p.proacl::text                                                           as acl,
       has_function_privilege('anon', p.oid, 'execute')                         as anon_exec,
       has_function_privilege('authenticated', p.oid, 'execute')                as auth_exec,
       has_function_privilege('service_role', p.oid, 'execute')                 as svc_exec,
       (p.prosrc ~* '(from|join|into|update)[[:space:]]+storage\.objects')       as reads_catalog,
       (p.prosrc ~* '(delete[[:space:]]+from|insert[[:space:]]+into|update)[[:space:]]+storage\.objects') as writes_catalog,
       (p.prosrc ~* 'delete[[:space:]]+from[[:space:]]+public\.attachment_objects') as deletes_registry,
       (p.prosrc like '%retention_attachment_worker_enabled%')                   as reads_knob,
       (p.prosrc like '%net.http_post%')                                         as uses_pg_net,
       (p.prosrc like '%vault.decrypted_secrets%')                               as reads_vault,
       (p.prosrc ~* 'raise[[:space:]]+exception')                                as raises
from pg_proc p
join pg_namespace n on n.oid = p.pronamespace
join pg_language l on l.oid = p.prolang
where n.nspname = 'public'
  and p.proname in ('claim_queued_attachment_deletions',
                    'record_attachment_deletion_outcome',
                    'dispatch_attachment_deletion_worker')
order by p.proname;
```

Expected, **all three rows**: `definer` **true**; `language` **`plpgsql`**; `search_path_cfg`
**`{search_path=""}`**; `acl` **`{postgres=X/postgres,service_role=X/postgres}`**; `anon_exec` **false**;
`auth_exec` **false**; `svc_exec` **true**; and the three that carry ADR 0070 step 4 —
**`reads_catalog` false**, **`writes_catalog` false** and **`deletes_registry` false** for every one of
them, because the worker path must never touch `storage.objects` in SQL, not even to read it, and because
erasure is a state transition and never a row removal.

Both catalog tests are **statement-shaped** on purpose. A bare `prosrc ~* 'storage\.objects'` would report
**true** for `claim_queued_attachment_deletions` and be a **false positive**: `prosrc` keeps comments, and
this body mentions the table in a comment ("no storage.objects read or write") *and* inside the
`generation_reason` string literal it returns. Matching on `from|join|into|update` immediately followed by
the table name tests what step 4 actually forbids — a statement — and is the same shape probe M used for
`body_reads_catalog`. If either catalog column comes back **true**, that is a real failure: it would mean
the worker reaches the platform-owned table in SQL, which is the exact defect the journal exists to
contain.

Per function: `claim_queued_attachment_deletions` → `reads_knob` **true**, `uses_pg_net` **false**,
`reads_vault` **false**, `raises` **true** (the batch-limit guard).
`record_attachment_deletion_outcome` → `reads_knob` **false** (it records what the worker observed; it
does not re-litigate enablement), `uses_pg_net` **false**, `reads_vault` **false**, `raises` **true**
(the outcome-vocabulary guard, which is what makes an unrecognised Storage response unrecordable as
success). `dispatch_attachment_deletion_worker` → `reads_knob` **false**, `uses_pg_net` **true**,
`reads_vault` **true**, `raises` **false** (a missing secret is a `raise warning` and a `false` result,
never an exception).

Unlike P06-031's owner-facing report, the claim function **does** return real bucket and path values —
its only consumer is the server-only worker, which cannot delete anything else. That is why EXECUTE is
revoked from every client role, and why the Edge Function never echoes a path into its response or a log
(asserted in `index_test.ts`, checked by hand in N3.6).

### 6j.2 The closed knob, exercised — N2 (WRITE-CAPABLE function, its own approval)

`claim_queued_attachment_deletions` contains an `UPDATE`, so it is not a read-only function. It is called
here in the one state in which it must write nothing, and N2.2 proves that by re-reading the counts. If any
count differs from BASE-N, **stop**: the knob is not fail-closed and the box fails.

```sql
reset role;
select public.claim_queued_attachment_deletions(1) as claim_with_knob_closed;
```

Expected: `worker_enabled` **false**; `batch_limit` **1**; `examined` **0**; `claimed` **0**; `claims`
**`[]`**; `skipped_referenced`/`skipped_state_changed`/`skipped_unknown_class`/`skipped_missing` all **0**;
`storage_objects_written` **0**; `storage_api_called` **false**; `rows_deleted` **0**; `reason`
**`knob_closed`**. Note what is *absent*: no `generation_verified` key at all, because the function
returns before reaching that branch.

Then, as a **separate statement** (the connection is READ COMMITTED, so post-call counts must not be read
in the same statement as the call):

```sql
reset role;
select (select count(*) from public.attachment_objects)                          as registry,
       (select count(*) from public.attachment_objects
          where lifecycle_state <> 'uploaded')                                   as not_uploaded,
       (select count(*) from public.attachment_objects
          where physical_state <> 'unknown')                                     as physical_known,
       (select count(*) from public.retention_run_log)                           as runlog,
       (select count(*) from public.storage_deletion_journal)                    as journal,
       (select count(*) from storage.objects)                                    as catalog;
```

Expected: registry **23**, `not_uploaded` **0**, `physical_known` **0**, runlog **20**, journal **24**,
catalog **37** — every value identical to BASE-N. A closed knob moved nothing.

### 6j.3 The fixture — N3 (the only byte-erasing step in this audit; its own approval)

#### 6j.3.1 Upload the throwaway object (owner, no SQL)

`chat-media` is private, limited to 50 MiB and allows `application/*`, so an `application/octet-stream`
`.bin` file is accepted. Create a tiny file and upload it with the same call `export-user-data` uses:

```bash
printf 'P06-024 probe N throwaway fixture, safe to delete' > /tmp/throwaway-a.bin
ls -l /tmp/throwaway-a.bin
export SUPABASE_SERVICE_ROLE_KEY='<paste the service_role key once; never into chat>'
curl -sS -X POST "https://wflcfgmqwymgqnuuxwqc.supabase.co/storage/v1/object/chat-media/p06-probe-n/throwaway-a.bin" \
  -H "apikey: $SUPABASE_SERVICE_ROLE_KEY" \
  -H "Authorization: Bearer $SUPABASE_SERVICE_ROLE_KEY" \
  -H "Content-Type: application/octet-stream" \
  -H "x-upsert: true" \
  --data-binary @/tmp/throwaway-a.bin
unset SUPABASE_SERVICE_ROLE_KEY
```

Expected: the file size (**49 bytes** — measure it, do not trust a remembered round number: this expectation was
first written as 48 and was wrong, caught only because `wc -c` was run before the owner was asked to upload),
then a JSON body naming the key. The alternative is the dashboard
(Storage → `chat-media` → new folder `p06-probe-n` → upload), which keeps the key off the shell entirely.

Fixture **B** is never uploaded. That is the point: B is the not-found case.

#### 6j.3.2 Verify the upload landed (read-only)

```sql
reset role;
select count(*)                                                     as fixture_in_catalog,
       count(*) filter (where version is not null)                   as with_version,
       max(length(version))                                          as version_len
from storage.objects
where bucket_id = 'chat-media' and name = 'p06-probe-n/throwaway-a.bin';
```

Expected: `fixture_in_catalog` **1**, `with_version` **1**, `version_len` **36**. If it is 0, the upload
failed — stop, because N3.6 would then observe two not-founds and no success.

#### 6j.3.3 Insert the two fixture registry rows (WRITE, its own approval)

Both are placed directly in `deletion_eligible` — the state P06-023's marking would produce — so that the
marking knob never has to be opened. The ids and the owner uuid are fixed probe values, not real users:

```sql
reset role;
insert into public.attachment_objects
    (id, bucket_id, object_path, object_generation, object_class, owner_uuid,
     content_type, size_bytes, lifecycle_state, created_at, uploaded_at, state_changed_at)
values
    ('06024000-0000-4000-8000-000000000001', 'chat-media', 'p06-probe-n/throwaway-a.bin', null,
     'message_attachment', '06024000-0000-4000-8000-0000000000ff',
     'application/octet-stream', 49, 'deletion_eligible', now(), now(), now()),
    ('06024000-0000-4000-8000-000000000002', 'chat-media', 'p06-probe-n/never-uploaded-b.bin', null,
     'message_attachment', '06024000-0000-4000-8000-0000000000ff',
     'application/octet-stream', 49, 'deletion_eligible', now(), now(), now())
on conflict (bucket_id, object_path) do nothing;
```

Expected: `INSERT 0 2`. `size_bytes` is recorded from the fixture file, not read from Storage, so it is
not evidence about Storage — but it must **match the file the owner actually uploaded**, because §6j.3.8 reads the
journal row the catalog trigger writes from the real object's metadata, and a mismatch there looks exactly like a
defect in the middle of the probe. Run `wc -c /tmp/throwaway-a.bin` and use that number if it is not 49. `object_generation` is deliberately **null**: the worker must not be given a
guessed format, and observing what it does without one is part of the probe.

Then confirm the state, as a separate statement:

```sql
reset role;
select lifecycle_state, count(*) as rows
from public.attachment_objects
where object_path like 'p06-probe-n/%'
group by lifecycle_state
order by lifecycle_state;
```

Expected: exactly one row — `deletion_eligible`, **2**.

#### 6j.3.4 The blast radius, measured before enabling anything (read-only)

This is the containment proof. The worker claims *every* `deletion_eligible` row it can see, so before the
knob is opened the set of claimable rows must be exactly the two fixtures:

```sql
reset role;
select (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_eligible')                           as claimable,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_eligible'
            and object_path like 'p06-probe-n/%')                                as claimable_fixtures,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_eligible'
            and object_path not like 'p06-probe-n/%')                             as claimable_real,
       (select count(*) from public.attachment_object_references r
          join public.attachment_objects o on o.id = r.object_id
          where o.lifecycle_state = 'deletion_eligible')                          as claimable_referenced,
       (select value from public.retention_config
          where key = 'retention_attachment_marking_enabled')                     as marking_knob,
       (select value from public.retention_config
          where key = 'retention_attachment_worker_enabled')                      as worker_knob;
```

Expected: `claimable` **2**; `claimable_fixtures` **2**; **`claimable_real` 0**; `claimable_referenced`
**0**; `marking_knob` **`false`**; `worker_knob` **`false`**.

**If `claimable_real` is anything other than 0, do not continue.** Report it: it would mean a real object
is one knob-flip away from erasure, which is precisely what this probe exists to rule out.

#### 6j.3.5 Open ONLY the worker knob (WRITE — enablement, its own approval)

**Pre-flight, read-only: prove nothing can call the worker on its own.** Opening the knob is only safe
because no scheduler and no other function reaches the worker. Do not take that from the migration's header
comment — read it from production, since a comment describes an intention and `pg_proc` describes what is
deployed:

```sql
reset role;
select (select string_agg(jobname || ' | ' || schedule || ' | ' || command, ' ;; ' order by jobname)
          from cron.job)                                                        as cron_jobs,
       (select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace
          where n.nspname = 'public'
            and p.proname <> 'dispatch_attachment_deletion_worker'
            and p.prosrc like '%dispatch_attachment_deletion_worker%')          as callers_of_dispatch,
       (select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace
          where n.nspname = 'public'
            and p.proname <> 'claim_queued_attachment_deletions'
            and p.prosrc like '%claim_queued_attachment_deletions%')            as callers_of_claim,
       (select prosrc like '%retention_attachment_worker_enabled%'
          from pg_proc p join pg_namespace n on n.oid = p.pronamespace
          where n.nspname = 'public' and p.proname = 'retention_run')           as retention_run_reads_worker_knob;
```

Expected: `callers_of_dispatch` **0**, `callers_of_claim` **0**, `retention_run_reads_worker_knob`
**false**, and `cron_jobs` containing no job whose command names the worker or `claim_queued_attachment_
deletions`. Observed live on 2026-11-11, before the knob was opened: exactly three jobs —
`metochat-reconcile-user-presence` (`* * * * *`), `purge_revoked_device_sessions` (`30 4 * * *`) and
`retention-daily` (`0 3 * * *` → `SELECT public.retention_run();`) — with **0** callers of each worker
function and `retention_run()` not even reading the worker knob.

**If `callers_of_dispatch` or `callers_of_claim` is not 0, stop and report before opening anything.** It
would mean an open knob could erase autonomously, and the window between N3.5 and N3.6 would no longer be
inert. With all three at zero, that window is provably safe: the only way the worker runs is an explicit
HTTP call to the Edge Function, which is why N3.6 is the owner's to make.

```sql
reset role;
update public.retention_config
   set value = 'true', updated_at = now(), updated_by = null
 where key = 'retention_attachment_worker_enabled'
   and value = 'false';
```

Expected: `UPDATE 1`. The `and value = 'false'` guard makes a repeat run write zero rows instead of
silently re-enabling. `retention_attachment_marking_enabled` is **not** touched — no real object can
become claimable while it stays closed.

`updated_by` is **`null`**, not `current_role`: the column is `uuid references public.profiles(id)` (it
records which *user* changed the setting), so a role name is a type error — `42804 column "updated_by" is
of type uuid but expression is of type name`, caught in rehearsal — and an invented uuid would violate the
foreign key. Every knob migration in this repository writes `null` for the same reason. The change is
still attributable: it happens in the owner's own SQL session, and `updated_at` records when.

#### 6j.3.6 Invoke the worker once (the erasure; its own approval)

One invocation claims both fixtures and issues both DELETEs, so both semantics are observed together. The
secret stays in the file created in §2h.2 and appears in this shell's process list only; it is never
written into the repository and never pasted into chat.

```bash
curl -sS -X POST "https://wflcfgmqwymgqnuuxwqc.supabase.co/functions/v1/delete-queued-attachments" \
  -H "Content-Type: application/json" \
  -H "x-metochat-attachment-deletion-secret: $(cat /tmp/adw-secret.txt)" \
  -d '{"max_objects": 5}'
```

Expected response — the **shape** is pre-registered, the two statuses are **not**, because nobody has ever
observed them:

| Key | Expected |
| --- | --- |
| `worker_enabled` | `true` |
| `claimed`, `processed` | `2`, `2` — equal, so nothing claimed was dropped |
| `confirmed` + `missing` + `failed` | must sum to `2` |
| `outcomes_not_recorded` | `0` |
| `objects` | two entries, each with `object_id`, `bucket_id`, `outcome`, `http_status`, `recorded: true` |
| `storage_api_called` | `true` |
| `storage_objects_written`, `registry_rows_deleted` | `0`, `0` |
| `generation_verified` | `false` |
| `outcome_semantics_observed` | `false` — the code does not yet claim to know the real statuses |
| any object path, the service key or the secret | **absent** from the body |

**Record these two numbers verbatim — they are the deliverable:**

| Fixture | What it is | `http_status` | `outcome` |
| --- | --- | --- | --- |
| A `…0001` | uploaded, exists in Storage | **200** | **`confirmed`** |
| B `…0002` | never uploaded, absent | **400** | **`missing`** |

**OBSERVED live 2026-11-11, verbatim. These two numbers are the deliverable of the whole box:**

```json
{"worker_enabled":true,"batch_limit":5,"examined":2,"claimed":2,"processed":2,"confirmed":1,"missing":1,"failed":0,"outcomes_not_recorded":0,"objects":[{"object_id":"06024000-0000-4000-8000-000000000001","bucket_id":"chat-media","outcome":"confirmed","http_status":200,"recorded":true},{"object_id":"06024000-0000-4000-8000-000000000002","bucket_id":"chat-media","outcome":"missing","http_status":400,"recorded":true}],"storage_api_called":true,"storage_objects_written":0,"registry_rows_deleted":0,"generation_verified":false,"generation_reason":"object_generation is unfilled on every registry row, so nothing was matched; populating it is P06-034","outcome_semantics_observed":false,"outcome_semantics_note":"the live Storage API status for success and for not-found has not been observed yet; only an explicit 2xx is treated as confirmed, so a wrong guess records 'not erased'"}
```

A → **200 / `confirmed`**. B → **400 / `missing`**, so the 400-with-a-body-naming-the-object branch of
`classifyDeletionOutcome` fired in production for the first time and B was **not** promoted to
`deleted_confirmed`. **B did not return a 2xx, so the pre-registered FINDING condition did not trigger.**
Every pre-registered shape key matched: `worker_enabled` true, `batch_limit` 5, `examined` 2,
`claimed` **2** = `processed` **2** (nothing claimed was dropped), `confirmed` 1 + `missing` 1 + `failed` 0
= **2**, `outcomes_not_recorded` **0**, both objects `recorded: true`, `storage_api_called` true,
`storage_objects_written` **0**, `registry_rows_deleted` **0**, `generation_verified` **false** with its
reason naming P06-034, `outcome_semantics_observed` **false**. **No object path, no service key and no
secret appear anywhere in the body** — only `object_id` and `bucket_id`, which is exactly what the privacy
assertion permits.

**One honesty defect in the emitted text, recorded as a finding and deliberately NOT fixed mid-probe.**
`outcome_semantics_note` states that the live statuses "has not been observed yet". That was true when the
string was written and is false now: this very call observed both. The classifier's *behaviour* is correct
and now empirically validated, so nothing functional is wrong, but the function tells its caller something
untrue. Fixing it means editing `index.ts`, adding a test and redeploying — which would make the deployed
bundle differ from the code this probe just verified — so it is left as follow-up for the owner's decision
rather than smuggled into the closure.

> **SUPERSEDED 2026-11-11 by P06-059 (AUDIT-115) — this section is history and is left as written.**
> `index.ts` no longer says the statuses are unobserved. It now returns `outcome_semantics_observed: true`,
> `outcome_semantics_observed_status_codes: [200, 400]`, and `outcome_semantics_unobserved_branches` naming
> **404**, **401/403**, **5xx** and network failure individually, with a note that says only an explicit 2xx
> is treated as confirmed. The table above (`outcome_semantics_observed: false`) and the two later
> references to the "not been observed yet" sentence at ~5615 and in the handoff describe what N3.6 saw on
> that date, not what production emits now. The change is an Edge Function edit only — no worker behaviour
> moved — and it is **not deployed**: until the function is redeployed, the false sentence is still what
> callers receive, which is why P06-059 stays open.

**The dashboard log line is OWNER-CONFIRMED, not agent-verified.** The owner reports exactly the one
expected sentence, `attachment deletion worker: claimed 2, confirmed 1, missing 1, failed 0`, with no path,
key or secret in it. That is recorded as testimony and labelled as such, because neither the connector nor
the sandbox has any route to Edge Function logs — `list_edge_functions` and `get_edge_function` expose
status, version, `verify_jwt`, entrypoint and a bundle digest, never log output. The response body's privacy
above **was** verified directly from the body; the log half rests on the owner's reading. Anyone able to read
those logs should replace this sentence with the verbatim line.

Predicted, as hypotheses with a safe failure direction: A → `200`/`confirmed`; B → `404`/`missing`, or a
`400` whose body names the object → also `missing`. Anything else for B (`failed`) is acceptable and
simply means the classifier needs the real status added. **A 2xx for B is a finding** (see the warning
above N0): it would mean success does not imply erasure.

Also check the function's log line in the dashboard (Project → Edge Functions → `delete-queued-attachments`
→ Logs). Expected: exactly one line,
`attachment deletion worker: claimed 2, confirmed N, missing N, failed N`, and **no** path, key or secret
anywhere in the log. If a refusal happened, a fixed sentence appears instead:
`Refusing a claim that cannot be addressed as exactly one Storage object`.

#### 6j.3.7 Close the knob again immediately (WRITE, same approval as N3.5)

```sql
reset role;
update public.retention_config
   set value = 'false', updated_at = now(), updated_by = null
 where key = 'retention_attachment_worker_enabled'
   and value = 'true';
```

Expected: `UPDATE 1`. Then confirm every key reads back closed, as a separate statement:

```sql
reset role;
select string_agg(key || '=' || value, ', ' order by key) as retention_cfg
from public.retention_config;
```

Expected: five keys, with **both** `retention_attachment_marking_enabled=false` **and**
`retention_attachment_worker_enabled=false`.

#### 6j.3.8 What the worker wrote, per object (read-only)

```sql
reset role;
select lifecycle_state,
       physical_state,
       (deletion_confirmed_at is not null) as has_confirmed_at,
       (physical_checked_at  is not null) as has_checked_at,
       count(*)                            as rows
from public.attachment_objects
where object_path like 'p06-probe-n/%'
group by 1, 2, 3, 4
order by 1, 2;
```

Expected: **two** rows —

| `lifecycle_state` | `physical_state` | `has_confirmed_at` | `has_checked_at` | `rows` |
| --- | --- | --- | --- | --- |
| `deleted_confirmed` | `confirmed` | `true` | `true` | 1 |
| `deletion_queued` | `missing` | `false` | `true` | 1 |

The second row is the important one and it is the ADR 0070 open decision made visible: the not-found
object's **physical** truth was recorded (`missing`, with a timestamp) while its **lifecycle** was left
alone, because whether an absent object counts as erased is the permanent-failure decision that 120800
deliberately refused to make by default. No cross-column constraint was added, and this probe must not
become the place one is invented. If B was recorded `failed` instead of `missing`, that is the same
property holding with a different status — record it, do not "fix" it.

Also confirm the fixture object is really gone from the catalog and that A's erase reached the journal:

```sql
reset role;
select (select count(*) from storage.objects
          where bucket_id = 'chat-media' and name like 'p06-probe-n/%')           as fixture_in_catalog,
       (select count(*) from public.storage_deletion_journal
          where bucket_id = 'chat-media' and object_name like 'p06-probe-n/%')     as fixture_in_journal,
       (select string_agg(distinct deleted_by_role, ',')
          from public.storage_deletion_journal
          where bucket_id = 'chat-media' and object_name like 'p06-probe-n/%')     as deleted_by_role,
       (select string_agg(distinct physical_state, ',')
          from public.storage_deletion_journal
          where bucket_id = 'chat-media' and object_name like 'p06-probe-n/%')     as journal_state;
```

Expected: `fixture_in_catalog` **0** — the physical object and its catalog row are both gone, which is the
whole difference between this worker and a SQL `DELETE`; `fixture_in_journal` **1** (fixture A only; B was
never in the catalog, so it cannot appear in a catalog-delete journal); `journal_state` **`unknown`**;
`deleted_by_role` **unobserved — record whatever it says.** All 24 pre-existing journal rows were written
by role `postgres` from manual SQL deletes, so this is the first time the `journal_objects_delete` trigger
fires on a **Storage-API-initiated** delete, and the role it names is new information.
**OBSERVED: `supabase_storage_admin`** — the Storage API's own role, distinct from the `postgres` of every
manual SQL delete. That is a useful result beyond the probe: the journal can now tell an API erasure from a
hand-run `DELETE` by role alone, which no column could do before. Both pre-registered hypotheses held —
`fixture_in_journal` **1** (the trigger did fire, so the journal does not silently miss this worker's
erasures) and `journal_state` **`unknown`** (still unreconciled, which is P06-034). If
`fixture_in_journal` is **0**, that is a finding too: the trigger does not fire for Storage API deletes,
which would mean the journal silently misses every erasure this worker performs.

### 6j.4 Restoration — N4 (read-only)

Re-run §6j.0 verbatim. Expected **BASE-N2**, i.e. BASE-N with exactly these deltas and no others:

| Column | BASE-N | BASE-N2 | Why |
| --- | --- | --- | --- |
| `registry` | 23 | **25** | the two fixture rows stay: registry rows are never deleted by design, and they are the evidence |
| `eligible` | 0 | **0** | both fixtures were claimed |
| `queued` | 0 | **1** | fixture B, `missing`, lifecycle deliberately untouched |
| `confirmed` | 0 | **1** | fixture A |
| `generation_set` | 0 | **0** | the worker never fills `object_generation` |
| `physical_known` | 0 | **2** | `confirmed` and `missing` |
| `refs`, `predicate` | 23, 0 | **23, 0** | no reference was touched, and no real object became a candidate |
| `runlog` | 20 | **20** | **the worker writes no audit row** — a recorded gap, see §6j.5. If the probe spans 03:00 UTC the daily pg_cron run adds one row and this legitimately reads **21**; that row is the cron job's, not the worker's, and is identifiable by `started_at` = `03:00:00.0xx` with every counter zero |
| `retention_cfg` | five keys, both closed | **five keys, both closed** | N3.7 restored the knob |
| `catalog` | 37 | **38 → 37** | +1 from the N3.1 upload, −1 from the N3.6 erase |
| `catalog_versioned` | 37 | **37** | every surviving row still has a version |
| `journal`, `journal_unknown` | 24, 24 | **25, 25** | the trigger recorded fixture A's erasure, still unreconciled |
| `messages`, `tombstones` | 370, 0 | **370, 0** | untouched |
| `probe_paths` | 0 | **2** | the two fixtures |

Any other difference is a failure of containment, not of the worker: report it and stop.

### 6j.5 The gaps probe N will NOT show, and you should still record

* **The unauthorized branch was never observed.** A 401/403 cannot be produced without deliberately
  breaking the deployment's key, so that case is covered only by `index_test.ts`. It is the one arm of
  ADR 0070 step 4's "ambiguous, partial, unauthorized or failed" list with no production evidence.
* **No audit trail of erasure.** The worker writes nothing to `retention_run_log` (`runlog` stays 20), so
  "what did we erase, and when?" is answerable only from the registry's `physical_checked_at` and the
  function's own logs, which are not durable. Per-object results in the run log are P06-025/P06-027.
  **Read the counter names, because they will mislead otherwise:** after N3.6 erases a byte, the log's
  `attachments_physically_deleted` stays **0** and `attachments_queued_for_worker` stays **0**, since
  those columns are written by `retention_run()` and nothing by this worker. The 03:00 UTC cron row
  observed after §2h is the proof in advance — all counters zero, `marking_enabled` false — and the next
  such row after probe N will also read `attachments_physically_deleted = 0` **even though one object was
  really erased**. That zero means "the scheduled retention run erased nothing", not "nothing was ever
  erased". The only durable record of N3.6's erasure is the registry row's
  `physical_state = 'confirmed'` + `deletion_confirmed_at`, and the journal row the catalog trigger adds.
* **No retry, no backoff, no lease expiry, no dead-letter.** Had the invocation died between the claim and
  the DELETE, both fixtures would sit in `deletion_queued` forever with nothing to reclaim them — stuck but
  safe. That is P06-027, and probe N does not test it.
  **And the schema has nowhere to put a lease.** `attachment_objects` has **19 columns** and no queue
  timestamp: a query that assumed `deletion_queued_at` was answered with `42703 column
  "o.deletion_queued_at" does not exist`. The queue is represented only by
  `lifecycle_state = 'deletion_queued'` together with `state_changed_at`, which any later transition
  overwrites — so not even a manual reclaim query could tell how long a row has been sitting there. P06-027
  therefore needs a **new column** (a claimed-at or lease-expires-at), not merely new logic; the existing
  `reservation_expires_at` is for the `reserved` state and carries a CHECK tying it to that state, so it
  cannot be borrowed.
* **Fixture B stays unreconciled.** `physical_state = 'missing'` with `lifecycle_state = 'deletion_queued'`
  is a permanent state until the ADR 0070 permanent-failure decision is made (P06-034).
* **The journal's 24 pre-existing rows are untouched**, by the owner's `registry_only` scope decision.
  They stay `physical_state = 'unknown'` and this worker will never drain them.
* **Generation matching was not exercised.** `object_generation` is still NULL on every row, so
  `generation_verified: false` is not a passing result — it is an honest absence.
* **One bucket, one invocation, two objects, strictly sequential.** No concurrency, no lease contention,
  and `avatars`/`link-previews`/`sticker-library` were never exercised.
* **The 19 catalog rows with no registry row remain invisible** to this worker and to P06-031's report
  (P06-035), and the marking→claim→delete chain has never run end to end, because marking is closed and
  the fixtures were placed by hand.
* **The response emits a sentence that is now false — boxed as P06-059, deliberately not fixed here.**
  *(superseded by P06-059, AUDIT-115 — kept as history; see the note above)*
  `outcome_semantics_note` says the live Storage API statuses have "not been observed yet", and N3.6 observed
  both: **200** for success, **400** with a body naming the object for not-found. The classifier's behaviour
  is correct and now empirically validated, so nothing functional is wrong, but production tells its caller
  something untrue. Correcting it means editing `index.ts`, adding a test and redeploying, which would make
  the deployed bundle differ from the code probe N had just verified — so it was left as separate reviewed
  work rather than smuggled into a closure commit. **Any fix must record precisely that only 200 and 400 were
  seen**: the 404, 401/403, 5xx and network-failure branches remain unobserved against the live API, so no
  flip of `outcome_semantics_observed` may imply the whole classification table is validated.
* **A passed probe N does not mean erasure works in production.** It means one throwaway byte was erased
  through the Storage API with its result checked and recorded. `attachments_physically_deleted` in the
  retention run log is still 0 for real data, and INC-002/SR-21 remain unmet until marking opens.

## 7. Cleanup (single project — destructive, and it needs its own approval)

> **Every statement in §7 and §7a is a DELETE.** The owner's 2026-11-10 decision to have the agent run the
> probes does **not** cover them: the standing rule is a separate explicit approval for each deletion, with
> the exact target, affected rows and consequences stated first, and expendable data is not blanket
> authorization. So the agent presents this section as a plan and waits. What makes it low-risk by
> construction: every pattern matches a probe marker (`p06-probe`, `p06-probe-e`, `p06-probe-f`,
> `p06-probe-fake-ciphertext`, `p06-probe-f-pack`, `p06-probe-f-export`), the two profiles probe F touched had
> a NULL `avatar_url` and are restored to NULL, and the marker-less sticker paths are matched through their
> holder rows. What it touches beyond probe rows: `storage.objects` deletes (the catalog rows the probes
> created, inside the `storage.allow_delete_query` transaction) and, if §5.1 option B was used, two auth
> users.

```sql
drop table if exists public.p06_probe;
drop function if exists public.p06_probe_guard();

-- attachment_objects has NO delete grant for any role by design, so this only works as the dashboard's
-- postgres role (the table owner). That asymmetry is intentional and worth recording: no application role
-- can clean the registry.
-- Probe E's paths are '<conversation>/<user>/p06-probe-e<n>/group-photo.jpg', so the second pattern is
-- needed alongside the probe C/D prefix. References go first: the foreign key into attachment_objects is
-- `on delete restrict` (20270118120600).
delete from public.attachment_object_references
 where object_id in (select id from public.attachment_objects
                      where object_path like 'p06-probe/%' or object_path like '%p06-probe-e%');
delete from public.attachment_objects
 where object_path like 'p06-probe/%' or object_path like '%p06-probe-e%';
delete from public.message_attachments where storage_path like 'p06-probe/%';
delete from public.messages where ciphertext = 'p06-probe-fake-ciphertext';
delete from public.conversations where direct_key is not null and kind = 'direct'
  and created_by in (select id from public.profiles where id in (
      select id from auth.users where email like 'p06-probe-%@metochat.invalid'));
delete from public.conversations where kind = 'group' and title like 'p06-probe-e%';

-- CORRECTION (2026-11-10, dry run): the statement above matches **0 rows**, because §5.1 option B was never
-- used — there are 0 auth users matching 'p06-probe-%@metochat.invalid', and probe C created its conversation
-- between two EXISTING profiles. Without this delete that conversation survives cleanup. Re-read the id before
-- running; on 2026-11-10 it was 13a88222-c5b5-418f-b34a-2cf1221d2caf (1 row, 0 conversation_participants, and
-- its single message is already removed by the ciphertext statement above).
delete from public.conversations
 where id::text = '13a88222-c5b5-418f-b34a-2cf1221d2caf' and kind = 'direct';
```

### 7a. Probe F cleanup

Probe F overwrote two real `profiles.avatar_url` values, so **restore those first, while the gate is still
closed** (F18 closed it — restoring with the gate open would register the old paths again). Then remove the
registry rows: the sticker paths carry **no** probe marker, because
`sticker_pack_items.storage_path` is CHECKed to be exactly `<user>/<pack>/<item>.png|.webp`
(`20261015120300_sticker_library_backup.sql:53-56`), so those must be matched through their holder rows
**before** the holder rows go.

```sql
-- 1. restore the two avatars (gate closed, so nothing is re-registered)
update public.profiles
   set avatar_url = nullif((select v from public.p06_probe_f where k = 'avatar_old_a'), '')
 where id = (select v::uuid from public.p06_probe_f where k = 'a');
update public.profiles
   set avatar_url = nullif((select v from public.p06_probe_f where k = 'avatar_old_b'), '')
 where id = (select v::uuid from public.p06_probe_f where k = 'b');
-- both stashed values are '' because probe F targets profiles whose avatar_url was NULL, so this
-- restores NULL: no real avatar was ever overwritten

-- 2. registry rows for the marker-less sticker paths, via their holder rows
delete from public.attachment_object_references
 where object_id in (select o.id from public.attachment_objects o
                      where o.object_class = 'sticker'
                        and o.object_path in (select s.storage_path from public.sticker_pack_items s
                                               where s.pack_id in (select p.id from public.sticker_packs p
                                                                    where p.name = 'p06-probe-f-pack')));
delete from public.attachment_objects
 where object_class = 'sticker'
   and object_path in (select s.storage_path from public.sticker_pack_items s
                        where s.pack_id in (select p.id from public.sticker_packs p
                                             where p.name = 'p06-probe-f-pack'));

-- 3. the sticker catalog rows must go in the storage.objects transaction further down, BEFORE step 5

-- 4. everything else carries the marker: references first, then objects
delete from public.attachment_object_references
 where object_id in (select id from public.attachment_objects
                      where object_path like '%p06-probe-f%');
delete from public.attachment_objects where object_path like '%p06-probe-f%';

-- 5. holder rows. Deleting the conversation cascades to all four probe F messages.
delete from public.link_preview_cache
 where normalized_url like 'https://example.com/p06-probe-f%';
delete from public.conversations
 where id::text = (select v from public.p06_probe_f where k = 'conv');
delete from public.dsar_export_jobs where file_name like 'p06-probe-f-export%';
delete from public.sticker_pack_items
 where pack_id in (select id from public.sticker_packs where name = 'p06-probe-f-pack');
delete from public.sticker_packs where name = 'p06-probe-f-pack';

-- 6. the probe's own scratch table
drop table if exists public.p06_probe_f;
```

Probe F also created four rows in `storage.objects` across three buckets — two in `avatars`, one in
`sticker-library`, one in `link-previews`. Step 3 above has to run **inside** this transaction and **before**
step 5, so the ordering that works is: run steps 1–4, then this block, then steps 5–6.

```sql
begin;
select set_config('storage.allow_delete_query', 'true', true);   -- transaction-local
delete from storage.objects
 where (bucket_id = 'sticker-library'
        and name in (select s.storage_path from public.sticker_pack_items s
                      where s.pack_id in (select p.id from public.sticker_packs p
                                           where p.name = 'p06-probe-f-pack')))
    or (bucket_id = 'avatars'       and name like '%p06-probe-f%')
    or (bucket_id = 'link-previews' and name like 'p06-probe-f%');
commit;
select count(*) from storage.objects
 where name like '%p06-probe-f%'
   and bucket_id in ('avatars', 'sticker-library', 'link-previews');   -- expected 0
```

**If step 5 ran first**, the sticker subquery finds nothing and that one catalog row survives — delete it
from the dashboard's **Storage** UI (bucket `sticker-library`, name `<user>/<pack>/<item>.png`, printed by
the fixture's `raise notice`), because leaving it behind changes the next run's baseline.

Probe E also created four rows in the platform-owned `storage.objects` catalog. That table has a
protect-delete trigger, which is exactly why `retention_run` sets this GUC inside its transaction
(`20261108120000_retention_job.sql:163`), so the same is needed here — and note that this delete is a
**manual, one-off cleanup of throwaway rows in the single project**, not the pattern ADR 0070 requires for
production erasure:

```sql
begin;
select set_config('storage.allow_delete_query', 'true', true);   -- transaction-local
delete from storage.objects
 where bucket_id = 'chat-media' and name like '%p06-probe-e%';
commit;
select count(*) from storage.objects
 where bucket_id = 'chat-media' and name like '%p06-probe-e%';   -- expected 0
```

If that delete is refused by a storage policy, record the message and delete the rows from the dashboard's
**Storage** UI instead — leaving them behind would make the next run of this probe report a different
baseline.

Then delete the two throwaway users in the dashboard (**Authentication → Users**), which cascades to their
`profiles` rows, and confirm:

```sql
select count(*) from public.attachment_objects;             -- expected 23 (see the note below), NOT 0
select count(*) from public.attachment_object_references;   -- expected 23 (see the note below), NOT 0
select count(*) from public.message_attachments;            -- expected whatever it was before §5
select count(*) from public.conversations where title like 'p06-probe-e%';  -- expected 0
select count(*) from public.profiles where avatar_url like '%p06-probe-f%';  -- expected 0
select count(*) from public.dsar_export_jobs where file_name like 'p06-probe-f%';  -- expected 0
select count(*) from public.sticker_packs where name = 'p06-probe-f-pack';  -- expected 0
select count(*) from public.link_preview_cache
 where normalized_url like '%p06-probe-f%';  -- expected 0
select key, value from public.attachment_lifecycle_config;  -- expected 'false'
```

**All seven migrations stay applied.** Removing them is not part of this runbook and there is no second
project to rebuild: the single project's ledger is **84** and now matches the repository's 84 files exactly,
which is the state the owner's push was meant to produce. Do not "fix" anything by deleting ledger rows — a
ledger row without its file, or a file without its row, is how a later `db push` ends up re-running
`create constraint trigger` and failing.

**Why the registry is not empty afterwards (measured by a read-only dry run on 2026-11-10).** The probe-path
deletes remove **16** of the 39 object rows and **15** of the 38 references; the **23** that remain are the rows
the three backfills created for **real** data — 2 first-party avatars, all 20 sticker items (including the 4
tombstones) and the 1 `expired` DSAR job — which the paragraph below keeps on purpose. `storage.objects` returns
to exactly **37** rows (8 deleted: 4 from probe E in `chat-media`, 4 from probe F across `avatars`,
`sticker-library` and `link-previews`), `message_attachments` to 0, and both probe scratch tables are gone.
Getting the registry back to its pre-probe 9/8, or to 0/0, is a **separate** decision about real data and is not
part of this cleanup.

What is left running after cleanup, deliberately: the journal (recording every instrumented storage deletion),
the seven new triggers (reading a closed gate once per row event), and the registry rows the backfills created
for **real** data — the 2 first-party avatars, all 20 sticker items including the 4 tombstones, and the one
`expired` DSAR job whose bytes are already gone. Those rows are the point of P06-004/005/006, not probe
litter, so §7 does not remove them; the probe-path deletes are pattern-matched to exclude them.

**Recorded cleanup run, 2026-11-10 — agent, through the connector, under the owner's explicit approval
(AUDIT-084): executed, every count equal to the dry run.** Two profiles restored to **NULL**; **16** registry
objects and **15** references deleted (probe F 7+7 by path/pack, probes C/D/E 9+8); holder rows — 1 probe F
conversation cascading 4 messages, 2 DSAR jobs, 2 sticker items, 1 pack, 3 `message_attachments`, probe C's
message and conversation `13a88222-c5b5-418f-b34a-2cf1221d2caf`, 3 probe E group conversations cascading 6
participants, 0 cache rows; **8** `storage.objects` rows (4 + 4) inside the GUC transaction; probe A's table,
function, trigger and policy dropped; both scratch tables dropped. Result: profiles 5 (3 NULL avatars, 2
first-party), conversations 5, messages 370, `message_attachments` 0, sticker items 20 (4 tombstones), DSAR jobs
1, cache 0, `auth.users` 5, `storage.objects` **37** (avatars 4 / chat-media 13 / link-previews 4 /
sticker-library 16) — the pre-probe census exactly, with all eight `p06-probe%` patterns at **0**. The registry
holds **23 objects / 23 references** for real data (avatar 2, sticker 20, dsar 1), all `uploaded` / `unknown`,
**0 orphans**; ledger still 84 / `20270118121000`; gate `'false'`. The journal now has **8 rows** — every one
`physical_state 'unknown'`, `physical_checked_at` NULL, `deleted_by_role 'postgres'`, `owner_uuid` NULL while
`owner_id_text` is filled on 7 of 8 — so P00-099's uncertainty #2 (client-role deletes) and #3 (a forced journal
failure aborting the delete) are **still unobserved** and its box stays open.

### 7c. Probe G cleanup

> **Destructive — and EXECUTED on 2026-11-10** under the owner's delegation, immediately after part (b). Observed
> counts: references **3**, registry rows **7**, catalog rows **1**, conversations **2** (3 participants cascaded),
> scratch table dropped; afterwards registry **23/23**, `reserved` **0**, catalog **37**, gate `'false'`, ledger
> **85**, and the journal at **9** because step 7c.3 fired the P00-099 trigger. It still needs its own explicit
> approval every other time it is run. Every statement here is a DELETE. Probe G is the safest probe in this runbook to clean up and the safest to leave behind: it modifies
> **no existing row** (unlike probe F, which overwrote two `profiles.avatar_url` values and needed a restore
> step), it creates no message, and it uploads no byte. What it leaves if cleanup never runs is a handful of
> `reserved`/`uploaded` registry rows whose paths no client can write, two empty group conversations, one
> `storage.objects` catalog row with no bytes behind it, and the scratch table.
>
> **The sweep already deleted two of them.** G45 takes `r0` and `r3`, so the counts below are lower than the
> number of reservations the probe made. Paste the real counts; do not expect the arithmetic of the fixture
> table to come out even.

```sql
-- 7c.1 References first: the foreign key into attachment_objects is `on delete restrict` (20270118120600).
-- Three ways to find a probe object, because an avatar path has NO marker in it (its leaf is a generated
-- uuid) and can only be found through the ids the probe recorded in the scratch table.
delete from public.attachment_object_references
 where object_id in (
       select id from public.attachment_objects
        where object_path like 'p06-probe-g/%'
           or object_path like '%/p06-probe-g-%'
           or id in (select v::uuid from public.p06_probe_g
                      where k in ('g13_id','g14_id','g16_id','g28_id','r1_id','r2_id')
                        and v ~ '^[0-9a-f]{8}-'));
                                                        -- expected 3 or 4 (see the note above the block)

-- 7c.2 The registry rows. attachment_objects has NO delete grant for any role by design, so this only works
-- as the dashboard's postgres role (the table owner) — the same asymmetry §7 records: no application role can
-- clean the registry.
delete from public.attachment_objects
 where object_path like 'p06-probe-g/%'
    or object_path like '%/p06-probe-g-%'
    or id in (select v::uuid from public.p06_probe_g
               where k in ('g13_id','g14_id','g16_id','g28_id','r1_id','r2_id')
                 and v ~ '^[0-9a-f]{8}-');
                     -- expected 5 or 6: g13, g14, g16, g28, r1, r2, plus the G38a control row if its path
                     -- still matches 'p06-probe-g/%' (it does) — and NOT r0/r3, which the sweep took

-- 7c.3 The one catalog row this probe created, by its exact recorded name, inside the delete-permit
-- transaction. r2's path came from a reservation, so it is only knowable from the scratch table.
begin;
select set_config('storage.allow_delete_query', 'true', true);
delete from storage.objects
 where bucket_id = 'avatars'
   and name = (select v from public.p06_probe_g where k = 'r2_path');
commit;                                                                 -- expected 1

-- 7c.4 The two fixture conversations. conversation_participants cascades; no message was ever written into
-- either, so nothing else follows.
delete from public.conversations
 where title in ('p06-probe-g-conv', 'p06-probe-g-out');                -- expected 2, cascading 3 participants

-- 7c.5 The scratch table goes LAST: 7c.1 to 7c.3 read the ids it holds.
drop table if exists public.p06_probe_g;
```

Then the read-only proof that the database is back to the shape §7 left it in:

```sql
select count(*) as registry_objects   from public.attachment_objects;                 -- expected 23
select count(*) as registry_references from public.attachment_object_references;      -- expected 23
select count(*) as reserved_rows from public.attachment_objects
 where lifecycle_state = 'reserved';                                                  -- expected 0
select count(*) as catalog_rows from storage.objects;                                 -- expected 37
select count(*) as probe_leftovers from public.attachment_objects
 where object_path like 'p06-probe-g%';                                               -- expected 0
select count(*) as probe_conversations from public.conversations
 where title like 'p06-probe-g%';                                                     -- expected 0
select count(*) as scratch_tables from information_schema.tables
 where table_schema = 'public' and table_name like 'p06%';                            -- expected 0
select public.upload_reservation_status();                                  -- paste: every counter 0 except
                                                                            -- registry_rows_total = 23
select key, value from public.attachment_lifecycle_config
 where key = 'attachment_reference_guard_enabled';                                    -- expected 'false'
```

**Two things this cleanup does not do, on purpose.** It never touches `storage_deletion_journal`: probe G writes
no journal row, because nothing in `20270118121100` deletes a byte or marks anything deletion-eligible. And it
never restores a profile: probe G does not write `profiles.avatar_url`, so there is nothing to restore — the
reservations it made are registry rows about paths, not changes to anybody's account.

### 7d. Probe H cleanup

> **Destructive, and it needs its own explicit approval.** Everything deleted here was created by
> probe H minutes earlier; no real user row is modified. The order matters and is the same order §7c
> used: references first, then registry rows, then catalog rows, then relational fixtures, and the
> scratch table last, because every step keys off ids stored in it.
>
> **Expect the journal to grow.** Deleting a fixture `storage.objects` row fires the P00-099 trigger,
> which is append-only by design: probe G's §7c.3 took the journal from 8 to **9** for exactly this
> reason. So the post-cleanup expectation is `9 + (number of fixture catalog rows deleted)`, and those
> rows must **not** be deleted afterwards — they are evidence, not residue.

```sql
reset role;
do $do$
declare
    v_rows  integer;
    v_lines text[] := array[]::text[];
begin
    delete from public.attachment_object_references
     where object_id in (select id from public.attachment_objects
                          where object_path like 'p06-probe-h/%'
                             or object_path like '%/p06-probe-h-%'
                             or id in (select v::uuid from public.p06_probe_h
                                        where k like '%_id' and v ~ '^[0-9a-f]{8}-'));
    get diagnostics v_rows = row_count;
    v_lines := array_append(v_lines, '7d.1_references_deleted=' || v_rows);

    delete from public.attachment_objects
     where object_path like 'p06-probe-h/%'
        or object_path like '%/p06-probe-h-%'
        or id in (select v::uuid from public.p06_probe_h
                   where k like '%_id' and v ~ '^[0-9a-f]{8}-');
    get diagnostics v_rows = row_count;
    v_lines := array_append(v_lines, '7d.2_registry_rows_deleted=' || v_rows);

    delete from public.message_attachments
     where message_id in (select v::uuid from public.p06_probe_h
                           where k like 'msg%' and v ~ '^[0-9a-f]{8}-');
    get diagnostics v_rows = row_count;
    v_lines := array_append(v_lines, '7d.3_message_attachments_deleted=' || v_rows);

    delete from public.messages
     where id in (select v::uuid from public.p06_probe_h
                   where k like 'msg%' and v ~ '^[0-9a-f]{8}-');
    get diagnostics v_rows = row_count;
    v_lines := array_append(v_lines, '7d.4_messages_deleted=' || v_rows);

    -- Fixture cleanup, not erasure: these are this probe's own throwaway rows. The bytes are left
    -- behind on purpose; the probe does not claim to have erased anything (P06-042).
    perform set_config('storage.allow_delete_query', 'true', true);
    delete from storage.objects
     where name in (select v from public.p06_probe_h where k like '%_path')
        or name like 'p06-probe-h/%';
    get diagnostics v_rows = row_count;
    v_lines := array_append(v_lines, '7d.5_catalog_rows_deleted=' || v_rows);

    delete from public.conversations
     where title in ('p06-probe-h-conv', 'p06-probe-h-out');
    get diagnostics v_rows = row_count;
    v_lines := array_append(v_lines, '7d.6_conversations_deleted=' || v_rows);

    drop table if exists public.p06_probe_h;
    v_lines := array_append(v_lines, '7d.7_scratch_table_dropped=1');

    perform set_config('p06.h7d', array_to_string(v_lines, ' ~~ '), true);
end $do$;
select current_setting('p06.h7d', true) as cleanup_results;
```

Read-only proof of restoration, run **after** the block above and reported verbatim:

```sql
reset role;
select (select count(*) from public.attachment_objects) as registry_objects,
       (select count(*) from public.attachment_object_references) as registry_references,
       (select count(*) from public.attachment_objects
         where lifecycle_state = 'reserved') as reserved_rows,
       (select count(*) from storage.objects) as catalog_rows,
       (select count(*) from public.storage_deletion_journal) as journal_rows,
       (select count(*) from public.conversations) as conversations,
       (select count(*) from public.messages) as messages,
       (select count(*) from public.message_attachments) as message_attachments,
       (select count(*) from information_schema.tables
         where table_schema = 'public' and table_name like 'p06%') as scratch_tables,
       (select count(*) from public.attachment_objects
         where object_path like 'p06-probe-h%') as probe_paths,
       (select value from public.attachment_lifecycle_config
         where key = 'attachment_reference_guard_enabled') as gate,
       (select count(*) from supabase_migrations.schema_migrations) as ledger_rows,
       (select public.upload_reservation_status())::text as final_status;
```

Expected: registry **23/23**, `reserved` **0**, catalog **37**, conversations **5**, messages **370**,
`message_attachments` **0**, scratch tables **0**, probe paths **0**, gate `'false'`, ledger **86**,
journal **9 + fixtures deleted**, and `final_status` equal to **BASE-H**.

### 7e. Probe I cleanup

> **Destructive, and it needs its own explicit approval.** Everything deleted here was created by probe I minutes
> earlier; no real user row is modified. Order: references, registry rows, message_attachments, the message, the
> conversation, the catalog rows, the stand-in writer function, then the scratch table — because every step keys off
> the scratch table or the `p06-probe-i/` path marker. **Expect the journal to grow:** deleting the four fixture
> `storage.objects` rows fires the append-only P00-099 trigger, so the post-cleanup journal is `20 + 4 = 24` and
> those rows must **not** be deleted afterwards — they are evidence, not residue.

```sql
reset role;
do $do$
declare
    v_rows  integer;
    v_lines text[] := array[]::text[];
begin
    delete from public.attachment_object_references
     where object_id in (select id from public.attachment_objects
                          where object_path like 'p06-probe-i/%');
    get diagnostics v_rows = row_count;
    v_lines := array_append(v_lines, '7e.1_references_deleted=' || v_rows);

    delete from public.attachment_objects
     where object_path like 'p06-probe-i/%';
    get diagnostics v_rows = row_count;
    v_lines := array_append(v_lines, '7e.2_registry_rows_deleted=' || v_rows);

    delete from public.message_attachments
     where message_id = (select v::uuid from public.p06_probe_i where k = 'msg');
    get diagnostics v_rows = row_count;
    v_lines := array_append(v_lines, '7e.3_message_attachments_deleted=' || v_rows);

    delete from public.conversation_participants
     where conversation_id = (select v::uuid from public.p06_probe_i where k = 'conv');
    get diagnostics v_rows = row_count;
    v_lines := array_append(v_lines, '7e.3b_participants_deleted=' || v_rows);

    delete from public.messages
     where id = (select v::uuid from public.p06_probe_i where k = 'msg');
    get diagnostics v_rows = row_count;
    v_lines := array_append(v_lines, '7e.4_messages_deleted=' || v_rows);

    delete from public.conversations
     where id = (select v::uuid from public.p06_probe_i where k = 'conv');
    get diagnostics v_rows = row_count;
    v_lines := array_append(v_lines, '7e.5_conversations_deleted=' || v_rows);

    -- Fixture cleanup, not erasure (P06-042): same reasoning as 7d.5 above.
    perform set_config('storage.allow_delete_query', 'true', true);
    delete from storage.objects
     where name like 'p06-probe-i/%';
    get diagnostics v_rows = row_count;
    v_lines := array_append(v_lines, '7e.6_catalog_rows_deleted=' || v_rows);

    drop function if exists public.p06_probe_i_writer(uuid,smallint,text,text,bigint,text);
    v_lines := array_append(v_lines, '7e.7_writer_dropped=1');

    drop table if exists public.p06_probe_i;
    v_lines := array_append(v_lines, '7e.8_scratch_table_dropped=1');

    perform set_config('p06.i7e', array_to_string(v_lines, ' ~~ '), true);
end $do$;
select current_setting('p06.i7e', true) as cleanup_results;
```

Read-only proof of restoration, run **after** the block above and reported verbatim:

```sql
reset role;
select (select count(*) from public.attachment_objects) as registry_objects,
       (select count(*) from public.attachment_object_references) as registry_references,
       (select count(*) from public.attachment_objects where lifecycle_state = 'reserved') as reserved_rows,
       (select count(*) from storage.objects) as catalog_rows,
       (select count(*) from public.storage_deletion_journal) as journal_rows,
       (select count(*) from public.conversations) as conversations,
       (select count(*) from public.messages) as messages,
       (select count(*) from public.message_attachments) as message_attachments,
       (select count(*) from information_schema.tables
         where table_schema = 'public' and table_name like 'p06%') as scratch_tables,
       (select count(*) from public.attachment_objects where object_path like 'p06-probe-i%') as probe_paths,
       (select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace
         where n.nspname = 'public' and p.proname = 'p06_probe_i_writer') as writer_fn,
       (select value from public.attachment_lifecycle_config
         where key = 'attachment_reference_guard_enabled') as gate,
       (select count(*) from supabase_migrations.schema_migrations) as ledger_rows,
       (select public.upload_reservation_status())::text as final_status;
```

Expected: registry **23/23**, `reserved` **0**, references **23**, catalog **37**, journal **24** (20 + the four
fixture catalog rows, append-only), conversations **5**, messages **370**, message_attachments **0**, scratch **0**,
probe paths **0**, writer fn **0**, gate `'false'`, ledger **87**, `final_status` = **BASE-I**.


### 7f. Probe J cleanup

> **Destructive, and it needs its own explicit approval.** Everything deleted here was created by probe J minutes
> earlier (six registry rows and three references under the `p06-probe-j/` marker); no real row is modified. Order:
> references first, then registry rows — `attachment_object_references.object_id` is `on delete restrict`, so a
> referenced fixture cannot be removed until its reference is. **The journal does NOT grow:** probe J created no
> `storage.objects` row, so there is nothing for the append-only P00-099 trigger to record.

```sql
reset role;
do $do$
declare
    v_rows  integer;
    v_lines text[] := array[]::text[];
begin
    delete from public.attachment_object_references
     where object_id in (select id from public.attachment_objects
                          where object_path like 'p06-probe-j/%');
    get diagnostics v_rows = row_count;
    v_lines := array_append(v_lines, '7f.1_references_deleted=' || v_rows);

    delete from public.attachment_objects
     where object_path like 'p06-probe-j/%';
    get diagnostics v_rows = row_count;
    v_lines := array_append(v_lines, '7f.2_registry_rows_deleted=' || v_rows);

    perform set_config('p06.j7f', array_to_string(v_lines, ' ~~ '), true);
end $do$;
select current_setting('p06.j7f', true) as cleanup_results;
```

Expected: `7f.1_references_deleted=3`, `7f.2_registry_rows_deleted=6`.

Read-only proof of restoration, run **after** the block above and reported verbatim:

```sql
reset role;
select (select count(*) from public.attachment_objects) as registry_objects,
       (select count(*) from public.attachment_object_references) as registry_references,
       (select count(*) from public.attachment_objects where lifecycle_state = 'reserved') as reserved_rows,
       (select count(*) from public.attachment_objects o
         where not exists (select 1 from public.attachment_object_references r
                            where r.object_id = o.id)) as unreferenced_rows,
       (select count(*) from storage.objects) as catalog_rows,
       (select count(*) from public.storage_deletion_journal) as journal_rows,
       (select count(*) from public.attachment_objects where object_path like 'p06-probe-j%') as probe_paths,
       (select value from public.attachment_lifecycle_config
         where key = 'attachment_reference_guard_enabled') as gate,
       (select count(*) from supabase_migrations.schema_migrations) as ledger_rows,
       (select count(*) from public.attachment_deletion_candidates()) as predicate_candidates;
```

Expected: registry **23**, references **23**, `reserved` **0**, `unreferenced` **0**, catalog **37**, journal **24**
(unchanged), probe paths **0**, gate `'true'`, ledger **88**, predicate **0** — BASE-J restored.


### 7g. Probe K cleanup — verification first, deletion only as a contingency

Probe K's write step is **self-rolling-back** (§6g.2 ends in an intentional `raise`), so in the expected case there
is nothing to clean and this section is a verification, not a deletion. Run §7g.1 always; run §7g.2 only if §7g.1
shows residue.

#### 7g.1 Verify nothing persisted (read-only)

```sql
reset role;
select (select count(*) from public.attachment_objects
          where object_path like 'p06-probe-k/%')                              as probe_paths,
       (select count(*) from public.attachment_object_references
          where reference_id like 'p06-probe-k/%')                             as probe_refs,
       (select value from public.retention_config
          where key = 'retention_attachment_marking_enabled')                  as marking_knob,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_eligible')                         as eligible,
       (select count(*) from public.attachment_objects)                        as registry,
       (select count(*) from public.attachment_object_references)              as refs,
       (select count(*) from storage.objects)                                  as catalog,
       (select count(*) from public.storage_deletion_journal)                  as journal,
       (select count(*) from public.retention_run_log)                         as runlog;
```

Expected: probe_paths **0**, probe_refs **0**, marking_knob **`false`**, eligible **0**, registry **23**, refs
**23**, catalog **37**, journal **24**, runlog **17** — or **18** if K4 was run (§7g.3).

#### 7g.2 Contingency — only if §7g.1 shows residue (destructive, its own approval)

A residue means the client did not execute the `do` block as one transaction. Clean it exactly as §7f does: as
`postgres` (the table owner — `attachment_objects` has no delete grant for any other role), references **first**
because `attachment_object_references.object_id` is `on delete restrict`. Results are stashed to a
transaction-local GUC because only the last result set comes back.

```sql
do $$
declare
    v_refs integer;
    v_rows integer;
begin
    delete from public.attachment_object_references
     where reference_id like 'p06-probe-k/%'
        or object_id in (select id from public.attachment_objects
                          where object_path like 'p06-probe-k/%');
    get diagnostics v_refs = row_count;

    delete from public.attachment_objects
     where object_path like 'p06-probe-k/%';
    get diagnostics v_rows = row_count;

    -- Close the knob again if the flip survived. Fail-safe direction: closed.
    update public.retention_config
       set value = 'false', updated_at = now()
     where key = 'retention_attachment_marking_enabled'
       and value is distinct from 'false';

    perform set_config('p06.k7g',
        format('7g.2_references_deleted=%s ~~ 7g.2_registry_rows_deleted=%s', v_refs, v_rows),
        true);
end;
$$;

select current_setting('p06.k7g', true) as cleanup_result;
```

Then re-run §7g.1 and require BASE-K exactly.

#### 7g.3 The K4 run-log row is an audit record — do not delete it

If K4 was run, `retention_run_log` legitimately grows from **17** to **18**. That row is the audit trail of a real
retention invocation and must be left in place: deleting it would falsify the very history the log exists to keep.
Record the row's `started_at`, `status` (`completed`), `tombstones_deleted` (**0**) and `storage_orphans_deleted`
(**0**) in the §8 table instead. There is no other residue from K4 — with the knob closed it marked nothing, and
with zero tombstones it deleted no message.


### 7h. Probe L cleanup — verification first, deletion only as a contingency

L3 is **self-rolling-back** (§6h.3 ends in an intentional `raise`), so in the expected case there is
nothing to clean. L2 appends one audit row that must be **kept**. Run §7h.1 always; §7h.2 only on residue.

#### 7h.1 Verify (read-only)

```sql
reset role;
select (select count(*) from public.attachment_objects
          where object_path like 'p06-probe-l/%')                               as probe_paths,
       (select value from public.retention_config
          where key = 'retention_attachment_marking_enabled')                   as marking_knob,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_eligible')                          as eligible,
       (select count(*) from public.attachment_objects)                         as registry,
       (select count(*) from public.attachment_object_references)               as refs,
       (select count(*) from public.retention_run_log)                          as runlog,
       (select count(*) from public.retention_run_log
          where attachments_marked_eligible <> 0
             or attachments_physically_deleted <> 0
             or attachments_queued_for_worker <> 0
             or attachments_deletion_failed <> 0)                               as nonzero_counters,
       (select count(*) from storage.objects)                                   as catalog,
       (select count(*) from public.storage_deletion_journal)                   as journal,
       (select count(*) from public.messages)                                   as messages;
```

Expected: probe_paths **0**, marking_knob **`false`**, eligible **0**, registry **23**, refs **23**,
runlog **19** (L2's kept row), **nonzero_counters 0**, catalog **37**, journal **24**, messages **370**.

#### 7h.2 Contingency — only on residue (destructive, its own approval)

A residue means the client did not run the `do` block as one transaction. Clean as `postgres`, references
first (`attachment_object_references.object_id` is `on delete restrict`), and close the knob again — the
fail-safe direction. Results are stashed to a transaction-local GUC because only the last result set
comes back.

```sql
do $$
declare
    v_refs integer;
    v_rows integer;
begin
    delete from public.attachment_object_references
     where object_id in (select id from public.attachment_objects
                          where object_path like 'p06-probe-l/%');
    get diagnostics v_refs = row_count;

    delete from public.attachment_objects
     where object_path like 'p06-probe-l/%';
    get diagnostics v_rows = row_count;

    update public.retention_config
       set value = 'false', updated_at = now()
     where key = 'retention_attachment_marking_enabled'
       and value is distinct from 'false';

    perform set_config('p06.l7h',
        format('7h.2_references_deleted=%s ~~ 7h.2_registry_rows_deleted=%s', v_refs, v_rows),
        true);
end;
$$;

select current_setting('p06.l7h', true) as cleanup_result;
```

Then re-run §7h.1 and require BASE-L (with runlog at whatever §7h.3 explains).

#### 7h.3 Audit rows written by L2 and L3 are records — do not delete them

L2's row is a real retention invocation and stays. If L3's rollback failed and its row survived, that row
is also now part of the audit history: **do not delete it**, because deleting audit rows to make a probe
look clean falsifies the log this box exists to make trustworthy. Record its `started_at` and counters in
§8 instead, note the rollback failure as a deviation, and clean only the fixture rows and the knob per
§7h.2.


### 7i. Probe M cleanup — verification first, deletion only as a contingency

M3 is **self-rolling-back** (§6i.3 ends in an intentional `raise`), so in the expected case there is
nothing to clean, and M0/M1/M2/M4 write nothing at all. Run §7i.1 always; §7i.2 only on residue.

#### 7i.1 Verify (read-only)

```sql
reset role;
select (select count(*) from public.attachment_objects
          where object_path like 'p06-probe-m/%')                               as probe_paths,
       (select count(*) from public.attachment_objects)                          as registry,
       (select count(*) from public.attachment_object_references)                 as refs,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_eligible')                           as eligible,
       (select count(*) from public.retention_run_log)                           as runlog,
       (select value from public.retention_config
          where key = 'retention_attachment_marking_enabled')                     as marking_knob,
       (select count(*) from storage.objects)                                    as catalog,
       (select count(*) from public.storage_deletion_journal)                    as journal,
       (select count(*) from public.messages)                                    as messages;
```

Expected: probe_paths **0**, registry **23**, refs **23**, eligible **0**, runlog **19**, marking_knob
**`false`**, catalog **37**, journal **24**, messages **370**.

#### 7i.2 Contingency — only on residue (destructive, its own approval)

A residue means the client did not run the `do` block as one transaction. Clean as `postgres`; the
fixture carries no reference row, so no `attachment_object_references` delete is needed, but the
reference delete is kept first anyway because that table's `object_id` is `on delete restrict` and a
future variant of this probe may add one. Results are stashed to a transaction-local GUC because only
the last result set returns.

```sql
do $$
declare
    v_refs integer;
    v_rows integer;
begin
    delete from public.attachment_object_references
     where object_id in (select id from public.attachment_objects
                          where object_path like 'p06-probe-m/%');
    get diagnostics v_refs = row_count;

    delete from public.attachment_objects
     where object_path like 'p06-probe-m/%';
    get diagnostics v_rows = row_count;

    perform set_config('p06.m7i',
        format('7i.2_references_deleted=%s ~~ 7i.2_registry_rows_deleted=%s', v_refs, v_rows),
        true);
end;
$$;

select current_setting('p06.m7i', true) as cleanup_result;
```

Both statements must be sent as **one payload**: a multi-statement simple query is a single implicit
transaction, which is the only reason an `is_local` GUC survives to the following `select` (rehearsed in
§6h.6). Then re-run §7i.1 and require BASE-M.

**No audit row is ever deleted by this probe** — M2 and M3 append none, so if `runlog` is not 19
something outside probe M wrote to the log, and that is a finding to report rather than clean.


### 7j. Probe N cleanup — verification first; the fixtures are records, not residue

Probe N is **not** self-rolling-back: unlike M3 and L3 it performs a real, irreversible Storage API
delete, because observing the real status codes was the whole point. So there is exactly one thing that
must be undone (the knob) and one thing that must be deleted (a credential file on the owner's machine),
and two things that must **not** be deleted (the fixture registry row and its journal row).

#### 7j.1 Verify (read-only)

```sql
reset role;
select (select value from public.retention_config
          where key = 'retention_attachment_worker_enabled')                     as worker_knob,
       (select value from public.retention_config
          where key = 'retention_attachment_marking_enabled')                     as marking_knob,
       (select count(*) from public.attachment_objects
          where lifecycle_state = 'deletion_eligible')                            as eligible,
       (select count(*) from public.attachment_objects
          where object_path like 'p06-probe-n/%')                                  as probe_paths,
       (select count(*) from public.attachment_objects
          where object_path like 'p06-probe-n/%'
            and lifecycle_state = 'deleted_confirmed')                             as probe_confirmed,
       (select count(*) from public.attachment_object_references r
          join public.attachment_objects o on o.id = r.object_id
          where o.object_path like 'p06-probe-n/%')                                as probe_refs,
       (select count(*) from public.attachment_objects)                            as registry,
       (select count(*) from public.retention_run_log)                             as runlog,
       (select count(*) from storage.objects)                                      as catalog,
       (select count(*) from public.storage_deletion_journal)                      as journal;
```

Expected: `worker_knob` **`false`**; `marking_knob` **`false`**; `eligible` **0**; `probe_paths` **2**;
`probe_confirmed` **1**; `probe_refs` **0**; registry **25**; runlog **20**; catalog **37**; journal **25**.

If `worker_knob` is **`true`**, §6j.3.7 did not run — that is the one dangerous residue, and §7j.2 fixes
it before anything else.

#### 7j.2 Contingency — only if the worker knob is still open (WRITE, its own approval)

```sql
reset role;
update public.retention_config
   set value = 'false', updated_at = now(), updated_by = null
 where key = 'retention_attachment_worker_enabled'
   and value = 'true';
```

Expected: `UPDATE 1`, then re-run §7j.1 and confirm `worker_knob` is `false`. With no `deletion_eligible`
row in the registry the closed knob is belt and braces, but a knob left open is exactly the kind of thing
that turns a later marking enablement into an unintended erasure, so it is never left to the next person.

#### 7j.3 Remove the local credential and fixture files (owner's machine, not the database)

```bash
rm -f /tmp/adw-secret.txt /tmp/throwaway-a.bin
ls -l /tmp/adw-secret.txt /tmp/throwaway-a.bin
```

Expected: `No such file or directory` for both. The secret file is the only credential probe N puts on
disk, and it must not outlive the probe; the function keeps working because the value already lives in the
platform's secret store. If the secret is ever thought to be compromised, rotate it with
`supabase secrets set ATTACHMENT_DELETION_WORKER_SECRET="$(openssl rand -hex 32)"` and redeploy — the
function refuses every request whose header does not match.

#### 7j.4 The fixture rows are audit records — do not delete them

* `attachment_objects` **never** deletes rows by design (120500: "erasure is a state transition ending in
  `deleted_confirmed`"). Fixture A's row is now the **only record in this project that a physical byte was
  ever erased through the Storage API**, and fixture B's row is the only record of what a not-found
  response looked like. Deleting either destroys the evidence the box was closed on.
* The journal row for fixture A is likewise a record: it is the first `journal_objects_delete` firing
  caused by a Storage API delete, and it names the role Storage uses.
* Both rows are inert. A is terminal (`deleted_confirmed`); B sits in `deletion_queued` with
  `physical_state = 'missing'` and cannot be re-claimed, because the claim only takes `deletion_eligible`.
* **New baseline for every later probe:** registry **25** (23 real + 2 fixtures), catalog **37**, journal
  **25**, `probe_paths` **2**, `physical_known` **2**, `confirmed` **1**, `queued` **1**. Subtract the two
  fixtures before comparing against a pre-N number, and say so when reporting.

## 8. Send this back

Copy the table below into the reply, with the observed column filled in and the JSON documents from C2,
C3, C4, C5, C6, E0, E8, E9, E10, E11, E12, F0, F19, F20, F21, F22 and — if §6c was run — G6, G13, G14, G28,
G39, G40, G45, G46 and G49 pasted verbatim underneath it. If §6j was run, also paste verbatim: the JSON
from **N2** (both statements), the whole **N3.6 response body**, the **N3.6 log line**, the two grouped
rows from **N3.8**, and the **N4** row — and write the two observed `http_status` values into the N3.6 row
even if the rest is summarised, because those two numbers are the point of the probe. **Never paste the
worker secret or the `service_role` key.**

| # | Question | Expected | Observed | PASS/FAIL |
| --- | --- | --- | --- | --- |
| 1 | Ledger before §2 | 77 / `20270118120300` | | |
| 2 | `--dry-run` listed exactly six files | 120500, 120600, 120700, 120800, 120900, 121000 | | |
| 3 | Ledger after §2 | 83 / `20270118121000` | | |
| 4 | Server version | recorded | | |
| A1 | Deferred insert succeeds | 1 row | | |
| A2 | Commit raises, definer context | `current_user=postgres`, `session_user=authenticated` | | |
| A3 | Rolled back | 0 rows | | |
| A4 | Immediate variant raises at insert | exception | | |
| A5 | Rollback variant never fires | no exception, 0 rows | | |
| B1–B3 | Register is idempotent | same uuid twice, 1 row | | |
| B4–B5 | Reference is idempotent | 1 row after two calls | | |
| B6 | Dangling reference fails closed | exception text + SQLSTATE | | |
| B7 | Client role refused | permission denied | | |
| C1 | Synthetic rows inserted with gate closed | 2 attachment rows | | |
| C2 | Status before backfill | `rows_incomplete = 2` | | |
| C3 | Batch of one | JSON pasted | | |
| C4 | Second batch progresses | JSON pasted, `completed = true` | | |
| C5 | Third call is a no-op | all counters 0 | | |
| C6 | Status after backfill | `rows_incomplete = 0` | | |
| C7 | Registry contents | 3 rows, `physical_state = 'unknown'`, poster metadata NULL | | |
| C8 | References written | 3 rows, thumbnail only for position 0 | | |
| C9 | `uploaded_at` provenance | `matches_message = true` | | |
| C10 | `service_role` can call both functions | succeeds | | |
| C11 | `authenticated` cannot | permission denied | | |
| D0/D5 | Gate opened then closed | `true` then `false` | | |
| D1/D2 | Unregistered path refused at commit | exception text + SQLSTATE, 0 rows | | |
| D3/D4 | Registered path accepted | 1 row | | |
| E0 | Baseline status | JSON pasted | | |
| E2/E3 | Gate closed: nothing registered | 0 and 0 | | |
| E5 | Live capture row | `group_photo`, `uploaded`, `unknown`, `image/png`, size, `uploaded_matches_catalog = true` | | |
| E5 owner | `owner_uuid` from path segment 2 | equals profile 1's id | | |
| E6 | Replacement | old object survives with 0 references, new has 1 | | |
| E7 (optional) | `set_group_photo` from a client role | reference count still 1 | | |
| E8 | Status before backfill | `rows_incomplete = BASE + 2` | | |
| E9 | Batch of one | JSON pasted, `catalog_read = false` | | |
| E10 | Second batch progresses | JSON pasted | | |
| E11 | Third call is a no-op | all counters 0 | | |
| E12 | Status after backfill | `rows_incomplete = BASE` | | |
| E13 | Provenance differs by path | backfilled NULL/`conversation.created_at`; live `image/png`/`catalog.created_at` | | |
| E14 | Gate closed again | `false` | | |
| F0 | Baseline status for the four classes | JSON pasted (BASE-F) | | |
| F2/F3 | Gate closed: nothing registered on five triggers | 0 and 0 | | |
| F5 | Avatar capture row | `avatars` / path **without** `?v=2`, `uploaded`, `unknown`, owner = profile id | | |
| F6 | Previous avatar | **0 references, 0 objects, NULL state** — corrected 2026-11-10 (AUDIT-083), see §6b.4 | | |
| F7 | Sticker capture row | metadata from the **row** (`image/webp`, 8192), owner set | | |
| F8 | DSAR capture after `status = 'expired'` | **2** rows, both still referenced | | |
| F9 | One thumbnail, two holders | `link_preview_cache` 1 / `link_preview_message` 1, owner NULL on both | | |
| F10/F11 | Preview cleared, then cache row deleted | 1 ref then 0 refs, object survives, journal 0 | | |
| F12 | External URLs register nothing | `external_paths_registered = 0`, holder rows still present | | |
| F13/F14 | Deletable state on an avatar | exception `avatar capture: deletable_state (profile_avatar)`, row unchanged | | |
| F15/F16 | Deletable state on a preview | **no** exception, message inserted, 0 references attached | | |
| F17 | States restored | 0 rows not `uploaded` | | |
| F18 | Gate closed again | `false` | | |
| F19–F22 | Per-class backfill | F20 `batch_limit_per_class = 2`; F21 `rows_still_incomplete = 0`, `completed = true`, `catalog_read_for_content_metadata = false`, `catalog_read_for_uploaded_at = true`; F22 external counts unchanged from BASE-F | | |
| G1 | Pre-apply check, before the eighth file | **0** `reserved` rows — and the query must not name the new column | **0**, read 2026-11-10 before the push | PASS |
| G2–G5 | Catalog shapes of the new objects | 7 functions, 1 non-deferrable trigger, 1 partial index, the one-directional CHECK | all four verbatim; trigger `tgtype=5`, `is_constraint=false`; grants exactly as §9 | PASS |
| G6 | Baseline `upload_reservation_status()` | JSON pasted (BASE-G), `reserved_rows_total = 0` | every counter 0, `registry_rows_total = 23`; re-read after part (a), unchanged | PASS |
| G10 | Participant fixture | `t` / `f` | `a_in_conv=true a_in_out=false` | PASS |
| G11/G12 | The TTL | `01:00:00` as owner; **42501** as `authenticated` | `01:00:00`; `42501 permission denied for function upload_reservation_ttl` | PASS |
| G13 | Avatar reservation | `avatars`, `<A uuid>/<uuid>.png`, owner A, ttl 3600, limits from `storage.buckets` | `3d0398f2-…/7936b143-….png`, owner A, ttl 3600, 2097152, jpeg/png/webp | PASS |
| G14 | Chat-media reservation | `chat-media`, `<conv>/<A>/<uuid>/group-photo.jpg`, five **wildcard** MIME patterns | `<conv>/<A>/c019ed0a-…/group-photo.jpg`, 52428800, the five wildcards | PASS |
| G15 | Reserved path vs the **deployed** policy | `t` / `t` / `t` | `true` / `true` / `true` | PASS |
| G16 | Wildcard branch | `video/mp4` **accepted**, not refused | accepted, leaf `p06-probe-g-1.mp4` | PASS |
| G17–G26 | The refusals | tokens exactly as tabulated, each with its SQLSTATE, none naming a path or an id | all ten verbatim (P0001, MC401 for G26); DETAIL and HINT **empty** on G18/G22/G23 | PASS |
| G28 | B reserves | a valid reservation inside **B's** own folder — there is no parameter for A's | `segment_one_is_B=true owner_is_B=true differs_from_A_path=true` | PASS |
| G29 | Client calls the primitive | **42501** | `permission denied for function register_attachment_object` | PASS |
| G30 | Operator calls the primitive on A's path | returns **A's** id, owner still A, still **1** row | all true, `owner_moved_to_B=false`, `expiry_unchanged=true` | PASS |
| G31 | Raw INSERT on the same path | `23505 attachment_objects_bucket_path_key` | verbatim | PASS |
| G33/G51 | Gate window | both timestamps pasted; window = G51 − G33 | gate `'true'` then `'false'`; window **degenerate** (`0.000`) because both ran in one transaction where `now()` is the transaction timestamp — see the caveat in 6c.6 | PASS (window not measured) |
| G34 | Client writes a reference | **42501** | `permission denied for function attach_object_reference` | PASS |
| G35–G38 | The reference guard | A allowed; **B refused** `reservation guard: owner_mismatch (manual)` P0001; NULL claim allowed; `uploaded` target allowed | all four exactly so; `refs_on_r1` stayed **1** through G36 | **PASS — this is roadmap :859's acceptance** |
| G38a/G38b | The CHECK, both directions | `uploaded` with an expiry **accepted**; `reserved` without one **23514** | accepted; `23514 attachment_objects_reservation_expiry_check` | PASS |
| G39/G40 | Natural expiry | `active` +4 then `expired` = 3 after `pg_sleep(61)`, with no state value changed | `active 8` / `3 expired, 5 active, missing_expiry 0`, all still `reserved`; **no `pg_sleep` needed** — 104 s elapsed between calls | PASS |
| G41–G44 | Release | `released = true` and the row survives; B refused; a random uuid refused with **identical text**; no claim → **MC401** | G41 `{"released": true, …}`, row survives `reserved` with expiry = `now()`; G42 = G43 `unknown_or_not_yours`, **identical = true**; G44 `MC401` | PASS |
| G45–G49 | The sweep | `rows_deleted = 2`, `kept_with_reference = 1`, `kept_with_catalog_row = 1`, `physical_state_written = 'none'`, `storage_api_called = false`; second sweep 0 | exactly so, `examined 4`; G46 `examined 2, rows_deleted 0`; G47 `examined 1`; G48 refused both 0 and 5001; G49 `registry_rows_total 30, reserved_rows_total 6` | PASS |
| G50 | Bytes | `storage.objects` = BASE + 1, and nothing else touched | **38** = 37 + r2's row; `physical_state <> 'unknown'` = 0 | PASS |
| 7 | Cleanup counts | all zero / gate `false` / both avatars restored (§7a) / §7c's read-only proof at 23-23-37 | §7c ran: 3 refs, 7 registry rows, 1 catalog row, 2 conversations, scratch dropped → **23/23/37**, gate `'false'`, ledger 85, journal **9** (append-only) | PASS |
| H0a–H0g | Preconditions | ledger 86 head `20270118121200`, gate `'false'`, registry 23 all `uploaded`, catalog 37, journal 9, `message_attachments` 0, BASE-H all zeros | ledger **86** head `20270118121200 promote_reserved_uploads`; gate `'false'`; 23/23 `uploaded`, reserved 0, expiry-bearing 0; catalog 37 (4/13/4/16); journal 9; attachments 0; references 23; conversations 5; participants 10; messages 370; profiles 5; auth users 5; scratch 0; status all zeros with `registry_rows_total 23` | PASS |
| H1–H7, H13, H14 | Structure and grants | 4 definer functions with `search_path=""`, `upload_completion_confirmed` STABLE/sql, narrowing and publish gate present in the deployed bodies, `deletable_state` before `not_uploaded`, no client EXECUTE added, ACL preserved, **0 triggers** on `attachment_objects`, no new column or state | all four `definer=true`, `cfg={search_path=""}`, owner `postgres`; evidence fn `vol=s`/`lang=sql`, other three `v`/plpgsql; all 7 guard tokens present incl. both thumbnail branches; attach carries `upload_not_confirmed (%)` + `promote_reserved_upload` + the idempotent conflict clause; order `deletable_state` < `not_uploaded` **true**; `authenticated` EXECUTE only on reserve+release, both new fns `{postgres,service_role}`, `has_function_privilege` false ×3; attach's ACL unchanged by `create or replace`; **0** triggers on `attachment_objects`, owner-guard false/false and message guard **true/true** intact; **19** columns, **8** CHECKs, no `expired`; promote's body has all 7 tokens and **no `object_generation`** | PASS |
| H8–H12 | The predicate, write-free | `true` / `true` / `false` / `false`, and `42501` as anon and authenticated with empty DETAIL and HINT | H8 `true` and **37/37** live rows confirm themselves; H9 `true`; H10 `false` for observed+1 and for 0; H11 `false` for a missing path, `false` for the right path in the wrong bucket, `false` (not an exception) for NULL args; H12 `42501` ×3 (authenticated evidence, authenticated promote, anon) with DETAIL and HINT empty; afterwards 23/23/37/9, gate `'false'`, role restored — **zero writes** | PASS |
| H15–H23 | Promotion and its refusals | `upload_not_confirmed`; promoted with the catalog's `created_at` as `uploaded_at` and `physical_state`/`object_generation` untouched; expiry **kept**; `already_uploaded` with `state_changed_at` unmoved; `size_mismatch`; not-yours identical to unknown; `deletable_state`; NULL claim succeeds; the promoted row leaves the reservation report | H15 upload_not_confirmed (row stays reserved); H16 promoted with uploaded_at = the catalog created_at, physical_state/object_generation untouched; H17 expiry kept; H18 already_uploaded, state_changed_at unmoved; H18b expired-with-evidence still promoted; H19 size_mismatch; H20 unknown_or_not_yours byte-identical for B and a random uuid; H21 deletable_state; H22 NULL-claim allowed; H23 reserved 10 → 7, registry unchanged | PASS |
| H24–H28 | Publishing through attach | promoted then attached; refused with no reference created; cross-account gives P06-007's `owner_mismatch`; an `uploaded` row without a catalog row is still attachable; double attach is one row | H24 promoted at publish (uploaded, 1 reference); H25 upload_not_confirmed (manual), 0 references, stays reserved; H26 (gate open) cross-account reservation guard owner_mismatch (manual), 0 references; H27 uploaded-no-catalog still attachable; H28 double attach one row | PASS |
| H29–H36 | The narrowed guard, gate OPEN | `not_uploaded`; **`upload_not_confirmed` — the acceptance**; commit succeeds with evidence; both thumbnail refusals; `deletable_state`, `missing_registry` and `missing_reference` unchanged | H29 not_uploaded; **H30 upload_not_confirmed — the acceptance, the row did not commit**; H31 evidenced+referenced row commits and persists; H32 not_uploaded (thumbnail); H33 upload_not_confirmed (thumbnail); H34 deletable_state; H35 missing_registry; H36 missing_reference | PASS |
| H37–H40 | No regression | the 23 real rows untouched including both timestamps, catalog 37 + fixtures only, gate `'false'` with a real window, status back to BASE-H | H37 the 23 real rows still 23, all uploaded, max(state_changed_at) 12:43:46 unchanged; H38 catalog 37 untouched; H39 gate false, window 0.209 s by clock_timestamp(); H40 status = BASE-H exactly after §7d | PASS |
| 7d | Cleanup counts | references / registry rows / attachments / messages / catalog rows / conversations deleted, scratch dropped, journal = 9 + fixtures (append-only), restoration read-back at 23-23-37 | references 5, registry 18, attachments 1, messages 1, catalog 11, conversations 1 deleted, scratch dropped; restoration 23/23 uploaded, reserved 0, references 23, catalog 37, conversations 5, participants 10, messages 370, attachments 0, ledger 86, journal 20 (9 + 11 append-only), gate false, status BASE-H | PASS |
| I0 | Preconditions (BASE-I) | ledger 87 head `20270118121300`, gate `'false'`, registry 23 all `uploaded` (reserved 0), references 23, catalog 37, journal 20, message_attachments 0, conversations 5, messages 370, scratch 0, `max_state_changed` 12:43:46.401725 | BASE-I exactly (ledger 87 head `20270118121300`, gate `'false'`, 23/23, reserved 0, catalog 37, journal 20, ma 0, conv 5, msg 370, scratch 0, max_state_changed 12:43:46.401725) | PASS |
| I1 | The capture, read-only | definer / volatile / plpgsql / `search_path=""` / owner postgres, all five tokens, EXECUTE false x3; three triggers (capture immediate AFTER INSERT ROW, guard DEFERRABLE INITIALLY DEFERRED, cleanup AFTER DELETE ROW) | definer/v/plpgsql/`search_path=""`/postgres, EXECUTE false×3, 5 tokens true; 3 triggers (capture immediate, guard DEFERRABLE, cleanup) | PASS |
| I2 | Fixtures, gate closed | registry 24 (one `quarantined` fixture), references 23, catalog 41, journal 20, message_attachments 0, conversations 6, messages 371, scratch 1; `p06_probe_i_writer` definer, EXECUTE to `authenticated` only | registry 24 (quarantined 1), references 23, catalog 41, journal 20, ma 0, conv 6, msg 371, scratch 1; writer definer, EXECUTE `authenticated` only | PASS |
| I3/I4 | Closed gate is inert | gate `'false'`: a writer insert commits with **no** registration (registry 24, references 23, ma 1); deleting it is a cleanup no-op (references 23, ma 0) | I3 committed unregistered (ma 1, registry 24, references 23, inert_registered 0); I4 delete cleanup no-op (ma 0, references 23) | PASS |
| I5 | **The acceptance** (gate open, deferred, as `authenticated`) | row **commits**; object `uploaded` with `uploaded_at`, owner = sender; **1** `message_attachment` reference at `<msg>/0` — proves assumptions (a)/(b)/(c) | **COMMITTED** (no error); obj `uploaded` + uploaded_at, owner=sender, 1 `message_attachment` ref at `<msg>/0`; registry 25, references 24 — proves (a)/(b)/(c) | PASS |
| I6 | Thumbnail branch | row commits; **2** objects `uploaded` (primary2 + poster); **2** references at `<msg>/1` (`message_attachment` + `message_attachment_thumbnail`) | committed; primary2+poster both `uploaded`; primary_ref 1 + thumb_ref 1 at `<msg>/1`; registry 27, references 26 | PASS |
| I7 | Fail-closed, no evidence | `P0001 attach_object_reference: upload_not_confirmed (message_attachment)`; 0 rows; registry unchanged | `P0001 attach_object_reference: upload_not_confirmed (message_attachment)`, rolled back | PASS |
| I8 | Fail-closed, thumbnail no evidence | `P0001 attach_object_reference: upload_not_confirmed (message_attachment_thumbnail)`; 0 rows | `P0001 attach_object_reference: upload_not_confirmed (message_attachment_thumbnail)`, rolled back | PASS |
| I9 | Fail-closed, deletable path | `P0001 register_attachment_object: path is in a deletion or held state`; 0 rows | `P0001 register_attachment_object: path is in a deletion or held state`, rolled back | PASS |
| I10 | AFTER DELETE cleanup (gate open) | references for `<msg>/0` and `<msg>/1` dropped (both classes); the 3 registry rows **survive** | ma 0, probe_refs_left 0 (both classes), probe_objs_left 3 (registry survives), references 26→23 | PASS |
| I11/I12 | Close gate, no regression | gate `'false'`, window reported; the 23 real registry rows untouched (all `uploaded`, `max_state_changed` 12:43:46.401725), catalog 37 unmodified | gate `'false'`, window 216.035 s; real registry 23 all `uploaded`, max_state_changed 12:43:46.401725 unchanged, catalog 37 | PASS |
| 7e | Cleanup counts | references / registry / attachments / message / conversation / catalog deleted, writer fn dropped, scratch dropped; journal **24** (20 + 4 append-only); restoration 23-23-37, gate `'false'`, ledger 87, status **BASE-I** | references 0, registry 4, ma 0, participants 0, messages 1, conv 1, catalog 4 deleted, writer+scratch dropped; restoration BASE-I, journal 24 (20+4), ledger 87 | PASS |
| J0 | Preconditions (BASE-J) | ledger 88 head `20270118121400`, gate `'true'`, registry 23 all `uploaded` (reserved 0, unreferenced 0), references 23, catalog 37, journal 24, predicate 0 | BASE-J exactly: ledger 88 head `20270118121400`, gate `'true'`, registry 23 (uploaded 23, reserved 0, unreferenced 0), references 23, catalog 37, journal 24, predicate 0 | PASS |
| J1 | The function, read-only | definer / STABLE (`s`) / sql / `search_path=""` / owner postgres, ACL `{postgres,service_role}`, EXECUTE false for anon+authenticated and true for service_role, body carries `uploaded` / `<> 'unknown'` / `not exists` | definer true, volatility `s`, language sql, proconfig `search_path=""`, owner postgres, ACL `{postgres=X/postgres,service_role=X/postgres}`, exec service_role true / anon false / authenticated false, body_has_uploaded+not_unknown+not_exists all true | PASS |
| J2 | Fixtures (as postgres, no gate, no catalog row) | probe registry 6, probe references 3, registry 29, references 26, journal **24 unchanged** | probe registry 6, probe references 3, registry 29 (23+6), references 26 (23+3), journal 24 unchanged | PASS |
| J3 | **The acceptance** — the predicate | `total_candidates 1`; `cand 1` (unreferenced uploaded IS a candidate); `ma_ref 0`, `gp_ref 0`, `thumb_ref 0` (referenced → never a candidate); `unknown 0`, `reserved 0` (quarantined / incomplete fail closed) | total_candidates 1; cand 1 (positive case); ma_ref 0, gp_ref 0, thumb_ref 0 (the acceptance); unknown 0, reserved 0 | PASS |
| K0 | Preconditions (BASE-K) | ledger 89 head `20270118121500`, config 4 keys with `retention_attachment_marking_enabled=false`, guard `'true'`, registry 23 all `uploaded`, eligible 0, queued 0, references 23, predicate 0, catalog 37, journal 24, runlog 17, tombstones 0, probe_paths 0 | BASE-K exactly: ledger **89** head `20270118121500`, config **4** rows with `retention_attachment_marking_enabled=false`, guard `'true'`, registry 23 all `uploaded`, eligible **0**, queued **0**, refs 23, predicate **0**, catalog 37, journal 24, runlog 17, tombstones 0, probe_paths 0 | PASS |
| K1 | The functions, read-only + closed knob | marking fn: definer, `v`/plpgsql, `search_path=""`, owner postgres, ACL `{postgres,service_role}`, exec false anon+authenticated, body fail-closed read + `for update` + marks eligible, body touches no catalog / deletes nothing / never writes `deletion_queued`; `retention_run` calls the marking fn, touches no catalog, keeps TTL cleanup + MC031; registry triggers 0; closed-knob call returns `marked 0`, `reason knob_closed`, eligible 0, runlog 17 | marking fn: definer `true`, volatility `v`, plpgsql, `search_path=""`, owner postgres, ACL `{postgres=X/postgres,service_role=X/postgres}`, exec service_role true / anon false / authenticated false, fail-closed read true, locks row true, marks eligible true, catalog access pattern **false**, catalog delete **false**, `delete from` **false**, mentions `deletion_queued` **false**, guards `deletion_confirmed_at is null` true; `retention_run` calls marking **true**, catalog access **false**, keeps TTL cleanup + MC031 + containment flag, reports `attachment_marking`, registry triggers **0**; closed-knob call = `marked 0, examined 0, reason knob_closed, rows_deleted 0, storage_objects_written 0, api false, queued_for_worker 0`, eligible 0, runlog 17 unchanged. **Deviation recorded:** a raw `like '%storage.objects%'` returns true for both bodies and is NOT a finding — the single occurrence in each is a `--` comment (§6g.6 item 3) | PASS |
| K2 | **The marking** (self-rolling-back; the error text IS the evidence) | `examined 1`, `marked 1`, `rows_deleted 0`, `storage_objects_written 0`, `storage_api_called false`, `queued_for_worker 0`, `eligible_now 1`; `mark_state deletion_eligible`; `ref_state uploaded`; `unknown_state uploaded`; `reserved_state reserved`; `probe_eligible 1`; `live_eligible 0`; catalog 37; journal 24; runlog 17; `confirmed_at_set 0` | `marked=1 exam=1 elignow=1 del=0 api=false q=0 sref=0 sstate=0 smiss=0 knob=true mark=deletion_eligible ref=uploaded unk=uploaded res=reserved pelig=1 lelig=0 cat=37 jrnl=24 rlog=17 conf=0` — only the unreferenced uploaded fixture was marked; the referenced, `unknown` and `reserved` fixtures were not; no live object moved; nothing deleted, queued or erased. **Two deviations recorded:** the first attempt aborted with `23514` because the `reserved` fixture needs its expiry inline (per-row CHECK) and rolled back with zero residue; the payload had to be compacted because the connector truncates error text at ~250 chars (§6g.6 items 1–2) | PASS |
| K3 | Restoration | **BASE-K exactly** — probe_paths 0, knob `false`, registry 23, eligible 0, queued 0, references 23, predicate 0, catalog 37, journal 24, runlog 17 | **BASE-K exactly** — probe_paths 0, probe_refs 0, knob `false`, config 4, registry 23, uploaded 23, eligible 0, queued 0, refs 23, predicate 0, catalog 37, journal 24, runlog 17, messages 370, tombstones 0 | PASS |
| K4 | The transactional wiring (optional, own approval; pre-check tombstones 0 and expired 0 first) | `status completed`, `tombstones_deleted 0`, `hidden_deleted 0`, `storage_orphans_deleted 0`, `storage_cleanup_contained true`, `attachment_marking.marked 0` / `reason knob_closed`; runlog **18**, last status `completed`, eligible 0, messages 370 unchanged, catalog 37, journal 24 | pre-check `tombstones 0` / `expired_tombstones 0` / knob `false` / orphan knob `false` / guard `false`; `retention_run()` returned `status completed`, `tombstones_deleted 0`, `hidden_deleted 0`, `storage_orphans_deleted 0`, `storage_cleanup_contained true`, `attachment_marking` = closed-knob document (`marked 0`, `reason knob_closed`); eligible 0, messages **370 unchanged**, catalog 37, journal 24, registry 23. **Deviation recorded:** `runlog_after` read **17** in the same statement because a READ COMMITTED snapshot predates the function's own insert; a separate statement read **18**, last status `completed`, started `2026-11-10 22:19:00.985114+00`, tombstones/hidden/orphans 0, error null, failed_runs 0 (§6g.6 item 4). That one audit row is kept (§7g.3) | PASS |
| L0 | Preconditions (BASE-L) | ledger 90 head `20270118121600`, `log_columns` **15**, `commented_columns` **15**, runlog 18, **`history_nonzero` 0**, config 4 keys with the knob `false`, registry 23, eligible 0, predicate 0, catalog 37, journal 24, messages 370, tombstones 0, probe_paths 0 | ledger **90**, head `20270118121600`, `log_columns` **15**, `commented_columns` **15**, runlog **18**, **`history_nonzero` 0**, `retention_cfg` = the 4 keys with `retention_attachment_marking_enabled=false` / `orphan_cleanup=false` / `reference_model_verified=false` / `ttl=30`, registry **23**, eligible **0**, predicate **0**, catalog **37**, journal **24**, messages **370**, tombstones **0**, probe_paths **0** — all 16 values equal to BASE-L | PASS |
| L1 | The definition, read-only | four `persists_*` true; three `*_hard_zero` true; `legacy_still_own_var` true; **`conflated` false**; **`touches_catalog` false**; `row_count_captures` **1**; `keeps_error_code` true; `still_calls_marking` true; ACL `{postgres,service_role}`; comments on all **15** columns, the three SQL row counts labelled as such, and `says_storage_api` true only for `attachments_physically_deleted` | all 14 source-level values as expected: four `persists_*` **true**; `queued_hard_zero` / `erased_hard_zero` / `failed_hard_zero` **true**; `legacy_still_own_var` **true**; **`conflated` false**; **`touches_catalog` false**; `row_count_captures` **1**; `keeps_error_code` **true**; `still_calls_marking` **true**; ACL `{postgres=X/postgres,service_role=X/postgres}`. Comments: **15** rows returned, `has_comment` true for every one; `says_row_count_or_legacy` true for exactly `tombstones_deleted`, `hidden_deleted`, `storage_orphans_deleted`; `says_storage_api` true for exactly `attachments_physically_deleted` and nothing else | PASS |
| L2 | A real run, knob CLOSED (appends 1 audit row; pre-check tombstones 0 first) | runlog **19**, status `completed`, error null, `marking_enabled` false, `marked_eligible` 0, `examined` 0, `skipped` 0, `queued` 0, `physically_deleted` 0, `deletion_failed` 0, `legacy_orphans` 0, `tombstones_deleted` 0; eligible 0, messages 370, catalog 37, journal 24 — read in a **separate statement** (K4's snapshot lesson) | pre-check `tombstones 0`, `expired_tombstones 0`, `messages 370`, knob `false`. `retention_run()` returned `status completed`, `storage_cleanup_contained true`, `tombstones_deleted 0`, `hidden_deleted 0`, `storage_orphans_deleted 0`, `attachment_marking` = the closed-knob document (`marked 0`, `reason knob_closed`, `marking_enabled false`, `rows_deleted 0`, `storage_api_called false`, `queued_for_worker 0`, `batch_limit 200`) **plus the three new jsonb keys** `attachments_queued_for_worker 0`, `attachments_physically_deleted 0`, `attachments_deletion_failed 0`. Separate-statement read: runlog **19**, `last_status completed`, `last_error` null, all seven new counters **0/false**, `legacy_orphans 0`, `tombstones_deleted 0`, eligible 0, messages **370**, catalog **37**, journal **24**. The audit row is **kept** (§7h.3) | PASS |
| L3 | **The acceptance** — a run that MARKS (self-rolling-back; the error text IS the evidence) | `enabled=true marked=1 exam=1 skip=0 queued=0 erased=0 failed=0 legacy=0 tomb=0 state=deletion_eligible cat=37 jrnl=24 msgs=370` — one mark recorded, and **zero** queued / physically deleted / failed / legacy orphans, so a mark was never reported as a deletion | **the error return IS the evidence**, verbatim: `PROBE-L3-ROLLBACK enabled=true marked=1 exam=1 skip=0 queued=0 erased=0 failed=0 legacy=0 tomb=0 state=deletion_eligible cat=37 jrnl=24 msgs=370` — an exact match to the pre-registered payload. **One object marked, and every erasure counter zero: a mark was not reported as a deletion.** `enabled=true` rather than `t` confirms the `::text` fix the §6h.6 rehearsal caught. Catalog **37** and journal **24** unmoved, messages **370**, tombstones **0**; the fixture, the knob flip, the marking and the audit row were all discarded by the intentional `raise` | PASS |
| L4 | Restoration | BASE-L except runlog **19** (L2's row is kept): probe_paths 0, knob `false`, registry 23, eligible 0, predicate 0, catalog 37, journal 24, messages 370, `history_nonzero` 0 | BASE-L exactly except runlog **19**: ledger 90, head `20270118121600`, `log_columns` 15, `commented_columns` 15, **`history_nonzero` 0** — the sharpest residue detector, proving L3's rollback discarded both the marked fixture and the knob flip — knob `false`, registry **23**, eligible **0**, predicate **0**, catalog **37**, journal **24**, messages **370**, tombstones **0**, probe_paths **0**. §7h.1 confirmed independently: refs **23**, runlog **19**, **`nonzero_counters` 0**, probe_paths 0, knob `false`. **No residue, so §7h.2 was not needed** | PASS |
| M0 | Preconditions (BASE-M) | ledger **91** head `20270118121700`, `report_fn` **1**, registry 23, predicate 0, refs 23, eligible 0, runlog **19**, config 4 keys with the marking knob `false`, catalog 37, journal 24, messages 370, tombstones 0, probe_paths 0 | ledger **91**, head **`20270118121700`**, `report_fn` **1**, registry **23**, predicate **0**, refs **23**, eligible **0**, runlog **19**, `retention_cfg` = the four keys with `retention_attachment_marking_enabled=false`, catalog **37**, journal **24**, messages **370**, tombstones **0**, probe_paths **0** — 14/14, and identical to the pre-deploy §2g.1 read except ledger/head/`report_fn`, so the deploy added exactly one function and moved nothing else | PASS |
| M1 | The definition, read-only | `definer` true, `volatility` `s`, `language` `sql`, `search_path_cfg` `{search_path=""}`, ACL `{postgres,service_role}`, `anon_exec`/`auth_exec` **false**, `svc_exec` true, **`body_writes` false**, **`body_reads_catalog` false**, `calls_predicate` true, `self_checks` true, **`selects_path_column` false**, **`selects_reference_id` false** | `definer` **true**, `volatility` **`s`** (STABLE), `language` **`sql`**, `search_path_cfg` **`{search_path=""}`**, ACL **`{postgres=X/postgres,service_role=X/postgres}`**, `anon_exec` **false**, `auth_exec` **false**, `svc_exec` **true**, **`body_writes` false**, **`body_reads_catalog` false**, `calls_predicate` **true**, `self_checks` **true**, **`selects_path_column` false**, **`selects_reference_id` false** — 14/14. The last two are redaction enforced at the source level: a column the body never names cannot reach the output | PASS |
| M2 | The report on live data (read-only; the owner's review document) | `scope` `registry_only`, `writes_performed` 0, `storage_objects_read` false, `registry_total` **23**, classification 0/0/0/**23** (candidate/not_uploaded/unknown/referenced), `cand_count` 0, `cand_predicate` 0, **`agrees` true**, `cand_by_bucket` `{}`, owners 0, bytes 0, `by_state` `{"uploaded": 23}`, `by_class` avatar 2 + dsar_export 1 + sticker 20, refs 23/23, marked 0/0, three knobs `false`, `would_mark` **0**, **`would_erase` 0**, `would_erase_bytes` 0, `would_call_api` false, `grace_applied` false, `grace_status` `open_adr_0070_decision_not_implemented`, `erase_reason` `no_worker_exists_see_p06_024_and_p06_029`, three blind-spot strings, and **`leaked_paths` 0 / `leaked_owner_uuids` 0 / `leaked_reference_ids` 0 / `contains_a_uuid` false** | all **38** selected fields matched: `scope` `registry_only`, `writes_performed` 0, `storage_objects_read` false, `registry_total` **23**, classification **0 / 0 / 0 / 23**, `cand_count` 0, `cand_predicate` 0, **`agrees` true**, **`cand_by_bucket` `{}`** — an empty object, not `null`, confirming in production the `coalesce` that guards `jsonb_object_agg` returning NULL over an empty set, owners 0, `null_owner` 0, bytes 0, `by_state` `{"uploaded": 23}`, `by_class` avatar **2** + sticker **20** + dsar_export **1**, refs total **23** / distinct_objects **23**, marked eligible 0 / queued 0, three knobs **false**, `would_mark` **0**, `would_delete_rows` 0, `would_queue` 0, **`would_erase` 0**, `would_erase_bytes` 0, `would_call_api` false, `grace_applied` false, `grace_status` `open_adr_0070_decision_not_implemented`, `erase_reason` `no_worker_exists_see_p06_024_and_p06_029`, the three blind-spot strings, and the redaction quartet **`leaked_paths` 0 / `leaked_owner_uuids` 0 / `leaked_reference_ids` 0 / `contains_a_uuid` false** over **1662** characters | PASS |
| M3 | **The candidate branch** (WRITE, self-rolling-back; the error text IS the evidence) | `PROBE-M3-ROLLBACK tot=24 cand=1 nu=0 uk=0 rf=23 pred=1 ag=true own=1 byt=2048 bkt=1 ers=0 gr=false lp=0 lo=0 rl=19` — one candidate described by count, bucket, account and bytes, still agreeing with the predicate, **still zero erased and no grace claimed**, and **not named** (lp=0, lo=0) | the block returned the expected **ERROR** and the payload was **character-for-character identical** to the pre-registered string: `PROBE-M3-ROLLBACK tot=24 cand=1 nu=0 uk=0 rf=23 pred=1 ag=true own=1 byt=2048 bkt=1 ers=0 gr=false lp=0 lo=0 rl=19` (135 chars, inside the ~250-char envelope), with `CONTEXT: PL/pgSQL function inline_code_block line 16 at RAISE` confirming the insert and the report call both ran before the intentional `raise` aborted the transaction. **This is the acceptance's candidate branch:** with one unreferenced object present the report says **one candidate**, in **one bucket**, spanning **one account** and **2048 bytes**, classification still **agreeing** with the predicate, still **zero objects erased** and **no grace claimed** — and it **does not name it**: `lp=0 lo=0` measured against a fixture whose path and owner uuid the probe itself wrote. `rl=19` proves the report appended no audit row | PASS |
| M4 | Restoration | BASE-M exactly: registry **23**, predicate 0, refs 23, eligible 0, runlog **19** (probe M appends nothing), knob `false`, catalog 37, journal 24, messages 370, probe_paths **0** | BASE-M **exactly**, 12/12: ledger 91, `report_fn` 1, registry **23**, predicate 0, refs 23, eligible 0, runlog **19**, `marking_knob` **false**, catalog 37, journal 24, messages 370, probe_paths **0** — the self-rollback discarded the fixture and the report appended nothing. §7i.1 re-verified the same set plus **`fixture_owner_rows` 0** (no row left under the fixture's owner uuid); **§7i.2 was never run** and nothing was deleted | PASS |
| 7f | Cleanup counts | references 3, registry 6 deleted; restoration registry 23, references 23, reserved 0, unreferenced 0, catalog 37, journal **24 unchanged**, probe paths 0, gate `'true'`, ledger 88, predicate 0 = BASE-J | references 3 + registry 6 deleted; restoration registry 23, references 23, reserved 0, unreferenced 0, catalog 37, journal 24 unchanged, probe paths 0, gate 'true', ledger 88, predicate 0 = BASE-J | PASS |
| 2h | §2h deploy (owner-run; **not observable from SQL**) | `db push` → ledger **92**; `deno check` clean; `deno test` **14 passed / 0 failed**; `functions deploy delete-queued-attachments` succeeded; `ATTACHMENT_DELETION_WORKER_SECRET` set | Owner-confirmed **and independently verified through the Supabase Management API**, which reaches what SQL cannot. `list_edge_functions` returns `delete-queued-attachments` with status **`ACTIVE`**, `version` **2**, **`verify_jwt` false** — matching `supabase/config.toml`, so the deploy really did use the repository's config — entrypoint `supabase/functions/delete-queued-attachments/index.ts`, `ezbr_sha256` `1a01a838b1f03aef33f77c2b67db6ab0c3d93147e00327ddf48e2f4b8eef608e`, created `2026-11-11 05:10:49.959Z`, updated `2026-11-11 05:25:22.630Z`. `list_secrets` confirms **`ATTACHMENT_DELETION_WORKER_SECRET` is present**, `updated_at 2026-11-11T05:10:48.742Z` — about **1.2 s before the function record was created**, so the secret existed before the first deploy, which is the order §2h.2 asks for. No secret value is recorded here or anywhere: the API returns a 64-hex **digest**, proven by `SUPABASE_URL`'s own value also being 64 hex, which no URL is. The timeline also places the deploy **after** the 03:00 UTC cron row that N0 found (`runlog` 20), so that row is unrelated to §2h. **`version 2` means the function was deployed twice**; all seven `SUPABASE_*` platform secrets carry `updated_at` exactly equal to the function's `updated_at` (`05:25:22.630Z`), which is the CLI re-injecting them on the second deploy — so the two events are one deploy, not a manual secret edit. **What still cannot be verified by any of this:** that the deployed bundle is byte-identical to the repository's `index.ts` (`body` is `null`; `ezbr_sha256` digests the compressed bundle, not the source file, and cannot be recomputed without Deno), and that the secret's value matches `/tmp/adw-secret.txt`. A wrong value surfaces only as `401 Unauthorized`, a missing one only as `500 Not configured` — so **N3.6 remains the first real test that the deployed function answers**. N0/N1 prove the database half; this row proves the function is deployed, active and configured with JWT verification off and a secret present. | PASS |
| N0 | Preconditions (BASE-N) | ledger **92** head `20270118121800`, `worker_fns` **3**, registry **23**, eligible **0**, queued **0**, confirmed **0**, `generation_set` **0**, `physical_known` **0**, refs **23**, predicate **0**, runlog **20**, config **five** keys with **both** attachment knobs `false`, catalog **37**, `catalog_versioned` **37**, `bucket_versioning` **`DISABLED`**, journal **24**, `journal_unknown` **24**, messages **370**, tombstones **0**, probe_paths **0** | ledger **92**, head **`20270118121800`**, `worker_fns` **3**, registry **23**, eligible **0**, queued **0**, confirmed **0**, `generation_set` **0**, `physical_known` **0**, refs **23**, predicate **0**, runlog **20**, config **five** keys with **both** attachment knobs `false`, catalog **37**, `catalog_versioned` **37**, `bucket_versioning` **`DISABLED`**, journal **24**, `journal_unknown` **24**, messages **370**, tombstones **0**, probe_paths **0** — every registered value exact, so the migration and all three functions are live and nothing has moved. **One deviation, diagnosed rather than accepted:** `runlog` read **20** where BASE-N was first written with **19**. The extra row is `started_at 2026-11-11 03:00:00.022539+00`, `status completed`, `error_message` null and **every counter zero** with `marking_enabled` false — the daily 03:00 UTC pg_cron run, which fired between the two reads. `20270118121800` appended nothing; the deploy changed data only by adding the knob row (`retention_config` 4 → 5). That row is also evidence FOR P06-033: a scheduled run with marking closed recorded `marked_eligible 0` / `physically_deleted 0` instead of claiming work it did not do. §6j.0 and every downstream expectation were re-baselined to 20 at the source. `retention_config_key_check` read back from `pg_constraint` lists exactly the five keys | PASS |
| N1 | The three definitions, read-only | all three: `definer` true, `language` `plpgsql`, `search_path_cfg` `{search_path=""}`, ACL `{postgres,service_role}`, `anon_exec`/`auth_exec` **false**, `svc_exec` true, **`mentions_catalog` false**, **`writes_catalog` false**, **`deletes_registry` false**; claim `reads_knob` true + `raises` true; outcome `reads_knob` false + `raises` true; dispatch `uses_pg_net` true + `reads_vault` true + `raises` false | all three functions, 15 fields each, **no deviation**: `definer` **true**, `language` **plpgsql**, `search_path_cfg` **`{search_path=""}`**, ACL **`{postgres=X/postgres,service_role=X/postgres}`**, `anon_exec` **false**, `auth_exec` **false**, `svc_exec` **true**, and the ADR 0070 step-4 properties **`reads_catalog` false**, **`writes_catalog` false**, **`deletes_registry` false** on all three — the worker cannot touch the Storage catalog or delete a registry row, which is what P06-029's premise depends on. Per function: claim `reads_knob` **true** + `raises` **true** (no pg_net, no Vault); outcome `reads_knob` false + **`raises` true** (the `P0001` outcome guard is live in production); dispatch `uses_pg_net` **true** + `reads_vault` **true** + `raises` **false**. Vault still holds only `notification_push_secret` and `notification_push_url`, so the optional dispatch pair was not created and `dispatch_attachment_deletion_worker()` will return `vault_secrets_missing` by design — probe N calls the Edge Function directly and does not need it | PASS |
| N2 | The closed knob, exercised (write-capable call, own approval) | `worker_enabled` **false**, `claimed` **0**, `claims` `[]`, `storage_api_called` **false**, `storage_objects_written` **0**, `rows_deleted` **0**, `reason` **`knob_closed`**; and the separate re-read is **identical to BASE-N** (registry 23, `not_uploaded` 0, `physical_known` 0, runlog 20, journal 24, catalog 37) | `claim_queued_attachment_deletions(1)` returned **13 keys**: `worker_enabled` **false**, `batch_limit` **1**, `examined` **0**, `claimed` **0**, `claims` **`[]`**, `skipped_referenced`/`skipped_state_changed`/`skipped_unknown_class`/`skipped_missing` all **0**, `storage_objects_written` **0**, `storage_api_called` **false**, `rows_deleted` **0**, `reason` **`knob_closed`**. **And no `generation_verified` key at all** — the function returns before reaching that branch, so the shape of the document itself proves the early exit. Separate-statement re-read (READ COMMITTED, so never in the same statement as the call): registry **23**, `not_uploaded` **0**, `physical_known` **0**, runlog **20**, journal **24**, catalog **37** — **identical to BASE-N on all six**. A write-capable function, called in production with the knob closed, wrote nothing | PASS |
| N3.1 | Fixture A uploaded by the owner (no SQL); fixture B **deliberately never uploaded** | 49 bytes at `chat-media/p06-probe-n/throwaway-a.bin`, `application/octet-stream`; B absent from the catalog | Owner-confirmed 2026-11-11: `wc -c` showed **49** and `curl` returned a JSON body. Verified from the catalog in N3.2 rather than taken on trust: `meta_size` **49**, `mimetype` **`application/octet-stream`**, `created_at 2026-11-11 05:38:54.759346+00`. B's absence is also verified there (`fixture_b_in_catalog` **0**), which is what makes B a genuine not-found case rather than an untested assumption | PASS |
| N3.2 | Fixture uploaded and visible in the catalog | `fixture_in_catalog` **1**, `with_version` **1**, `version_len` **36** | `fixture_in_catalog` **1**, `with_version` **1**, `version_len` **36** — a real object exists to erase, and it carries a per-object generation token. A supplementary read (beyond the registered block, read-only) confirmed `meta_size` **49**, matching the file the owner created and so confirming the 48 → 49 correction against production; `mimetype` **`application/octet-stream`**; `version_is_uuid` **true** (`version` is 36 chars and UUID-shaped) — which re-tests the generation-identity measurement on a brand-new object and finds the same thing: a UUID-shaped token exists even though `bucket_versioning` is `DISABLED`. `fixture_b_in_catalog` **0**; `catalog_total` **38**, exactly one more than BASE-N's 37, so the upload added one row and moved nothing else; `probe_paths_in_catalog` **1**; `registry` **23** and `journal` **24**, both unchanged — the fixture rows are not inserted yet, and an upload writes no journal row because the journal records deletions only | PASS |
| N3.3 | Two fixture registry rows in `deletion_eligible` | `INSERT 0 2`, then exactly one grouped row: `deletion_eligible` **2** | The `INSERT`'s command tag is not returned by the connector (it reports result sets only, so the call came back as `rows: []`), which is why §6j.3.3's confirm query is a **separate statement** and is the real evidence: exactly one grouped row, `deletion_eligible` **2**. A detail read then confirmed both fixtures are in the state the worker expects — `physical_state` **`unknown`**, `object_generation` **null** (deliberate: no guessed format), `size_bytes` **49** matching the catalog's `meta_size` for A, `content_type` **`application/octet-stream`**, and `physical_checked_at` / `deletion_confirmed_at` / `reservation_expires_at` all null. `refs` **0** for both, so neither is referenced and both are legitimately claimable. `registry_total` **25** = 23 + 2, and `still_uploaded` **23** — all 23 real objects untouched, in `uploaded`, exactly as before | PASS |
| N3.4 | **Blast radius before enabling** | `claimable` **2**, `claimable_fixtures` **2**, **`claimable_real` 0**, `claimable_referenced` **0**, `marking_knob` **`false`**, `worker_knob` **`false`** — if `claimable_real` ≠ 0, **stop** | all six exactly as registered: `claimable` **2**, `claimable_fixtures` **2**, **`claimable_real` 0**, `claimable_referenced` **0**, `marking_knob` **`false`**, `worker_knob` **`false`**. **The containment gate passed**, so the probe was permitted to continue: the set of rows a worker invocation could claim is precisely the two fixtures, and no real object is one knob-flip away from erasure. `eligible_total` **2** in the same read corroborates it from the other direction. This is the check that would have stopped the probe — had `claimable_real` been anything but 0, N3.5 would have opened the worker onto real data and the erasure would not have been throwaway | PASS |
| N3.5/N3.7 | Worker knob opened then closed | `UPDATE 1`, then `UPDATE 1`; `retention_cfg` = five keys with **both** attachment knobs `false` again | Pre-flight first, as §6j.3.5 now requires, and it passed **immediately before** opening: `cron.job` holds exactly three jobs — `metochat-reconcile-user-presence` (`* * * * *`), `purge_revoked_device_sessions` (`30 4 * * *`), `retention-daily` (`0 3 * * *` → `SELECT public.retention_run();`) — **none** naming the worker; `callers_of_dispatch` **0**; `callers_of_claim` **0**; `retention_run_reads_worker_knob` **false**. So the window between N3.5 and the owner's invocation was provably inert. Open: `retention_cfg` read back as five keys with `retention_attachment_worker_enabled=**true**` and `retention_attachment_marking_enabled=**false**` — the marking knob was never touched — at `updated_at 2026-11-11 05:49:21.996625+00`, with `claimable` **2** and **`claimable_real` 0** *while the knob was open*: containment holds in the enabled state too, not only in the closed one. Close: five keys with **both** attachment knobs **`false`** again at `updated_at 2026-11-11 05:51:29.340935+00`. Neither UPDATE's command tag is returned by the connector, so both were verified by separate-statement reads | PASS |
| N3.6 | **The erasure** — one invocation, two objects (own approval) | `claimed` **2** = `processed` **2**; `confirmed`+`missing`+`failed` = **2**; `outcomes_not_recorded` **0**; `storage_api_called` **true**; `storage_objects_written` **0**; `registry_rows_deleted` **0**; `generation_verified` **false**; `outcome_semantics_observed` **false**; **no path, service key or secret in the body**; one log line `claimed 2, confirmed N, missing N, failed N`. **Fill in the two statuses:** fixture A `http_status` ____ `outcome` ____; fixture B `http_status` ____ `outcome` ____. A **2xx for B is a FAIL of the classifier**, not a pass | **THE TWO NUMBERS — fixture A `http_status` **200**, `outcome` **`confirmed`**; fixture B `http_status` **400**, `outcome` **`missing`**.** B did **not** return a 2xx, so the pre-registered finding condition did not trigger, and the 400-with-a-body-naming-the-object branch fired in production for the first time without promoting B to `deleted_confirmed`. Every shape key matched: `worker_enabled` true, `batch_limit` 5, `examined` 2, `claimed` **2** = `processed` **2**, `confirmed` 1 + `missing` 1 + `failed` 0 = **2**, `outcomes_not_recorded` **0**, both objects `recorded: true`, `storage_api_called` **true**, `storage_objects_written` **0**, `registry_rows_deleted` **0**, `generation_verified` **false** (+ reason naming P06-034), `outcome_semantics_observed` **false**. **No object path, service key or secret anywhere in the body** — only `object_id` and `bucket_id`. The whole body is recorded verbatim in §6j.3.6. **Two things outstanding, recorded rather than glossed:** the dashboard **log line is owner-confirmed** as the single expected sentence with no path, key or secret, but is **not agent-verified** — neither the connector nor the sandbox has any route to Edge Function logs, so the response body's privacy is verified from the body while the log half rests on the owner's reading; and `outcome_semantics_note` still says the statuses have "not been observed yet", which this call made false — an honesty defect in emitted text, boxed as **P06-059** and left unfixed so the deployed bundle keeps matching the code just verified | PASS |
| N3.8 | Per-object result written | two grouped rows: `deleted_confirmed`/`confirmed`/`true`/`true`/1 **and** `deletion_queued`/`missing`/`false`/`true`/1 — the not-found object's physical truth recorded while its lifecycle is **left alone**; plus `fixture_in_catalog` **0**, `fixture_in_journal` **1**, `journal_state` **`unknown`**, `deleted_by_role` **______ (record it: first Storage-API-initiated trigger firing)** | two grouped rows exactly as registered — `deleted_confirmed`/`confirmed`/**true**/**true**/1 and `deletion_queued`/`missing`/**false**/**true**/1 — the not-found object's physical truth recorded with a timestamp while its lifecycle was left alone, which is ADR 0070's open permanent-failure decision made visible rather than defaulted. `fixture_in_catalog` **0**: the object **and** its catalog row are both gone, which is the whole difference between this worker and a SQL `DELETE`. `fixture_in_journal` **1**, `journal_state` **`unknown`**, and **`deleted_by_role` = `supabase_storage_admin`** — the first Storage-API-initiated firing of `journal_objects_delete`, naming the Storage API's own role where all 24 pre-existing rows say `postgres`, so the journal can now distinguish an API erasure from a hand-run delete. `catalog_total` **37** (38 after the upload, back to BASE-N after the erase) and `journal_total` **25** (24 → 25) | PASS |
| N4 | Restoration (BASE-N2) | registry **25**, eligible **0**, queued **1**, confirmed **1**, `generation_set` **0**, `physical_known` **2**, refs **23**, predicate **0**, runlog **20** (no audit row — recorded gap), five keys both closed, catalog **37**, `catalog_versioned` **37**, journal **25**, `journal_unknown` **25**, messages **370**, tombstones **0**, probe_paths **2** — and **no other difference** | **BASE-N2 exactly, all 21 fields, and no other difference** — ledger **92**, head `20270118121800`, `worker_fns` **3**, registry **25** (23 + the two fixtures, which are never deleted), eligible **0** (both claimed), queued **1** (fixture B), confirmed **1** (fixture A), `generation_set` **0** (the worker never fills it), `physical_known` **2**, refs **23**, predicate **0** (no real object became a candidate), **runlog 20** — a byte was erased and the retention run log does not know, confirming the recorded gap live rather than only in rehearsal — `retention_cfg` five keys both attachment knobs closed, catalog **37**, `catalog_versioned` **37**, `bucket_versioning` `DISABLED`, journal **25**, `journal_unknown` **25**, messages **370**, tombstones **0**, probe_paths **2**. Containment was total: every delta is one the table in §6j.4 predicted, and nothing outside the probe prefix moved | PASS |
| 7j | Probe N cleanup | `worker_knob` **`false`**, `marking_knob` **`false`**, `eligible` **0**, `probe_paths` **2**, `probe_confirmed` **1**, `probe_refs` **0**, registry **25**, runlog **20**, catalog **37**, journal **25**; `/tmp/adw-secret.txt` and `/tmp/throwaway-a.bin` removed; **no registry or journal row deleted** | §7j.1 all ten exactly: `worker_knob` **`false`**, `marking_knob` **`false`**, `eligible` **0**, `probe_paths` **2**, `probe_confirmed` **1**, `probe_refs` **0**, registry **25**, runlog **20**, catalog **37**, journal **25**. §7j.2's contingency was run and wrote **0 rows**, proven positively rather than inferred: `updated_at` still reads `2026-11-11 05:51:29.340935+00` (N3.7's close) against `db_now 2026-11-11 05:53:32.672161+00`, i.e. `update_is_stale` **true**, and `updated_by` is **null** as every knob write in this repository is. **No registry row and no journal row was deleted** (§7j.4): the two fixtures and the journal row are the only record that a byte was ever erased. §7j.3 is **owner-confirmed done**: `/tmp/adw-secret.txt` and `/tmp/throwaway-a.bin` were both removed, so the secret no longer sits on disk (rotation was never needed — the function reads it per request, not at boot) | PASS |

## 9. What a full PASS does and does not establish

**It would establish**, in the single project on the recorded PostgreSQL version: that a deferred constraint
trigger fires at commit and rolls the whole transaction back; that revoking EXECUTE does not stop it firing
for a client role; that both named conflict targets resolve; that the backfill's four-gap predicate
enumerates incomplete rows and its cursor makes progress; that `SECURITY DEFINER` with an empty
`search_path` works for `service_role` and is refused for client roles; that the registry rows carry
`physical_state = 'unknown'` and a message-derived `uploaded_at`; that the guard refuses an unregistered
path and accepts a registered one when the gate is open; and, from probe E, that a gated definer trigger on
`conversations` registers a group photo and its `conversation_group_photo` reference in the same
transaction, that it may read `storage.objects` metadata and call `storage.foldername`, that P06-009's
primitives are callable from inside it, that replacing a photo drops exactly one reference and leaves the
old object registered but unreferenced, that nothing at all is captured while the gate is closed, and that
the group-photo backfill's two-gap predicate progresses and reports honestly; and, from probe F, that the
URL discriminator recognises this project's public URL shape and strips a `?v=2` suffix, that it registers
**nothing** for an OAuth avatar or a third-party preview image, that all five holders capture on the writes
production actually performs (including a service-role UPDATE of `messages.link_preview` and an Edge-Function
write of `dsar_export_jobs.storage_path`), that one thumbnail can carry two references and lose them one at a
time without the object being touched, that `status = 'expired'` does **not** end a DSAR reference, that the
hard/soft asymmetry behaves as designed on both sides, and that the per-class backfill covers what the closed
gate missed while leaving external URLs out forever. On that evidence
**P06-004's, P06-005's and P06-006's boxes can be checked** in a later commit, citing this output, because
their acceptance ("live synthetic references are preserved and unknown objects are not guessed into
deletion"; "group photos no longer depend on an unrelated message-attachment row for lifetime"; "each class
has a reference owner and cleanup rule") would then have been observed rather than argued.

**It would not establish:** anything about Storage, since no bytes exist behind the probe paths and no worker
or Storage API call is involved — `physical_state` stays `unknown` and nothing here can advance it; anything
about volume, since this project holds 370 messages, 0 attachments, 0 previews and 0 group photos, so the
un-indexed message-side backfill loop and every trigger's per-row cost are measured at a scale that proves
nothing about a live app; concurrency, since two
simultaneous backfill runs and the registration race in `register_attachment_object` need a second session;
P00-099, which is about a trigger on the platform-owned `storage.objects` — probe E's and probe F's triggers
are on tables we own and only *read* the catalog, so neither can answer that question; or P06-009's acceptance,
because `send_message` still does not capture. **A full probe E does not make group photos safe**: it makes
them *registered*, and `retention_run()`'s sweep still consults only `message_attachments` and
`sticker_pack_items` (`20261108120000_retention_job.sql:165-177`), so until P06-036/P06-038/P06-061 replace
those direct-SQL erasure paths with registry transitions and a Storage API worker, a registry row protects
nothing on its own. Nor does it register photos that were replaced before the gate was ever opened
(§6a.9). It does not fix the three INC-002 erasure paths, does not meet SR-21, and does not move ADR 0070
off **Proposed**.

**Probe N (§6j) is different from every other probe in this runbook, and its PASS means something none of
the others can.** It is the only step that deletes a physical byte, and it is the only one whose expected
values are partly *unknown on purpose*: the two `http_status` numbers for a delete that succeeds and a
delete that finds nothing have never been observed in this project, so the probe exists to record them
rather than to confirm them. A full N therefore establishes, for the first time, that a Storage API delete
issued by an authorized server-only worker removed a real object, that its catalog row disappeared with it,
that the `journal_objects_delete` trigger fired on a Storage-initiated delete (and under which role), that
the outcome was captured per object with `physical_state` advanced and the registry row kept, and that a
not-found response was recorded as `missing` **without** being promoted to `deleted_confirmed`. It would
still **not** establish that retention erases anything in production: one throwaway fixture in one bucket,
one invocation, no concurrency, no retry, no lease expiry, no audit row in `retention_run_log`, no
generation match, the unauthorized branch untested against the live API, `attachments_physically_deleted`
still 0 for real data, both attachment knobs closed again afterwards, and the 24 pre-existing journal rows
untouched by the owner's `registry_only` scope decision. INC-002 and SR-21 stay unmet, and ADR 0070 stays
**Proposed**, until marking opens and the whole chain runs on real objects.

**A FAIL is also a result.** Record it and stop; do not patch a migration in place to make a probe pass.
Migrations in this repository are immutable, so a defect found here becomes a new reviewed migration and a new
audit entry. Note the asymmetry the owner's push creates: once §2 has run, the seven files **are** applied to
the only database, so a defect found afterwards cannot be un-applied by simply not pushing — it has to be
corrected forward by a new migration, and any damage it did in between is real. That is the strongest argument
for running the probes in this order and for keeping the gate closed except inside a probe step.
