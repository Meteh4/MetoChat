// P06-069 support: a catalog delete must stop the registry from claiming bytes that are gone.
//
// The live defect this covers (AUDIT-139): the client deleted a replaced group photo through the Storage API, the journal
// recorded it, and the registry row stayed at `uploaded` with no catalog object. Repair was manual. This trigger makes the
// registry truthful at the moment of the delete, without changing lifecycle state or writing a second journal row.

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

const FILE = "20270118123000_catalog_removal_physical_state.sql";
const sql = await readFile(new URL(`../../supabase/migrations/${FILE}`, import.meta.url), "utf8");
const code = sql.replace(/--[^\r\n]*/g, "");

section("A. one trigger, one status function, no data movement");
ok("one trigger creation", (code.match(/create trigger /gi) ?? []).length, 1);
ok("after delete on storage.objects", /after\s+delete\s+on\s+storage\.objects/i.test(code), true);
ok("does not delete anything", /delete\s+from/i.test(code), false);
ok("does not touch references", /attachment_object_references/i.test(code), false);
ok("does not change lifecycle_state in the trigger body",
  /set\s+lifecycle_state/i.test(sql.slice(sql.indexOf("record_catalog_removal_physical_state()"), sql.indexOf("comment on function public.record_catalog_removal_physical_state"))), false);
ok("trigger body raises nothing", /raise\s+(exception|warning)/i.test(sql.slice(0, sql.indexOf("comment on function public.catalog_deletion_trigger_status"))), false);

section("B. behaviour on a stub catalog");
const db = new PGlite();
await db.exec(`
  create schema if not exists storage;
  create table storage.objects (id uuid primary key default gen_random_uuid(), bucket_id text, name text);
  create table public.attachment_objects (
    id uuid primary key default gen_random_uuid(),
    bucket_id text not null,
    object_path text not null,
    lifecycle_state text not null,
    physical_state text not null default 'unknown',
    physical_checked_at timestamptz,
    unique (bucket_id, object_path)
  );
  insert into public.attachment_objects (bucket_id, object_path, lifecycle_state, physical_state)
  values ('chat-media','g/a.jpg','uploaded','unknown'),
         ('chat-media','g/b.jpg','uploaded','present'),
         ('chat-media','g/c.jpg','deleted_confirmed','missing'),
         ('avatars','u/x.jpg','uploaded','unknown');
  insert into storage.objects (bucket_id, name)
  values ('chat-media','g/a.jpg'),('chat-media','g/b.jpg'),('chat-media','g/c.jpg'),('avatars','u/x.jpg');
`);
const start = sql.indexOf("create or replace function public.record_catalog_removal_physical_state");
await db.exec(sql.slice(start, sql.indexOf("$$;", start) + 3));
await db.exec(sql.slice(sql.indexOf("create trigger registry_physical_state_objects_delete"),
                        sql.indexOf(";", sql.indexOf("execute function public.record_catalog_removal_physical_state")) + 1));

await db.exec("delete from storage.objects where name = 'g/a.jpg'");
ok("absent object becomes missing",
  (await db.query("select physical_state from public.attachment_objects where object_path='g/a.jpg'")).rows[0].physical_state, "missing");
ok("its lifecycle is untouched",
  (await db.query("select lifecycle_state from public.attachment_objects where object_path='g/a.jpg'")).rows[0].lifecycle_state, "uploaded");
ok("physical_checked_at was stamped",
  (await db.query("select physical_checked_at is not null as s from public.attachment_objects where object_path='g/a.jpg'")).rows[0].s, true);

await db.exec("delete from storage.objects where name = 'g/b.jpg'");
ok("a 'present' claim is corrected too",
  (await db.query("select physical_state from public.attachment_objects where object_path='g/b.jpg'")).rows[0].physical_state, "missing");

await db.exec("delete from storage.objects where name = 'g/c.jpg'");
ok("a confirmed erasure keeps its history",
  (await db.query("select physical_state from public.attachment_objects where object_path='g/c.jpg'")).rows[0].physical_state, "missing");

await db.exec("delete from storage.objects where name = 'u/x.jpg'");
ok("the trigger is not chat-media only",
  (await db.query("select physical_state from public.attachment_objects where object_path='u/x.jpg'")).rows[0].physical_state, "missing");

ok("a delete with no registry row is harmless", await (async () => {
  await db.exec("insert into storage.objects (bucket_id, name) values ('chat-media','unregistered.jpg')");
  await db.exec("delete from storage.objects where name = 'unregistered.jpg'");
  return true;
})(), true);

section("C. the P00-101 self-check");
const sstart = sql.indexOf("create or replace function public.catalog_deletion_trigger_status");
await db.exec(sql.slice(sstart, sql.indexOf("$$;", sstart) + 3));
const status = (await db.query("select public.catalog_deletion_trigger_status() as s")).rows[0].s;
ok("reports the physical-state trigger present", status.physical_state_trigger_present, true);
ok("reports the journal trigger absent on this stub", status.journal_trigger_present, false);
ok("reports zero rows claiming absent bytes", status.rows_claiming_absent_bytes, 0);
ok("reports zero unknown-while-absent after the repairs", status.rows_unknown_while_absent, 0);
ok("reports the registry row count", status.registry_rows, 4);

await db.close();
console.log(`\n${checks} checks, ${failures} FAILURES`);
if (failures > 0) process.exit(1);
