// P06-039: group-photo replacement/removal through registry reference transitions.
//
// Acceptance: "the old object is queued only after the conversation no longer references it."
//
// The ordering is the whole claim, and it is easy to get wrong in exactly one way: drop the previous reference and
// attach the new one in the wrong order, since both use the same subject (`conversation_group_photo` = conversation
// id). Dropping after attaching would delete the reference that was just written, leaving a live group photo whose
// object looks unreferenced — which is the input a sweep deletes.
//
// This rehearsal loads the DEPLOYED trigger function (20270118120900, unchanged) and drives it through INSERT,
// replacement, no-op update, clear and a refusal, against stubs of the primitives it calls. What it proves is the
// branch and the ordering; what it cannot prove is that real Storage bytes exist, which is why the live half is the
// owner's P06-044 run and not this file.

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

const FILE = "20270118120900_group_photo_registration.sql";
const sql = await readFile(new URL(`../../supabase/migrations/${FILE}`, import.meta.url), "utf8");
const code = sql.replace(/--[^\r\n]*/g, "");

section("A. the deployed writer chain does not bypass the registry");
const setPhoto = await readFile(new URL("../../supabase/migrations/20261015120800_group_photos_and_membership_events.sql", import.meta.url), "utf8");
const removePhoto = await readFile(new URL("../../supabase/migrations/20261020120000_group_photo_removal.sql", import.meta.url), "utf8");
const writers = (setPhoto + removePhoto).replace(/--[^\r\n]*/g, "");
ok("set_group_photo never writes storage", /(insert\s+into|update|delete\s+from)\s+storage\.objects/i.test(writers), false);
ok("remove_group_photo never writes storage", /(insert\s+into|update|delete\s+from)\s+storage\.objects/i.test(removePhoto.replace(/--[^\r\n]*/g, "")), false);
ok("no writer touches attachment_objects", /(insert\s+into|update|delete\s+from)\s+public\.attachment_objects/i.test(writers), false);
ok("no writer touches references", /(insert\s+into|update|delete\s+from)\s+public\.attachment_object_references/i.test(writers), false);
ok("both writers only move the column", /set\s+group_photo_path\s*=/i.test(writers), true);

section("B. the trigger drops before it attaches");
{
  const s0 = code.indexOf("function public.capture_group_photo_reference");
  const body = code.slice(s0, code.indexOf("$$;", s0));
  const drop = body.indexOf("drop_object_references");
  const attach = body.indexOf("attach_object_reference");
  ok("both calls present", drop > 0 && attach > 0, true);
  ok("drop precedes attach", drop < attach, true);
  ok("only its own class is dropped", /drop_object_references\('conversation_group_photo'/.test(body), true);
  ok("gated closed by default", /attachment_reference_guard_enabled/.test(body) && /is distinct from 'true'/.test(body), true);
  ok("direct chats skipped", /new\.kind is distinct from 'group'/.test(body), true);
  ok("unchanged value is a no-op", /v_path is not distinct from v_previous/.test(body), true);
  ok("cleared photo returns after the drop", /if v_path is null then\s*return null;/.test(body), true);
  ok("an object on a deletion path is refused",
    /'deletion_eligible', 'deletion_queued', 'deletion_failed'/.test(body) && /raise exception 'group photo capture: deletable_state/.test(body), true);
  ok("no delete of a storage object", /delete\s+from\s+storage\.objects/i.test(body), false);
  ok("no registry row is deleted", /delete\s+from\s+public\.attachment_objects/i.test(body), false);
}

section("C. behaviour — the trigger executed through real transitions");
const db = new PGlite();
await db.exec(`
  create schema storage;
  create table storage.objects (bucket_id text, name text, metadata jsonb, created_at timestamptz default now());
  create function storage.foldername(p text) returns text[] language sql immutable as $f$
    select case when array_length(string_to_array(p, '/'), 1) > 1
                then (string_to_array(p, '/'))[1:array_length(string_to_array(p, '/'), 1) - 1]
                else array[]::text[] end
  $f$;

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

  -- The primitives, stubbed to the semantics the deployed ones guarantee: registration is idempotent and opens
  -- at reserved; attach is idempotent; drop removes exactly one class+subject.
  create function public.register_attachment_object(p_bucket text, p_path text, p_class text, p_owner uuid, p_type text default null, p_size bigint default null)
  returns uuid language plpgsql as $f$
  declare v uuid;
  begin
    select id into v from public.attachment_objects where bucket_id = p_bucket and object_path = p_path;
    if v is not null then return v; end if;
    insert into public.attachment_objects (bucket_id, object_path, object_class, owner_uuid, content_type, size_bytes)
    values (p_bucket, p_path, p_class, p_owner, p_type, p_size) returning id into v;
    return v;
  end $f$;

  create function public.attach_object_reference(p_id uuid, p_class text, p_ref text) returns void language plpgsql as $f$
  begin
    insert into public.attachment_object_references (object_id, reference_class, reference_id)
    values (p_id, p_class, p_ref) on conflict do nothing;
    update public.attachment_objects set lifecycle_state = 'uploaded' where id = p_id and lifecycle_state = 'reserved';
  end $f$;

  create function public.drop_object_references(p_class text, p_ref text) returns void language plpgsql as $f$
  begin
    delete from public.attachment_object_references where reference_class = p_class and reference_id = p_ref;
  end $f$;

  create table public.conversations (
    id uuid primary key default gen_random_uuid(),
    kind text not null,
    group_photo_path text
  );
`);

const start = sql.indexOf("create or replace function public.capture_group_photo_reference");
await db.exec(sql.slice(start, sql.indexOf("$$;", start) + 3));
await db.exec(`
  create trigger conversations_after_group_photo_update
    after insert or update of group_photo_path on public.conversations
    for each row execute function public.capture_group_photo_reference();
`);

const conv = "11111111-1111-4111-8111-111111111111";
const uploader = "22222222-2222-4222-8222-222222222222";
const photoA = `${conv}/${uploader}/aaaa/0.jpg`;
const photoB = `${conv}/${uploader}/bbbb/0.jpg`;
await db.exec(`
  insert into storage.objects (bucket_id, name, metadata) values
    ('chat-media', '${photoA}', '{"mimetype":"image/jpeg","size":"1111"}'),
    ('chat-media', '${photoB}', '{"mimetype":"image/jpeg","size":"2222"}');
`);

async function refs() {
  return (await db.query(
    "select r.reference_class, a.object_path from public.attachment_object_references r join public.attachment_objects a on a.id = r.object_id order by a.object_path")).rows;
}
async function candidates() {
  // The P06-022 predicate, in its essential form: a registered object that is uploadable, classed, and unreferenced.
  return (await db.query(`
    select a.object_path from public.attachment_objects a
    where a.lifecycle_state = 'uploaded'
      and a.object_class <> 'unknown'
      and not exists (select 1 from public.attachment_object_references r where r.object_id = a.id)
    order by a.object_path`)).rows.map((r) => r.object_path);
}

// A direct chat must be ignored entirely.
await db.exec(`insert into public.conversations (id, kind) values ('33333333-3333-4333-8333-333333333333','direct')`);
await db.exec(`update public.conversations set group_photo_path = '${photoA}' where kind = 'direct'`);
ok("a direct chat creates no reference", (await refs()).length, 0);

// A group photo is set.
await db.exec(`insert into public.conversations (id, kind) values ('${conv}','group')`);
await db.exec(`update public.conversations set group_photo_path = '${photoA}' where id = '${conv}'`);
ok("one reference after setting", await refs(), [{ reference_class: "conversation_group_photo", object_path: photoA }]);
ok("the object is registered as a group photo", (await db.query(
  "select object_class, lifecycle_state, owner_uuid::text as owner from public.attachment_objects where object_path = $1", [photoA])).rows[0],
  { object_class: "group_photo", lifecycle_state: "uploaded", owner: uploader });
ok("the current photo is never a candidate", await candidates(), []);

// Replacement: A loses the reference, B gains it, and the ordering is asserted by the outcome (a drop-after-attach
// implementation would leave zero references on B).
await db.exec(`update public.conversations set group_photo_path = '${photoB}' where id = '${conv}'`);
ok("exactly one reference after replacement", await refs(), [{ reference_class: "conversation_group_photo", object_path: photoB }]);
ok("the old object is a candidate only now", await candidates(), [photoA]);
ok("the old object still has its registry row", (await db.query(
  "select count(*)::int as n from public.attachment_objects where object_path = $1", [photoA])).rows[0].n, 1);

// An unchanged value must be inert.
await db.exec(`update public.conversations set group_photo_path = '${photoB}' where id = '${conv}'`);
ok("an unchanged update changes nothing", await refs(), [{ reference_class: "conversation_group_photo", object_path: photoB }]);

// Clearing: the reference goes, the rows stay.
await db.exec(`update public.conversations set group_photo_path = null where id = '${conv}'`);
ok("clearing removes the reference", await refs(), []);
ok("both objects remain registered", (await db.query(
  "select count(*)::int as n from public.attachment_objects")).rows[0].n, 2);
ok("cleared photo is a candidate, nothing is deleted", await candidates(), [photoA, photoB]);

// An object already on a deletion path cannot become the current photo.
await db.exec(`update public.attachment_objects set lifecycle_state = 'deletion_eligible' where object_path = '${photoB}'`);
let refused = null;
try {
  await db.exec(`update public.conversations set group_photo_path = '${photoB}' where id = '${conv}'`);
} catch (e) {
  refused = String(e.message).includes("deletable_state");
}
ok("an object on a deletion path is refused", refused, true);

// And the closed gate makes the whole capture inert.
await db.exec(`update public.attachment_lifecycle_config set value = 'false' where key = 'attachment_reference_guard_enabled'`);
await db.exec(`update public.attachment_objects set lifecycle_state = 'uploaded' where object_path = '${photoB}'`);
await db.exec(`update public.conversations set group_photo_path = '${photoB}' where id = '${conv}'`);
ok("a closed gate registers nothing", await refs(), []);

await db.close();

console.log(`\n${checks} checks, ${failures} FAILURES (local rehearsal; the live half is P06-044)`);
if (failures > 0) process.exit(1);
