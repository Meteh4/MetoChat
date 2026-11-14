// Rehearsal of the P06-024 probe N SQL, executed against PGlite BEFORE it is pasted at production.
//
// Same discipline as rehearse-probe-l.mjs and rehearse-probe-m.mjs: the blocks are lifted verbatim out of
// the runbook, so what is rehearsed is literally what will be pasted. Two differences make this rehearsal
// do more work than the previous ones:
//
//   1. **The chain now includes `20270118120800`**, which the earlier rehearsals skipped. This worker
//      writes `physical_state`, and that column is added by 120800, so a rehearsal without it would
//      exercise a schema production does not have. Including it needed a fuller `message_attachments`
//      stub (`message_id`, `position`, `mime_type`, `size_bytes`), because 120800's
//      `attachment_backfill_status()` is `language sql` and its body IS validated at creation.
//   2. **The worker's SQL half is driven end to end**, not just parsed: open the knob, claim, record a
//      `confirmed` and a `missing` outcome, close the knob. That exercises the one thing no parser in
//      this repository can see — `attachment_objects_confirmed_at_check` is a BICONDITIONAL
//      (`lifecycle_state = 'deleted_confirmed'` iff `deletion_confirmed_at is not null`), so writing the
//      confirmation incorrectly raises `23514` at runtime.
//
// What is NOT rehearsed here, and must not be read as covered: the Edge Function's HTTP path (PGlite has
// no Storage API), the real `http_status` values (nobody has observed them — that is probe N's
// deliverable), `dispatch_attachment_deletion_worker()` (needs `pg_net` and `vault`, absent locally), and
// the `journal_objects_delete` trigger firing on a Storage-initiated delete (rehearsed below only against
// a local SQL delete, which is not the same thing).
//
// Local rehearsal evidence. Not production evidence, and it does not close P06-024.

import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";

// 120800 included on purpose this time — see the header. Everything else matches the working chain used
// by rehearse-probe-m.mjs.
const CHAIN = [
  "20261108120000_retention_job.sql",
  "20261110120000_restrict_retention_job.sql",
  "20261129120000_preserve_message_hidden.sql",
  "20270118120300_retention_storage_safety_guard.sql",
  "20270118120400_storage_deletion_journal.sql",
  "20270118120500_attachment_object_registry.sql",
  "20270118120600_attachment_object_references.sql",
  "20270118120700_attachment_reference_capture.sql",
  "20270118120800_attachment_registry_backfill.sql",
  "20270118121100_upload_reservation.sql",
  "20270118121400_attachment_deletion_candidates.sql",
  "20270118121500_retention_mark_deletion_candidates.sql",
  "20270118121600_retention_run_log_lifecycle_counts.sql",
  "20270118121700_attachment_deletion_dry_run_report.sql",
  "20270118121800_attachment_deletion_worker.sql",
];

const RUNBOOK = new URL("../../docs/qa/p06-isolated-verification-runbook.md", import.meta.url);
let checks = 0;
let failures = 0;
const norm = (v) => {
  if (v instanceof Date) return v.toISOString();
  if (Array.isArray(v)) return v.map(norm);
  if (v && typeof v === "object") {
    const o = {};
    for (const k of Object.keys(v).sort()) o[k] = norm(v[k]);
    return o;
  }
  return v;
};
function ok(label, actual, expected) {
  checks++;
  const pass = JSON.stringify(norm(actual)) === JSON.stringify(norm(expected));
  if (!pass) failures++;
  console.log(`  ${pass ? "ok  " : "FAIL"} ${label} = ${JSON.stringify(actual)}${pass ? "" : `  (expected ${JSON.stringify(expected)})`}`);
}
function note(label, actual) {
  console.log(`  ..   ${label} = ${JSON.stringify(actual)}   [production-only value, not asserted]`);
}
function section(t) { console.log(`\n== ${t} ==`); }

const md = await readFile(RUNBOOK, "utf8");
function blocksUnder(header, next) {
  const start = md.indexOf(header);
  if (start < 0) throw new Error(`runbook header not found: ${header}`);
  const end = next ? md.indexOf(next, start + header.length) : md.length;
  const out = [];
  const re = /```sql\n([\s\S]*?)```/g;
  let m;
  while ((m = re.exec(md.slice(start, end))) !== null) out.push(m[1]);
  return out;
}

const N0 = blocksUnder("### 6j.0 Preconditions (read-only) — N0", "### 6j.1");
const N1 = blocksUnder("### 6j.1 The definitions, read-only — N1", "### 6j.2");
const N2 = blocksUnder("### 6j.2 The closed knob, exercised", "### 6j.3");
const N32 = blocksUnder("#### 6j.3.2 Verify the upload landed (read-only)", "#### 6j.3.3");
const N33 = blocksUnder("#### 6j.3.3 Insert the two fixture registry rows", "#### 6j.3.4");
const N34 = blocksUnder("#### 6j.3.4 The blast radius", "#### 6j.3.5");
const N35 = blocksUnder("#### 6j.3.5 Open ONLY the worker knob", "#### 6j.3.6");
const N37 = blocksUnder("#### 6j.3.7 Close the knob again immediately", "#### 6j.3.8");
const N38 = blocksUnder("#### 6j.3.8 What the worker wrote, per object", "### 6j.4");
const C71 = blocksUnder("#### 7j.1 Verify (read-only)", "#### 7j.2");
const C72 = blocksUnder("#### 7j.2 Contingency — only if the worker knob is still open", "#### 7j.3");

// Selecting a block by POSITION is how this suite broke once already: §6j.3.5 gained a pre-flight read
// ahead of its UPDATE, so `N35[0]` silently became a SELECT, the knob never opened, and 38 assertions
// cascaded. Pick by content instead and fail loudly if the shape changes again.
function pickBlock(blocks, re, label) {
  const hit = blocks.filter((b) => re.test(b));
  if (hit.length !== 1) {
    checks++; failures++;
    console.log(`  FAIL ${label}: expected exactly 1 matching block, found ${hit.length}`);
    return blocks[0] ?? "";
  }
  return hit[0];
}

section("runbook extraction");
ok("N0 blocks extracted", N0.length, 1);
ok("N1 blocks extracted", N1.length, 1);
ok("N2 blocks extracted (call + separate re-read)", N2.length, 2);
ok("N3.2 blocks extracted", N32.length, 1);
ok("N3.3 blocks extracted (insert + grouped state)", N33.length, 2);
ok("N3.4 blocks extracted", N34.length, 1);
ok("N3.5 blocks extracted (pre-flight + open)", N35.length, 2);
const N35_PRE  = pickBlock(N35, /from cron\.job/i, "N3.5 pre-flight block");
const N35_OPEN = pickBlock(N35, /update\s+public\.retention_config/i, "N3.5 open-knob block");
ok("N3.7 blocks extracted (close + re-read)", N37.length, 2);
ok("N3.8 blocks extracted (registry + catalog/journal)", N38.length, 2);
ok("7j.1 blocks extracted", C71.length, 1);
ok("7j.2 blocks extracted", C72.length, 1);

const db = new PGlite();
await db.exec(`
  create role anon;
  create role authenticated;
  create role service_role;
  create schema storage;
  create table public.profiles (id uuid primary key);
  create table public.messages (id uuid primary key);
  create table public.message_tombstones (message_id uuid primary key, deleted_at timestamptz not null);
  create table public.message_hidden (
    user_id uuid not null references public.profiles(id) on delete cascade,
    message_id uuid not null references public.messages(id) on delete cascade,
    hidden_at timestamptz not null default now(),
    primary key (user_id, message_id)
  );
  -- Fuller than the earlier rehearsals: 120800's attachment_backfill_status() is LANGUAGE sql, so its
  -- body is validated at creation and needs message_id, position, mime_type and size_bytes to exist.
  create table public.message_attachments (
    message_id uuid,
    position smallint,
    storage_path text,
    thumbnail_path text,
    mime_type text,
    size_bytes bigint
  );
  create table public.sticker_pack_items (storage_path text);
  -- storage.objects carries every column 120400's delete trigger reads (old.version, old.owner,
  -- old.owner_id, old.metadata, old.created_at), so the trigger can actually fire locally.
  create table storage.objects (
    id uuid primary key default gen_random_uuid(),
    bucket_id text not null,
    name text not null,
    version text,
    owner uuid,
    owner_id text,
    metadata jsonb,
    created_at timestamptz not null default now()
  );
  -- N0 reads versioning_status; production reports DISABLED on all five buckets, mirrored here so the
  -- query shape is exercised rather than returning NULL over an empty table.
  create table storage.buckets (
    id text primary key,
    name text,
    public boolean,
    file_size_limit bigint,
    allowed_mime_types text[],
    versioning_status text,
    lifecycle_configuration jsonb,
    lifecycle_configuration_generation uuid
  );
  insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types, versioning_status)
  values ('avatars', 'avatars', true, 2097152, array['image/jpeg','image/png','image/webp'], 'DISABLED'),
         ('chat-media', 'chat-media', false, 52428800,
            array['image/*','video/*','audio/*','application/*','text/*'], 'DISABLED'),
         ('dsar-exports', 'dsar-exports', false, 104857600,
            array['application/zip','application/json'], 'DISABLED'),
         ('link-previews', 'link-previews', true, 2097152,
            array['image/jpeg','image/png','image/webp','image/gif'], 'DISABLED'),
         ('sticker-library', 'sticker-library', false, 5242880,
            array['image/png','image/webp','image/gif'], 'DISABLED');
`);
// `cron.job` is stubbed EMPTY because §6j.3.5's pre-flight block reads it, and the real migrations never
// create it here: 20261108120000 guards its `cron.schedule` behind "if pg_cron is not installed", which is
// the case under PGlite. Production has three jobs (reconcile-user-presence, purge_revoked_device_sessions,
// retention-daily) and none of them names the worker; that is a production-only fact, so the rehearsal
// asserts the two caller counts and the knob read, and treats `cron_jobs` as note-only.
await db.exec(`
  create schema if not exists cron;
  create table if not exists cron.job (
    jobid bigint primary key,
    jobname text,
    schedule text,
    command text
  );
`);
for (const name of CHAIN) {
  try {
    await db.exec(await readFile(new URL(`../../supabase/migrations/${name}`, import.meta.url), "utf8"));
  } catch (e) {
    console.error(`FAILED applying ${name}: [${e.code ?? "?"}] ${e.message}`);
    process.exit(1);
  }
}
console.log(`\napplied ${CHAIN.length} migrations (120800 included this time)`);

// PGlite keeps no Supabase ledger, so N0's ledger/head sub-selects need the same stub the earlier
// rehearsals used. Ledger and head are therefore rehearsed for SHAPE only (15 rows here, 92 live).
await db.exec(`create schema if not exists supabase_migrations;
               create table if not exists supabase_migrations.schema_migrations
                 (version text primary key, name text);`);
for (const name of CHAIN) {
  const v = name.slice(0, 14);
  await db.exec(`insert into supabase_migrations.schema_migrations (version, name)
                 values ('${v}', '${name.slice(15)}') on conflict (version) do nothing;`);
}

// Multi-statement blocks need the simple query protocol, exactly like the connector: `db.query` would
// reject them with 42601 "cannot insert multiple commands into a prepared statement", and every runbook
// block starts with `reset role;`. Only the LAST result set is kept, which is also what the connector
// returns — so a rehearsal that passes here behaves the same when pasted.
async function q(sql) {
  try {
    const res = await db.exec(sql.trim());
    const last = res[res.length - 1];
    return { rows: last && last.rows ? last.rows : [], affected: last ? (last.affectedRows ?? 0) : 0, error: null };
  } catch (e) {
    return { rows: [], affected: 0, error: e };
  }
}
// A block that fails to execute must be a loud FAIL here, not a cascade of `undefined` assertions: the
// whole point of the rehearsal is to catch runbook SQL errors before they reach production.
function reportError(r) {
  if (r.error) {
    checks++;
    failures++;
    console.log(`  FAIL block did not execute: [${r.error.code ?? "?"}] ${String(r.error.message).split("\n")[0]}`);
  }
}
const one = async (sql) => { const r = await q(sql); reportError(r); return r.rows[0] ?? {}; };
const rows = async (sql) => { const r = await q(sql); reportError(r); return r.rows; };
// Count columns are compared numerically on purpose: PGlite renders bigint as a JS number while the
// connector renders the same value as a JSON string, and the driver's rendering is not the property
// under test. The VALUE still has to be exact — this never widens an expectation.
const okCount = (label, actual, expected) => ok(label, Number(actual), Number(expected));

// --------------------------------------------------------------------------- N0
section("N0 preconditions (BASE-N shape; live-data counts differ locally and are note-only)");
const n0 = await one(N0[0]);
ok("N0 ledger (shape only)", n0.ledger, 15);
ok("N0 head", n0.head, "20270118121800");
ok("N0 worker_fns", n0.worker_fns, 3);
ok("N0 cfg has five keys", n0.retention_cfg.split(",").length, 5);
ok("N0 marking knob closed", n0.retention_cfg.includes("retention_attachment_marking_enabled=false"), true);
ok("N0 worker knob closed", n0.retention_cfg.includes("retention_attachment_worker_enabled=false"), true);
ok("N0 bucket_versioning", n0.bucket_versioning, "DISABLED");
okCount("N0 generation_set", n0.generation_set, 0);
okCount("N0 physical_known", n0.physical_known, 0);
okCount("N0 eligible", n0.eligible, 0);
okCount("N0 queued", n0.queued, 0);
okCount("N0 confirmed", n0.confirmed, 0);
okCount("N0 probe_paths", n0.probe_paths, 0);
okCount("N0 journal", n0.journal, 0);
// Live values are note-only (PGlite's registry starts empty). `runlog` live is a MOVING baseline: the
// daily 03:00 UTC pg_cron retention_run() appends a row, so it read 19 when BASE-N was first written and
// 20 at the read-only verification after §2h. The number here is a comment, never an assertion.
note("N0 registry/refs/predicate/runlog/catalog/messages (live: 23/23/0/20-or-more/37/370)",
  [n0.registry, n0.refs, n0.predicate, n0.runlog, n0.catalog, n0.messages]);

// --------------------------------------------------------------------------- N1
section("N1 definitions — the ADR 0070 step 4 properties, asserted on the real catalog");
const n1 = await rows(N1[0]);
ok("N1 returns three rows", n1.length, 3);
for (const r of n1) {
  ok(`${r.fn}: definer`, r.definer, true);
  ok(`${r.fn}: language`, r.language, "plpgsql");
  // proconfig::text renders as {"search_path=\"\""} — assert the raw element, not the rendering.
  ok(`${r.fn}: search_path pinned empty`, r.search_path_cfg, ['search_path=""']);
  ok(`${r.fn}: anon cannot execute`, r.anon_exec, false);
  ok(`${r.fn}: authenticated cannot execute`, r.auth_exec, false);
  ok(`${r.fn}: service_role can execute`, r.svc_exec, true);
  ok(`${r.fn}: no SQL statement reads storage.objects`, r.reads_catalog, false);
  ok(`${r.fn}: never writes storage.objects`, r.writes_catalog, false);
  ok(`${r.fn}: never deletes a registry row`, r.deletes_registry, false);
}
const byName = Object.fromEntries(n1.map((r) => [r.fn, r]));
ok("claim reads the knob", byName.claim_queued_attachment_deletions.reads_knob, true);
ok("claim has a guard that raises", byName.claim_queued_attachment_deletions.raises, true);
ok("claim does not use pg_net", byName.claim_queued_attachment_deletions.uses_pg_net, false);
ok("outcome does not re-read the knob", byName.record_attachment_deletion_outcome.reads_knob, false);
ok("outcome rejects an unknown vocabulary", byName.record_attachment_deletion_outcome.raises, true);
ok("dispatch uses pg_net", byName.dispatch_attachment_deletion_worker.uses_pg_net, true);
ok("dispatch reads Vault", byName.dispatch_attachment_deletion_worker.reads_vault, true);
ok("dispatch warns rather than raising", byName.dispatch_attachment_deletion_worker.raises, false);

// The trap this rehearsal caught, pinned so it cannot come back: `prosrc` keeps comments AND string
// literals, so a bare `~* 'storage\.objects'` reports TRUE for the claim function — its body says
// "no storage.objects read or write" in a comment and names `storage.objects.version` inside the
// `generation_reason` value it returns. That is a false positive, which is why N1 (like probe M's
// `body_reads_catalog`) matches a STATEMENT shape instead. Both halves are asserted so the distinction
// is documented by a passing test rather than by a memory.
const bare = await one(`select (p.prosrc ~* 'storage\\.objects') as mentions,
       (p.prosrc ~* '(from|join|into|update)[[:space:]]+storage\\.objects') as statement_shaped
from pg_proc p join pg_namespace n on n.oid = p.pronamespace
where n.nspname = 'public' and p.proname = 'claim_queued_attachment_deletions'`);
ok("a bare mention test WOULD be true (comments + the generation_reason literal)", bare.mentions, true);
ok("the statement-shaped test is false, which is the property that matters", bare.statement_shaped, false);

// --------------------------------------------------------------------------- N2
section("N2 the closed knob refuses to claim, and writes nothing");
const n2 = await one(N2[0]);
const claimClosed = n2.claim_with_knob_closed ?? {};
ok("N2 worker_enabled", claimClosed.worker_enabled, false);
ok("N2 batch_limit echoed", claimClosed.batch_limit, 1);
ok("N2 examined", claimClosed.examined, 0);
ok("N2 claimed", claimClosed.claimed, 0);
ok("N2 claims empty", claimClosed.claims, []);
ok("N2 storage_api_called", claimClosed.storage_api_called, false);
ok("N2 storage_objects_written", claimClosed.storage_objects_written, 0);
ok("N2 rows_deleted", claimClosed.rows_deleted, 0);
ok("N2 reason", claimClosed.reason, "knob_closed");
ok("N2 closed branch reports no generation claim", "generation_verified" in claimClosed, false);
const n2b = await one(N2[1]);
ok("N2 re-read: nothing moved",
  [n2b.registry, n2b.not_uploaded, n2b.physical_known, n2b.runlog, n2b.journal, n2b.catalog].map(Number),
  [0, 0, 0, 0, 0, 0]);

// --------------------------------------------------------------------------- N3.2/N3.3
section("N3.2/N3.3 the fixture rows (locally the catalog row is inserted rather than uploaded)");
// Production uploads through the Storage API; locally the catalog row is inserted so N3.2's query has
// something to find. The HTTP upload itself is not rehearsed — there is no Storage API here.
await db.exec(`insert into storage.objects (bucket_id, name, version, owner, metadata)
               values ('chat-media', 'p06-probe-n/throwaway-a.bin',
                       '06024000-0000-4000-8000-00000000aaaa', null,
                       '{"size": 49, "mimetype": "application/octet-stream"}'::jsonb);`);
const n32 = await one(N32[0]);
okCount("N3.2 fixture_in_catalog", n32.fixture_in_catalog, 1);
okCount("N3.2 with_version", n32.with_version, 1);
okCount("N3.2 version_len", n32.version_len, 36);

await db.exec(N33[0]);
const n33 = await rows(N33[1]);
const n330 = n33[0] ?? {};
ok("N3.3 one grouped row", n33.length, 1);
ok("N3.3 both fixtures are deletion_eligible", n330.lifecycle_state, "deletion_eligible");
okCount("N3.3 two rows in that state", n330.rows, 2);

// --------------------------------------------------------------------------- N3.4
section("N3.4 blast radius — rehearsal-only extra rows prove the guards, not the counts");
// Two extra rows that production does NOT have, added to exercise branches the two fixtures cannot:
// a REFERENCED eligible row (must be skipped) and an `uploaded` row (must not be claimed at all).
await db.exec(`
  insert into public.attachment_objects
      (id, bucket_id, object_path, object_class, owner_uuid, size_bytes,
       lifecycle_state, created_at, uploaded_at, state_changed_at)
  values ('06024000-0000-4000-8000-000000000003', 'chat-media', 'p06-probe-n/rehearsal-referenced-c.bin',
          'message_attachment', '06024000-0000-4000-8000-0000000000ff', 49,
          'deletion_eligible', now(), now(), now()),
         ('06024000-0000-4000-8000-000000000004', 'chat-media', 'p06-probe-n/rehearsal-uploaded-d.bin',
          'message_attachment', '06024000-0000-4000-8000-0000000000ff', 49,
          'uploaded', now(), now(), now());
  insert into public.attachment_object_references (object_id, reference_class, reference_id)
  values ('06024000-0000-4000-8000-000000000003', 'message_attachment', 'rehearsal/0');
`);
const n34 = await one(N34[0]);
okCount("N3.4 claimable (3 locally: 2 fixtures + the referenced one)", n34.claimable, 3);
okCount("N3.4 claimable_fixtures", n34.claimable_fixtures, 3);
okCount("N3.4 claimable_real is zero — nothing outside the probe prefix", n34.claimable_real, 0);
okCount("N3.4 claimable_referenced counts the guarded row", n34.claimable_referenced, 1);
ok("N3.4 marking knob still closed", n34.marking_knob, "false");
ok("N3.4 worker knob still closed", n34.worker_knob, "false");

// --------------------------------------------------------------------------- N3.5 + the claim
section("N3.5 knob open, then the lease — every condition re-verified under the lock");
// The pre-flight proves an open knob cannot erase autonomously. Under PGlite `cron_jobs` is NULL because
// cron.job is an empty stub, so only the three structural facts are asserted.
const pre35 = await one(N35_PRE);
okCount("N3.5 pre-flight: nothing calls dispatch_attachment_deletion_worker", pre35.callers_of_dispatch, 0);
okCount("N3.5 pre-flight: nothing calls claim_queued_attachment_deletions", pre35.callers_of_claim, 0);
ok("N3.5 pre-flight: retention_run() does not read the worker knob", pre35.retention_run_reads_worker_knob, false);
note("N3.5 pre-flight cron_jobs (production: three jobs, none naming the worker)", [pre35.cron_jobs]);

const n35 = await q(N35_OPEN);
reportError(n35);
ok("N3.5 update wrote one row", n35.affected, 1);
ok("N3.5 knob now reads true", (await one(`select value from public.retention_config
    where key = 'retention_attachment_worker_enabled'`)).value, "true");

const claim = (await one(`select public.claim_queued_attachment_deletions(5) as r`)).r ?? {};
ok("claim worker_enabled", claim.worker_enabled, true);
ok("claim examined all three eligible rows", claim.examined, 3);
ok("claim took exactly the two unreferenced fixtures", claim.claimed, 2);
ok("claim refused the referenced row", claim.skipped_referenced, 1);
ok("claim skipped nothing else", [claim.skipped_state_changed, claim.skipped_unknown_class, claim.skipped_missing], [0, 0, 0]);
ok("claim returned two identities", claim.claims.length, 2);
ok("claim returned the fixture paths", claim.claims.map((c) => c.object_path).sort(),
  ["p06-probe-n/never-uploaded-b.bin", "p06-probe-n/throwaway-a.bin"]);
ok("claim returned the buckets", claim.claims.map((c) => c.bucket_id), ["chat-media", "chat-media"]);
ok("claim returned a NULL generation rather than a guess", claim.claims.map((c) => c.object_generation), [null, null]);
ok("claim says the generation was not verified", claim.generation_verified, false);
ok("claim reports no Storage API call", claim.storage_api_called, false);
ok("claim reports no catalog write", claim.storage_objects_written, 0);
ok("claim reports no row deletion", claim.rows_deleted, 0);
ok("the lease moved both rows to deletion_queued",
  (await one(`select count(*)::text as n from public.attachment_objects
              where lifecycle_state = 'deletion_queued'`)).n, "2");
ok("the referenced row was NOT claimed",
  (await one(`select lifecycle_state from public.attachment_objects
              where id = '06024000-0000-4000-8000-000000000003'`)).lifecycle_state, "deletion_eligible");
ok("an `uploaded` row is not claimable by this worker",
  (await one(`select lifecycle_state from public.attachment_objects
              where id = '06024000-0000-4000-8000-000000000004'`)).lifecycle_state, "uploaded");

// --------------------------------------------------------------------------- the outcome half
section("outcome capture — what the Edge Function calls once per object");
const A = "06024000-0000-4000-8000-000000000001";
const B = "06024000-0000-4000-8000-000000000002";
const outcomeA = (await one(`select public.record_attachment_deletion_outcome(
    '${A}'::uuid, 'confirmed', 200) as r`)).r ?? {};
ok("A recorded", outcomeA.recorded, true);
ok("A physical_state", outcomeA.physical_state, "confirmed");
ok("A lifecycle completed", outcomeA.lifecycle_state, "deleted_confirmed");
ok("A lifecycle_transitioned", outcomeA.lifecycle_transitioned, true);
ok("A kept its registry row", outcomeA.registry_row_deleted, false);
ok("A wrote no catalog row", outcomeA.storage_objects_written, 0);

const outcomeB = (await one(`select public.record_attachment_deletion_outcome(
    '${B}'::uuid, 'missing', 404) as r`)).r ?? {};
ok("B recorded", outcomeB.recorded, true);
ok("B physical_state", outcomeB.physical_state, "missing");
ok("B lifecycle LEFT ALONE", outcomeB.lifecycle_state, "deletion_queued");
ok("B lifecycle_transitioned", outcomeB.lifecycle_transitioned, false);
ok("B says why it did not transition",
  outcomeB.lifecycle_left_alone_reason,
  "missing_and_failed_lifecycle_implication_is_the_open_adr_0070_permanent_failure_decision");

// The biconditional CHECK is the reason this rehearsal exists: it is invisible to a parser. Rows are
// selected BY ID rather than by position, because the two rehearsal-only guarded fixtures share the
// probe path prefix and shift any positional index (they did — this is the fix the rehearsal forced).
const rowA = await one(`select lifecycle_state, physical_state,
       (deletion_confirmed_at is not null) as has_confirmed_at,
       (physical_checked_at  is not null) as has_checked_at
from public.attachment_objects where id = '${A}'::uuid`);
const rowB = await one(`select lifecycle_state, physical_state,
       (deletion_confirmed_at is not null) as has_confirmed_at,
       (physical_checked_at  is not null) as has_checked_at
from public.attachment_objects where id = '${B}'::uuid`);
ok("A: deleted_confirmed carries deletion_confirmed_at (the biconditional CHECK holds)",
  [rowA.lifecycle_state, rowA.physical_state, rowA.has_confirmed_at, rowA.has_checked_at],
  ["deleted_confirmed", "confirmed", true, true]);
ok("B: deletion_queued has no deletion_confirmed_at (and the biconditional holds the other way)",
  [rowB.lifecycle_state, rowB.physical_state, rowB.has_confirmed_at, rowB.has_checked_at],
  ["deletion_queued", "missing", false, true]);
// Rows the claim REFUSED must be untouched: no physical check, no state change.
const untouched = await rows(`select lifecycle_state, physical_state,
       (physical_checked_at is not null) as has_checked_at
from public.attachment_objects
where object_path like 'p06-probe-n/rehearsal-%'
order by object_path`);
ok("the referenced row is still deletion_eligible and was never checked",
  [untouched[0]?.lifecycle_state, untouched[0]?.physical_state, untouched[0]?.has_checked_at],
  ["deletion_eligible", "unknown", false]);
ok("the uploaded row is still uploaded and was never checked",
  [untouched[1]?.lifecycle_state, untouched[1]?.physical_state, untouched[1]?.has_checked_at],
  ["uploaded", "unknown", false]);

// A duplicate report must be inert, not a second success.
const dup = (await one(`select public.record_attachment_deletion_outcome(
    '${A}'::uuid, 'confirmed', 200) as r`)).r ?? {};
ok("a duplicate outcome is refused", dup.recorded, false);
ok("a duplicate outcome says why", dup.reason, "not_claimed");
ok("a duplicate outcome reports the real state", dup.lifecycle_state, "deleted_confirmed");

// An unrecognised Storage response must be unrecordable — this is the "every result is checked" half.
let r = await q(`select public.record_attachment_deletion_outcome('${B}'::uuid, 'unknown', 404)`);
ok("an outcome outside the vocabulary raises", r.error !== null, true);
ok("the raise names the accepted vocabulary", /confirmed, missing, failed/.test(r.error?.message ?? ""), true);
ok("the raise carries SQLSTATE 23514-family P0001", r.error?.code, "P0001");
r = await q(`select public.record_attachment_deletion_outcome('${B}'::uuid, 'success', 200)`);
ok("a plausible-sounding 'success' is still rejected", r.error !== null, true);
r = await q(`select public.record_attachment_deletion_outcome('${B}'::uuid, 'CONFIRMED', 200)`);
ok("the vocabulary is case-sensitive, so 'CONFIRMED' is rejected too", r.error !== null, true);
ok("B is unchanged after all three rejections",
  (await one(`select physical_state || '/' || lifecycle_state as s from public.attachment_objects
              where id = '${B}'::uuid`)).s, "missing/deletion_queued");
r = await q(`select public.record_attachment_deletion_outcome(null, 'confirmed', 200)`);
ok("a null object id raises", r.error !== null, true);
ok("a non-existent object is reported, not raised",
  (await one(`select public.record_attachment_deletion_outcome(
      '06024000-0000-4000-8000-0000000000ee'::uuid, 'confirmed', 200) as r`)).r.reason,
  "object_not_in_registry");

// The batch-limit guard.
for (const bad of [0, -1, 5001]) {
  r = await q(`select public.claim_queued_attachment_deletions(${bad})`);
  ok(`p_batch_limit ${bad} is refused`, r.error !== null, true);
}
r = await q(`select public.claim_queued_attachment_deletions(null)`);
ok("a NULL batch limit falls back to the default instead of raising", r.error, null);

// --------------------------------------------------------------------------- N3.7
section("N3.7 knob closed again");
const n37 = await q(N37[0]);
reportError(n37);
ok("N3.7 update wrote one row", n37.affected, 1);
ok("knob reads false again", (await one(`select value from public.retention_config
    where key = 'retention_attachment_worker_enabled'`)).value, "false");
const n37b = await one(N37[1]);
ok("five keys, both attachment knobs closed",
  [n37b.retention_cfg.split(",").length,
   n37b.retention_cfg.includes("retention_attachment_marking_enabled=false"),
   n37b.retention_cfg.includes("retention_attachment_worker_enabled=false")],
  [5, true, true]);
ok("a closed knob claims nothing even with a queued row present",
  (await one(`select public.claim_queued_attachment_deletions(5) as r`)).r.claimed, 0);

// --------------------------------------------------------------------------- N3.8
section("N3.8 the per-object result, read back with the runbook's own block");
const n38 = await rows(N38[0]);
// Four groups locally, two in production: the rehearsal-only guarded rows share the probe prefix. The
// runbook's expected two groups are looked up BY KEY rather than by position, and the two extra groups
// are asserted to be untouched, which is the containment property the extras exist to prove.
ok("N3.8 grouped rows (4 locally: 2 fixtures + 2 rehearsal-only guarded rows)", n38.length, 4);
const groups = Object.fromEntries(n38.map((r) => [`${r.lifecycle_state}/${r.physical_state}`, r]));
ok("N3.8 the confirmed group exists with both timestamps",
  [groups["deleted_confirmed/confirmed"]?.has_confirmed_at,
   groups["deleted_confirmed/confirmed"]?.has_checked_at,
   Number(groups["deleted_confirmed/confirmed"]?.rows)],
  [true, true, 1]);
ok("N3.8 the missing group exists, lifecycle untouched, checked but NOT confirmed",
  [groups["deletion_queued/missing"]?.has_confirmed_at,
   groups["deletion_queued/missing"]?.has_checked_at,
   Number(groups["deletion_queued/missing"]?.rows)],
  [false, true, 1]);
ok("N3.8 the refused rows are still unknown and unconfirmed",
  [groups["deletion_eligible/unknown"]?.has_confirmed_at, groups["deletion_eligible/unknown"]?.has_checked_at,
   groups["uploaded/unknown"]?.has_confirmed_at, groups["uploaded/unknown"]?.has_checked_at],
  [false, false, false, false]);
note("N3.8 production expects exactly two groups: deleted_confirmed/confirmed and deletion_queued/missing",
  Object.keys(groups).sort());

// The second N3.8 block reads the catalog and the journal. Locally the fixture's catalog row is still
// present, because nothing here performed an HTTP delete — this asserts the QUERY runs and the journal is
// still empty, and the real values (catalog 0, journal 1) are production-only.
const n38b = await one(N38[1]);
okCount("N3.8b locally the fixture is still in the catalog — no HTTP delete happened here", n38b.fixture_in_catalog, 1);
okCount("N3.8b locally the journal is still empty", n38b.fixture_in_journal, 0);
note("N3.8b production expects fixture_in_catalog 0 and fixture_in_journal 1",
  [n38b.fixture_in_catalog, n38b.fixture_in_journal]);

// --------------------------------------------------------------------------- the journal trigger
section("the journal trigger, exercised locally against a SQL delete (not a Storage API delete)");
// 120300's guard requires this setting before storage.objects may be deleted; production needs it too.
await db.exec(`select set_config('storage.allow_delete_query', 'true', true);`);
await db.exec(`delete from storage.objects where name = 'p06-probe-n/throwaway-a.bin';`);
const jrnl = await rows(`select bucket_id, object_name, physical_state, object_version, size_bytes,
       mime_type, deleted_by_role
from public.storage_deletion_journal order by deleted_at`);
ok("the delete trigger fired and wrote one journal row", jrnl.length, 1);
const j0 = jrnl[0] ?? {};
ok("journal row bucket", j0.bucket_id, "chat-media");
ok("journal row starts unknown", j0.physical_state, "unknown");
ok("journal row kept the version from old.version", j0.object_version, "06024000-0000-4000-8000-00000000aaaa");
okCount("journal row read size from metadata", j0.size_bytes, 49);
ok("journal row read mimetype from metadata", j0.mime_type, "application/octet-stream");
note("journal deleted_by_role (production will name whatever role Storage uses — unobserved)",
  j0.deleted_by_role);

// --------------------------------------------------------------------------- N4 / 7j
section("N4 restoration shape (rehearsal counts include the two extra guarded fixtures)");
const n4 = await one(N0[0]);
okCount("N4 confirmed", n4.confirmed, 1);
okCount("N4 queued (fixture B, deliberately unreconciled)", n4.queued, 1);
okCount("N4 eligible (the referenced row is still eligible)", n4.eligible, 1);
okCount("N4 physical_known", n4.physical_known, 2);
okCount("N4 generation_set is still zero — the worker never fills it", n4.generation_set, 0);
okCount("N4 runlog is still zero — the worker writes no audit row", n4.runlog, 0);
okCount("N4 registry grew by the fixtures only", n4.registry, 4);
okCount("N4 refs unchanged", n4.refs, 1);
okCount("N4 journal", n4.journal, 1);
okCount("N4 catalog after the local delete", n4.catalog, 0);
ok("N4 knob closed", n4.retention_cfg.includes("retention_attachment_worker_enabled=false"), true);
note("N4 probe_paths (production expects 2; rehearsal has 4)", n4.probe_paths);

section("7j cleanup verification");
const c71 = await one(C71[0]);
ok("7j.1 worker knob closed", c71.worker_knob, "false");
ok("7j.1 marking knob closed", c71.marking_knob, "false");
okCount("7j.1 probe_confirmed", c71.probe_confirmed, 1);
okCount("7j.1 probe_refs", c71.probe_refs, 1);
okCount("7j.1 runlog", c71.runlog, 0);
note("7j.1 eligible / probe_paths / registry / catalog / journal (production: 0 / 2 / 25 / 37 / 25)",
  [c71.eligible, c71.probe_paths, c71.registry, c71.catalog, c71.journal]);

// The contingency must be inert once the knob is already closed: `and value = 'true'` writes zero rows.
const c72 = await q(C72[0]);
reportError(c72);
ok("7j.2 contingency writes zero rows when the knob is already closed", c72.affected, 0);
ok("7j.2 knob still false", (await one(`select value from public.retention_config
    where key = 'retention_attachment_worker_enabled'`)).value, "false");

// --------------------------------------------------------------------------- privilege shape
section("client roles cannot drive the worker");
for (const fn of ["claim_queued_attachment_deletions(1)",
                  "record_attachment_deletion_outcome('06024000-0000-4000-8000-000000000001'::uuid, 'confirmed', 200)",
                  "dispatch_attachment_deletion_worker()"]) {
  const allowed = await one(`select has_function_privilege('authenticated',
      (select p.oid from pg_proc p join pg_namespace n on n.oid = p.pronamespace
        where n.nspname = 'public'
          and p.proname = '${fn.split("(")[0]}'
        limit 1), 'execute') as allowed`);
  ok(`authenticated has no EXECUTE on ${fn.split("(")[0]}`, allowed.allowed, false);
}
// And the registry itself still has no delete grant for client roles.
ok("authenticated cannot delete registry rows",
  (await one(`select has_table_privilege('authenticated', 'public.attachment_objects', 'delete') as p`)).p,
  false);

console.log(`\n${checks} checks, ${failures} FAILURES`);
if (failures > 0) process.exit(1);
console.log("rehearse-probe-n: PASS (local PGlite rehearsal — NOT production evidence)");

// PGlite keeps a WASM runtime alive; close it explicitly so the process exits on its own result rather
// than on whatever teardown does. Without this the run printed PASS and still exited 100.
await db.close();
