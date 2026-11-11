// P06-067: media references that exist only by path convention.
//
// The finding this pins is narrow and was measured, not imagined: `chat-media/<conversation>/<sender>/<client_id>/
// <position>[_thumb].<ext>`, where the third segment is `messages.client_id`. Thirteen live, encrypted media
// messages in the live project had no registry row at all, so nothing in the lifecycle could see them — and the
// client kept working because it derives the same path. This test does two jobs:
//
//   1. STATIC — what the migration is allowed to be. Three functions, one of them pure. No delete of a registry row
//      or a storage object, no gate opened, no fabricated `message_attachments` row, and the reference is derived
//      from `client_id` rather than `messages.id`.
//   2. BEHAVIOURAL — the decoder is executed against real shapes, because a decoder that silently accepts a
//      non-conventional name would classify an unrelated object as a live reference. NULL is the safe answer and is
//      asserted as such for every malformed shape.
//
// LOCAL EVIDENCE ONLY. PGlite has no `storage` schema, `messages` table or `register_attachment_object`, so the
// gap report and the backfill cannot run here. What runs is the one function that decides what the other two may
// look at.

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

const FILE = "20270118122500_conventional_media_reference_backfill.sql";
const sql = await readFile(new URL(`../../supabase/migrations/${FILE}`, import.meta.url), "utf8");
const code = sql.replace(/--[^\r\n]*/g, "");

section("A. the file is three functions and no side effects");
ok("create or replace function count", (code.match(/create\s+or\s+replace\s+function/gi) ?? []).length, 3);
ok("decoder, report, backfill present",
  ["chat_media_path_decode", "attachment_conventional_media_gaps", "backfill_conventional_media_references"]
    .every((n) => code.includes(`function public.${n}(`)), true);
ok("no insert into storage.objects", /insert\s+into\s+storage\.objects/i.test(code), false);
ok("no update of storage.objects", /update\s+storage\.objects/i.test(code), false);
ok("no delete from storage.objects", /delete\s+from\s+storage\.objects/i.test(code), false);
ok("no delete from the registry", /delete\s+from\s+public\.attachment_objects/i.test(code), false);
ok("no delete anywhere", /delete\s+from/i.test(code), false);
ok("no fabricated message_attachments row", /insert\s+into\s+public\.message_attachments/i.test(code), false);
ok("no gate is set", /update\s+public\.(attachment_lifecycle_config|retention_config)/i.test(code), false);
ok("no config row is inserted", /insert\s+into\s+public\.(attachment_lifecycle_config|retention_config)/i.test(code), false);
ok("no cron scheduling", /cron\./i.test(code), false);

section("B. the join key is client_id, which is the whole finding");
ok("references messages.client_id", /m\.client_id\s*=/.test(code), true);
ok("does not join messages.id to a path segment", /m\.id\s*=\s*\(?c?\.?decoded/i.test(code), false);
ok("reference subject is message_id || '/' || position", /v_msg::text \|\| '\/' \|\|/.test(code), true);
ok("thumbnail class mirrors the capture trigger",
  code.includes("'message_attachment_thumbnail'") && code.includes("'message_attachment'"), true);

section("C. safety posture is in the signature, not in a promise");
ok("dry run defaults to true", /p_dry_run\s+boolean\s+default\s+true/i.test(code), true);
ok("null dry run is read as dry", /coalesce\(p_dry_run,\s*true\)/i.test(code), true);
ok("decoder is immutable", /function public\.chat_media_path_decode[\s\S]{0,200}?immutable/i.test(code), true);
{
  // Scoped to the decoder's own body: the report below it legitimately reads storage and messages.
  const s0 = code.indexOf("function public.chat_media_path_decode");
  const body = code.slice(s0, code.indexOf("$$;", s0));
  ok("decoder body reads no table", /\bfrom\s+(public|storage)\./i.test(body), false);
  ok("decoder body selects once", (body.match(/\bselect\b/gi) ?? []).length, 2);
}
ok("report is stable and definer", /function public\.attachment_conventional_media_gaps[\s\S]{0,200}?stable/i.test(code)
  && /function public\.attachment_conventional_media_gaps[\s\S]{0,200}?security\s+definer/i.test(code), true);
ok("search_path is empty everywhere", (code.match(/set\s+search_path\s*=\s*''/gi) ?? []).length, 3);
ok("two revokes per function (public, then anon+authenticated)", (code.match(/revoke\s+all\s+on\s+function/gi) ?? []).length, 6);
ok("three revokes from public", (code.match(/revoke\s+all\s+on\s+function[^;]*from\s+public;/gi) ?? []).length, 3);
ok("three grants to service_role", (code.match(/grant\s+execute\s+on\s+function[\s\S]{0,120}?to\s+service_role/gi) ?? []).length, 3);
ok("no grant to anon or authenticated", /grant\s+execute[\s\S]{0,120}?to\s+(anon|authenticated)/i.test(code), false);

section("D. the decoder is anchored and rejects everything else");
ok("pattern anchored at both ends", /\^\(\[0-9a-f\]\{8\}/.test(code) && /\?\\\.\[A-Za-z0-9\]\{1,8\}\$/.test(code), true);
ok("lowercase hex only", /\[0-9a-f\]\{8\}/.test(code) && !/\[0-9a-fA-F\]/.test(code), true);

section("E. behaviour — real shapes, executed");
const start = sql.indexOf("create or replace function public.chat_media_path_decode");
const end = sql.indexOf("$$;", start) + 3;
ok("decoder extracted", start > 0 && end > start, true);
const db = new PGlite();
await db.exec(sql.slice(start, end));

const conv = "0aff5dad-83c4-4c8f-bd0d-e707defb732b";
const snd = "e093d25e-bf60-4b8c-98db-469b0f714616";
const cli = "de997593-f8c3-41dc-88ec-8ed867ff4a13";

async function decode(p) {
  const r = await db.query("select public.chat_media_path_decode($1) as d", [p]);
  return r.rows[0].d;
}

const image = await decode(`${conv}/${snd}/${cli}/0.jpg`);
ok("image decodes conversation", image.conversation_id, conv);
ok("image decodes sender", image.sender_id, snd);
ok("image decodes client", image.client_id, cli);
ok("image position", image.position, 0);
ok("image is not a thumbnail", image.is_thumbnail, false);

const thumb = await decode(`${conv}/${snd}/${cli}/0_thumb.jpg`);
ok("thumbnail flag", thumb.is_thumbnail, true);
ok("thumbnail keeps position and client", [thumb.position, thumb.client_id], [0, cli]);

ok("video", (await decode(`${conv}/${snd}/${cli}/0.mp4`)).is_thumbnail, false);
ok("audio", (await decode(`${conv}/${snd}/${cli}/0.m4a`)).position, 0);
ok("two-digit position", (await decode(`${conv}/${snd}/${cli}/11.png`)).position, 11);

ok("null path", await decode(null), null);
ok("empty path", await decode(""), null);
ok("no extension", await decode(`${conv}/${snd}/${cli}/0`), null);
ok("extra segment in front", await decode(`x/${conv}/${snd}/${cli}/0.jpg`), null);
ok("missing segment", await decode(`${conv}/${snd}/${cli}.jpg`), null);
ok("uppercase hex", await decode(`${conv.toUpperCase()}/${snd}/${cli}/0.jpg`), null);
ok("not a uuid", await decode(`chat-media/${snd}/${cli}/0.jpg`), null);
ok("traversal", await decode(`${conv}/${snd}/${cli}/../../0.jpg`), null);
ok("trailing slash", await decode(`${conv}/${snd}/${cli}/0.jpg/`), null);
ok("double extension", await decode(`${conv}/${snd}/${cli}/0.jpg.exe`), null);
ok("(a bare file name)", await decode("27c56e9864b436c0c3b0d237365685a48ad2e44a0b4bd2d4af1aebf84d7b7e77.png"), null);
ok("an avatar path", await decode(`${snd}/8ad6d60c-2c0e-4afd-a0b0-82c8d7c61546.jpg`), null);

await db.close();

console.log(`\n${checks} checks, ${failures} FAILURES`);
if (failures > 0) process.exit(1);
