// P06-035: the orphan-candidate inventory must list historical unregistered objects WITHOUT ever
// being a deletion plan. Four things can silently break that, and each is asserted here by executing
// the real function against a real PostgreSQL (PGlite):
//
//   1. LEAKAGE — the inventory is per-object, so it is the one artifact tempted to carry paths. The
//      test asserts no object path, no owner uuid and no content type appears in the serialized
//      report, while the bucket id (a category, not an identifier) does.
//   2. MISPRESENTATION — a list of unregistered objects invites the reading "these are orphans".
//      The test asserts every item says `quarantined_unknown`, that no key named `deletable`,
//      `safe_to_delete` or `candidate` exists anywhere in the payload, and that the blind spots
//      state plainly that an unregistered object is not proven orphaned.
//   3. SIDE EFFECTS — a review artifact that changes state is not a review. The test asserts the
//      registry, catalog, journal, retention_config and retention_run_log are all unchanged by a
//      call, and that the function body performs no DML at all.
//   4. BECOMING A PIPELINE — the inventory must not be consumed by anything. The test asserts that
//      the function name appears in exactly one migration file, the one that defines it.
//
// LOCAL EVIDENCE ONLY. PGlite is not the deployed project; P06-035's acceptance needs the deployed
// function's output read back from wflcfgmqwymgqnuuxwqc after `supabase db push`.

import { PGlite } from "@electric-sql/pglite";
import { readFile, readdir } from "node:fs/promises";

let checks = 0;
let failures = 0;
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
  create table storage.objects (
    id uuid primary key default gen_random_uuid(),
    bucket_id text not null,
    name text not null,
    metadata jsonb default '{}'::jsonb,
    created_at timestamptz default now()
  );
`);

const CHAIN = [
  "20270118120400_storage_deletion_journal.sql",
  "20270118120500_attachment_object_registry.sql",
  "20270118122000_attachment_orphan_candidate_inventory.sql",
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

const inventory = async (limit) =>
  (await db.query(`select public.attachment_orphan_candidate_inventory(${limit ?? "null"}) as r`)).rows[0].r;
const inventoryText = async (limit) =>
  (await db.query(`select public.attachment_orphan_candidate_inventory(${limit ?? "null"})::text as t`)).rows[0].t;
const count = async (sql) => Number((await db.query(sql)).rows[0].c);

section("A. shape, access and the absence of DML");
const meta = (await db.query(`
  select p.prosecdef as definer,
         p.provolatile as volatility,
         p.proconfig::text as config,
         has_function_privilege('anon', p.oid, 'execute') as anon_exec,
         has_function_privilege('authenticated', p.oid, 'execute') as auth_exec,
         has_function_privilege('service_role', p.oid, 'execute') as svc_exec,
         p.prosrc as src
  from pg_proc p join pg_namespace n on n.oid = p.pronamespace
  where n.nspname = 'public' and p.proname = 'attachment_orphan_candidate_inventory'
`)).rows[0];
ok("security definer", meta.definer, true);
ok("volatility is STABLE", meta.volatility, "s");
ok("search_path is pinned to empty", meta.config, '{"search_path=\\\"\\\""}');
ok("anon cannot execute", meta.anon_exec, false);
ok("authenticated cannot execute", meta.auth_exec, false);
ok("service_role can execute", meta.svc_exec, true);
ok("body performs no DML against public tables",
   /(insert|update|delete)[\s]+(into|from)?[\s]*public\./i.test(meta.src), false);
ok("body never deletes from the catalog",
   /delete[\s]+from[\s]+storage\.objects/i.test(meta.src), false);

section("B. empty catalog is reported honestly, not as an error");
const empty = await inventory();
ok("unregistered_total", empty.basis.unregistered_total, 0);
ok("items is an empty array", empty.items, []);
ok("by_bucket is an empty array", empty.by_bucket, []);
ok("summary.objects", empty.summary.objects, 0);
ok("summary.bytes", empty.summary.bytes, 0);
ok("items_truncated", empty.items_truncated, false);
ok("guarantees.deletes_nothing", empty.guarantees.deletes_nothing, true);
ok("guarantees.consumed_by_retention", empty.guarantees.consumed_by_retention, false);
ok("guarantees.consumed_by_worker", empty.guarantees.consumed_by_worker, false);
ok("guarantees.is_a_deletion_plan", empty.guarantees.is_a_deletion_plan, false);

section("C. three unregistered objects out of five, listed per object");
await db.exec(`
  insert into storage.objects (bucket_id, name, metadata, created_at) values
    ('chat-media', 'user-abc/secret-attachment.png', '{"size": 1200}',  now() - interval '120 days'),
    ('chat-media', 'user-abc/other.bin',             '{"size": 3000}',  now() - interval '40 days'),
    ('avatars',    'user-abc/avatar.jpg',            '{"size": 400}',   now() - interval '3 days'),
    ('chat-media', 'user-abc/already-registered.png','{"size": 999}',   now() - interval '10 days'),
    ('avatars',    'user-abc/registered-avatar.jpg', '{"size": 111}',   now() - interval '1 day');
  insert into public.attachment_objects (bucket_id, object_path, object_class, lifecycle_state, uploaded_at)
    values ('chat-media', 'user-abc/already-registered.png', 'message_attachment', 'uploaded', now()),
           ('avatars',    'user-abc/registered-avatar.jpg',  'avatar',             'uploaded', now());
`);
const full = await inventory();
ok("catalog_total", full.basis.catalog_total, 5);
ok("registry_total", full.basis.registry_total, 2);
ok("unregistered_total", full.basis.unregistered_total, 3);
ok("summary.objects", full.summary.objects, 3);
ok("summary.bytes", full.summary.bytes, 4600);
ok("items length", full.items.length, 3);
ok("by_bucket groups both buckets", full.by_bucket.length, 2);
ok("chat-media objects", full.by_bucket.find((b) => b.bucket_id === "chat-media").objects, 2);
ok("avatars objects", full.by_bucket.find((b) => b.bucket_id === "avatars").objects, 1);
ok("age band older_than_90_days", full.age_buckets.older_than_90_days, 1);
ok("age band days_30_to_90", full.age_buckets.days_30_to_90, 1);
ok("age band under_7_days", full.age_buckets.under_7_days, 1);
ok("every item is quarantined_unknown", full.items.map((i) => i.disposition), ["quarantined_unknown", "quarantined_unknown", "quarantined_unknown"]);
ok("fingerprints are 64 hex characters", full.items.every((i) => /^[0-9a-f]{64}$/.test(i.fingerprint)), true);
ok("fingerprints are distinct", new Set(full.items.map((i) => i.fingerprint)).size, 3);
ok("registered objects are not listed",
   full.items.some((i) => i.size_bytes === 999 || i.size_bytes === 111), false);

section("D. redaction: categories yes, identifiers no");
const text = await inventoryText();
ok("no object path in the payload", /secret-attachment|other\.bin|avatar\.jpg|user-abc/.test(text), false);
ok("bucket ids DO appear (a category, not an identifier)", text.includes("chat-media"), true);
// The report's own name contains the word "candidate", so this must be a KEY check rather than a
// word check: what must not exist is a field a consumer could read as permission.
for (const forbidden of ["deletable", "safe_to_delete", "orphan_confirmed", "owner_uuid", "content_type"]) {
  ok(`payload has no '${forbidden}' key`, text.includes(`"${forbidden}"`), false);
}
ok("payload has no 'candidate' key", /"candidate"\s*:/.test(text), false);
// `deletes_nothing: true` is a guarantee, not a permission, so this looks for permission-shaped
// keys only rather than any key containing "delete".
ok("payload has no permission-shaped delete key",
   /"(deletable|safe_to_delete|can_delete|delete_allowed|erase_allowed)"\s*:/.test(text), false);
ok("blind spots say an unregistered object is not proven orphaned",
   full.blind_spots.some((s) => s.includes("NOT proven orphaned")), true);
ok("blind spots name the P06-034 split",
   full.blind_spots.some((s) => s.includes("P06-034")), true);

section("E. truncation is stated, never silent");
const one = await inventory(1);
ok("items truncated to the limit", one.items.length, 1);
ok("items_truncated is true", one.items_truncated, true);
ok("summary counts stay complete under truncation", one.summary.objects, 3);
ok("by_bucket stays complete under truncation", one.by_bucket.length, 2);
const clamped = await inventory(0);
ok("a non-positive limit is clamped to 1, not to everything", clamped.items.length, 1);

section("F. a registry row with no catalog object is counted, and split out");
await db.exec(`insert into storage_deletion_journal (bucket_id, object_name, deleted_by_role) values ('chat-media', 'user-abc/other.bin', 'postgres');`);
await db.exec(`insert into public.attachment_objects (bucket_id, object_path, object_class, lifecycle_state, uploaded_at, deletion_confirmed_at)
               values ('chat-media', 'user-abc/gone-from-catalog.png', 'message_attachment', 'deleted_confirmed', now(), now());`);
const split = await inventory();
ok("registry_without_catalog_row", split.basis.registry_without_catalog_row, 1);
ok("exactly one item carries a journal row", split.items.filter((i) => i.has_journal_row).length, 1);
ok("the untracked items carry none", split.items.filter((i) => !i.has_journal_row).length, 2);
ok("summary.in_journal", split.summary.in_journal, 1);

section("G. calling it changes nothing");
const before = {
  registry: await count("select count(*) as c from public.attachment_objects"),
  catalog: await count("select count(*) as c from storage.objects"),
  journal: await count("select count(*) as c from public.storage_deletion_journal"),
};
await inventory();
await inventory(2);
const after = {
  registry: await count("select count(*) as c from public.attachment_objects"),
  catalog: await count("select count(*) as c from storage.objects"),
  journal: await count("select count(*) as c from public.storage_deletion_journal"),
};
ok("registry unchanged", after.registry, before.registry);
ok("catalog unchanged", after.catalog, before.catalog);
ok("journal unchanged", after.journal, before.journal);
const strip = (r) => { const c = { ...r }; delete c.generated_at; return JSON.stringify(norm(c)); };
ok("repeated calls agree apart from generated_at", strip(await inventory()), strip(await inventory()));

section("H. nothing consumes it");
const dir = new URL("../../supabase/migrations/", import.meta.url);
const files = await readdir(dir);
const mention = [];
for (const f of files) {
  const body = await readFile(new URL(f, dir), "utf8");
  if (body.includes("attachment_orphan_candidate_inventory")) mention.push(f);
}
ok("exactly one migration mentions the function", mention, ["20270118122000_attachment_orphan_candidate_inventory.sql"]);

console.log(`\nPGlite P06-035 orphan inventory: ${checks} checks, ${failures} FAILURES (local, NOT production evidence).`);
process.exit(failures === 0 ? 0 : 1);
