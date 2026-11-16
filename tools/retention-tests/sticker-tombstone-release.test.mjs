// P06-062: a sticker tombstone ends the reference (option A, owner decision 2026-11-11).
//
// Acceptance: "deleting a sticker deletes it" — the tombstone must end the reference in the same transaction, so the
// object becomes a deletion candidate, instead of the permanent reference that kept it alive forever while the client
// had already erased the bytes.
//
// This loads the whole NEW migration, including its trigger DDL, so the column list is tested rather than assumed: the
// deployed trigger listened on `update of storage_path`, which means the tombstone-only write that this fix is about
// never reached the function at all. A function change alone would have been dead code, and a rehearsal that called the
// function directly would not have noticed.
//
// What it cannot prove: that real Storage bytes exist, or that the worker picks the freed object up — the live probe
// after deploy is what shows that.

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

const FILE = "20270118123600_sticker_tombstone_release.sql";
const sql = await readFile(new URL(`../../supabase/migrations/${FILE}`, import.meta.url), "utf8");

section("A. the migration does not delete anything the lifecycle owns");
ok("no storage write", /(delete\s+from|insert\s+into|update)\s+storage\.objects/i.test(sql), false);
ok("no registry row deletion", /delete\s+from\s+public\.attachment_objects/i.test(sql), false);
ok("no lifecycle state write", /update\s+public\.attachment_objects/i.test(sql), false);
// The words appear in the refusal check; what must not appear is a transition or a queue write.
ok("no eligibility transition is written", /set\s+lifecycle_state\s*=\s*'deletion_/i.test(sql.replace(/--[^\r\n]*/g, "")), false);
ok("nothing is enqueued", /insert\s+into\s+public\.attachment_deletion_queue/i.test(sql), false);
ok("references are only dropped through the primitive", /perform public\.drop_object_references/.test(sql), true);
ok("the trigger listens on is_deleted", /update of storage_path, is_deleted or delete/i.test(sql), true);
ok("the repair is scoped to already-tombstoned rows", /delete from public\.attachment_object_references r[\s\S]*?and i\.is_deleted;/.test(sql), true);

const db = new PGlite();
await db.exec(`
  create schema storage;
  create table storage.objects (bucket_id text, name text, metadata jsonb, created_at timestamptz default now());

  create table public.attachment_lifecycle_config (key text primary key, value text not null);
  insert into public.attachment_lifecycle_config values ('attachment_reference_guard_enabled', 'true');

  create table public.attachment_objects (
    id uuid primary key default gen_random_uuid(),
    bucket_id text not null,
    object_path text not null,
    object_class text not null,
    owner_uuid uuid,
    content_type text,
    size_bytes bigint,
    lifecycle_state text not null default 'reserved',
    physical_state text not null default 'unknown',
    uploaded_at timestamptz,
    constraint attachment_objects_bucket_path_key unique (bucket_id, object_path)
  );
  create table public.attachment_object_references (
    id uuid primary key default gen_random_uuid(),
    object_id uuid not null references public.attachment_objects (id),
    reference_class text not null,
    reference_id text not null,
    unique (object_id, reference_class, reference_id)
  );

  create function public.attach_object_reference(p_id uuid, p_class text, p_ref text) returns void language plpgsql as $f$
  begin
    insert into public.attachment_object_references (object_id, reference_class, reference_id)
    values (p_id, p_class, p_ref) on conflict do nothing;
    update public.attachment_objects set lifecycle_state = 'uploaded' where id = p_id and lifecycle_state = 'reserved';
  end $f$;

  create function public.drop_object_references(p_class text, p_ref text) returns integer language plpgsql as $f$
  declare n integer;
  begin
    delete from public.attachment_object_references where reference_class = p_class and reference_id = p_ref;
    get diagnostics n = row_count;
    return n;
  end $f$;

  create table public.sticker_pack_items (
    id uuid primary key,
    user_id uuid not null,
    pack_id uuid not null,
    storage_path text not null,
    mime_type text not null,
    size_bytes bigint not null,
    is_deleted boolean not null default false
  );
`);

await db.exec(sql);

const user = "22222222-2222-4222-8222-222222222222";
const pack = "33333333-3333-4333-8333-333333333333";
const item = "44444444-4444-4444-8444-444444444444";
const item2 = "55555555-5555-4555-8555-555555555555";
const path = `${user}/${pack}/${item}.png`;
const path2 = `${user}/${pack}/${item2}.webp`;
await db.exec(`
  insert into storage.objects (bucket_id, name, metadata) values
    ('sticker-library', '${path}', '{"mimetype":"image/png","size":"999"}'),
    ('sticker-library', '${path2}', '{"mimetype":"image/webp","size":"888"}');
`);

async function refs() {
  return (await db.query(
    "select r.reference_class, a.object_path from public.attachment_object_references r join public.attachment_objects a on a.id = r.object_id order by a.object_path")).rows;
}
async function candidates() {
  return (await db.query(`
    select a.object_path from public.attachment_objects a
    where a.lifecycle_state = 'uploaded' and a.object_class <> 'unknown'
      and not exists (select 1 from public.attachment_object_references r where r.object_id = a.id)
    order by a.object_path`)).rows.map((r) => r.object_path);
}

section("B. behaviour — a live sticker, then a tombstone");

await db.exec(`insert into public.sticker_pack_items (id, user_id, pack_id, storage_path, mime_type, size_bytes)
               values ('${item}', '${user}', '${pack}', '${path}', 'image/png', 999)`);
ok("a live sticker is registered and referenced", await refs(), [{ reference_class: "sticker_pack_item", object_path: path }]);
ok("a live sticker is not a candidate", await candidates(), []);

await db.exec(`update public.sticker_pack_items set is_deleted = true where id = '${item}'`);
ok("the tombstone drops the reference", await refs(), []);
ok("the object becomes a candidate in the same statement", await candidates(), [path]);
ok("the registry row survives untouched", (await db.query(
  "select object_class, lifecycle_state from public.attachment_objects where object_path = $1", [path])).rows[0],
  { object_class: "sticker", lifecycle_state: "uploaded" });
ok("no lifecycle state was flipped to eligible by the drop", (await db.query(
  "select count(*)::int as n from public.attachment_objects where lifecycle_state <> 'uploaded'")).rows[0].n, 0);

section("C. an already-tombstoned row is inert");
await db.exec(`update public.sticker_pack_items set is_deleted = true where id = '${item}'`);
ok("a repeated tombstone changes nothing", await refs(), []);
ok("still exactly one candidate", (await candidates()).length, 1);

section("D. a row that flips back to live re-registers");
await db.exec(`update public.sticker_pack_items set is_deleted = false where id = '${item}'`);
ok("the reference comes back", await refs(), [{ reference_class: "sticker_pack_item", object_path: path }]);
ok("and the object stops being a candidate", await candidates(), []);

section("E. a fresh item is unaffected by the other item's tombstone");
await db.exec(`insert into public.sticker_pack_items (id, user_id, pack_id, storage_path, mime_type, size_bytes)
               values ('${item2}', '${user}', '${pack}', '${path2}', 'image/webp', 888)`);
ok("two live references", (await refs()).length, 2);

section("F. a revival whose bytes are gone is refused, not silently re-registered");
await db.exec(`update public.attachment_objects set lifecycle_state = 'deleted_confirmed' where object_path = '${path}'`);
await db.exec(`update public.sticker_pack_items set is_deleted = true where id = '${item}'`);
let refused = null;
try {
  await db.exec(`update public.sticker_pack_items set is_deleted = false where id = '${item}'`);
} catch (error) {
  refused = String(error.message);
}
ok("the revival is refused", refused !== null && /deletable_state/.test(refused), true);
ok("the other item is untouched by the refusal", await refs(), [{ reference_class: "sticker_pack_item", object_path: path2 }]);

section("G. the repair statement clears a reference that outlived its bytes");
// The shape the live database was in: a tombstoned row whose reference survived, because the trigger never fired.
await db.exec(`update public.sticker_pack_items set is_deleted = true where id = '${item2}'`);
await db.exec(`insert into public.attachment_object_references (object_id, reference_class, reference_id)
               select id, 'sticker_pack_item', '${item2}' from public.attachment_objects where object_path = '${path2}'`);
ok("the stale reference is present again", (await refs()).length, 1);
const repair = sql.slice(sql.indexOf("delete from public.attachment_object_references r"));
await db.exec(repair);
ok("the repair removes it", await refs(), []);
await db.exec(repair);
ok("and a second run is a no-op", await refs(), []);

// Closing the handle is not cosmetic: a Node process that exits with a live PGlite instance returns a
// non-zero status with no message, so this file printed `PASS — n/n checks` while `npm test` was red.
await db.close();
console.log(`\n${failures === 0 ? "PASS" : "FAIL"} — ${checks - failures}/${checks} checks`);
if (failures > 0) process.exitCode = 1;
