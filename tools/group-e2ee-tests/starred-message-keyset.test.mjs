import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { PGlite } from "@electric-sql/pglite";

// Isolated PostgreSQL syntax/behavior check for the real additive migration. This is not a
// live Supabase/RLS/device test; no user messages or Storage objects are modified here.
const db = new PGlite();
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const chat = "33333333-3333-3333-3333-333333333333";
const another = "44444444-4444-4444-4444-444444444444";
const at = "2026-12-08T12:00:00Z";
const id = (n) => `55555555-5555-5555-5555-${String(n).padStart(12, "0")}`;

await db.exec(`
create role anon;
create role authenticated;
create schema auth;
create function auth.uid() returns uuid language sql stable as $$
    select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid
$$;
grant usage on schema auth to authenticated;
create table public.messages(
    id uuid primary key, conversation_id uuid not null, created_at timestamptz not null,
    deleted_at timestamptz
);
create view public.message_details as
    select id,conversation_id,created_at,deleted_at from public.messages;
create table public.message_stars(user_id uuid not null, message_id uuid not null);
create table public.message_hidden(user_id uuid not null, message_id uuid not null);
create table public.conversation_participants(
    conversation_id uuid not null, user_id uuid not null, cleared_at timestamptz
);
grant select on public.messages, public.message_details, public.message_stars,
    public.message_hidden, public.conversation_participants to authenticated;
`);
const migration = new URL("../../supabase/migrations/20261214120000_starred_message_keyset.sql", import.meta.url);
await db.exec(await readFile(migration, "utf8"));
const insert = async (n, conversation = chat, createdAt = at) => {
  await db.query("insert into messages(id,conversation_id,created_at) values($1,$2,$3)",
    [id(n), conversation, createdAt]);
  await db.query("insert into message_stars(user_id,message_id) values($1,$2)", [alice, id(n)]);
};
// Reverse insertion order to prove pagination depends on the composite key, not row order.
for (let n = 35; n >= 1; n--) await insert(n);
await insert(36, another);
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2),($1,$3)",
  [chat, alice, bob]);
await db.query("insert into conversation_participants(conversation_id,user_id,cleared_at) values($1,$2,$3)",
  [another, alice, "2026-12-09T00:00:00Z"]);
const page = (time = null, beforeId = null, limit = 30) => db.query(
  "select id from public.get_starred_messages_page($1,$2,$3)", [time, beforeId, limit],
);
await db.exec("set role authenticated");
await db.query("select set_config('request.jwt.claim.sub',$1,false)", [alice]);
const first = (await page()).rows.map((row) => row.id);
assert.deepEqual(first, Array.from({ length: 30 }, (_, index) => id(35 - index)));
const second = (await page(at, id(6))).rows.map((row) => row.id);
assert.deepEqual(second, [id(5), id(4), id(3), id(2), id(1)]);
assert.deepEqual((await page(at, id(1))).rows, []);
assert.deepEqual((await page(at, null)).rows, [], "An incomplete cursor cannot restart the list");
assert.deepEqual((await page(null, id(6))).rows, [], "An ID without a time is not a cursor");
assert.deepEqual((await page(at, id(36), 100)).rows.map((row) => row.id),
  Array.from({ length: 35 }, (_, index) => id(35 - index)));

// Visibility conditions also apply on later pages, not only on the first one.
await db.exec("reset role");
await db.query("insert into message_hidden(user_id,message_id) values($1,$2)", [alice, id(2)]);
await db.query("update messages set deleted_at=$2 where id=$1", [id(1), at]);
await db.exec("set role authenticated");
assert.deepEqual((await page(at, id(6))).rows.map((row) => row.id), [id(5), id(4), id(3)]);
await db.query("select set_config('request.jwt.claim.sub',$1,false)", [bob]);
assert.deepEqual((await page()).rows, [], "Another participant cannot see the owner's stars");
await db.exec("reset role");
await db.exec("set role anon");
await assert.rejects(page(), (error) => error.code === "42501");
await db.close();
console.log("Legacy starred keyset, equal timestamps, owner visibility and role tests passed");
