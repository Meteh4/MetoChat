// P06-010: the attachment commit boundary must fail with a typed error.
//
// The guard is deployed and does stop a message from committing. What the client received was P0001 with a sentence, and the Kotlin
// side maps codes. This test proves the rewrite changed nothing but the error code: strip the new clause and the bodies are the
// previous migration's bodies, character for character.

import { PGlite } from "@electric-sql/pglite";
import { readFile, readdir } from "node:fs/promises";

let checks = 0, failures = 0;
function ok(label, actual, expected) {
  checks++;
  const pass = JSON.stringify(actual) === JSON.stringify(expected);
  if (!pass) failures++;
  console.log(`  ${pass ? "ok  " : "FAIL"} ${label} = ${JSON.stringify(actual)}${pass ? "" : `  (expected ${JSON.stringify(expected)})`}`);
}
function section(t) { console.log(`\n== ${t} ==`); }

const NEW = "20270118123200_attachment_guard_error_codes.sql";
const OLD = "20270118121200_promote_reserved_uploads.sql";
const newSql = await readFile(new URL(`../../supabase/migrations/${NEW}`, import.meta.url), "utf8");
const oldSql = await readFile(new URL(`../../supabase/migrations/${OLD}`, import.meta.url), "utf8");

function block(text, name) {
  const start = text.indexOf(`create or replace function public.${name}`);
  const end = text.indexOf("$$;", start) + 3;
  return text.slice(start, end);
}
const strip = (body) => body.replace(/\n\s*using errcode = 'MC032'/g, "");

section("A. the rewrite is surgical");
ok("MC032 clauses present", (newSql.match(/using errcode = 'MC032'/g) ?? []).length, 11);
ok("attach_object_reference unchanged once stripped",
  strip(block(newSql, "attach_object_reference")) === block(oldSql, "attach_object_reference"), true);
ok("enforce_message_attachment_registration unchanged once stripped",
  strip(block(newSql, "enforce_message_attachment_registration")) === block(oldSql, "enforce_message_attachment_registration"), true);
// Only the two migrations that deliberately introduce MC032 may name it.
const HOLDERS = new Set([NEW, "20270118123500_held_path_error_code.sql"]);
const others = (await readdir(new URL("../../supabase/migrations/", import.meta.url)))
  .filter((f) => f.endsWith(".sql") && !HOLDERS.has(f));
let collisions = [];
for (const f of others) {
  const text = await readFile(new URL(`../../supabase/migrations/${f}`, import.meta.url), "utf8");
  if (text.includes("MC032")) collisions.push(f);
}
ok("MC032 is not in use anywhere else", collisions, []);
ok("every attachment-guard raise carries the code",
  (block(newSql, "enforce_message_attachment_registration").match(/raise exception 'attachment guard/g) ?? []).length,
  (block(newSql, "enforce_message_attachment_registration").match(/using errcode = 'MC032'/g) ?? []).length);
ok("the unconfirmed-upload raise carries it too",
  /attach_object_reference: upload_not_confirmed \(%\)[\s\S]{0,80}using errcode = 'MC032'/.test(newSql), true);

section("A2. the held-path refusal is typed too, and surgically");
const HELD_NEW = "20270118123500_held_path_error_code.sql";
const HELD_OLD = "20270118121100_upload_reservation.sql";
const heldNew = await readFile(new URL(`../../supabase/migrations/${HELD_NEW}`, import.meta.url), "utf8");
const heldOld = await readFile(new URL(`../../supabase/migrations/${HELD_OLD}`, import.meta.url), "utf8");
const heldCode = heldNew.replace(/--[^\r\n]*/g, "");
ok("two MC032 clauses in the code", (heldCode.match(/using errcode = 'MC032'/g) ?? []).length, 2);
ok("register_attachment_object unchanged once stripped",
  strip(block(heldNew, "register_attachment_object")) === block(heldOld, "register_attachment_object"), true);
ok("the required-argument raise stays untyped",
  /raise exception 'register_attachment_object: bucket, path and class are required';/.test(heldNew), true);
ok("no other body is rewritten", (heldCode.match(/create or replace function public\./g) ?? []).length, 1);

section("B. MC032 is a usable SQLSTATE");
const db = new PGlite();
await db.exec(`
  create or replace function public.probe_guard() returns void language plpgsql as $$
  begin
    raise exception 'attachment guard: missing_reference (message_attachment)'
      using errcode = 'MC032';
  end;
  $$;
`);
let code = null, message = null;
try { await db.exec("select public.probe_guard()"); }
catch (e) { code = e.code ?? null; message = e.message ?? String(e); }
ok("the client-visible code is MC032", code, "MC032");
ok("the diagnosis survives in the message", /missing_reference \(message_attachment\)/.test(message ?? ""), true);

await db.close();
console.log(`\n${checks} checks, ${failures} FAILURES`);
if (failures > 0) process.exit(1);
