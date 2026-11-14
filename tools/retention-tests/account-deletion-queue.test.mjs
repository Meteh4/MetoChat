// P06-036: account deletion must not bypass the physical-object lifecycle.
//
// Rewriting a deployed SECURITY DEFINER function that deletes accounts is the most dangerous change in
// this audit, so this test asserts three different kinds of property rather than one:
//
//   1. WHAT WAS REMOVED — no write to `storage.objects` survives, and the `storage.allow_delete_query`
//      bypass that made it possible is gone with it. Leaving the bypass behind would keep the platform
//      protection disabled for the rest of the transaction for no reason at all.
//   2. WHAT WAS ADDED — the account's registry rows are marked `deletion_eligible`, only when nothing
//      references them, only when the account owns them, and only as the LAST statement before the
//      account row is removed. Marking earlier would consult the reference table while the account's own
//      messages still existed, and every object would look referenced.
//   3. THAT NOTHING ELSE CHANGED — everything outside the two replaced regions must be byte-identical to
//      the previous definition once comments and whitespace are normalised. A rewrite that silently
//      drops an unrelated line from account deletion would be catastrophic and invisible in a diff of
//      13 000 characters, so it is asserted instead of trusted.
//
// LOCAL EVIDENCE ONLY. PGlite proves the function compiles and says what it must; it cannot prove the
// deployed database changed. P06-036's acceptance needs the deployed definition read back (no
// `storage.objects` write, no `allow_delete_query`) plus an account deletion observed to queue.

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

const OLD_FILE = "20270118120000_restore_qr_e2ee.sql";
const NEW_FILE = "20270118122100_account_deletion_registry_queue.sql";
const readMigration = (name) => readFile(new URL(`../../supabase/migrations/${name}`, import.meta.url), "utf8");

const bodyOf = (text) => {
  const at = text.indexOf("create or replace function public.delete_account");
  if (at < 0) throw new Error("delete_account definition not found");
  const rest = text.slice(at);
  const first = rest.indexOf("$$");
  const close = rest.indexOf("$$", first + 2);
  return rest.slice(first + 2, close);
};

// Comments carry no behaviour and their wording differs between the two files on purpose, so the
// equivalence check strips them. Whitespace is collapsed because indentation is not behaviour either.
const norm = (sql) => sql.replace(/--[^\r\n]*/g, "").replace(/\s+/g, " ").trim();

const oldBody = bodyOf(await readMigration(OLD_FILE));
const newBody = bodyOf(await readMigration(NEW_FILE));

const OLD_CUT = "    -- Allow direct deletion from `storage.objects`";
const NEW_CUT = "    -- P06-036: the two direct `delete from storage.objects` statements";
const AFTER_CUT = "    -- Record PII-free sync tombstones";
const MARK_CUT = "    -- P06-036: hand this account's surviving objects to the registry queue.";
const MARK_END = "    delete from auth.users where id = me;";

section("A. the new definition compiles");
const db = new PGlite();
await db.exec(`
  create role anon;
  create role authenticated;
  create role service_role;
  create schema auth;
  create table auth.users (id uuid primary key, email text);
  create function auth.uid() returns uuid language sql stable as $fn$ select null::uuid $fn$;
`);
try {
  await db.exec(await readMigration(NEW_FILE));
  ok("migration applied without error", true, true);
} catch (e) {
  ok(`migration applied without error (failed: ${e.message})`, false, true);
  console.log(`\nP06-036 account deletion: ${checks} checks, ${failures} FAILURES`);
  process.exit(1);
}

const meta = (await db.query(`
  select p.prosrc as src,
         p.prosecdef as definer,
         p.proconfig::text as config
  from pg_proc p join pg_namespace n on n.oid = p.pronamespace
  where n.nspname = 'public' and p.proname = 'delete_account'
`)).rows[0];
ok("still SECURITY DEFINER", meta.definer, true);
ok("search_path still pinned to empty", meta.config, '{"search_path=\\"\\""}');

// `prosrc` keeps the comments, and this file's comments name the very statements it removed, so every
// absence claim is made against the code alone. Asserting on raw text would either fail on innocent
// prose or, worse, pass because a comment happened to be reworded.
const code = meta.src.replace(/--[^\r\n]*/g, "");

section("B. the erasure path through SQL is gone");
ok("no 'delete from storage.objects'", /delete\s+from\s+storage\.objects/i.test(code), false);
ok("no 'storage.allow_delete_query' bypass", code.includes("allow_delete_query"), false);
ok("no other write to the catalog", /(insert|update|delete)[\s\S]{0,40}?storage\.objects/i.test(code), false);
ok("no 'delete from public.attachment_objects'", /delete\s+from\s+public\.attachment_objects/i.test(code), false);

section("C. the queue transition is present, guarded and last");
ok("marks rows deletion_eligible", code.includes("deletion_eligible"), true);
ok("scopes to the deleting account", /a\.owner_uuid\s*=\s*me/.test(code), true);
ok("requires no remaining reference", /not exists\s*\(\s*select 1\s+from public\.attachment_object_references/i.test(code), true);
ok("only committed, unconfirmed rows",
   code.includes("a.lifecycle_state = 'uploaded'") && code.includes("a.deletion_confirmed_at is null"), true);
const markAt = meta.src.indexOf(MARK_CUT);
const usersAt = meta.src.indexOf(MARK_END);
// prosrc keeps the original line breaks, so the message deletion is matched with tolerant whitespace
// rather than as one literal string.
const messagesAt = code.search(/delete\s+from\s+public\.messages\s+m\s+where\s+m\.sender_id\s*=\s*me/i);
ok("marking block exists", markAt >= 0, true);
ok("the account's messages really are deleted before it", messagesAt >= 0, true);
ok("marking runs AFTER the account's messages are deleted", markAt > messagesAt && messagesAt >= 0, true);
ok("marking runs BEFORE the account row is removed", markAt < usersAt && usersAt >= 0, true);

section("D. nothing else about account deletion changed");
const oldBefore = oldBody.slice(0, oldBody.indexOf(OLD_CUT));
const newBefore = newBody.slice(0, newBody.indexOf(NEW_CUT));
ok("everything before the replaced block is identical", norm(newBefore), norm(oldBefore));

const oldAfter = oldBody.slice(oldBody.indexOf(AFTER_CUT));
let newAfter = newBody.slice(newBody.indexOf(AFTER_CUT));
const markStart = newAfter.indexOf(MARK_CUT);
const markStop = newAfter.indexOf(MARK_END);
if (markStart >= 0 && markStop > markStart) newAfter = newAfter.slice(0, markStart) + newAfter.slice(markStop);
ok("everything after the replaced block is identical", norm(newAfter), norm(oldAfter));

section("E. the assertions cannot pass on an empty or wrong function");
ok("old definition really did delete from the catalog", /delete\s+from\s+storage\.objects/i.test(oldBody), true);
ok("old definition really did disable delete protection", oldBody.includes("allow_delete_query"), true);
ok("bodies actually differ", norm(oldBody) === norm(newBody), false);

console.log(`\nPGlite P06-036 account deletion: ${checks} checks, ${failures} FAILURES (local, NOT production evidence).`);
process.exit(failures === 0 ? 0 : 1);
