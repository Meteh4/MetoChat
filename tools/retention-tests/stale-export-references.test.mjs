// P06-038 backlog pass: an export that expired before the cleanup existed keeps its reference, so its registry row is stuck.
//
// The live case: job `expired`, `expires_at` in the past, `physical_state='missing'`, bucket empty, registry row still `uploaded`,
// and no candidate because the reference row is still there. The pass releases exactly those references and nothing else.

import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";

let checks = 0, failures = 0;
function ok(label, actual, expected) {
  checks++;
  const pass = JSON.stringify(actual) === JSON.stringify(expected);
  if (!pass) failures++;
  console.log(`  ${pass ? "ok  " : "FAIL"} ${label} = ${JSON.stringify(actual)}${pass ? "" : `  (expected ${JSON.stringify(expected)})`}`);
}
function section(t) { console.log(`\n== ${t} ==`); }

const FILE = "20270118123400_reconcile_stale_export_references.sql";
const sql = await readFile(new URL(`../../supabase/migrations/${FILE}`, import.meta.url), "utf8");
const code = sql.replace(/--[^\r\n]*/g, "");

section("A. shape");
ok("does not touch lifecycle state", /update\s+public\.attachment_objects/i.test(code), false);
ok("does not queue", /insert\s+into/i.test(code), false);
ok("calls the shared release helper", /public\.drop_object_references\('dsar_export_job'/.test(code), true);
ok("service_role only", /grant execute on function public\.reconcile_stale_export_references\(\)\s+to service_role/.test(code), true);
ok("revoked from authenticated", /revoke execute on function public\.reconcile_stale_export_references\(\)\s+from public, anon, authenticated/.test(code), true);

section("B. behaviour");
const db = new PGlite();
await db.exec(`
  create table public.attachment_objects (
    id uuid primary key, object_path text not null, object_class text not null,
    bucket_id text not null default 'dsar-exports', lifecycle_state text not null default 'uploaded');
  create table public.attachment_object_references (
    id uuid primary key default gen_random_uuid(), object_id uuid not null,
    reference_class text not null, reference_id text not null);
  create table public.dsar_export_jobs (id uuid primary key, status text not null, storage_path text not null);
  -- The deployed helper, verbatim in behaviour: delete by subject, return the row count.
  create function public.drop_object_references(p_class text, p_id text) returns integer language plpgsql as $$
  declare v_count integer;
  begin
    delete from public.attachment_object_references where reference_class = p_class and reference_id = p_id;
    get diagnostics v_count = row_count;
    return v_count;
  end; $$;
`);
const start = sql.indexOf("create or replace function public.reconcile_stale_export_references");
// Only the function body: the grants name roles this sandbox does not have.
await db.exec(sql.slice(start, sql.indexOf("$$;", start) + 3));

const JOB_EXPIRED = "23dbc914-b32a-409d-9383-bc8017230026";
const JOB_FAILED  = "33dbc914-b32a-409d-9383-bc8017230027";
const JOB_READY   = "43dbc914-b32a-409d-9383-bc8017230028";
await db.exec(`
  insert into public.dsar_export_jobs values
    ('${JOB_EXPIRED}', 'expired', 'u/${JOB_EXPIRED}/old.zip'),
    ('${JOB_FAILED}',  'failed',  'u/${JOB_FAILED}/broken.zip'),
    ('${JOB_READY}',   'ready',   'u/${JOB_READY}/live.zip');
  insert into public.attachment_objects (id, object_path, object_class) values
    ('7b09ef74-d01c-4322-abca-1a3a8521eda9', 'u/${JOB_EXPIRED}/old.zip',   'dsar_export'),
    ('7b09ef74-d01c-4322-abca-1a3a8521edaa', 'u/${JOB_FAILED}/broken.zip','dsar_export'),
    ('7b09ef74-d01c-4322-abca-1a3a8521edab', 'u/${JOB_READY}/live.zip',   'dsar_export');
  insert into public.attachment_object_references (object_id, reference_class, reference_id) values
    ('7b09ef74-d01c-4322-abca-1a3a8521eda9', 'dsar_export_job', '${JOB_EXPIRED}'),
    ('7b09ef74-d01c-4322-abca-1a3a8521edaa', 'dsar_export_job', '${JOB_FAILED}'),
    ('7b09ef74-d01c-4322-abca-1a3a8521edab', 'dsar_export_job', '${JOB_READY}');
`);

const run = async () => (await db.query("select public.reconcile_stale_export_references() as r")).rows[0].r;
const refs = async () => (await db.query("select count(*)::int as n from public.attachment_object_references")).rows[0].n;

const first = await run();
ok("two jobs reconciled", first.jobs_reconciled, 2);
ok("two references released", first.references_released, 2);
ok("nothing remains stale", first.remaining_stale_references, 0);
ok("reports the paths it touched", first.paths.length, 2);
ok("the live job keeps its reference", await refs(), 1);
const liveStill = (await db.query(
  "select count(*)::int as n from public.attachment_object_references where reference_id = $1", [JOB_READY])).rows[0].n;
ok("and it is the ready one", liveStill, 1);

const second = await run();
ok("a second run is a no-op", [second.jobs_reconciled, second.references_released], [0, 0]);

// The point of the pass: the stuck row now looks like an ordinary deletion candidate.
const candidates = (await db.query(
  "select count(*)::int as n from public.attachment_objects o where o.lifecycle_state = 'uploaded' and o.object_class <> 'unknown' and not exists (select 1 from public.attachment_object_references r where r.object_id = o.id)")).rows[0].n;
ok("the expired archive is a candidate now", candidates, 2);
const notCandidate = (await db.query(
  "select count(*)::int as n from public.attachment_objects o where o.object_path = 'u/" + JOB_READY + "/live.zip' and not exists (select 1 from public.attachment_object_references r where r.object_id = o.id)")).rows[0].n;
ok("the live archive is still not one", notCandidate, 0);

await db.close();
console.log(`\n${checks} checks, ${failures} FAILURES`);
if (failures > 0) process.exit(1);
