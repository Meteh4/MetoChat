// P06-069 §5: a registered object cannot be deleted by a signed-in client.
//
// The hole: the chat-media delete policy protected sent attachments but not group photos, which have a registry row and no
// message_attachments row. The client therefore erased a replaced photo (journal row 40) and left the registry claiming bytes
// that were gone. This test pins the predicate and the helper it depends on.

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

const FILE = "20270118123100_registered_objects_undeletable_by_client.sql";
const sql = await readFile(new URL(`../../supabase/migrations/${FILE}`, import.meta.url), "utf8");
const code = sql.replace(/--[^\r\n]*/g, "");
const policyAt = sql.indexOf('create policy "Senders can delete their unsent chat media"');
const policyBody = sql.slice(policyAt);

section("A. the policy keeps the old guard and adds the registry guard");
ok("drops the previous policy first", /drop policy if exists "Senders can delete their unsent chat media"/i.test(code), true);
ok("still requires ownership", /owner_id\s*=\s*\(select auth\.uid\(\)\)::text/i.test(policyBody), true);
ok("still checks message_attachments", /from public\.message_attachments/i.test(policyBody), true);
ok("now checks the registry", /catalog_object_is_registered\(bucket_id, name\)/i.test(policyBody), true);
ok("registry guard is negated", /not public\.catalog_object_is_registered/i.test(policyBody), true);
ok("scoped to chat-media only", /bucket_id = 'chat-media'/i.test(policyBody), true);
ok("no other bucket is touched", /avatars|sticker-library/i.test(policyBody), false);
ok("helper is definer with an empty search_path", /security definer[\s\S]{0,80}set search_path = ''/i.test(code), true);
ok("helper is granted to authenticated", /grant execute on function public\.catalog_object_is_registered\(text, text\) to authenticated/i.test(code), true);

section("B. the helper answers exactly one question");
const db = new PGlite();
await db.exec(`
  create table public.attachment_objects (
    id uuid primary key default gen_random_uuid(),
    bucket_id text not null,
    object_path text not null,
    unique (bucket_id, object_path)
  );
  insert into public.attachment_objects (bucket_id, object_path) values ('chat-media','c/u/1/group-photo.jpg');
`);
const hStart = sql.indexOf("create or replace function public.catalog_object_is_registered");
await db.exec(sql.slice(hStart, sql.indexOf("$$;", hStart) + 3));

const q = async (b, n) => (await db.query("select public.catalog_object_is_registered($1,$2) as r", [b, n])).rows[0].r;
ok("registered group photo -> true", await q("chat-media", "c/u/1/group-photo.jpg"), true);
ok("unregistered abandoned upload -> false", await q("chat-media", "c/u/2/cancelled.jpg"), false);
ok("same path in another bucket -> false", await q("avatars", "c/u/1/group-photo.jpg"), false);
ok("null-safe on a missing name", await q("chat-media", ""), false);

section("C. the predicate a client would evaluate");
// Mirrors the policy's USING clause without RLS machinery: an owner deleting a registered object must be refused.
const allowed = async (bucket, name, inAttachments) => (await db.query(
  `select ($1 = 'chat-media'
           and not $3::boolean
           and not public.catalog_object_is_registered($1, $2)) as ok`,
  [bucket, name, inAttachments])).rows[0].ok;
ok("owner's abandoned upload is deletable", await allowed("chat-media", "c/u/2/cancelled.jpg", false), true);
ok("a registered group photo is not", await allowed("chat-media", "c/u/1/group-photo.jpg", false), false);
ok("a sent attachment stays protected by the older clause", await allowed("chat-media", "c/u/3/att.jpg", true), false);

await db.close();
console.log(`\n${checks} checks, ${failures} FAILURES`);
if (failures > 0) process.exit(1);
