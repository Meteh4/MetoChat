// P06-038: DSAR/export cleanup must queue instead of deleting the Storage catalogue, and its results
// must be recorded rather than assumed.
//
// This test does three different jobs, because the change is a rewrite of a function that erases the most
// sensitive object the system holds — a full account-data dump with a 24-hour lifetime:
//
//   1. ABSENCE — no `delete from storage.objects`, no `storage.allow_delete_query`, and no registry-row
//      deletion. Asserted against comment-stripped code, since this file's own comments quote the block
//      they replaced.
//   2. BEHAVIOUR — the function is executed against minimal tables carrying the real CHECK constraints,
//      with a `drop_object_references` stand-in whose body is copied from the real one. That proves the
//      ordering that matters: the reference is released *before* the queue transition, because
//      `claim_queued_attachment_deletions` silently skips a referenced row, and an archive left referenced
//      would look like a worker bug forever.
//   3. EQUIVALENCE — everything after the replaced region is identical to the previous definition once
//      comments and whitespace are normalised. The stale-job failure branch is not part of this box and
//      must not change by accident.
//
// LOCAL EVIDENCE ONLY. PGlite proves the function compiles and does what it must against stubs; it cannot
// prove the deployed database changed, and it cannot prove bytes were erased — erasure now belongs to the
// P06-024 worker, which is unscheduled.

import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";

let checks = 0;
let failures = 0;
function ok(label, actual, expected) {
  checks++;
  const pass = JSON.stringify(actual) === JSON.stringify(expected);
  if (!pass) failures++;
  console.log(`  ${pass ? "ok  " : "FAIL"} ${label} = ${JSON.stringify(actual)}${pass ? "" : `  (expected ${JSON.stringify(expected)})`}`);
}
function section(t) { console.log(`\n== ${t} ==`); }

const OLD_FILE = "20261031120000_dsar_data_export.sql";
const NEW_FILE = "20270118122200_dsar_export_cleanup_registry_queue.sql";
const readMigration = (name) => readFile(new URL(`../../supabase/migrations/${name}`, import.meta.url), "utf8");

const bodyOf = (text) => {
  const at = text.indexOf("create or replace function public.reconcile_user_data_export_jobs");
  if (at < 0) throw new Error("reconcile_user_data_export_jobs definition not found");
  const rest = text.slice(at);
  const first = rest.indexOf("$$");
  const close = rest.indexOf("$$", first + 2);
  return rest.slice(first + 2, close);
};
const norm = (sql) => sql.replace(/--[^\r\n]*/g, "").replace(/\s+/g, " ").trim();

const oldBody = bodyOf(await readMigration(OLD_FILE));
const newBody = bodyOf(await readMigration(NEW_FILE));

const OLD_CUT = "declare";
const NEW_CUT = "declare";
const AFTER_CUT = "    -- Fail stale pending/processing jobs older than 15 minutes";

section("A. the migration applies and the function compiles");
const db = new PGlite();
await db.exec(`
  create schema auth;
  create function auth.uid() returns uuid language sql stable as $fn$ select null::uuid $fn$;

  -- The real tables, reduced to the columns this function touches but keeping the CHECK constraints that
  -- make a wrong transition fail loudly instead of silently landing in an impossible state.
  create table public.dsar_export_jobs (
    id uuid primary key,
    user_id uuid not null,
    status text not null,
    storage_path text,
    expires_at timestamptz,
    error_code text,
    completed_at timestamptz,
    requested_at timestamptz not null default now()
  );
  create table public.attachment_objects (
    id uuid primary key,
    bucket_id text not null,
    object_path text not null,
    object_class text not null,
    lifecycle_state text not null default 'uploaded',
    uploaded_at timestamptz,
    state_changed_at timestamptz not null default now(),
    deletion_confirmed_at timestamptz,
    constraint attachment_objects_state_check check (lifecycle_state in (
      'reserved','uploaded','deletion_eligible','deletion_queued','deletion_failed','deleted_confirmed','quarantined')),
    constraint attachment_objects_confirmed_at_check check (
      (lifecycle_state = 'deleted_confirmed') = (deletion_confirmed_at is not null))
  );
  create table public.attachment_object_references (
    id bigserial primary key,
    object_id uuid not null references public.attachment_objects(id) on delete restrict,
    reference_class text not null,
    reference_id text not null
  );

  -- Copied verbatim in behaviour from 20270118120700, which is the real implementation: it deletes the
  -- reference rows and marks nothing. If it marked objects eligible, this box's queue transition would be
  -- untested because something else would be doing the work.
  create function public.drop_object_references(p_reference_class text, p_reference_id text)
  returns integer language plpgsql security definer set search_path = '' as $fn$
  declare v_count integer;
  begin
    if p_reference_class is null or p_reference_id is null then
      raise exception 'drop_object_references: class and reference id are required';
    end if;
    delete from public.attachment_object_references
    where reference_class = p_reference_class and reference_id = p_reference_id;
    get diagnostics v_count = row_count;
    return v_count;
  end;
  $fn$;
`);

try {
  await db.exec(await readMigration(NEW_FILE));
  ok("migration applied without error", true, true);
} catch (e) {
  ok(`migration applied without error (failed: ${e.message})`, false, true);
  console.log(`\nP06-038 DSAR export cleanup: ${checks} checks, ${failures} FAILURES`);
  process.exit(1);
}

const meta = (await db.query(`
  select p.prosrc as src, p.prosecdef as definer, p.proconfig::text as config
  from pg_proc p join pg_namespace n on n.oid = p.pronamespace
  where n.nspname = 'public' and p.proname = 'reconcile_user_data_export_jobs'
`)).rows[0];
const code = meta.src.replace(/--[^\r\n]*/g, "");

ok("still SECURITY DEFINER", meta.definer, true);
ok("search_path still pinned to empty", meta.config, '{"search_path=\\"\\""}');

section("B. the erasure path through SQL is gone");
ok("no 'delete from storage.objects'", /delete\s+from\s+storage\.objects/i.test(code), false);
ok("no 'storage.allow_delete_query' bypass", code.includes("allow_delete_query"), false);
ok("no 'delete from public.attachment_objects'", /delete\s+from\s+public\.attachment_objects/i.test(code), false);
ok("no 'delete from public.dsar_export_jobs'", /delete\s+from\s+public\.dsar_export_jobs/i.test(code), false);

section("C. the queue transition and the explicit release are present");
ok("releases via drop_object_references", code.includes("drop_object_references"), true);
ok("marks deletion_eligible", code.includes("deletion_eligible"), true);
ok("scopes the class to dsar_export", code.includes("o.object_class = 'dsar_export'"), true);
ok("scopes the bucket to dsar-exports", code.includes("o.bucket_id = 'dsar-exports'"), true);
ok("only committed, unconfirmed rows", code.includes("o.lifecycle_state = 'uploaded'") && code.includes("o.deletion_confirmed_at is null"), true);
ok("announces unregistered archives instead of deleting them", /raise\s+warning/i.test(code), true);
ok("release precedes the queue transition",
   meta.src.indexOf("drop_object_references") < meta.src.indexOf("deletion_eligible"), true);

section("D. everything after the replaced region is identical");
const oldAfter = oldBody.slice(oldBody.indexOf(AFTER_CUT));
const newAfter = newBody.slice(newBody.indexOf(AFTER_CUT));
ok("the stale-job failure branch is untouched", norm(newAfter), norm(oldAfter));
ok("that branch is actually present in both", oldAfter.length > 200 && newAfter.length > 200, true);

section("E. behaviour against the real CHECK constraints");
// A registered, referenced archive; an unregistered path; a still-valid job; a stale pending job.
await db.exec(`
  insert into public.dsar_export_jobs (id, user_id, status, storage_path, expires_at)
  values
    ('11111111-1111-4111-8111-111111111111', gen_random_uuid(), 'ready', 'acct/export-a.zip', now() - interval '1 hour'),
    ('22222222-2222-4222-8222-222222222222', gen_random_uuid(), 'ready', 'acct/export-b.zip', now() - interval '1 hour'),
    ('33333333-3333-4333-8333-333333333333', gen_random_uuid(), 'ready', 'acct/export-c.zip', now() + interval '1 hour');
  insert into public.dsar_export_jobs (id, user_id, status, storage_path, requested_at)
  values ('44444444-4444-4444-8444-444444444444', gen_random_uuid(), 'pending', 'acct/export-d.zip', now() - interval '1 hour');

  insert into public.attachment_objects (id, bucket_id, object_path, object_class, lifecycle_state, uploaded_at)
  values
    ('aaaaaaaa-1111-4111-8111-111111111111', 'dsar-exports', 'acct/export-a.zip', 'dsar_export', 'uploaded', now()),
    ('bbbbbbbb-2222-4222-8222-222222222222', 'dsar-exports', 'acct/export-c.zip', 'dsar_export', 'uploaded', now());

  insert into public.attachment_object_references (object_id, reference_class, reference_id)
  values ('aaaaaaaa-1111-4111-8111-111111111111', 'dsar_export_job', '11111111-1111-4111-8111-111111111111');
`);

await db.query("select public.reconcile_user_data_export_jobs(null)");

const jobs = (await db.query(`
  select id::text as id, status, storage_path from public.dsar_export_jobs order by id
`)).rows;
const byId = Object.fromEntries(jobs.map((r) => [r.id, r]));
ok("expired job: status", byId["11111111-1111-4111-8111-111111111111"].status, "expired");
ok("expired job: path kept for audit", byId["11111111-1111-4111-8111-111111111111"].storage_path, "acct/export-a.zip");
ok("unregistered expired job: status", byId["22222222-2222-4222-8222-222222222222"].status, "expired");
ok("still-valid job: untouched", byId["33333333-3333-4333-8333-333333333333"].status, "ready");
ok("stale pending job: failed by the untouched branch", byId["44444444-4444-4444-8444-444444444444"].status, "failed");

const objs = (await db.query(`
  select object_path, lifecycle_state from public.attachment_objects order by object_path
`)).rows;
ok("registered expired archive queued",
   objs.find((r) => r.object_path === "acct/export-a.zip").lifecycle_state, "deletion_eligible");
ok("archive whose job has not expired is untouched",
   objs.find((r) => r.object_path === "acct/export-c.zip").lifecycle_state, "uploaded");
ok("no registry row was deleted", objs.length, 2);

const refs = (await db.query("select count(*)::int as n from public.attachment_object_references")).rows[0];
ok("the reference was released, so the queue can claim it", refs.n, 0);

// A second sweep must be inert: the job is no longer 'ready', so nothing re-queues and a confirmed
// deletion can never be undone by a later expiry.
await db.query("select public.reconcile_user_data_export_jobs(null)");
const again = (await db.query(`
  select lifecycle_state, deletion_confirmed_at from public.attachment_objects
  where object_path = 'acct/export-a.zip'
`)).rows[0];
ok("a second sweep does not disturb the queued row", again.lifecycle_state, "deletion_eligible");

section("F. the assertions cannot pass on the old function");
ok("old definition really did delete from the catalog", /delete\s+from\s+storage\.objects/i.test(oldBody), true);
ok("old definition really did disable delete protection", oldBody.includes("allow_delete_query"), true);
ok("bodies differ", norm(oldBody) === norm(newBody), false);

console.log(`\nPGlite P06-038 DSAR export cleanup: ${checks} checks, ${failures} FAILURES (local, NOT production evidence).`);
process.exit(failures === 0 ? 0 : 1);
