// P06-026 support: the erasure journal is append-only by construction.
//
// Before this file the journal's grants were revoked from public/anon/authenticated, but nothing stopped an UPDATE or a
// DELETE from a role that could reach it. A journal that can be edited is not evidence, and the whole reason a row per
// erasure is kept is that the row records an event rather than an opinion.
//
// LOCAL EVIDENCE ONLY: PGlite has no roles worth speaking of, so the privilege half is asserted statically and the
// trigger half is executed.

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

const FILE = "20270118122900_journal_append_only.sql";
const sql = await readFile(new URL(`../../supabase/migrations/${FILE}`, import.meta.url), "utf8");
const code = sql.replace(/--[^\r\n]*/g, "");

section("A. one trigger, one function, no new write path");
ok("one function", (code.match(/create\s+or\s+replace\s+function/gi) ?? []).length, 1);
ok("trigger on update or delete", /before\s+update\s+or\s+delete\s+on\s+public\.storage_deletion_journal/i.test(code), true);
ok("trigger dropped first for re-runnability", /drop\s+trigger\s+if\s+exists/i.test(code), true);
ok("raises rather than returning", /raise\s+exception/i.test(code), true);
ok("no delete of journal rows", /delete\s+from\s+public\.storage_deletion_journal/i.test(code), false);
ok("insert still granted to the worker", /grant\s+insert,\s*select/i.test(code), true);
ok("update and delete revoked from every app role",
  /revoke\s+update,\s*delete\s+on\s+public\.storage_deletion_journal\s+from\s+public,\s*anon,\s*authenticated,\s*service_role/i.test(code), true);
ok("empty search_path", /set\s+search_path\s*=\s*''/i.test(code), true);

section("B. behaviour — append works, edit and erase do not");
const db = new PGlite();
await db.exec(`
  create table public.storage_deletion_journal (
    id bigserial primary key,
    bucket_id text not null,
    object_path text,
    deleted_at timestamptz not null default now()
  );
`);
const start = sql.indexOf("create or replace function public.storage_deletion_journal_immutable");
await db.exec(sql.slice(start, sql.indexOf("$$;", start) + 3));
await db.exec(sql.slice(sql.indexOf("create trigger storage_deletion_journal_append_only"),
                        sql.indexOf(";", sql.indexOf("execute function public.storage_deletion_journal_immutable")) + 1));

await db.exec("insert into public.storage_deletion_journal (bucket_id, object_path) values ('chat-media','a/0.jpg')");
ok("append succeeds", (await db.query("select count(*)::int as n from public.storage_deletion_journal")).rows[0].n, 1);

async function refused(statement) {
  try { await db.exec(statement); return false; } catch (e) { return String(e.message).includes("append-only"); }
}
ok("update is refused", await refused("update public.storage_deletion_journal set bucket_id = 'x'"), true);
ok("delete is refused", await refused("delete from public.storage_deletion_journal"), true);
ok("the row survived both attempts",
  (await db.query("select bucket_id from public.storage_deletion_journal")).rows[0].bucket_id, "chat-media");
await db.exec("insert into public.storage_deletion_journal (bucket_id, object_path) values ('avatars','b.jpg')");
ok("a second append still works", (await db.query("select count(*)::int as n from public.storage_deletion_journal")).rows[0].n, 2);

await db.close();
console.log(`\n${checks} checks, ${failures} FAILURES`);
if (failures > 0) process.exit(1);
