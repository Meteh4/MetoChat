// P06-068: a reference whose subject does not exist is a permanent lock, not a lifecycle reference.
//
// P06-067 registered 13 live media objects and attached 13 references with subjects of the form message_id/position.
// Its own note refused to fabricate `message_attachments` rows. Measured afterwards (AUDIT-132): all 13 subjects are
// missing, because that table is empty — the very defect P06-067 was answering. An object with a reference is never a
// candidate, and the only trigger that drops a reference fires on a delete of a row that does not exist, so those
// objects were pinned forever: invisible before, immortal after.
//
//   1. STATIC — the repair creates subjects, never deletes a reference, never registers an object, never invents
//      geometry, and is dry by default.
//   2. BEHAVIOURAL — the report classifies healthy, dangling and unknown-class references; the repair inserts the
//      provable fields, skips a thumbnail so it cannot become a second view of the same bytes, and is idempotent.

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

const FILE = "20270118122800_dangling_reference_repair.sql";
const sql = await readFile(new URL(`../../supabase/migrations/${FILE}`, import.meta.url), "utf8");
const code = sql.replace(/--[^\r\n]*/g, "");
const decodeFile = await readFile(new URL("../../supabase/migrations/20270118122500_conventional_media_reference_backfill.sql", import.meta.url), "utf8");

section("A. the repair creates subjects and destroys nothing");
ok("two create or replace functions", (code.match(/create\s+or\s+replace\s+function/gi) ?? []).length, 2);
ok("no delete from anywhere", /delete\s+from/i.test(code), false);
ok("no reference is dropped", /delete\s+from\s+public\.attachment_object_references/i.test(code), false);
ok("no object is registered", /register_attachment_object|insert\s+into\s+public\.attachment_objects/i.test(code), false);
ok("no storage.objects write", /(insert\s+into|update|delete\s+from)\s+storage\.objects/i.test(code), false);
ok("no cron, no config mutation", /cron\./i.test(code), false);
ok("inserts into message_attachments only", (code.match(/insert\s+into\s+public\.\w+/gi) ?? []).length, 1);
{
  // Scoped to the INSERT's column list: the function's own documentation legitimately names these fields.
  const s0 = code.indexOf("insert into public.message_attachments");
  const cols = code.slice(s0, code.indexOf(")", code.indexOf("values", s0)));
  ok("geometry is never invented", /\bwidth\b|\bheight\b|\bduration_ms\b|\bwaveform\b/.test(cols), false);
}
ok("dry by default", /p_dry_run\s+boolean\s+default\s+true/i.test(code), true);
ok("null dry run is dry", /coalesce\(p_dry_run,\s*true\)/i.test(code), true);
ok("a thumbnail is not restored as a primary", /is_thumbnail'\)::boolean then/.test(code), true);
ok("per-row failures do not abort the batch", /exception\s+when others then/.test(code), true);
ok("unknown classes fail closed in the report", /else true/.test(code), true);
ok("empty search_path", (code.match(/set\s+search_path\s*=\s*''/gi) ?? []).length, 2);
ok("four revokes, two grants to service_role",
  (code.match(/revoke\s+all\s+on\s+function/gi) ?? []).length === 4
  && (code.match(/grant\s+execute\s+on\s+function[^;]*service_role/gi) ?? []).length === 2, true);

section("B. behaviour — dangling detection and subject restoration");
const db = new PGlite();
await db.exec(`
  create schema storage;
  create table storage.objects (bucket_id text, name text);
  create table public.profiles (id uuid primary key);
  create table public.conversations (id uuid primary key, kind text);
  create table public.sticker_pack_items (id uuid primary key);
  create table public.dsar_export_jobs (id uuid primary key);
  create table public.messages (
    id uuid primary key default gen_random_uuid(),
    conversation_id uuid not null,
    sender_id uuid not null,
    client_id uuid not null
  );
  create table public.message_attachments (
    message_id uuid not null references public.messages (id) on delete cascade,
    position smallint not null check (position between 0 and 9),
    storage_path text not null,
    mime_type text not null,
    size_bytes bigint not null check (size_bytes > 0),
    file_name text,
    width integer,
    height integer,
    duration_ms integer,
    thumbnail_path text,
    waveform smallint[],
    primary key (message_id, position),
    constraint message_attachments_storage_path_key unique (storage_path)
  );
  create table public.attachment_objects (
    id uuid primary key default gen_random_uuid(),
    bucket_id text not null,
    object_path text not null,
    object_class text not null,
    content_type text,
    size_bytes bigint,
    lifecycle_state text not null,
    state_changed_at timestamptz not null default now(),
    constraint attachment_objects_bucket_path_key unique (bucket_id, object_path)
  );
  create table public.attachment_object_references (
    id uuid primary key default gen_random_uuid(),
    object_id uuid not null references public.attachment_objects (id),
    reference_class text not null,
    reference_id text not null
  );
`);

function extract(src, name) {
  const start = src.indexOf(`create or replace function public.${name}`);
  return src.slice(start, src.indexOf("$$;", start) + 3);
}
await db.exec(extract(decodeFile, "chat_media_path_decode"));
await db.exec(extract(sql, "attachment_dangling_reference_report"));
await db.exec(extract(sql, "restore_message_attachment_rows"));

const conv = "aaaaaaaa-1111-4111-8111-111111111111";
const sender = "bbbbbbbb-2222-4222-8222-222222222222";
const clientA = "cccccccc-3333-4333-8333-333333333333";
const clientB = "dddddddd-4444-4444-8444-444444444444";
const msgA = "eeeeeeee-5555-4555-8555-555555555555";
const msgB = "ffffffff-6666-4666-8666-666666666666";
const pathA = `${conv}/${sender}/${clientA}/0.jpg`;
const thumbB = `${conv}/${sender}/${clientB}/0_thumb.jpg`;
const pathB = `${conv}/${sender}/${clientB}/0.mp4`;

await db.exec(`
  insert into public.messages (id, conversation_id, sender_id, client_id) values
    ('${msgA}', '${conv}', '${sender}', '${clientA}'),
    ('${msgB}', '${conv}', '${sender}', '${clientB}');
  insert into storage.objects (bucket_id, name) values
    ('chat-media', '${pathA}'), ('chat-media', '${pathB}'), ('chat-media', '${thumbB}');
  insert into public.attachment_objects (bucket_id, object_path, object_class, content_type, size_bytes, lifecycle_state) values
    ('chat-media', '${pathA}', 'message_attachment', 'application/octet-stream', 111, 'uploaded'),
    ('chat-media', '${pathB}', 'message_attachment', 'application/octet-stream', 222, 'uploaded'),
    ('chat-media', '${thumbB}', 'message_attachment', 'application/octet-stream', 33, 'uploaded');
  insert into public.attachment_object_references (object_id, reference_class, reference_id)
    select id, 'message_attachment', '${msgA}/0' from public.attachment_objects where object_path = '${pathA}';
  insert into public.attachment_object_references (object_id, reference_class, reference_id)
    select id, 'message_attachment', '${msgB}/0' from public.attachment_objects where object_path = '${pathB}';
  insert into public.attachment_object_references (object_id, reference_class, reference_id)
    select id, 'message_attachment_thumbnail', '${msgB}/0' from public.attachment_objects where object_path = '${thumbB}';
  -- one healthy reference, to prove the report is not just counting rows
  insert into public.sticker_pack_items (id) values ('99999999-1111-4111-8111-111111111111');
  insert into public.attachment_objects (bucket_id, object_path, object_class, lifecycle_state)
    values ('sticker-library', 'pack/a.webp', 'sticker', 'uploaded');
  insert into public.attachment_object_references (object_id, reference_class, reference_id)
    select id, 'sticker_pack_item', '99999999-1111-4111-8111-111111111111' from public.attachment_objects where object_path = 'pack/a.webp';
`);

const before = (await db.query("select public.attachment_dangling_reference_report() as r")).rows[0].r;
ok("references counted", before.summary.references, 4);
ok("three are dangling (message_attachments is empty)", before.summary.dangling, 3);
ok("one is healthy", before.summary.healthy, 1);
ok("by_class names the message classes",
  before.by_class.filter((c) => c.dangling > 0).map((c) => c.reference_class).sort(),
  ["message_attachment", "message_attachment_thumbnail"]);
ok("no path leaks into the report", JSON.stringify(before).includes(conv), false);

const dry = (await db.query("select public.restore_message_attachment_rows(200, true) as r")).rows[0].r;
ok("dry run would insert two primaries", dry.would_insert, 2);
ok("dry run wrote nothing", (await db.query(
  "select count(*)::int as n from public.message_attachments")).rows[0].n, 0);
ok("dry run reports the poster frame", dry.items.map((i) => i.has_thumbnail).sort(), [false, true]);

const real = (await db.query("select public.restore_message_attachment_rows(200, false) as r")).rows[0].r;
ok("real run inserts two", [real.inserted, real.failed, real.skipped], [2, 0, 1]);
const rows = (await db.query(
  "select message_id::text as m, position, storage_path, mime_type, size_bytes, thumbnail_path, width, height, duration_ms from public.message_attachments order by storage_path")).rows;
ok("message A row", [rows[0].m, rows[0].position, rows[0].storage_path, rows[0].size_bytes], [msgA, 0, pathA, 111]);
ok("message B row carries the poster frame", [rows[1].m, rows[1].thumbnail_path], [msgB, thumbB]);
ok("geometry was never invented", rows.map((r) => [r.width, r.height, r.duration_ms]), [[null, null, null], [null, null, null]]);
ok("the thumbnail object did not become a primary row",
  rows.some((r) => r.storage_path === thumbB), false);

const after = (await db.query("select public.attachment_dangling_reference_report() as r")).rows[0].r;
ok("nothing is dangling any more", after.summary.dangling, 0);
ok("all four references are healthy", after.summary.healthy, 4);

const second = (await db.query("select public.restore_message_attachment_rows(200, false) as r")).rows[0].r;
// Only the thumbnail object is still a candidate for skipping; the two primaries now have rows.
ok("idempotent: a second run inserts nothing", [second.inserted, second.skipped], [0, 1]);

await db.close();

console.log(`\n${checks} checks, ${failures} FAILURES`);
if (failures > 0) process.exit(1);
