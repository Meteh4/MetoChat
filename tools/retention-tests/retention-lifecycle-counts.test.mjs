// P06-033: the retention run log must DISTINGUISH the lifecycle states, so that no reader — human or
// UI — can mistake a SQL row count for a physically erased object.
//
// This applies the real migration chain to PGlite and executes retention_run() for real, which is
// something a parse check cannot do: it proves the PL/pgSQL bodies compile, that the new columns are
// written from the marking step's own counters, and that the three worker-dependent counters stay 0
// because no worker exists.
//
// Scope and limits, stated so this is never over-read:
//   * LOCAL EVIDENCE ONLY. PGlite is not the production project; acceptance for P06-033 is verified
//     against wflcfgmqwymgqnuuxwqc by probe L (docs/qa/p06-isolated-verification-runbook.md §6h).
//   * 20270118120800 is skipped: it is a one-time data backfill over the real message_attachments
//     shape, and it adds no column this test reads.
//   * Nothing here erases anything. There is no Storage API, no worker and no byte deletion in the
//     chain, which is precisely what the zero assertions below record.
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { PGlite } from "@electric-sql/pglite";

const db = new PGlite();

// Minimal fixture: only what the applied migrations actually reference.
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
  "20270118120500_attachment_object_registry.sql",
  "20270118120600_attachment_object_references.sql",
  "20270118120700_attachment_reference_capture.sql",
  // 20270118120800 is skipped on purpose: it is a one-time data backfill that reads the real
  // message_attachments shape (message_id, position, ...), which this fixture does not replicate.
  // It adds no column that P06-033 reads. 121100 is kept for reservation_expires_at + its CHECK.
  "20270118121100_upload_reservation.sql",
  "20270118121400_attachment_deletion_candidates.sql",
  "20270118121500_retention_mark_deletion_candidates.sql",
  "20270118121600_retention_run_log_lifecycle_counts.sql",
];
for (const name of CHAIN) {
  try {
    await db.exec(await readFile(new URL(`../../supabase/migrations/${name}`, import.meta.url), "utf8"));
    console.log(`applied ${name}`);
  } catch (e) {
    console.error(`FAILED applying ${name}: [${e.code ?? "?"}] ${e.message}`);
    process.exit(1);
  }
}

process.on("uncaughtException", (e) => {
  console.error(`\nASSERT/SQL FAILURE: ${e.message?.split("\n")[0]}`);
  if (e.code) console.error(`  sqlstate=${e.code}`);
  process.exit(1);
});

const one = async (sql, params = []) => (await db.query(sql, params)).rows[0];
const runJob = async () => {
  const r = (await db.query("select public.retention_run() as result")).rows[0].result;
  return typeof r === "string" ? JSON.parse(r) : r;
};
const latestRow = () => one(`select * from public.retention_run_log order by started_at desc, id desc limit 1`);

let checks = 0;
const ok = (label, cond) => { assert.ok(cond, label); checks++; console.log(`  ok  ${label}`); };
const eq = (label, actual, expected) => { assert.deepEqual(actual, expected, `${label}: got ${JSON.stringify(actual)}`); checks++; console.log(`  ok  ${label} = ${JSON.stringify(actual)}`); };

console.log("\n== L1 schema: the log can distinguish the states ==");
const cols = (await db.query(
  `select column_name, data_type, column_default, is_nullable from information_schema.columns
    where table_schema='public' and table_name='retention_run_log' order by ordinal_position`)).rows;
eq("column count", cols.length, 15);
for (const c of ["attachments_marking_enabled","attachments_marked_eligible","attachments_marking_examined",
                 "attachments_marking_skipped","attachments_queued_for_worker","attachments_physically_deleted",
                 "attachments_deletion_failed"]) {
  const col = cols.find((x) => x.column_name === c);
  ok(`column ${c} exists`, !!col);
  eq(`  ${c} not null`, col.is_nullable, "NO");
  // A constant default means PostgreSQL 11+ records it in the catalog without rewriting the table,
  // so the 18 historical audit rows keep their values and read as 0/false.
  eq(`  ${c} constant default`, col.column_default, c === "attachments_marking_enabled" ? "false" : "0");
}
const commented = (await db.query(
  `select count(*)::int as n from pg_description d join pg_class c on c.oid=d.objoid
    join pg_namespace n on n.oid=c.relnamespace
    where n.nspname='public' and c.relname='retention_run_log' and d.objsubid>0`)).rows[0].n;
eq("commented columns", commented, 15);

console.log("\n== L2 run with the knob CLOSED (the shipped state) ==");
eq("knob", (await one(`select value from public.retention_config where key='retention_attachment_marking_enabled'`)).value, "false");
await db.exec(`insert into public.attachment_objects
  (bucket_id, object_path, object_class, lifecycle_state, uploaded_at)
  values ('chat-media','live/unreferenced.bin','message_attachment','uploaded', now())`);
const closed = await runJob();
eq("result.status", closed.status, "completed");
eq("result.attachment_marking.marked", closed.attachment_marking.marked, 0);
eq("result.attachment_marking.reason", closed.attachment_marking.reason, "knob_closed");
eq("result.attachments_physically_deleted", closed.attachments_physically_deleted, 0);
eq("result.attachments_queued_for_worker", closed.attachments_queued_for_worker, 0);
eq("result.attachments_deletion_failed", closed.attachments_deletion_failed, 0);
eq("result.storage_orphans_deleted", closed.storage_orphans_deleted, 0);
let row = await latestRow();
eq("row.attachments_marking_enabled", row.attachments_marking_enabled, false);
eq("row.attachments_marked_eligible", row.attachments_marked_eligible, 0);
eq("row.attachments_queued_for_worker", row.attachments_queued_for_worker, 0);
eq("row.attachments_physically_deleted", row.attachments_physically_deleted, 0);
eq("row.attachments_deletion_failed", row.attachments_deletion_failed, 0);
eq("row.storage_orphans_deleted", row.storage_orphans_deleted, 0);
eq("row.status", row.status, "completed");
eq("nothing marked while closed", (await one(`select count(*)::int n from public.attachment_objects where lifecycle_state='deletion_eligible'`)).n, 0);

console.log("\n== L3 run with the knob OPEN: marking is recorded, erasure is not ==");
await db.exec(`
  insert into public.attachment_objects
    (bucket_id, object_path, object_class, lifecycle_state, uploaded_at) values
    ('chat-media','p/ref.bin','message_attachment','uploaded', now()),
    ('chat-media','p/unknown.bin','unknown','uploaded', now());
  insert into public.attachment_objects
    (bucket_id, object_path, object_class, lifecycle_state, reservation_expires_at) values
    ('chat-media','p/reserved.bin','message_attachment','reserved', now() + interval '1 day');
  insert into public.attachment_object_references (object_id, reference_class, reference_id)
    select id, 'message_attachment', 'msg/0' from public.attachment_objects where object_path='p/ref.bin';
  update public.retention_config set value='true' where key='retention_attachment_marking_enabled';
`);
const open = await runJob();
eq("result.attachment_marking.marking_enabled", open.attachment_marking.marking_enabled, true);
eq("result.attachment_marking.examined", open.attachment_marking.examined, 1);
eq("result.attachment_marking.marked", open.attachment_marking.marked, 1);
row = await latestRow();
eq("row.attachments_marking_enabled", row.attachments_marking_enabled, true);
eq("row.attachments_marking_examined", row.attachments_marking_examined, 1);
eq("row.attachments_marked_eligible", row.attachments_marked_eligible, 1);
eq("row.attachments_marking_skipped", row.attachments_marking_skipped, 0);
eq("row.attachments_queued_for_worker", row.attachments_queued_for_worker, 0);
eq("row.attachments_physically_deleted", row.attachments_physically_deleted, 0);
eq("row.attachments_deletion_failed", row.attachments_deletion_failed, 0);
eq("row.storage_orphans_deleted (legacy stays 0)", row.storage_orphans_deleted, 0);
const state = async (p) => (await one(`select lifecycle_state s from public.attachment_objects where object_path=$1`, [p])).s;
eq("unreferenced -> deletion_eligible", await state("live/unreferenced.bin"), "deletion_eligible");
eq("referenced stays uploaded", await state("p/ref.bin"), "uploaded");
eq("unknown stays uploaded", await state("p/unknown.bin"), "uploaded");
eq("reserved stays reserved", await state("p/reserved.bin"), "reserved");
eq("catalog untouched", (await one(`select count(*)::int n from storage.objects`)).n, 0);
eq("no row was deleted", (await one(`select count(*)::int n from public.attachment_objects`)).n, 4);
eq("deletion_confirmed_at never set", (await one(`select count(*)::int n from public.attachment_objects where deletion_confirmed_at is not null`)).n, 0);

console.log("\n== L4 a second run marks nothing new, and history is not rewritten ==");
const again = await runJob();
eq("second run marked", again.attachment_marking.marked, 0);
eq("second run examined", again.attachment_marking.examined, 0);
row = await latestRow();
eq("second row marked_eligible", row.attachments_marked_eligible, 0);
eq("still exactly one eligible row", (await one(`select count(*)::int n from public.attachment_objects where lifecycle_state='deletion_eligible'`)).n, 1);
const hist = (await db.query(`select attachments_marked_eligible from public.retention_run_log order by started_at, id`)).rows.map((r) => r.attachments_marked_eligible);
eq("per-run marking history", hist, [0, 1, 0]);

console.log("\n== L5 the tombstone TTL behaviour is unchanged ==");
await db.exec(`
  insert into public.messages(id) values ('22222222-2222-2222-2222-222222222222');
  insert into public.message_tombstones(message_id, deleted_at)
    values ('22222222-2222-2222-2222-222222222222', now() - interval '31 days');
`);
const ttl = await runJob();
eq("tombstones_deleted", ttl.tombstones_deleted, 1);
row = await latestRow();
eq("row.tombstones_deleted", row.tombstones_deleted, 1);
eq("row.attachments_physically_deleted still 0", row.attachments_physically_deleted, 0);

console.log("\n== L6 access control is unchanged ==");
for (const role of ["authenticated", "anon"]) {
  await db.exec(`set role ${role}`);
  try {
    await assert.rejects(db.query("select public.retention_run()"), /permission denied/i);
    checks++; console.log(`  ok  ${role} cannot run retention_run()`);
    await assert.rejects(db.query("select public.mark_attachment_deletion_candidates()"), /permission denied/i);
    checks++; console.log(`  ok  ${role} cannot mark candidates`);
  } finally {
    await db.exec("reset role");
  }
}

await db.close();
console.log(`\nPGlite P06-033 execution: ${checks} assertions PASSED (local, NOT production evidence).`);
