// The registry invariant sweep: `deletable_but_referenced` used to be blind to three classes.
//
// It joined `message_attachments` only. A group photo, an avatar or a sticker marked for deletion while its holder row still existed
// never appeared in that table, so the check stayed at zero for exactly the classes whose references had just been introduced. A check
// that cannot fail is not a gate.
//
// This rehearsal runs the two checks' SQL, lifted out of the sweep file itself rather than copied, over rows built to make each fire.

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

const file = await readFile(new URL("../../tools/registry-invariant-sweep.sql", import.meta.url), "utf8");
const code = file.replace(/--[^\r\n]*/g, "");

function lift(name) {
  const at = code.indexOf(`select '${name}'`);
  if (at < 0) throw new Error(`check not found: ${name}`);
  const rest = code.slice(at);
  const end = rest.search(/union all|$/);
  return rest.slice(0, end < 0 ? rest.length : end).trim().replace(/\s+/g, " ");
}
const refCheck = lift("deletable_but_referenced");
const msgCheck = lift("deletable_but_linked_by_message");

section("A. both checks exist, and the reference check no longer asks message_attachments");
ok("deletable_but_referenced is present", refCheck.length > 0, true);
ok("it reads the reference table", /attachment_object_references/.test(refCheck), true);
ok("it no longer reads message_attachments", /message_attachments/.test(refCheck), false);
ok("it still asks the deletion states", /deletion_eligible/.test(refCheck) && /quarantined/.test(refCheck), true);
ok("the message check survives as its own line", /message_attachments/.test(msgCheck), true);
ok("and it is scoped to objects with no reference row", /not exists \(select 1 from public\.attachment_object_references/.test(msgCheck), true);
ok("the sweep still writes nothing", /(insert|update|delete)\s+/i.test(code), false);

section("B. rows built so that each check can fire, and one that must not");
const db = new PGlite();
await db.exec(`
  create table public.attachment_objects (
    id uuid primary key default gen_random_uuid(),
    bucket_id text not null, object_path text not null, object_class text not null,
    lifecycle_state text not null
  );
  create table public.attachment_object_references (
    id uuid primary key default gen_random_uuid(),
    object_id uuid not null references public.attachment_objects (id),
    reference_class text not null, reference_id text not null
  );
  create table public.message_attachments (storage_path text, thumbnail_path text);
`);
const rows = [
  // object_path, class, state
  ["gp/live-but-eligible.jpg", "group_photo", "deletion_eligible"],
  ["av/eligible.jpg", "avatar", "deletion_eligible"],
  ["st/confirmed-but-referenced.png", "sticker", "deleted_confirmed"],
  ["st/eligible-unreferenced.png", "sticker", "deletion_eligible"],
  ["msg/uploaded.jpg", "image", "uploaded"],
  ["msg/eligible-orphan-ref.jpg", "image", "deletion_eligible"],
];
for (const [path, cls, state] of rows) {
  await db.exec(`insert into public.attachment_objects (bucket_id, object_path, object_class, lifecycle_state)
                 values ('b', '${path}', '${cls}', '${state}')`);
}
const ref = async (path, cls) => db.exec(`insert into public.attachment_object_references (object_id, reference_class, reference_id)
  select id, '${cls}', 'subject-1' from public.attachment_objects where object_path = '${path}'`);
await ref("gp/live-but-eligible.jpg", "conversation_group_photo");
await ref("av/eligible.jpg", "profile_avatar");
await ref("st/confirmed-but-referenced.png", "sticker_pack_item");
await ref("msg/uploaded.jpg", "message_attachment");
await db.exec(`insert into public.message_attachments (storage_path) values ('msg/eligible-orphan-ref.jpg')`);

async function count(q) {
  const row = (await db.query(q)).rows[0];
  return Number(Object.values(row)[1]); // the check assumes the label is column 1 and the count is column 2
}
const refCount = await count(refCheck);
const msgCount = await count(msgCheck);
ok("the reference check sees all three classes the old one missed", refCount, 3);
ok("the message check sees only the reference-less message link", msgCount, 1);

section("C. the old formulation would have missed them — the hole, demonstrated");
// Verbatim from the previous sweep file (commit 05c99c7), so the comparison is against what actually ran and not a paraphrase.
const oldCheck = "select 'deletable_but_referenced', count(*)::text from public.attachment_objects o " +
  "where o.lifecycle_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed', 'deleted_confirmed', 'quarantined') " +
  "and exists (select 1 from public.message_attachments a where a.storage_path = o.object_path or a.thumbnail_path = o.object_path)";
const oldCount = await count(oldCheck);
ok("the previous check reports 1 where the truth is 3", oldCount, 1);
ok("so the new check sees two rows the old one could not", refCount - oldCount, 2);
ok("the reference-less message link is why the old one is not zero", msgCount, 1);

section("D. a cleaned-up world reports zero");
await db.exec("delete from public.attachment_object_references");
await db.exec("delete from public.message_attachments");
ok("reference check returns to zero", await count(refCheck), 0);
ok("message check returns to zero", await count(msgCheck), 0);

// Closing the handle is not cosmetic: a Node process that exits with a live PGlite instance returns a
// non-zero status with no message, so this file printed `PASS — n/n checks` while `npm test` was red.
await db.close();
console.log(`\n${failures === 0 ? "PASS" : "FAIL"} — ${checks - failures}/${checks} checks`);
if (failures > 0) process.exitCode = 1;
