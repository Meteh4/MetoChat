// Rehearsal of the P06-031 probe M SQL, executed against PGlite BEFORE it is pasted at production.
//
// Same discipline as rehearse-probe-l.mjs: the blocks are lifted verbatim out of the runbook, so what
// is rehearsed is literally what will be pasted, and a syntax error or a wrong expected value surfaces
// here instead of against the live project. The previous rehearsal caught a real false negative
// (`raise` renders a boolean as t/f), which is why this one exists rather than being skipped.
//
// Asserted: STRUCTURAL expectations that do not depend on production data (the function's volatility,
// definer, pinned search_path, revoked EXECUTE, no DML in the body, no storage.objects, the
// self-check against the predicate, source-level redaction, and M3's "described but not named").
// Printed only: live-data values (registry 23, predicate 0, refs 23, runlog 19, catalog 37), because
// PGlite's registry starts empty.
//
// Local rehearsal evidence. Not production evidence, and it does not close P06-031.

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
  // 20270118120800 skipped on purpose: a one-time backfill over the real message_attachments shape.
  "20270118121100_upload_reservation.sql",
  "20270118121400_attachment_deletion_candidates.sql",
  "20270118121500_retention_mark_deletion_candidates.sql",
  "20270118121600_retention_run_log_lifecycle_counts.sql",
  "20270118121700_attachment_deletion_dry_run_report.sql",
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
const M0 = blocksUnder("### 6i.0 Preconditions (read-only) — M0", "### 6i.1");
const M1 = blocksUnder("### 6i.1 The definition, read-only — M1", "### 6i.2");
const M2 = blocksUnder("### 6i.2 The report on live data, read-only — M2", "### 6i.3");
const M3 = blocksUnder("### 6i.3 The candidate branch, exercised — M3", "### 6i.4");
const M4 = blocksUnder("### 6i.4 Restoration — M4 (read-only)", "### 6i.5");
const C71 = blocksUnder("#### 7i.1 Verify (read-only)", "#### 7i.2");
// Bounded by the NEXT section, not by a distant landmark: §7j (probe N cleanup) was later inserted
// between §7i and §8, and a "## 8. Send this back" boundary silently swallowed its two SQL blocks. The
// expectation stays exactly as strict — one block, and one only.
const C72 = blocksUnder("#### 7i.2 Contingency", "### 7j. Probe N cleanup");
ok("M0 blocks extracted", M0.length, 1);
ok("M1 blocks extracted", M1.length, 1);
ok("M2 blocks extracted", M2.length, 1);
ok("M3 blocks extracted", M3.length, 1);
ok("M4 blocks extracted", M4.length, 1);
ok("7i.1 blocks extracted", C71.length, 1);
ok("7i.2 blocks extracted", C72.length, 1);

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

// PGlite applies raw SQL files and keeps no Supabase ledger, so M0/M4's ledger/head sub-selects would
// fail on a missing relation. Emulate it — same stub as rehearse-probe-l.mjs. M0's ledger and head are
// therefore rehearsed for SHAPE only (13 rows here, 91 live) and stay note-only, never asserted.
await db.exec(`create schema if not exists supabase_migrations;
               create table if not exists supabase_migrations.schema_migrations
                 (version text primary key, name text);`);
for (const name of CHAIN) {
  const v = name.slice(0, 14);
  await db.exec(`insert into supabase_migrations.schema_migrations (version, name)
                 values ('${v}', '${name.slice(15)}') on conflict (version) do nothing;`);
}

// Multi-statement blocks need the simple query protocol, exactly like the connector; only the LAST
// result set is kept, which is also what the connector returns.
async function q(sql) {
  try {
    const res = await db.exec(sql.trim());
    const last = res[res.length - 1];
    return { rows: last && last.rows ? last.rows : [] };
  } catch (e) {
    return { error: e };
  }
}

// ---------------------------------------------------------------- M0
section("M0 — preconditions (structure asserted, live data printed)");
{
  const { rows, error } = await q(M0[0]);
  if (error) { console.error(`  FAIL M0 did not execute: [${error.code}] ${error.message}`); failures++; }
  else {
    const r = rows[0];
    ok("report_fn exists", r.report_fn, 1);
    ok("probe_paths", r.probe_paths, 0);
    note("ledger", r.ledger); note("head", r.head); note("registry", r.registry);
    note("predicate", r.predicate); note("refs", r.refs); note("eligible", r.eligible);
    note("runlog", r.runlog); note("retention_cfg", r.retention_cfg);
    note("catalog", r.catalog); note("journal", r.journal); note("messages", r.messages);
  }
}

// ---------------------------------------------------------------- M1
section("M1 — the definition");
{
  const { rows, error } = await q(M1[0]);
  if (error) { console.error(`  FAIL M1 did not execute: [${error.code}] ${error.message}`); failures++; }
  else {
    const r = rows[0];
    ok("definer", r.definer, true);
    ok("volatility (s = STABLE)", r.volatility, "s");
    ok("language", r.language, "sql");
    // PGlite returns proconfig as a parsed array; the connector renders the same setting as
    // {search_path=""}. Both spellings are the pinned-empty search_path.
    ok("search_path pinned empty", r.search_path_cfg, ['search_path=""']);
    ok("anon_exec", r.anon_exec, false);
    ok("auth_exec", r.auth_exec, false);
    ok("svc_exec", r.svc_exec, true);
    ok("body_writes", r.body_writes, false);
    ok("body_reads_catalog", r.body_reads_catalog, false);
    ok("calls_predicate", r.calls_predicate, true);
    ok("self_checks", r.self_checks, true);
    ok("selects_path_column", r.selects_path_column, false);
    ok("selects_reference_id", r.selects_reference_id, false);
    note("acl (not comparable to production)", r.acl);
  }
}

// ---------------------------------------------------------------- M2
section("M2 — the report on an empty registry");
{
  const { rows, error } = await q(M2[0]);
  if (error) { console.error(`  FAIL M2 did not execute: [${error.code}] ${error.message}`); failures++; }
  else {
    const r = rows[0];
    ok("scope", r.scope, "registry_only");
    ok("writes_performed", r.writes_performed, "0");
    ok("storage_objects_read", r.storage_objects_read, "false");
    ok("registry_total", r.registry_total, "0");
    ok("classification.candidate", r.c_candidate, "0");
    ok("classification.excluded_not_uploaded", r.c_not_uploaded, "0");
    ok("classification.excluded_unknown_class", r.c_unknown_class, "0");
    ok("classification.excluded_referenced", r.c_referenced, "0");
    ok("all four buckets present", [r.c_candidate, r.c_not_uploaded, r.c_unknown_class, r.c_referenced].every((v) => v !== null), true);
    ok("agrees with the predicate", r.agrees, "true");
    ok("empty by_bucket renders {} not null", r.cand_by_bucket, "{}");
    ok("would_erase", r.would_erase, "0");
    ok("would_erase_bytes", r.would_erase_bytes, "0");
    ok("would_call_api", r.would_call_api, "false");
    ok("grace_applied", r.grace_applied, "false");
    ok("grace_status", r.grace_status, "open_adr_0070_decision_not_implemented");
    ok("erase_reason", r.erase_reason, "no_worker_exists_see_p06_024_and_p06_029");
    ok("blind_orphans", r.blind_orphans, "not_counted_see_p06_035");
    ok("blind_recon", r.blind_recon, "not_consulted_see_p06_034");
    ok("blind_catalog", r.blind_catalog, "not_read");
    ok("leaked_paths", r.leaked_paths, 0);
    ok("leaked_owner_uuids", r.leaked_owner_uuids, 0);
    ok("leaked_reference_ids", r.leaked_reference_ids, 0);
    ok("contains_a_uuid", r.contains_a_uuid, false);
    note("by_state", r.by_state); note("by_class", r.by_class); note("report_chars", r.report_chars);
  }
}

// ---------------------------------------------------------------- M3
section("M3 — the candidate branch (an ERROR is the expected result)");
{
  const { error } = await q(M3[0]);
  if (!error) { console.error("  FAIL M3 returned rows instead of raising — the rollback did not fire"); failures++; }
  else {
    const msg = error.message.replace(/\n/g, " ");
    console.log(`  ..   payload: ${msg}`);
    ok("M3 raised with the probe prefix", msg.startsWith("PROBE-M3-ROLLBACK"), true);
    // Structural half: the fixture is described by count and not by name, nothing is erased, and no
    // grace is claimed. tot/rf/rl are PGlite-specific (empty registry, no run-log rows) so they are
    // checked for shape only; production expects tot=24 rf=23 rl=19.
    for (const frag of ["cand=1", "nu=0", "uk=0", "pred=1", "ag=true", "own=1", "byt=2048",
                        "bkt=1", "ers=0", "gr=false", "lp=0", "lo=0"]) {
      ok(`payload carries ${frag}`, msg.includes(frag), true);
    }
    note("payload length vs the ~250-char truncation", msg.length);
  }
  const after = await q(M0[0]);
  if (after.error) { console.error(`  FAIL post-M3 M0 did not execute: ${after.error.message}`); failures++; }
  else {
    const r = (after.rows ?? [])[0] ?? {};
    ok("M3 left no fixture behind", r.probe_paths, 0);
    ok("M3 left the registry as it found it", r.registry, 0);
  }
}

// ---------------------------------------------------------------- M4 / 7i
section("M4 + 7i.1 — restoration queries execute");
{
  const m4 = await q(M4[0]);
  if (m4.error) { console.error(`  FAIL M4 did not execute: [${m4.error.code}] ${m4.error.message}`); failures++; }
  else {
    ok("M4 step discriminator present", m4.rows[0].step, "M4-restoration");
    ok("M4 probe_paths", m4.rows[0].probe_paths, 0);
    note("M4 runlog", m4.rows[0].runlog); note("M4 registry", m4.rows[0].registry);
  }
  const c71 = await q(C71[0]);
  if (c71.error) { console.error(`  FAIL 7i.1 did not execute: [${c71.error.code}] ${c71.error.message}`); failures++; }
  else {
    ok("7i.1 probe_paths", c71.rows[0].probe_paths, 0);
    ok("7i.1 marking_knob", c71.rows[0].marking_knob, "false");
  }
}
section("7i.2 — contingency cleanup: the transaction-local GUC read-back must work");
{
  await db.exec(`insert into public.attachment_objects
                   (bucket_id, object_path, object_class, lifecycle_state, uploaded_at)
                 values ('chat-media','p06-probe-m/residue.bin','message_attachment','uploaded', now());`);
  // One payload, because a multi-statement simple query is a single implicit transaction — the only
  // reason an is_local GUC survives to the following select.
  const out = await q(C72[0]);
  if (out.error) { console.error(`  FAIL 7i.2 did not execute: [${out.error.code}] ${out.error.message}`); failures++; }
  else {
    const v = (out.rows ?? [])[0]?.cleanup_result;
    console.log(`  ..   cleanup_result = ${JSON.stringify(v)}`);
    ok("GUC read-back is non-null", v !== null && v !== undefined, true);
    ok("registry row deleted", String(v).includes("registry_rows_deleted=1"), true);
    ok("references deleted", String(v).includes("references_deleted=0"), true);
  }
  const after = await q(C71[0]);
  if (after.error) { console.error(`  FAIL post-7i.2 verify did not execute: ${after.error.message}`); failures++; }
  else ok("7i.2 restored probe_paths to 0", (after.rows ?? [])[0]?.probe_paths, 0);
}

console.log(`\nProbe-M rehearsal: ${checks} checks, ${failures} FAILURES (local, NOT production evidence).`);
process.exit(failures === 0 ? 0 : 1);
