// P06-061: link-preview thumbnail cleanup must queue instead of deleting the Storage catalogue, and the
// registry must replace the URL-substring guards the purge used to re-implement.
//
// Three kinds of assertion again:
//
//   1. ABSENCE — no `delete from storage.objects`, no `storage.allow_delete_query`, no registry-row deletion.
//   2. BEHAVIOUR — executed against minimal tables plus the REAL `attachment_path_from_public_url`, extracted
//      from its migration rather than copied, so the path derivation under test is the one that ships. The
//      `?v=2` case is the point: the old regexp kept the query string, so an expired preview whose URL carried
//      one could never have matched its own registry row.
//   3. CONTRACT — the return value still counts deleted cache rows, the batch bound still clamps, and a
//      thumbnail a live message still shows keeps its reference and is NOT queued.
//
// LOCAL EVIDENCE ONLY. PGlite proves structure and behaviour against stubs. It cannot prove the deployed
// function changed, and it cannot prove any byte was erased — erasure belongs to the P06-024 worker.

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

const OLD_FILE = "20261106120100_link_preview_hardening.sql";
const NEW_FILE = "20270118122300_link_preview_cleanup_registry_queue.sql";
const HELPER_FILE = "20270118121000_remaining_media_class_registration.sql";
const read = (name) => readFile(new URL(`../../supabase/migrations/${name}`, import.meta.url), "utf8");

const bodyOf = (text) => {
  const at = text.indexOf("create or replace function public.purge_expired_link_previews");
  if (at < 0) throw new Error("purge_expired_link_previews definition not found");
  const rest = text.slice(at);
  const first = rest.indexOf("$$");
  return rest.slice(first + 2, rest.indexOf("$$", first + 2));
};
const norm = (sql) => sql.replace(/--[^\r\n]*/g, "").replace(/\s+/g, " ").trim();

const oldBody = bodyOf(await read(OLD_FILE));
const newBody = bodyOf(await read(NEW_FILE));
const helperSql = (text) => {
  const at = text.indexOf("create or replace function public.attachment_path_from_public_url");
  return text.slice(at, text.indexOf("$$;", at) + 3);
};

section("A. the migration applies and the function compiles");
const db = new PGlite();
await db.exec(`
  create schema auth;
  create function auth.uid() returns uuid language sql stable as $fn$ select null::uuid $fn$;

  create table public.link_preview_cache (
    url_hash text primary key,
    preview jsonb not null,
    fetched_at timestamptz not null default now(),
    expires_at timestamptz not null
  );
  create table public.attachment_objects (
    id uuid primary key default gen_random_uuid(),
    bucket_id text not null,
    object_path text not null,
    object_class text not null,
    lifecycle_state text not null default 'uploaded',
    uploaded_at timestamptz,
    state_changed_at timestamptz not null default now(),
    deletion_confirmed_at timestamptz,
    unique (bucket_id, object_path),
    constraint attachment_objects_confirmed_at_check check (
      (lifecycle_state = 'deleted_confirmed') = (deletion_confirmed_at is not null))
  );
  create table public.attachment_object_references (
    id bigserial primary key,
    object_id uuid not null references public.attachment_objects(id) on delete restrict,
    reference_class text not null,
    reference_id text not null
  );
  create function public.drop_object_references(p_reference_class text, p_reference_id text)
  returns integer language plpgsql security definer set search_path = '' as $fn$
  declare v_count integer;
  begin
    delete from public.attachment_object_references
    where reference_class = p_reference_class and reference_id = p_reference_id;
    get diagnostics v_count = row_count;
    return v_count;
  end;
  $fn$;
`);
// The shipping helper, not a copy of it.
await db.exec(helperSql(await read(HELPER_FILE)));

try {
  await db.exec(await read(NEW_FILE));
  ok("migration applied without error", true, true);
} catch (e) {
  ok(`migration applied without error (failed: ${e.message})`, false, true);
  console.log(`\nP06-061 link preview cleanup: ${checks} checks, ${failures} FAILURES`);
  process.exit(1);
}

const meta = (await db.query(`
  select p.prosrc as src, p.prosecdef as definer, p.proconfig::text as config
  from pg_proc p join pg_namespace n on n.oid = p.pronamespace
  where n.nspname = 'public' and p.proname = 'purge_expired_link_previews'
`)).rows[0];
const code = meta.src.replace(/--[^\r\n]*/g, "");

ok("still SECURITY DEFINER", meta.definer, true);
ok("search_path still pinned to empty", meta.config, '{"search_path=\\"\\""}');

section("B. the erasure path through SQL is gone");
ok("no 'delete from storage.objects'", /delete\s+from\s+storage\.objects/i.test(code), false);
ok("no 'storage.allow_delete_query' bypass", code.includes("allow_delete_query"), false);
ok("no 'delete from public.attachment_objects'", /delete\s+from\s+public\.attachment_objects/i.test(code), false);
ok("cache rows are still deleted (that part was never the defect)",
   /delete\s+from\s+public\.link_preview_cache/i.test(code), true);

section("C. the registry replaces the URL-substring guards");
ok("uses the shipping path helper", code.includes("attachment_path_from_public_url"), true);
ok("queues deletion_eligible", code.includes("deletion_eligible"), true);
ok("scopes the class", code.includes("o.object_class = 'link_preview'"), true);
ok("asks the reference table, not a URL substring",
   /not exists\s*\(\s*select 1\s+from public\.attachment_object_references/i.test(code), true);
ok("no leftover message-URL subquery", /m\.link_preview\s*->>\s*'image_url'/i.test(code), false);
ok("release precedes the delete", meta.src.indexOf("drop_object_references") < meta.src.indexOf("delete from public.link_preview_cache"), true);
ok("announces unregistered thumbnails", /raise\s+warning/i.test(code), true);
ok("batch bound preserved", code.includes("least(greatest(coalesce(p_batch_limit, 50), 1), 200)"), true);
ok("skip locked preserved", /for update skip locked/i.test(code), true);
ok("returns the deleted-row count", /return v_deleted;/.test(code), true);

section("D. behaviour: expiry, the query-string case, and the message that still shows it");
const base = "/storage/v1/object/public/link-previews/";
await db.exec(`
  insert into public.link_preview_cache (url_hash, preview, expires_at) values
    ('hash-a', jsonb_build_object('image_url', '${base}thumb-a.jpg'), now() - interval '1 hour'),
    ('hash-b', jsonb_build_object('image_url', '${base}thumb-b.jpg?v=2'), now() - interval '1 hour'),
    ('hash-c', jsonb_build_object('image_url', '${base}thumb-c.jpg'), now() - interval '1 hour'),
    ('hash-d', jsonb_build_object('image_url', '${base}thumb-d.jpg'), now() - interval '1 hour'),
    ('hash-e', jsonb_build_object('image_url', '${base}thumb-e.jpg'), now() + interval '1 hour'),
    ('hash-f', jsonb_build_object('image_url', 'https://cdn.example.com/not-ours.png'), now() - interval '1 hour');

  insert into public.attachment_objects (id, bucket_id, object_path, object_class, uploaded_at) values
    ('a0000000-0000-4000-8000-00000000000a', 'link-previews', 'thumb-a.jpg', 'link_preview', now()),
    ('b0000000-0000-4000-8000-00000000000b', 'link-previews', 'thumb-b.jpg', 'link_preview', now()),
    ('d0000000-0000-4000-8000-00000000000d', 'link-previews', 'thumb-d.jpg', 'link_preview', now()),
    ('e0000000-0000-4000-8000-00000000000e', 'link-previews', 'thumb-e.jpg', 'link_preview', now());

  insert into public.attachment_object_references (object_id, reference_class, reference_id) values
    ('a0000000-0000-4000-8000-00000000000a', 'link_preview_cache', 'hash-a'),
    ('b0000000-0000-4000-8000-00000000000b', 'link_preview_cache', 'hash-b'),
    ('d0000000-0000-4000-8000-00000000000d', 'link_preview_cache', 'hash-d'),
    ('d0000000-0000-4000-8000-00000000000d', 'link_preview_message', '11111111-1111-4111-8111-111111111111'),
    ('e0000000-0000-4000-8000-00000000000e', 'link_preview_cache', 'hash-e');
`);

const first = (await db.query("select public.purge_expired_link_previews(null) as deleted")).rows[0];
ok("return value still counts deleted cache rows (a,b,c,d,f)", first.deleted, 5);

const cache = (await db.query("select url_hash from public.link_preview_cache order by url_hash")).rows.map((r) => r.url_hash);
ok("expired rows gone, unexpired kept", cache, ["hash-e"]);

const objs = Object.fromEntries(
  (await db.query("select object_path, lifecycle_state from public.attachment_objects")).rows.map((r) => [r.object_path, r.lifecycle_state])
);
ok("plain expired thumbnail queued", objs["thumb-a.jpg"], "deletion_eligible");
ok("thumbnail whose URL carried ?v=2 queued (the regexp could never have matched it)", objs["thumb-b.jpg"], "deletion_eligible");
ok("unregistered thumbnail has no row and was not invented", objs["thumb-c.jpg"], undefined);
ok("thumbnail still shown by a message is NOT queued", objs["thumb-d.jpg"], "uploaded");
ok("unexpired thumbnail untouched", objs["thumb-e.jpg"], "uploaded");

const refs = (await db.query(`
  select r.reference_class, r.reference_id from public.attachment_object_references r
  join public.attachment_objects o on o.id = r.object_id
  order by r.reference_class, r.reference_id
`)).rows;
// The unexpired row's own reference must survive too: the purge may only end the references of rows it
// actually expired. Expecting it to disappear would have been a bug, not a stricter test.
ok("only the surviving references remain: the live message's, and the unexpired cache row's",
   refs.map((r) => `${r.reference_class}:${r.reference_id}`),
   ["link_preview_cache:hash-e", "link_preview_message:11111111-1111-4111-8111-111111111111"]);

section("E. the contract holds on a repeat and under the batch bound");
const second = (await db.query("select public.purge_expired_link_previews(null) as deleted")).rows[0];
ok("a second sweep deletes nothing", second.deleted, 0);
const afterSecond = (await db.query("select lifecycle_state from public.attachment_objects where object_path = 'thumb-a.jpg'")).rows[0].lifecycle_state;
ok("a second sweep does not disturb the queue", afterSecond, "deletion_eligible");

await db.exec(`
  insert into public.link_preview_cache (url_hash, preview, expires_at) values
    ('hash-g', jsonb_build_object('image_url', '${base}thumb-g.jpg'), now() - interval '3 hours'),
    ('hash-h', jsonb_build_object('image_url', '${base}thumb-h.jpg'), now() - interval '2 hours');
`);
const capped = (await db.query("select public.purge_expired_link_previews(1) as deleted")).rows[0];
ok("batch bound still clamps to the caller's limit", capped.deleted, 1);
const left = (await db.query("select count(*)::int as n from public.link_preview_cache")).rows[0];
ok("the second expired row is left for the next sweep", left.n, 2); // hash-e (valid) + one of g/h

section("F. the assertions cannot pass on the old function");
ok("old definition really did delete from the catalog", /delete\s+from\s+storage\.objects/i.test(oldBody), true);
ok("old definition really did disable delete protection", oldBody.includes("allow_delete_query"), true);
ok("old definition really did use a URL regexp", /regexp_replace\(\s*dr\.image_url/i.test(oldBody), true);
ok("bodies differ", norm(oldBody) === norm(newBody), false);

console.log(`\nPGlite P06-061 link preview cleanup: ${checks} checks, ${failures} FAILURES (local, NOT production evidence).`);
process.exit(failures === 0 ? 0 : 1);
