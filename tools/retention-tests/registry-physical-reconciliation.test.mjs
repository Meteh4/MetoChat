// P06-034: registry rows whose physical object is not there.
//
// The live finding (2026-11-11): 44 registry rows, 13 with no catalog object — 7 confirmed erasures, 1 dead letter,
// and **5 `uploaded` rows whose bytes are gone** while references still point at them. The registry was claiming
// "the bytes are there" about objects that are not.
//
//   1. STATIC — the repair corrects exactly one field and refuses to be a second deletion path.
//   2. BEHAVIOURAL — the report classifies five distinct row shapes, the repair touches only `unknown` rows, and
//      lifecycle state, ownership and references come out the other side unchanged.
//
// LOCAL EVIDENCE ONLY. `storage.objects` is stubbed; what is proven is the classification and the write discipline,
// not the catalog's own behaviour.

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

const FILE = "20270118122700_registry_physical_state_reconciliation.sql";
const sql = await readFile(new URL(`../../supabase/migrations/${FILE}`, import.meta.url), "utf8");
const code = sql.replace(/--[^\r\n]*/g, "");

section("A. two functions, and the repair is not a deletion path");
ok("two create or replace functions", (code.match(/create\s+or\s+replace\s+function/gi) ?? []).length, 2);
ok("no delete from anywhere", /delete\s+from/i.test(code), false);
ok("no reference edit", /(delete\s+from|update)\s+public\.attachment_object_references/i.test(code), false);
ok("no storage.objects write", /(insert\s+into|update|delete\s+from)\s+storage\.objects/i.test(code), false);
ok("no cron", /cron\./i.test(code), false);
ok("no config or gate mutation", /(insert\s+into|update)\s+public\.(retention_config|attachment_lifecycle_config)/i.test(code), false);
ok("report is read-only by promise", /'writes_nothing', true/.test(code), true);

section("B. the repair writes one field and only for one input");
{
  const s0 = code.indexOf("function public.reconcile_registry_physical_state");
  const body = code.slice(s0, code.indexOf("$$;", s0));
  ok("one update statement", (body.match(/\bupdate\s+public\.attachment_objects/gi) ?? []).length, 1);
  ok("sets physical_state", /set\s+physical_state\s*=\s*'missing'/.test(body), true);
  ok("stamps the check", /physical_checked_at\s*=\s*now\(\)/.test(body), true);
  ok("never writes lifecycle_state", /lifecycle_state\s*=(?!>)/.test(body.replace(/lifecycle_state in \([^)]*\)/g, "")), false);
  ok("never writes owner_uuid", /owner_uuid\s*=(?!>)/.test(body), false);
  ok("only unknown rows", /physical_state = 'unknown'/.test(body), true);
  ok("re-checks the guard in the update", (body.match(/physical_state = 'unknown'/g) ?? []).length, 2);
}
ok("dry run defaults to true", /p_dry_run\s+boolean\s+default\s+true/i.test(code), true);
ok("null dry run is dry", /coalesce\(p_dry_run,\s*true\)/i.test(code), true);
ok("empty search_path", (code.match(/set\s+search_path\s*=\s*''/gi) ?? []).length, 2);
ok("four revokes, two grants to service_role",
  (code.match(/revoke\s+all\s+on\s+function/gi) ?? []).length === 4
  && (code.match(/grant\s+execute\s+on\s+function[^;]*service_role/gi) ?? []).length === 2, true);
ok("no grant to anon or authenticated", /grant\s+execute[^;]*to\s+(anon|authenticated)/i.test(code), false);

section("C. behaviour — five row shapes against a stubbed catalog");
const db = new PGlite();
await db.exec(`
  create schema storage;
  create table storage.objects (bucket_id text not null, name text not null);
  create table public.attachment_objects (
    id uuid primary key default gen_random_uuid(),
    bucket_id text not null,
    object_path text not null,
    object_class text not null,
    owner_uuid uuid,
    lifecycle_state text not null,
    physical_state text not null default 'unknown',
    physical_checked_at timestamp with time zone,
    state_changed_at timestamp with time zone not null default now()
  );
  create table public.attachment_object_references (
    id uuid primary key default gen_random_uuid(),
    object_id uuid not null references public.attachment_objects (id),
    reference_class text not null,
    reference_id text not null
  );
`);

function extract(name) {
  const start = sql.indexOf(`create or replace function public.${name}`);
  return sql.slice(start, sql.indexOf("$$;", start) + 3);
}
await db.exec(extract("attachment_registry_catalog_report"));
await db.exec(extract("reconcile_registry_physical_state"));

// a) erased and absent — agreement, not a discrepancy
await db.exec(`insert into public.attachment_objects (bucket_id, object_path, object_class, lifecycle_state, physical_state)
               values ('link-previews','gone/erased.bin','link_preview','deleted_confirmed','confirmed')`);
// b) uploaded, absent, still referenced — the live defect
await db.exec(`insert into public.attachment_objects (bucket_id, object_path, object_class, lifecycle_state, physical_state)
               values ('sticker-library','gone/sticker.webp','sticker','uploaded','unknown')`);
await db.exec(`insert into public.attachment_object_references (object_id, reference_class, reference_id)
               select id, 'sticker_pack_item', 'pack-1' from public.attachment_objects where object_path = 'gone/sticker.webp'`);
// c) uploaded, absent, no reference — a phantom
await db.exec(`insert into public.attachment_objects (bucket_id, object_path, object_class, lifecycle_state, physical_state)
               values ('dsar-exports','gone/export.zip','dsar_export','uploaded','unknown')`);
// d) uploaded and present — not a gap at all
await db.exec(`insert into public.attachment_objects (bucket_id, object_path, object_class, lifecycle_state, physical_state)
               values ('chat-media','here/real.jpg','message_attachment','uploaded','unknown')`);
await db.exec(`insert into storage.objects (bucket_id, name) values ('chat-media','here/real.jpg')`);
// e) dead letter from P06-027 — absent and already known missing
await db.exec(`insert into public.attachment_objects (bucket_id, object_path, object_class, lifecycle_state, physical_state)
               values ('chat-media','gone/physical.bin','message_attachment','quarantined','missing')`);

const report = (await db.query("select public.attachment_registry_catalog_report() as r")).rows[0].r;
ok("registry total", report.summary.registry_rows, 5);
ok("catalog total", report.summary.catalog_rows, 1);
ok("absent rows", report.summary.catalog_absent, 4);
ok("confirmed erasure classified", report.summary.expected_after_erasure, 1);
ok("referenced-and-missing classified", report.summary.referenced_object_missing, 1);
ok("phantom classified", report.summary.phantom_without_reference, 1);
ok("dead letter classified", report.summary.dead_letter, 1);
ok("rows claiming uploaded while absent", report.summary.claiming_uploaded_while_absent, 2);
ok("unknown physical state while absent", report.summary.physical_state_unknown_while_absent, 2);
ok("the report lists exactly the four absent rows", report.items.length, 4);
ok("no path leaks into the report", JSON.stringify(report).includes("gone/sticker"), false);

const dry = (await db.query("select public.reconcile_registry_physical_state(500, true) as r")).rows[0].r;
ok("dry run would repair two", [dry.would_repair, dry.repaired], [2, 0]);
ok("dry run wrote nothing", (await db.query(
  "select count(*)::int as n from public.attachment_objects where physical_state = 'missing'")).rows[0].n, 1);

const real = (await db.query("select public.reconcile_registry_physical_state(500, false) as r")).rows[0].r;
ok("real run repairs two", [real.repaired, real.would_repair], [2, 0]);
const after = (await db.query(
  "select object_path, lifecycle_state, physical_state, owner_uuid, physical_checked_at is not null as stamped from public.attachment_objects order by object_path")).rows;
// Ordered by object_path: gone/erased.bin, gone/export.zip, gone/physical.bin, gone/sticker.webp, here/real.jpg
ok("lifecycle states untouched", after.map((r) => r.lifecycle_state),
  ["deleted_confirmed", "uploaded", "quarantined", "uploaded", "uploaded"]);
ok("only the two unknown rows became missing", after.map((r) => r.physical_state),
  ["confirmed", "missing", "missing", "missing", "unknown"]);
ok("the present object was not touched", after[4].physical_state, "unknown");
ok("ownership never guessed", after.every((r) => r.owner_uuid === null), true);
ok("only the repaired rows carry a fresh check timestamp", after.filter((r) => r.stamped).length, 2);
ok("references untouched", (await db.query(
  "select count(*)::int as n from public.attachment_object_references")).rows[0].n, 1);

const second = (await db.query("select public.reconcile_registry_physical_state(500, false) as r")).rows[0].r;
ok("idempotent: a second run repairs nothing", second.repaired, 0);

await db.close();

console.log(`\n${checks} checks, ${failures} FAILURES`);
if (failures > 0) process.exit(1);
