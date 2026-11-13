// P06-031: the owner-visible dry-run report must be redacted, read-only, and honest about erasure.
//
// The acceptance is that the owner can review what would be deleted BEFORE enabling it. Three things
// can silently break that, and all three are asserted here by executing the real function:
//
//   1. DRIFT — a report that re-implements the candidate logic can disagree with the predicate it
//      describes. So the function cross-checks itself against `attachment_deletion_candidates()` and
//      the test asserts `classification_agrees_with_predicate` is true both on an empty registry and
//      on a populated one.
//   2. LEAKAGE — the acceptance says "without exposing content". The predicate returns `object_path`
//      and `owner_uuid` per row; the report must not. The test asserts the serialized report contains
//      no fixture path, no owner uuid and no content_type.
//   3. OVERCLAIMING — a dry-run that implies erasure would be worse than no report. The test asserts
//      `objects_physically_deleted`, `bytes_erased` and `rows_deleted` are 0, that no grace/expiry is
//      claimed, and that calling the report changes nothing: same registry, same references, same
//      lifecycle states, no run-log row, no catalog row.
//
// LOCAL EVIDENCE ONLY. PGlite is not the deployed project; acceptance for P06-031 is verified against
// wflcfgmqwymgqnuuxwqc by probe M (docs/qa/p06-isolated-verification-runbook.md §6i).

import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";

let checks = 0;
let failures = 0;
// jsonb does not preserve key order (it sorts internally), so by_lifecycle_state and friends come
// back with keys in jsonb's order, not the query's. Compare on sorted keys: still value-exact, just
// not order-sensitive. Weakening this to a substring check would hide a real mismatch.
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
function section(t) { console.log(`\n== ${t} ==`); }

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

const CHAIN = [
  "20261108120000_retention_job.sql",
  "20261110120000_restrict_retention_job.sql",
  "20261129120000_preserve_message_hidden.sql",
  "20270118120300_retention_storage_safety_guard.sql",
  "20270118120400_storage_deletion_journal.sql",
  "20270118120500_attachment_object_registry.sql",
  "20270118120600_attachment_object_references.sql",
  "20270118120700_attachment_reference_capture.sql",
  // 20270118120800 is skipped on purpose: a one-time backfill over the real message_attachments
  // shape, which this fixture does not replicate and which adds no column the report reads.
  "20270118121100_upload_reservation.sql",
  "20270118121400_attachment_deletion_candidates.sql",
  "20270118121500_retention_mark_deletion_candidates.sql",
  "20270118121600_retention_run_log_lifecycle_counts.sql",
  "20270118121700_attachment_deletion_dry_run_report.sql",
];
for (const name of CHAIN) {
  try {
    await db.exec(await readFile(new URL(`../../supabase/migrations/${name}`, import.meta.url), "utf8"));
  } catch (e) {
    console.error(`FAILED applying ${name}: [${e.code ?? "?"}] ${e.message}`);
    process.exit(1);
  }
}
console.log(`applied ${CHAIN.length} migrations`);

const report = async () => (await db.query("select public.attachment_deletion_dry_run_report() as r")).rows[0].r;
const reportText = async () =>
  (await db.query("select public.attachment_deletion_dry_run_report()::text as t")).rows[0].t;
const one = async (sql) => (await db.query(sql)).rows[0];

// ---------------------------------------------------------------- R1 empty registry
section("R1 an empty registry reports zeros, not nulls, and agrees with the predicate");
{
  const r = await report();
  ok("report name", r.report, "attachment_deletion_dry_run");
  ok("registry_total", r.registry_total, 0);
  ok("classification.candidate", r.classification.candidate, 0);
  ok("classification.excluded_not_uploaded", r.classification.excluded_not_uploaded, 0);
  ok("classification.excluded_unknown_class", r.classification.excluded_unknown_class, 0);
  ok("classification.excluded_referenced", r.classification.excluded_referenced, 0);
  ok("all four buckets always present", Object.keys(r.classification).length, 4);
  ok("candidates.predicate_count", r.candidates.predicate_count, 0);
  ok("candidates.classification_agrees_with_predicate", r.candidates.classification_agrees_with_predicate, true);
  ok("empty by_bucket is {} not null", r.candidates.by_bucket, {});
  ok("empty by_object_class is {} not null", r.candidates.by_object_class, {});
  ok("empty by_lifecycle_state is {} not null", r.by_lifecycle_state, {});
  ok("writes_performed", r.writes_performed, 0);
  ok("storage_objects_read", r.storage_objects_read, false);
  ok("marking knob reported closed", r.knobs.retention_attachment_marking_enabled, "false");
  ok("orphan cleanup knob reported closed", r.knobs.retention_storage_orphan_cleanup_enabled, "false");
  ok("reference model knob reported closed", r.knobs.retention_storage_reference_model_verified, "false");
}

// ---------------------------------------------------------------- R2 fixtures
section("R2 fixtures covering all four classification buckets");
const OWNER_A = "11111111-1111-1111-1111-111111111111";
const OWNER_B = "22222222-2222-2222-2222-222222222222";
// Constraint facts read from the live primitives, not assumed:
//   * attachment_objects_uploaded_at_check  = (lifecycle_state = 'reserved' OR uploaded_at IS NOT NULL)
//     so every non-reserved fixture needs uploaded_at, and a reserved one is exempt.
//   * attachment_objects_reservation_expiry_check = (lifecycle_state <> 'reserved' OR
//     reservation_expires_at IS NOT NULL), evaluated per row at insert time.
//   * unique (bucket_id, object_path); bucket_id and content_type carry no CHECK.
// state_changed_at is varied deliberately: the report's oldest/newest candidate timestamps and the
// predicate's own ORDER BY both read state_changed_at, NOT uploaded_at. Setting only uploaded_at
// leaves every row at its now() default and makes the ordering assertion vacuous.
await db.exec(`
  insert into public.attachment_objects
    (bucket_id, object_path, object_class, owner_uuid, content_type, size_bytes,
     lifecycle_state, uploaded_at, state_changed_at) values
    ('chat-media', 'r/cand-a.bin', 'message_attachment', '${OWNER_A}', 'image/png', 2048,
     'uploaded', now() - interval '3 days', now() - interval '3 days'),
    ('avatars',    'r/cand-b.bin', 'avatar',             '${OWNER_B}', 'image/webp', 512,
     'uploaded', now() - interval '1 day',  now() - interval '1 day'),
    ('chat-media', 'r/unknown.bin','unknown',             null,         null,         null,
     'uploaded', now(), now()),
    ('chat-media', 'r/ref.bin',    'message_attachment', '${OWNER_A}', 'image/png', 4096,
     'uploaded', now(), now()),
    ('chat-media', 'r/eligible.bin','message_attachment', '${OWNER_B}', 'image/png', 1024,
     'deletion_eligible', now(), now());
  insert into public.attachment_objects
    (bucket_id, object_path, object_class, lifecycle_state, reservation_expires_at) values
    ('chat-media', 'r/reserved.bin', 'message_attachment', 'reserved', now() + interval '1 day');
  insert into public.attachment_object_references (object_id, reference_class, reference_id)
    select id, 'message_attachment', 'msg/0' from public.attachment_objects
     where object_path = 'r/ref.bin';
`);
{
  const r = await report();
  ok("registry_total", r.registry_total, 6);
  ok("candidate", r.classification.candidate, 2);
  ok("excluded_not_uploaded", r.classification.excluded_not_uploaded, 2);
  ok("excluded_unknown_class", r.classification.excluded_unknown_class, 1);
  ok("excluded_referenced", r.classification.excluded_referenced, 1);
  ok("the four buckets sum to the registry",
     r.classification.candidate + r.classification.excluded_not_uploaded +
     r.classification.excluded_unknown_class + r.classification.excluded_referenced, 6);
  ok("classification_agrees_with_predicate", r.candidates.classification_agrees_with_predicate, true);
  ok("predicate_count", r.candidates.predicate_count, 2);
  ok("by_lifecycle_state", r.by_lifecycle_state, { uploaded: 4, reserved: 1, deletion_eligible: 1 });
  ok("candidate by_bucket spans two buckets", r.candidates.by_bucket, { "chat-media": 1, avatars: 1 });
  ok("candidate by_object_class", r.candidates.by_object_class, { message_attachment: 1, avatar: 1 });
  ok("candidate distinct_owners is a COUNT", r.candidates.distinct_owners, 2);
  ok("candidate null_owner", r.candidates.null_owner, 0);
  ok("candidate total_size_bytes", r.candidates.total_size_bytes, 2560);
  ok("oldest candidate is older than the newest",
     r.candidates.oldest_state_changed_at < r.candidates.newest_state_changed_at, true);
  ok("references.total", r.references.total, 1);
  ok("references.distinct_objects", r.references.distinct_objects, 1);
  ok("already_marked.deletion_eligible", r.already_marked.deletion_eligible, 1);
  ok("already_marked.deletion_queued", r.already_marked.deletion_queued, 0);
  ok("already_marked.deleted_confirmed", r.already_marked.deleted_confirmed, 0);
}

// ---------------------------------------------------------------- R3 no overclaim
section("R3 the report never implies erasure");
{
  const w = (await report()).if_marking_were_enabled_now;
  ok("rows_transitioned_to_deletion_eligible", w.rows_transitioned_to_deletion_eligible, 2);
  ok("rows_deleted", w.rows_deleted, 0);
  ok("objects_queued_for_worker", w.objects_queued_for_worker, 0);
  ok("objects_physically_deleted", w.objects_physically_deleted, 0);
  ok("bytes_erased", w.bytes_erased, 0);
  ok("storage_api_called", w.storage_api_called, false);
  ok("grace_or_expiry_applied", w.grace_or_expiry_applied, false);
  ok("grace_policy_status names the open decision", w.grace_policy_status, "open_adr_0070_decision_not_implemented");
  ok("physical_deletion_reason names the missing worker", w.physical_deletion_reason,
     "no_worker_exists_see_p06_024_and_p06_029");
  const b = (await report()).not_visible_to_this_report;
  ok("blind spot: unregistered catalog objects", b.unregistered_catalog_objects, "not_counted_see_p06_035");
  ok("blind spot: physical_state reconciliation", b.physical_state_reconciliation, "not_consulted_see_p06_034");
  ok("blind spot: storage.objects", b.storage_objects_catalog, "not_read");
}

// ---------------------------------------------------------------- R4 redaction
section("R4 redaction — the acceptance's 'without exposing content'");
{
  const t = await reportText();
  for (const p of ["r/cand-a.bin", "r/cand-b.bin", "r/unknown.bin", "r/ref.bin",
                   "r/eligible.bin", "r/reserved.bin"]) {
    ok(`no object_path leaked (${p})`, t.includes(p), false);
  }
  ok("no owner_uuid leaked (A)", t.includes(OWNER_A), false);
  ok("no owner_uuid leaked (B)", t.includes(OWNER_B), false);
  ok("no content_type leaked", t.includes("image/png") || t.includes("image/webp"), false);
  ok("no reference id leaked", t.includes("msg/0"), false);
  ok("no row id leaked", /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/.test(t), false);
}

// ---------------------------------------------------------------- R5 read-only
section("R5 calling the report changes nothing");
{
  const before = await one(`select (select count(*) from public.attachment_objects) as reg,
                                   (select count(*) from public.attachment_object_references) as refs,
                                   (select count(*) from public.retention_run_log) as runlog,
                                   (select count(*) from storage.objects) as catalog,
                                   (select count(*) from public.attachment_objects
                                     where lifecycle_state = 'deletion_eligible') as eligible`);
  await report(); await report(); await reportText();
  const after = await one(`select (select count(*) from public.attachment_objects) as reg,
                                   (select count(*) from public.attachment_object_references) as refs,
                                   (select count(*) from public.retention_run_log) as runlog,
                                   (select count(*) from storage.objects) as catalog,
                                   (select count(*) from public.attachment_objects
                                     where lifecycle_state = 'deletion_eligible') as eligible`);
  ok("registry unchanged", after.reg, before.reg);
  ok("references unchanged", after.refs, before.refs);
  ok("no run-log row appended", after.runlog, before.runlog);
  ok("catalog untouched", after.catalog, before.catalog);
  ok("nothing marked eligible", after.eligible, before.eligible);
  const st = await one(`select string_agg(object_path || '=' || lifecycle_state, ',' order by object_path) as s
                          from public.attachment_objects`);
  ok("candidates are still uploaded, not marked",
     st.s.includes("r/cand-a.bin=uploaded") && st.s.includes("r/cand-b.bin=uploaded"), true);
  ok("the report is repeatable", (await report()).registry_total, 6);
}

// ---------------------------------------------------------------- R6 access control
section("R6 access control — owner-visible, not client-visible");
for (const role of ["anon", "authenticated"]) {
  // set role as its OWN statement, matching retention-lifecycle-counts.test.mjs: if it were bundled
  // with the failing select, the implicit transaction would roll the SET back and the reset below
  // would have nothing to undo.
  await db.query(`set role ${role}`);
  try {
    await db.query("select public.attachment_deletion_dry_run_report()");
    ok(`${role} cannot execute the report`, "no error", "42501");
  } catch (e) {
    ok(`${role} cannot execute the report`, e.code, "42501");
  }
  await db.query("reset role");
}
{
  const acl = await one(`select p.proacl::text as acl, p.prosecdef as definer, p.provolatile as vol,
                                p.proconfig as cfg
                           from pg_proc p join pg_namespace n on n.oid = p.pronamespace
                          where n.nspname = 'public'
                            and p.proname = 'attachment_deletion_dry_run_report'`);
  ok("SECURITY DEFINER", acl.definer, true);
  ok("STABLE", acl.vol, "s");
  // Raw array element, not ::text: the text rendering escapes the inner quotes and reads
  // {"search_path=\"\""}, which is a rendering artifact rather than a different setting.
  ok("search_path pinned empty", acl.cfg, ['search_path=""']);
  ok("service_role has EXECUTE", acl.acl.includes("service_role=X"), true);
  const body = await one(`select p.prosrc as src,
                                 (p.prosrc ~* '(insert|update|delete)[[:space:]]+(into|from)?[[:space:]]*public\\.') as writes,
                                 (p.prosrc ~* '(from|join|into|update)[[:space:]]+storage\\.objects') as touches_catalog
                            from pg_proc p join pg_namespace n on n.oid = p.pronamespace
                           where n.nspname = 'public'
                             and p.proname = 'attachment_deletion_dry_run_report'`);
  ok("body performs no DML against public tables", body.writes, false);
  ok("body never reads storage.objects", body.touches_catalog, false);
  ok("body calls the authoritative predicate", body.src.includes("public.attachment_deletion_candidates()"), true);
}

console.log(`\nPGlite P06-031 dry-run report: ${checks} checks, ${failures} FAILURES (local, NOT production evidence).`);
process.exit(failures === 0 ? 0 : 1);
