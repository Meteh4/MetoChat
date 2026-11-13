# Isolated Supabase test environment — P00-055

> ## RETIRED — N/A by owner decision 2026-11-10. Do not follow this procedure.
>
> **The second project this document builds no longer exists.** Read-only confirmation on 2026-11-10:
> `GET /v1/projects/jvgmwgzewzoruiesfqdn` returns **`404 Resource has been removed`**, and `list_projects`
> returns exactly one project — `wflcfgmqwymgqnuuxwqc` (ap-northeast-2, PostgreSQL 17.11.0.002,
> ACTIVE_HEALTHY). The owner's decision, restated the same day: *"Metochat dev kullanılmayacak. Dev diye bir
> şey yok. tamamen aklından çıkart bunu lütfen. Uygulama henüz yayınlanmadığı için ana proje zaten dev
> görevi görüyor. İçerisindeki tüm veri vazgeçilebilir test verileri."*
>
> **Everything below is a historical record, kept rather than deleted so the reasoning stays traceable**
> (the owner chose retirement under an N/A banner over deletion). Concretely, what no longer holds:
>
> - The **two-project model** and the whole "production is never a target" rule. There is one project and it
>   **is** the target. Its data is expendable test data because the app is unreleased.
> - **Stage A / Stage B** and the parity argument behind them ("reproduce production exactly, then add the
>   journal deliberately"). With one project there is nothing to reproduce; by the owner's decision of
>   2026-11-10 the journal is applied **together** with the six P06 files.
> - **`tools/setup-dev-environment.sh` and `tools/apply-dev-stage-a.sh`**, which implement the held-file and
>   `EXPECTED_TOTAL` machinery described here. Both now refuse to run (`exit 2`) with the decision recorded
>   in their headers. Their constants describe the tree as it was, and the 13/13 stub-CLI evidence recorded
>   in AUDIT-078 refers to them **before** that hard stop was added.
> - The **78-vs-77 ordering trap** this document was written around. It is still a real trap, but in a
>   different shape: a checkout of `main` carries 76 files while the database now carries 84, so the danger
>   is no longer "a naive build lands one migration ahead" but "a stale checkout tries to re-apply what is
>   already there and fails on `create constraint trigger`, which has no `IF NOT EXISTS` form".
>
> **What replaces it:** `docs/qa/p06-isolated-verification-runbook.md` (whose filename is also historical),
> re-targeted to the single project — §1 verifies the target and captures a read-only census, §2 is the
> owner's `supabase db push` of all seven unapplied files, and §3–§6b are the probes, which the owner
> assigned to the **agent** to run through the connector with every expected value pre-registered. P00-055
> itself stays `[ ]` as an **N/A** task, not as pending work.
>
> Two rules from this document survive unchanged and still bind: **no production backup may be restored**
> into any project, and a **destructive operation needs its own explicit approval** with the exact target and
> consequences stated first — expendable data is not blanket authorization to delete it.

**Task:** P00-055. **Owner action.** The agent creates no project, spends no money, and performs no
write to any Supabase project.

**Why this exists.** Two reviewed changes currently have nowhere valid to run:

| Blocked task | What it needs to test | Why production cannot answer it |
| --- | --- | --- |
| P00-033 / P00-034 | The retention guard against synthetic live media | Already deployed production-first; the gate was accepted as a deviation under P00-096, not satisfied |
| P00-099 | The deletion journal's three runtime uncertainties | Its check (c) **deliberately forces a failure** to prove the delete aborts |

P00-099 is the decisive one. Its acceptance requires forcing a journal write to fail and confirming the
Storage delete is rolled back. The journal trigger is `AFTER DELETE FOR EACH ROW` on `storage.objects`
with **no EXCEPTION handler**, so a forced failure blocks **every** Storage deletion in the project.
Running that in production is not a test, it is an outage. This is why P00-055 was raised in priority.

## 0. Cost and limits — read before creating anything

Read from the vendor's own pricing page on 2026-11-09, not from a summary site:

- The **Free** plan allows a **limit of 2 active projects**. The production project is one, so a second
  project fits at **no cost**.
- Free projects are **paused after 1 week of inactivity**. A test project you stop touching will pause;
  restoring it is a dashboard action, not data loss. Do not mistake a paused project for a broken one.
- Free plan: 500 MB database, 1 GB file storage. Synthetic test data is far below both.

If the dashboard offers only a paid plan when you create the second project, **stop and report it** —
do not enter payment details to satisfy this runbook. Two secondary sources conflicted on whether the
free tier permits one or two *active* projects; the vendor page says two, and the vendor page wins.
Verify what your own account shows before relying on this.

## 0a. Rejected alternative — Supabase "Branches"

The dashboard offers a **Branches** feature that looks like exactly this task. It was evaluated and
rejected **for this account and these delivery rules**, not dismissed as a bad feature. Read from
Supabase's own pricing page and branching docs on 2026-11-09:

| Fact | Source | Consequence here |
| --- | --- | --- |
| Branching is **Pro and above**; the Free plan does not include it | vendor pricing FAQ | Requires a **$25/month** upgrade first |
| Each branch bills **$0.01344 per hour** | vendor pricing table | ~**$9.68/month** if left running (720 h) |
| Merging a branch **automatically deploys to production** | vendor branching docs | Conflicts with **ADR 0074** |
| Branches are **data-less by default** | vendor branching docs | Actually matches our isolation need |
| Free plan includes **2 projects**, explicitly suggested for dev + production | vendor pricing FAQ | The $0 path is the vendor's own recommendation |

**The decisive objection is not cost.** Supabase's branching workflow states that merging a branch into
the base project "automatically runs a deployment workflow to deploy your changes to production," and
the GitHub integration re-runs that workflow on every push. **ADR 0074 (Accepted, P00-060)** records the
owner's explicit standing decision: **no CI/CD, no continuous deployment, owner performs all deployment
manually.** Adopting branching would introduce precisely the automated production-deployment path that
decision rejected — and it would do so silently, as a side effect of choosing a test environment. That
is a delivery-model change, not a setup detail, so it cannot be made here.

**One point in branching's favour, recorded honestly:** a *dashboard* branch builds its schema from the
base project's **migration history**, which would reproduce production's 77 migrations and sidestep the
§2 ordering trap entirely. A *GitHub-connected* branch builds from repository migrations and would hit
the trap (all 78). So the dashboard variant is technically attractive. It still fails on plan cost and
on ADR 0074, and a second Free project reaches the same Stage A state with the §2 procedure.

**Also note:** the dashboard's **"Include data"** option copies production data into the branch (it
requires the PITR add-on). That is the same prohibited shortcut as restoring a production backup — see
§4. Do not enable it.

If the owner later upgrades to Pro **and** revisits ADR 0074, branching can be reconsidered on its
merits. Until then: **create a second Free project**, which is what the vendor itself recommends for a
dev/production split.

## 0b. Owner's actual environment — recorded 2026-11-09, SUPERSEDED 2026-11-10

The owner created the second project. Verified read-only through the connector **at that time**:

| Role as recorded 2026-11-09 | Name | Project ref | Region | Postgres | Status read 2026-11-10 |
| --- | --- | --- | --- | --- | --- |
| Production — "never a target" | metehan.soydan900@gmail.com's Project | `wflcfgmqwymgqnuuxwqc` | ap-northeast-2 | 17.11.0.002 | **the only project that exists, and now the only target** |
| Dev — "the only permitted target" | **MetoChat-Dev** | **`jvgmwgzewzoruiesfqdn`** | ap-northeast-1 | 17.11.0.018 | **DELETED — `404 Resource has been removed`** |

Both halves of that role assignment are now wrong, in opposite directions: the project that was never to be
touched is the only one left, and the one that was the only permitted target is gone. When it was deleted is
not recorded anywhere; only the observation is (read-only, 2026-11-10).

The dev project was confirmed **empty** before any command was issued: 0 public tables, 0 buckets,
0 auth users, **no `supabase_migrations.schema_migrations` table**, `pg_cron` not installed. Its one
public function was the platform default `rls_auto_enable`, not application schema. Stage A was then applied
to it and verified — work whose subject no longer exists, which is why the record is kept and labelled rather
than quietly removed.

**Two differences from production, recorded rather than glossed over:** the region differs
(ap-northeast-1 vs -2), which is irrelevant to these tests, and the Postgres patch level differs
(17.11.0.018 vs 17.11.0.002) on the same 17.11 minor. A patch-level difference is not expected to change
trigger or privilege behaviour, but if P00-099 produces a surprising result it is a candidate cause and
must be reported, not assumed away.

### The checkout trap

`main` carries **76** migrations. This branch carries **84** — the guard (`20270118120300`) and the
journal (`20270118120400`) exist only on the `arena/*` work branches, and the six P06 files
(`20270118120500` registry, `20270118120600` references, `20270118120700` capture, `20270118120800`
backfill, `20270118120900` group photos, `20270118121000` remaining classes) exist **only** on
`arena/39eca1a8-metochat`. An owner working from `main` would push 76 migrations, silently omitting the very
guard P00-033/034 must test, and Stage A would not reproduce production. The setup script therefore checks
for the guard file, for all seven unapplied files, and for the **84**-file count **before linking anything**.

The six P06 files are additionally **order-dependent**: `…120600` creates a foreign key into the table
`…120500` creates, `…120700`/`…120800` reference both, and `…120900`/`…121000` each depend on all four —
they insert into both tables, call two of `…120700`'s primitives, read its gate table and write the
`physical_state` column `…120800` adds. Applying a subset fails on unresolved relations, functions or columns, and a syntax
parse cannot detect that.

The count is a deliberate fingerprint of the tree Stage A expects. Both scripts keep the unapplied set in
one place (`UNAPPLIED` / `UNAPPLIED_VERSIONS` / `EXPECTED_TOTAL`), so **adding any further unapplied
migration requires updating those three values in the same commit** — otherwise Stage A either aborts on
the count or, worse, applies a file that is not in production.

## 0c. Stage A setup script — one copy-paste block

`tools/setup-dev-environment.sh` performs §3's Stage A preparation and **stops at the dry run**. It
never applies a migration: there is no `supabase db push` without `--dry-run` anywhere in it.

```bash
cd ~/AndroidStudioProjects/MetoChat
git remote
git switch arena/39eca1a8-metochat
bash tools/setup-dev-environment.sh
```

**Retired 2026-11-10:** the script itself now prints `STOP: this script is retired (N/A) by owner decision
2026-11-10.` and exits **2**, so this block is kept only as the historical shape of Stage A.

The owner fetches this repository by their own method; the `git` lines are the shape of the update, not a
required transport. Whatever fetches it, the checkout must contain all **84** migration files. `git remote`
prints the fetch remote's name rather than assuming it: on the owner's Mac that name is **`main`**, and
`git fetch origin …` fails there with `'origin' does not appear to be a git repository` (observed 2026-11-10).

What it guarantees, each **proven by a fake-CLI test** rather than asserted. The table was re-run in full
on 2026-11-09 after the P06-002 registry was added, with a stub `supabase` on `PATH` that never contacts
any database (AUDIT-073):

| Guard | Test result |
| --- | --- |
| Happy path: 84 present, all seven unapplied files held, 77 pending | exit 0, push called once with 77 |
| CLI links to production instead of dev | **exit 1**, refuses, no push call, nothing held yet |
| Dry run leaks the journal (`…120400`) | **exit 1**, refuses, **no push call** |
| Dry run leaks the P06-002 registry (`…120500`) | **exit 1**, refuses, **no push call** |
| Dry run leaks the P06-003 references (`…120600`) | **exit 1**, refuses, **no push call** |
| Dry run leaks the P06-009 capture (`…120700`) | **exit 1**, refuses, **no push call** |
| Dry run leaks the P06-004 backfill (`…120800`) | **exit 1**, refuses, **no push call** |
| Dry run leaks the P06-005 group photos (`…120900`) | **exit 1**, refuses, **no push call** |
| Dry run leaks the P06-006 remaining classes (`…121000`) | **exit 1**, refuses, **no push call** |
| Guard missing (owner on `main`) | **exit 1**, before linking — no `project-ref` file created |
| Registry / references / capture / backfill / group-photo / remaining-classes file missing | **exit 1**, before linking |
| Wrong file count (85 present) | **exit 1**, before linking |
| All seven held files restored on every abort | verified present (84), `git status` on `supabase/migrations/` clean |

All seven unapplied migrations are held in a temp directory and restored by an `EXIT`/`INT`/`TERM` trap,
so a failure or Ctrl-C cannot leave the repository missing a migration. The trap now removes its temp
directory with `rm -rf` instead of `rmdir`: the dry-run log lives in that directory, so the previous
`rmdir` always failed silently and leaked it. The path is one the script itself created with `mktemp -d`.

**After it prints its result, send the output back.** The actual push is the next deliberate step.

## 0d. Dry run reviewed — 2026-11-09

> **Superseded expectation, same day.** The run below was observed when the tree held **78** files and
> only the journal was unapplied. Later on 2026-11-09 the P06-002 registry
> (`20270118120500_attachment_object_registry.sql`) was added as a second unapplied file, so a fresh run
> must now report **79 present** and hold **two** files while still listing **77 pending**. The owner's
> recorded observations below are unchanged history, not the current expectation; only the counts and the
> held-file list moved. Nothing about production's ledger (77 applied, head `20270118120300`) changed.

The owner ran `tools/setup-dev-environment.sh`. Output verified:

- Branch `arena/5c0fb8bf-metochat`, **78** migrations present — the checkout trap did not trigger.
- The checkout **had been linked to production**; the script re-linked to dev and verified the ref.
  This is exactly the silent-target risk §1 warns about, observed in practice.
- Dry run listed **77** migrations ending at `20270118120300_retention_storage_safety_guard.sql`,
  with the journal absent. Journal restored on exit.

**Set comparison, not eyeballing.** The 77 versions in the dry run were compared programmatically
against production's `supabase_migrations.schema_migrations`: **exact match, zero difference in either
direction.** Stage A therefore reproduces production's schema history precisely.

**Extensions checked on dev before applying:** `pg_net` 0.20.4, `pg_trgm` 1.6, `pg_cron` 1.6.4 all
*available but not installed*; `supabase_vault` 0.3.1, `pgcrypto` 1.3, `uuid-ossp` 1.1 already installed.
The migrations create the first three themselves, so no manual extension step is needed. All three
`cron.schedule` call sites are guarded by an `if exists (pg_extension … pg_cron)` test, so with `pg_cron`
absent the push will **not** fail — it will simply leave retention unscheduled, which is what a test
project wants.

### CLI version note

The owner's CLI is **v2.122.0**, which printed:
`supabase db push will target the local database by default in the next major version. Pass --linked…`
Per the vendor's v3 migration guide, `--linked` is the v2 selector (v3 renames it `--remote`, and v2
rejects `--remote`). The apply script therefore passes **`--linked` explicitly**, which is correct on
v2.122.0 and keeps the hosted project targeted. **Do not upgrade to v3 mid-procedure** — finish Stage A
first, then upgrade deliberately and switch the flag.

## 0e. Stage A apply — the write step

`tools/apply-dev-stage-a.sh`. Same guards as the setup script, plus it re-asserts the dry run
immediately before writing, and confirms the migration directory is clean afterwards.

```bash
cd ~/AndroidStudioProjects/MetoChat
bash tools/apply-dev-stage-a.sh
```

Proven with a fake CLI, each case checked for whether a **write was attempted at all**:

| Case | Result |
| --- | --- |
| Happy path | exit 0, journal restored, tree clean |
| Links to production | exit 1, **no write attempted** |
| Dry-run count wrong | exit 1, **no write attempted** |
| Push fails mid-way | exit 1, journal still restored |

## 0f. Stage A APPLIED and verified — 2026-11-09

The owner ran `tools/apply-dev-stage-a.sh`; all 77 migrations applied to **dev only**. Verified read-only
through the connector afterwards:

| Check | Dev | Production | Verdict |
| --- | --- | --- | --- |
| Applied migrations | 77 | 77 | match |
| Ledger head | `20270118120300` | `20270118120300` | match |
| `retention_run` md5 / length | `9e8fee2800075a171e38d80ace4bed1c` / 2351 | same | match |
| `storage_deletion_journal` | absent | absent | correct — Stage B not run |
| Public tables / RLS-enabled | 34 / 34 | 34 / 34 | match |
| Buckets | avatars, chat-media, dsar-exports, link-previews, sticker-library | — | migration-created |
| Auth users | **0** | — | no real data imported |
| `pg_cron` | not installed | — | retention unscheduled, as intended |

**Production was not touched:** its ledger, `retention_run` hash, and absence of the journal are all
unchanged, and `retention_run_log` still holds 16 runs.

### The raw-hash comparison trap — and why it did not mean drift

A whole-schema fingerprint over `md5(pg_get_functiondef(...))` **differed** between the two projects
despite identical migration ledgers. Chasing it down rather than accepting or dismissing it:

| Layer of comparison | Result |
| --- | --- |
| Raw definition md5, all 150 public functions | **15 differ** |
| Same, excluding the platform function `rls_auto_enable` | 14 still differ |
| After stripping **all whitespace** | 2 of the 15 resolve; **13 still differ** |
| After stripping **comments and whitespace** | **all 13 match exactly** |

So: **134 functions byte-identical, 2 whitespace-only, 13 comment/formatting-only, and 0 executable-logic
differences** across all 149 application functions. Production stores those bodies with comments removed
and whitespace collapsed (`new.kind<>'system'` versus the file's `new.kind <> 'system'`); replaying the
migration files reproduces the commented form. The remaining difference, `rls_auto_enable`, is
**Supabase's own** function and differs with the platform patch level (17.11.0.018 vs .002), not with our
schema.

**Why this matters beyond tidiness.** `docs/qa/p00b-backend-inventory-runbook.md` §7a records production's
raw `definition_md5` values. Comparing those raw hashes against any freshly-built environment would
report **15 false drifts**. Provenance matching (P00-022a…e) must therefore compare
**comment-and-whitespace-normalised** bodies, or compare like-for-like against production only.

**Cause of the comment stripping: Unknown.** It is consistent with production having been populated
through a path that minified the SQL, or with the migration files being reformatted after they were
applied. Not investigated further, because the consequence is now bounded: the executable logic is
identical, which is what the test environment needs.

**P00-055 status:** the environment is built, isolated, and verified faithful. It still holds **0 auth
users**, so the synthetic accounts and synthetic media of §4 remain to be created before P00-034 can run.
The box stays open for that reason alone.

## 1. Create the project (browser, ~5 minutes)

1. <https://supabase.com/dashboard> → **New project**.
2. Name it something that cannot be confused with production, e.g. **`metochat-test`**.
3. Choose the **Free** plan. Region: the closest available; it does not need to match production
   (`ap-northeast-2`) because no test compares latency.
4. Generate a database password and store it in your password manager. You will need it only for
   direct `psql` access, which this runbook does not require.
5. Wait for provisioning, then copy the **project reference** from the URL:
   `https://supabase.com/dashboard/project/<PROJECT-REF>`.

**Record the two refs side by side before going further.** Every later command targets whichever
project is *linked*, and linking is silent:

| Role | Project ref |
| --- | --- |
| Production — **never** a target of this runbook | `wflcfgmqwymgqnuuxwqc` |
| Test — the only permitted target | `<paste the new ref>` |

## 2. The ordering trap — do not skip this section

A plain `supabase db push` against an empty project applies **all 84** local migrations in filename
order. The last eight are:

```
20270118120300_retention_storage_safety_guard.sql   <- in production
20270118120400_storage_deletion_journal.sql        <- NOT in production, unvalidated
20270118120500_attachment_object_registry.sql      <- NOT in production, P06-002, never executed
20270118120600_attachment_object_references.sql    <- NOT in production, P06-003, never executed
20270118120700_attachment_reference_capture.sql    <- NOT in production, P06-009, never executed
20270118120800_attachment_registry_backfill.sql    <- NOT in production, P06-004, never executed
20270118120900_group_photo_registration.sql        <- NOT in production, P06-005, never executed
20270118121000_remaining_media_class_registration.sql <- NOT in production, P06-006, never executed
```

Production's ledger head is `20270118120300` (77 applied). So a naive push produces a test project that
is **seven migrations ahead of production**, with the unvalidated journal and all six P06 files already
installed. Eight consequences:

- It is the wrong environment for **P00-033/P00-034**, which must test the guard *as production has it*.
- It silently performs **P00-099**'s deployment step before you have reviewed it, so the "does the
  trigger even get created on a platform-owned table?" question is answered by accident instead of by
  observation.
- It installs P06-002's `attachment_objects` before its constraints, partial indexes and grants have been
  reviewed against PostgreSQL 17 and before the owner approved applying it, so that approval would later
  be about a table that already exists rather than one that does not.
- It installs P06-003's `attachment_object_references` in the same unreviewed state — and that file has an
  `on delete restrict` foreign key **into** P06-002's table, so the two are order-dependent: applying
  P06-003 without P06-002 fails on an unresolved relation, which a syntax parse cannot detect.
- It attaches P06-009's two triggers to the **live** `message_attachments` table. The gate is seeded
  closed so they are no-ops, but "closed" is not "absent": from that moment every attachment insert
  registers a deferred event and every attachment delete fires the cleanup trigger, each doing one indexed
  gate lookup. That is a small, permanent per-row cost on the message write path, incurred by a file nobody
  approved applying — and its deferred-constraint-trigger behaviour is exactly what should be observed
  deliberately in an isolated project rather than discovered in production.

- It installs P06-004's two new columns on `attachment_objects` and a `SECURITY DEFINER` backfill function
  for message attachments. The columns themselves are inert (`physical_state` defaults to `unknown`) and
  the file never calls the function, so no row is backfilled — but the function would let `service_role`
  write registry rows derived from `message_attachments`, and an owner reviewing it *after* a naive push
  would be reviewing a file whose columns already exist rather than deciding whether to add them. It is
  also the fourth order-dependent file: it alters P06-002's table and inserts into P06-003's.
- It attaches P06-005's trigger to the **live** `conversations` table, where it fires on every conversation
  INSERT (direct chats included) and on every `group_photo_path` UPDATE. The gate is the same one P06-009
  seeds closed, so it reads the gate and returns — but that is one indexed lookup per conversation created,
  forever, from a file nobody approved applying. With the gate *open* it would also start writing registry
  and reference rows for group photos and would read `storage.objects` for their metadata, which is exactly
  the behaviour that should be observed deliberately in an isolated project. It is the fifth
  order-dependent file: it needs both tables, two of P06-009's primitives, its gate table and P06-004's new
  column.
- It attaches P06-006's **five** triggers to live tables, including the two hottest ones: `messages` (every
  INSERT, every UPDATE of `link_preview`, every DELETE) and `profiles` (every INSERT and UPDATE), plus
  `sticker_pack_items`, `dsar_export_jobs` and `link_preview_cache`. Each fires, reads the same closed gate
  and returns, so with the gate closed the cost is one indexed lookup per row event — but on `messages` that
  is per message sent, forever, from a file nobody approved applying. With the gate *open* it would also
  start writing registry and reference rows for avatars, stickers, exports and both link-preview holders,
  and would derive object paths out of public URLs. It is the sixth order-dependent file and depends on the
  same four as P06-005.

**Therefore: build the environment in two stages.** Stage A reproduces production exactly, holding **all
seven** unapplied files out of the tree; Stage B adds the journal deliberately, as P00-099. None of the
six P06 files is part of Stage B — applying each is its own owner approval, they must be applied in
version order, and no procedure here performs any of them. Running P06-004's, P06-005's or P06-006's
backfill is a separate approval again, since each is a data write rather than a schema change.

What to do *after* those approvals is a separate owner-run procedure:
`docs/qa/p06-isolated-verification-runbook.md`. It applies the six P06 files to the disposable dev project
deliberately (holding the journal out, so Stage B / P00-099 stays its own decision) and then observes the
runtime behaviour a syntax parse cannot check. It is part of neither Stage A nor Stage B.

## 3. Stage A — reproduce production (terminal, ~10 minutes)

Run from the repository root (the folder containing `supabase/`). Link **the test ref**:

```bash
supabase link --project-ref <TEST-PROJECT-REF>
supabase migration list --linked
```

**Stop and check the output.** `migration list --linked` prints the remote project's ledger. For a
brand-new project the Remote column must be **empty**. If it lists applied migrations, you are linked to
the wrong project — almost certainly production. Do not proceed; re-link.

Temporarily hold the journal migration out of the push, so Stage A ends exactly at production's head:

```bash
mkdir -p /tmp/metochat-held-migrations
mv supabase/migrations/20270118120400_storage_deletion_journal.sql /tmp/metochat-held-migrations/
supabase db push --dry-run
```

Read the dry run. It must list **77** pending migrations, ending at
`20270118120300_retention_storage_safety_guard`, and must **not** mention `20270118120400`. If it does,
stop.

```bash
supabase db push
supabase migration list --linked | tail -5
```

Then restore the file to the working tree immediately, whether or not the push succeeded:

```bash
mv /tmp/metochat-held-migrations/20270118120400_storage_deletion_journal.sql supabase/migrations/
git status --porcelain supabase/migrations/
```

That `git status` must print **nothing**. A missing migration file is a repository defect, not a test
setup step — do not commit its absence.

**Do not run `supabase config push`** unless you intend to overwrite the test project's auth settings
with `config.toml`, where Google and Apple are `enabled = false`. It is not needed for P00-033/034/099.

### 3a. What migrations do not do for you

Verified by reading the migration set, so these are not surprises later:

- **`pg_cron` is not created by any migration.** `20261108120000_retention_job.sql` checks for it and,
  if absent, raises a notice and skips scheduling. On a hosted project, enable it under
  **Database → Extensions → `pg_cron`**. Until you do, retention will not run on a timer — which is
  *preferable* in a test project, because you want to invoke it deliberately.
- **Extensions the migrations do create:** `pg_net`, `pg_trgm`, `supabase_vault`. No action needed.
- **Push secrets are comments, not code.** `20261016120000_notifications.sql` documents
  `vault.create_secret(...)` as a commented manual step. Push is out of scope here; leave it unset.
- **Buckets are created by migrations** (`avatars`, `chat-media`, `link-previews`, `sticker-library`,
  `dsar-exports`), so you do not need to create them by hand.
- **No migration hardcodes the production ref.** The only occurrences of `wflcfgmqwymgqnuuxwqc` in
  `supabase/` are in `functions/unfurl-link/index_test.ts` fixtures. The migration set is
  project-agnostic and safe to apply to a new project.

## 4. Synthetic data — no real user content

P00-055's acceptance is that procedures run "without production credentials or real user objects".
So: **do not restore a production backup into this project.** A backup copy would carry real user data
and real media into an environment whose safety comes from containing nothing real.

Create instead:

1. Two or three throwaway accounts with invented addresses you control.
2. A conversation between them.
3. A few **synthetic** media objects — generated images or arbitrary files, never copied from
   production — uploaded through the app or the Storage dashboard.

For P00-034 specifically, the acceptance names **synthetic live sealed media and a group photo**, both
of which must remain readable after retention runs.

## 5. Stage A verification — record these values

```sql
-- (1) ledger head must equal production's
select version, name from supabase_migrations.schema_migrations
order by version desc limit 3;

-- (2) the guard must be present and identical to production
select md5(pg_get_functiondef('public.retention_run'::regproc)) as definition_md5,
       length(pg_get_functiondef('public.retention_run'::regproc)) as body_len;

-- (3) the journal must NOT exist yet
select to_regclass('public.storage_deletion_journal') as journal_table;
```

Expected: head `20270118120300`; `definition_md5` = **`9e8fee2800075a171e38d80ace4bed1c`** and
`body_len` = **2351**, matching production exactly; `journal_table` = **NULL**.

If the hash differs, the test project is not reproducing production and P00-033/034 results would not
transfer. Report the actual hash rather than adjusting anything to make it match.

**P00-055 is satisfied at this point** (environment exists, isolated, synthetic data only). Record the
test ref and the three values above as its evidence. P00-033/P00-034 can now be performed here.

## 6. Stage B — hand over to P00-099

Only after Stage A is recorded, and only in the test project:

```bash
supabase migration list --linked | tail -3
supabase db push --dry-run
supabase db push
```

Expected: `migration list` shows `20270118120400` as **Local-only**, and `--dry-run` lists **exactly one**
pending migration, `20270118120400`. These blocks are comment-free because interactive zsh treats a pasted
`#` as an argument, not a comment (see the P06 runbook §1's note and AUDIT-080).

Then follow `docs/qa/storage-deletion-journal-runbook.md` §2 for the three runtime checks. Its check (c)
forces a journal failure on purpose — **that is the step that must never touch production.**

## 7. What to report back

- The **test project ref**, and confirmation it is distinct from `wflcfgmqwymgqnuuxwqc`.
- The three §5 values verbatim.
- Whether `pg_cron` was enabled, and whether retention is scheduled or manual.
- Anything the dashboard did differently from this runbook (plan offered, project limit reached,
  extension unavailable). Report the exact wording; do not work around it silently.

Attach an evidence ID per `docs/qa/manual-evidence-workflow.md`.

## 8. Boundary

This runbook creates an environment. It does **not** check P00-033, P00-034, or P00-099 — those are
separate procedures with their own acceptance, and an environment existing is not a test passing.
No production write, no production restore, no real user data, and no paid plan is authorised here.
