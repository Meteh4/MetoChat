// Rehearsal of the P06-033 probe L SQL, executed against PGlite BEFORE it is pasted at production.
//
// Why this exists: runbook §6h/§7h were written, not run. Every block below is extracted verbatim
// from the runbook file, so what is rehearsed is literally what will be pasted. A syntax error, a
// wrong column name or a wrong expected value must surface here, not against the live project.
//
// What is asserted and what is not:
//   * STRUCTURAL expectations are asserted (15 columns, 15 comments, the hard zeros, conflated=false,
//     touches_catalog=false, exactly one `get diagnostics`, L3's marked=1 with every erasure counter 0).
//     These do not depend on production data.
//   * DATA expectations are printed only (ledger, registry 23, catalog 37, journal 24, messages 370,
//     runlog 18/19). PGlite holds none of that; asserting it here would be meaningless.
//
// This is local rehearsal evidence. It is not production evidence and it does not close P06-033.

import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";

const CHAIN = [
  "20261108120000_retention_job.sql",
  "20261110120000_restrict_retention_job.sql",
  "20261129120000_preserve_message_hidden.sql",
  "20270118120300_retention_storage_safety_guard.sql",
  "20270118120400_storage_deletion_journal.sql",
  "20270118120500_attachment_object_registry.sql",
  "20270118120600_attachment_object_references.sql",
  "20270118120700_attachment_reference_capture.sql",
  "20270118121100_upload_reservation.sql",
  "20270118121400_attachment_deletion_candidates.sql",
  "20270118121500_retention_mark_deletion_candidates.sql",
  "20270118121600_retention_run_log_lifecycle_counts.sql",
];

const RUNBOOK = new URL("../../docs/qa/p06-isolated-verification-runbook.md", import.meta.url);
let checks = 0;
let failures = 0;

function ok(label, actual, expected) {
  checks++;
  const pass = String(actual) === String(expected);
  if (!pass) failures++;
  console.log(`  ${pass ? "ok  " : "FAIL"} ${label} = ${JSON.stringify(actual)}${pass ? "" : `  (expected ${JSON.stringify(expected)})`}`);
}
function note(label, actual) {
  console.log(`  ..   ${label} = ${JSON.stringify(actual)}   [production-only value, not asserted]`);
}
function section(title) {
  console.log(`\n== ${title} ==`);
}

// ---------------------------------------------------------------- extraction
const md = await readFile(RUNBOOK, "utf8");

function blocksUnder(header, next) {
  const start = md.indexOf(header);
  if (start < 0) throw new Error(`runbook header not found: ${header}`);
  const end = next ? md.indexOf(next, start + header.length) : md.length;
  if (end < 0) throw new Error(`runbook header not found: ${next}`);
  const body = md.slice(start, end);
  const out = [];
  const re = /```sql\n([\s\S]*?)```/g;
  let m;
  while ((m = re.exec(body)) !== null) out.push(m[1]);
  return out;
}

const L0 = blocksUnder("### 6h.0 Preconditions (read-only) — L0", "### 6h.1");
const L1 = blocksUnder("### 6h.1 The definition, read-only", "### 6h.2");
const L2 = blocksUnder("### 6h.2 A real run with the knob CLOSED", "### 6h.3");
const L3 = blocksUnder("### 6h.3 A run that MARKS", "### 6h.4");
const C71 = blocksUnder("#### 7h.1 Verify (read-only)", "#### 7h.2");
const C72 = blocksUnder("#### 7h.2 Contingency", "#### 7h.3");

ok("L0 blocks extracted", L0.length, 1);
ok("L1 blocks extracted", L1.length, 2);
ok("L2 blocks extracted", L2.length, 3);
ok("L3 blocks extracted", L3.length, 1);
ok("7h.1 blocks extracted", C71.length, 1);
ok("7h.2 blocks extracted", C72.length, 1);

// ---------------------------------------------------------------- apply chain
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
  create table public.message_attachments (storage_path text, thumbnail_path text);
  create table public.sticker_pack_items (storage_path text);
  create table storage.objects (
    id uuid primary key default gen_random_uuid(),
    bucket_id text not null,
    name text not null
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
console.log(`\napplied ${CHAIN.length} migrations`);

// PGlite applies raw SQL files and keeps no Supabase ledger, so L0's ledger/head sub-selects would
// fail on a missing relation. Emulate it — L0 is rehearsed for shape, and ledger/head stay note-only.
await db.exec(`create schema if not exists supabase_migrations;
               create table if not exists supabase_migrations.schema_migrations
                 (version text primary key, name text);`);
for (const name of CHAIN) {
  const v = name.slice(0, 14);
  await db.exec(`insert into supabase_migrations.schema_migrations (version, name)
                 values ('${v}', '${name.slice(15)}') on conflict (version) do nothing;`);
}

// Every probe block is MULTI-statement (`reset role;` then the query), so this must use exec —
// the simple query protocol — exactly like the connector does. db.query() prepares a statement and
// rejects more than one command with 42601, which is a harness bug, not a probe bug.
// exec returns one result set per statement; only the LAST is kept, mirroring the connector, which
// is also why §7h.2 stashes its counts in a GUC and reads them back in the same payload.
async function q(sql) {
  try {
    const res = await db.exec(sql.trim());
    const last = res[res.length - 1];
    return { rows: last && last.rows ? last.rows : [], results: res };
  } catch (e) {
    return { error: e };
  }
}

// ---------------------------------------------------------------- L0
section("L0 — preconditions (structure asserted, live data printed)");
{
  const { rows, error } = await q(L0[0]);
  if (error) { console.error(`  FAIL L0 did not execute: [${error.code}] ${error.message}`); failures++; }
  else {
    const r = rows[0];
    ok("log_columns", r.log_columns, 15);
    ok("commented_columns", r.commented_columns, 15);
    ok("history_nonzero", r.history_nonzero, 0);
    ok("probe_paths", r.probe_paths, 0);
    note("ledger", r.ledger); note("head", r.head); note("runlog", r.runlog);
    note("retention_cfg", r.retention_cfg); note("registry", r.registry);
    note("eligible", r.eligible); note("predicate", r.predicate);
    note("catalog", r.catalog); note("journal", r.journal);
    note("messages", r.messages); note("tombstones", r.tombstones);
  }
}

// ---------------------------------------------------------------- L1
section("L1 — retention_run() source-level assertions");
{
  const { rows, error } = await q(L1[0]);
  if (error) { console.error(`  FAIL L1 did not execute: [${error.code}] ${error.message}`); failures++; }
  else {
    const r = rows[0];
    ok("persists_enabled", r.persists_enabled, true);
    ok("persists_marked", r.persists_marked, true);
    ok("persists_examined", r.persists_examined, true);
    ok("persists_skipped", r.persists_skipped, true);
    ok("queued_hard_zero", r.queued_hard_zero, true);
    ok("erased_hard_zero", r.erased_hard_zero, true);
    ok("failed_hard_zero", r.failed_hard_zero, true);
    ok("legacy_still_own_var", r.legacy_still_own_var, true);
    ok("conflated", r.conflated, false);
    ok("touches_catalog", r.touches_catalog, false);
    ok("row_count_captures", r.row_count_captures, 1);
    ok("keeps_error_code", r.keeps_error_code, true);
    ok("still_calls_marking", r.still_calls_marking, true);
    // PGlite resolves grants against locally created roles, so the ACL string is NOT comparable to
    // production. L1 asserts the real value live: {postgres=X/postgres,service_role=X/postgres}.
    note("acl (not comparable to production)", r.acl);
  }
}
section("L1 — column comments");
{
  const { rows, error } = await q(L1[1]);
  if (error) { console.error(`  FAIL L1 comments did not execute: [${error.code}] ${error.message}`); failures++; }
  else {
    ok("comment rows returned", rows.length, 15);
    ok("every column has a comment", rows.every((r) => r.has_comment), true);
    const rowCountOnes = rows.filter((r) => r.says_row_count_or_legacy).map((r) => r.column_name).sort();
    ok("columns labelled as a SQL row count / legacy", rowCountOnes.join(","), "hidden_deleted,storage_orphans_deleted,tombstones_deleted");
    const apiOnes = rows.filter((r) => r.says_storage_api).map((r) => r.column_name);
    ok("columns whose comment mentions the Storage API", apiOnes.join(","), "attachments_physically_deleted");
  }
}

// ---------------------------------------------------------------- L2
section("L2 — a real run with the knob CLOSED");
{
  const pre = await q(L2[0]);
  if (pre.error) { console.error(`  FAIL L2 pre-check did not execute: [${pre.error.code}] ${pre.error.message}`); failures++; }
  else {
    const r = pre.rows[0];
    ok("pre-check tombstones", r.tombstones, 0);
    ok("pre-check expired_tombstones", r.expired_tombstones, 0);
    ok("pre-check marking_knob", r.marking_knob, "false");
  }
  const call = await q(L2[1]);
  if (call.error) { console.error(`  FAIL L2 retention_run() did not execute: [${call.error.code}] ${call.error.message}`); failures++; }
  else console.log(`  ..   retention_run() returned jsonb with ${Object.keys(call.rows[0].run_result).length} keys`);
  const back = await q(L2[2]);
  if (back.error) { console.error(`  FAIL L2 read-back did not execute: [${back.error.code}] ${back.error.message}`); failures++; }
  else {
    const r = back.rows[0];
    ok("last_status", r.last_status, "completed");
    ok("last_error", r.last_error, null);
    ok("marking_enabled", r.marking_enabled, false);
    ok("marked_eligible", r.marked_eligible, 0);
    ok("examined", r.examined, 0);
    ok("skipped", r.skipped, 0);
    ok("queued", r.queued, 0);
    ok("physically_deleted", r.physically_deleted, 0);
    ok("deletion_failed", r.deletion_failed, 0);
    ok("legacy_orphans", r.legacy_orphans, 0);
    ok("tombstones_deleted", r.tombstones_deleted, 0);
    note("runlog_now", r.runlog_now); note("eligible", r.eligible); note("messages", r.messages);
    note("catalog", r.catalog); note("journal", r.journal);
  }
}

// ---------------------------------------------------------------- L3
section("L3 — the acceptance: a run that MARKS (self-rolling-back; an ERROR is the expected result)");
{
  const { rows, error } = await q(L3[0]);
  if (!error) {
    console.error("  FAIL L3 returned a result set instead of raising — the intentional rollback did not fire");
    failures++;
  } else {
    ok("L3 raised (expected)", true, true);
    const msg = error.message.replace(/\n/g, " ");
    console.log(`  ..   payload: ${msg}`);
    const want = "enabled=true marked=1 exam=1 skip=0 queued=0 erased=0 failed=0 legacy=0 tomb=0 state=deletion_eligible";
    ok("payload carries the expected counters", msg.includes(want), true);
    ok("payload is prefixed for identification", msg.startsWith("PROBE-L3-ROLLBACK"), true);
    note("payload length vs the ~250-char client truncation", msg.length);
  }
  const after = await q(L0[0]);
  if (after.error) { console.error(`  FAIL post-L3 L0 did not execute: [${after.error.code}] ${after.error.message}`); failures++; }
  const r = (after.rows ?? [])[0] ?? {};
  ok("L3 left no fixture behind", r.probe_paths, 0);
  ok("L3 left the knob closed", r.retention_cfg.includes("retention_attachment_marking_enabled=false"), true);
  ok("L3 left no marked history", r.history_nonzero, 0);
}

// ---------------------------------------------------------------- 7h.1 / 7h.2
section("7h.1 — post-probe verification query");
{
  const { rows, error } = await q(C71[0]);
  if (error) { console.error(`  FAIL 7h.1 did not execute: [${error.code}] ${error.message}`); failures++; }
  else {
    const r = rows[0];
    ok("probe_paths", r.probe_paths, 0);
    ok("marking_knob", r.marking_knob, "false");
    ok("eligible", r.eligible, 0);
    ok("nonzero_counters", r.nonzero_counters, 0);
    note("runlog", r.runlog); note("registry", r.registry); note("refs", r.refs);
  }
}
section("7h.2 — contingency cleanup: the transaction-local GUC read-back must actually work");
{
  // Put a fixture in place so the DELETEs have something to do; this is the only case 7h.2 runs.
  await db.exec(`insert into public.attachment_objects (bucket_id, object_path, object_class, lifecycle_state, uploaded_at)
                 values ('chat-media','p06-probe-l/residue.bin','message_attachment','uploaded', now());`);
  // Both blocks in ONE call, because the connector sends a multi-statement payload as one implicit
  // transaction — which is the only reason an is_local GUC survives to the next statement.
  // §7h.2 is ONE fence holding both statements — which is exactly what gets pasted, and exactly why
  // the is_local GUC survives: a multi-statement simple query is one implicit transaction.
  const combined = C72[0];
  const out = await q(combined);
  if (out.error) {
    console.error(`  FAIL 7h.2 did not execute: [${out.error.code}] ${out.error.message}`); failures++;
  } else if (!out.rows || out.rows.length === 0) {
    console.error("  FAIL 7h.2 produced no readable result set"); failures++;
  } else {
    const v = out.rows[0].cleanup_result;
    console.log(`  ..   cleanup_result = ${JSON.stringify(v)}`);
    ok("GUC read-back is non-null in one implicit transaction", v !== null && v !== undefined, true);
    ok("registry rows deleted", String(v).includes("registry_rows_deleted=1"), true);
    ok("references deleted", String(v).includes("references_deleted=0"), true);
  }
  const after = await q(C71[0]);
  if (after.error) { console.error(`  FAIL post-7h.2 verify did not execute: [${after.error.code}] ${after.error.message}`); failures++; }
  else {
    const rr = (after.rows ?? [])[0] ?? {};
    ok("7h.2 restored probe_paths to 0", rr.probe_paths, 0);
    ok("7h.2 left the knob closed", rr.marking_knob, "false");
  }
}

console.log(`\nProbe-L rehearsal: ${checks} checks, ${failures} FAILURES (local, NOT production evidence).`);
process.exit(failures === 0 ? 0 : 1);
