// P06-069 second half: avatars and stickers get the same registry guard chat media already has.
//
// `20270118123100` deliberately left these two buckets wide, on the grounds that their clients still deleted replaced objects and
// narrowing the policy would break replacement in a way nobody had tested. Both clients have since stopped deleting, and both were
// MEASURED rather than read: a sticker delete on 2026-11-11 left its bytes in place while the four the old client deleted stayed
// `missing` (AUDIT-164), and an avatar replacement moved the reference and left the previous object's bytes intact.
//
// This rehearsal asserts the shape of the two policies and then evaluates the predicate they rest on for the three objects that decide
// the behaviour: an uncommitted upload (must stay deletable), a registered avatar, a registered sticker (both must be refused).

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

const NEW = "20270118123700_avatar_and_sticker_client_delete_guard.sql";
const sql = await readFile(new URL(`../../supabase/migrations/${NEW}`, import.meta.url), "utf8");
const code = sql.replace(/--[^\r\n]*/g, "");
const helperSql = await readFile(
  new URL("../../supabase/migrations/20270118123100_registered_objects_undeletable_by_client.sql", import.meta.url), "utf8");

section("A. both policies are replaced, neither is left as it was");
ok("two policies dropped first", (code.match(/drop policy if exists/gi) || []).length, 2);
ok("two policies created", (code.match(/create policy/gi) || []).length, 2);
ok("the avatar policy is named the same", /create policy "Users can delete their own avatar"/.test(code), true);
ok("the sticker policy is named the same", /create policy "Users can delete their own sticker files"/.test(code), true);
ok("both keep the ownership predicate", (code.match(/\(storage\.foldername\(name\)\)\[1\] = \(select auth\.uid\(\)\)::text/g) || []).length, 2);
ok("both add the negated registry guard",
  (code.match(/and not public\.catalog_object_is_registered\(bucket_id, name\)/g) || []).length, 2);
ok("each guard sits inside its own bucket policy", /bucket_id = 'avatars'[\s\S]*?catalog_object_is_registered/.test(code)
  && /bucket_id = 'sticker-library'[\s\S]*?catalog_object_is_registered/.test(code), true);
ok("chat-media is not touched again", /bucket_id = 'chat-media'/.test(code), false);
ok("nothing is deleted, marked or queued", /(delete\s+from|update\s+public\.attachment_objects|insert\s+into\s+public\.attachment_deletion)/i.test(code), false);
ok("authenticated only, not anon", /to authenticated/.test(code) && !/to anon/.test(code), true);

section("B. the predicate, evaluated for the three objects that decide it");
const db = new PGlite();
await db.exec(`
  create table public.attachment_objects (
    id uuid primary key default gen_random_uuid(),
    bucket_id text not null,
    object_path text not null,
    object_class text not null default 'unknown',
    lifecycle_state text not null default 'uploaded',
    unique (bucket_id, object_path)
  );
  -- the helper, exactly as deployed
  ${helperSql.slice(helperSql.indexOf("create or replace function public.catalog_object_is_registered"),
                    helperSql.indexOf("$$;", helperSql.indexOf("create or replace function public.catalog_object_is_registered")) + 3)}
`);

const user = "3d0398f2-6721-4e1d-9d8c-5b6d77d3cb8d";
const avatarCurrent = `${user}/46b6a4af-074e-474e-a1c8-997a5e819f61.jpg`;   // registered, referenced: replaced today
const avatarAbandoned = `${user}/abandoned-upload.jpg`;                      // upload whose row update failed
const stickerTombstoned = `${user}/3152828a-49be-456a-96be-2de353cec071/e8f9704c-5e00-49a1-926d-124e6917ffd0.png`;

await db.exec(`
  insert into public.attachment_objects (bucket_id, object_path, object_class) values
    ('avatars', '${avatarCurrent}', 'avatar'),
    ('sticker-library', '${stickerTombstoned}', 'sticker');
`);

async function deletable(bucket, name) {
  return (await db.query("select not public.catalog_object_is_registered($1, $2) as deletable", [bucket, name])).rows[0].deletable;
}

ok("an uncommitted avatar upload stays deletable", await deletable("avatars", avatarAbandoned), true);
ok("a registered avatar is refused", await deletable("avatars", avatarCurrent), false);
ok("a registered (tombstoned) sticker is refused", await deletable("sticker-library", stickerTombstoned), false);
ok("an unregistered sticker upload stays deletable", await deletable("sticker-library", `${user}/scratch.png`), true);

section("C. the same helper answer chat media already relies on");
ok("an unknown bucket is not registered", await deletable("chat-media", "whatever"), true);

// Closing the handle is not cosmetic: a Node process that exits with a live PGlite instance returns a
// non-zero status with no message, so this file printed `PASS — n/n checks` while `npm test` was red.
await db.close();
console.log(`\n${failures === 0 ? "PASS" : "FAIL"} — ${checks - failures}/${checks} checks`);
if (failures > 0) process.exitCode = 1;
