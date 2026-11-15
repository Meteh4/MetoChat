// P06-011: a retry must land on the same reservation, not a second one.
//
// `reserve_upload_path` mints a fresh uuid per call, so a retried upload reserves a second object for the same canonical attachment.
// The new function looks the caller's key up first. Its own logic is what is tested here; `reserve_upload_path` itself is stubbed,
// because the real one needs Storage policies, conversation participation and bucket configuration that this environment does not have.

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

const FILE = "20270118123300_idempotent_upload_reservation.sql";
const sql = await readFile(new URL(`../../supabase/migrations/${FILE}`, import.meta.url), "utf8");
const code = sql.replace(/--[^\r\n]*/g, "");

section("A. additive only");
ok("does not replace reserve_upload_path", /create or replace function public\.reserve_upload_path\s*\(/.test(code), false);
ok("adds the key column", /add column if not exists reservation_key text/i.test(code), true);
ok("partial unique index", /create unique index if not exists[\s\S]{0,200}where reservation_key is not null/i.test(code), true);
ok("grants to authenticated only", /grant execute on function public\.reserve_upload_path_keyed[\s\S]{0,80}to authenticated, service_role/i.test(code), true);
ok("revokes from anon", /revoke execute on function public\.reserve_upload_path_keyed[\s\S]{0,80}from public, anon/i.test(code), true);

section("B. behaviour, with the deployed reserve stubbed");
const db = new PGlite();
await db.exec(`
  create schema if not exists auth;
  create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid $$;
  create function public.upload_reservation_ttl() returns interval language sql immutable as $$ select interval '15 minutes' $$;
  create table public.attachment_objects (
    id uuid primary key default gen_random_uuid(),
    bucket_id text not null,
    object_path text not null unique,
    object_class text not null,
    owner_uuid uuid,
    lifecycle_state text not null default 'reserved',
    content_type text,
    size_bytes bigint,
    allowed_content_types text[],
    max_size_bytes bigint,
    reservation_expires_at timestamptz,
    state_changed_at timestamptz not null default now(),
    reservation_key text
  );
  -- The deployed function, reduced to what the new one depends on: it always creates a new row.
  create function public.reserve_upload_path(p_object_class text, p_file_name text default null, p_conversation_id uuid default null,
                                             p_content_type text default null, p_size_bytes bigint default null, p_ttl_seconds integer default null)
  returns jsonb language plpgsql as $$
  declare v_id uuid; v_path text;
  begin
    v_path := gen_random_uuid()::text || '/' || coalesce(p_file_name, 'x.jpg');
    insert into public.attachment_objects (bucket_id, object_path, object_class, owner_uuid, content_type, size_bytes,
                                           allowed_content_types, max_size_bytes, reservation_expires_at)
    values ('chat-media', v_path, p_object_class, auth.uid(), p_content_type, p_size_bytes, array['image/jpeg'], 52428800,
            now() + interval '15 minutes')
    returning id into v_id;
    return jsonb_build_object('object_id', v_id, 'bucket_id', 'chat-media', 'object_path', v_path,
                              'object_class', p_object_class, 'owner_uuid', auth.uid(),
                              'content_type', p_content_type, 'size_bytes', p_size_bytes,
                              'allowed_content_types', to_jsonb(array['image/jpeg']),
                              'max_size_bytes', 52428800, 'reservation_expires_at', now() + interval '15 minutes',
                              'ttl_seconds', 900);
  end; $$;
  create function public.release_upload_reservation(p_object_id uuid) returns jsonb language plpgsql as $$
  begin
    delete from public.attachment_objects where id = p_object_id and lifecycle_state = 'reserved';
    return jsonb_build_object('released', true);
  end; $$;
`);
// Column and index from the migration (the function needs them).
await db.exec(sql.slice(sql.indexOf("alter table public.attachment_objects"), sql.indexOf("create or replace function public.reserve_upload_path_keyed")));
const fStart = sql.indexOf("create or replace function public.reserve_upload_path_keyed");
await db.exec(sql.slice(fStart, sql.indexOf("$$;", fStart) + 3));

const OWNER = "11111111-1111-4111-8111-111111111111";
const OTHER = "22222222-2222-4222-8222-222222222222";
const asUser = async (uid) => db.exec(`select set_config('request.jwt.claim.sub', '${uid}', false)`);
const call = async (key, cls = "message_attachment", owner = OWNER) => {
  await asUser(owner);
  return (await db.query("select public.reserve_upload_path_keyed($1,$2,$3,$4,$5,$6::bigint,$7::integer) as r",
    [key, cls, "a.jpg", "0fbd7e75-76de-4492-ba82-6c9bab283d06", "image/jpeg", 1024, null])).rows[0].r;
};
const rows = async () => (await db.query("select count(*)::int as n from public.attachment_objects")).rows[0].n;

await asUser(OWNER);
const first = await call("retry-key-0001");
ok("first call creates", first.reused, false);
ok("one row after the first call", await rows(), 1);

const second = await call("retry-key-0001");
ok("retry reports reuse", second.reused, true);
ok("retry is not complete", second.complete, false);
ok("retry returns the same object", second.object_id, first.object_id);
ok("retry returns the same path", second.object_path, first.object_path);
ok("still exactly one row", await rows(), 1);

await db.exec("update public.attachment_objects set reservation_expires_at = now() - interval '1 hour'");
const third = await call("retry-key-0001");
ok("a lapsed window is refreshed, not duplicated", third.reused, true);
ok("and it is the same object", third.object_id, first.object_id);
ok("one row still", await rows(), 1);
const live = (await db.query("select reservation_expires_at > now() as ok from public.attachment_objects")).rows[0].ok;
ok("the refreshed window is in the future", live, true);

await db.exec("update public.attachment_objects set lifecycle_state = 'uploaded'");
const fourth = await call("retry-key-0001");
ok("an uploaded object is returned as complete", [fourth.reused, fourth.complete], [true, true]);
ok("no second row after completion", await rows(), 1);

const other = await call("another-key-0002");
ok("a different key creates a second row", [other.reused, await rows()], [false, 2]);
const otherOwner = await call("retry-key-0001", "message_attachment", OTHER);
ok("the same key under another owner is a different object", [otherOwner.reused, otherOwner.object_id !== first.object_id], [false, true]);

await db.exec("update public.attachment_objects set lifecycle_state = 'deletion_eligible' where reservation_key = 'retry-key-0001'");
let refused = null;
try { await call("retry-key-0001"); } catch (e) { refused = /deletable_state/.test(String(e.message)); }
ok("a key pointing at a deletable object is refused", refused, true);

let badKey = null;
try { await call("bad key with spaces"); } catch (e) { badKey = /key_invalid/.test(String(e.message)); }
ok("a malformed key is refused", badKey, true);

await db.close();
console.log(`\n${checks} checks, ${failures} FAILURES`);
if (failures > 0) process.exit(1);
