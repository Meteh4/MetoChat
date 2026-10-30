import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import assert from "node:assert/strict";
const db = new PGlite();
await db.exec(`
create role anon; create role authenticated;
create schema auth;
create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid $$;
create table public.profiles(id uuid primary key);
create table public.conversations(id uuid primary key, kind text not null, group_sender_key_version integer not null default 1);
create table public.conversation_participants(conversation_id uuid not null references public.conversations(id) on delete cascade, user_id uuid not null references public.profiles(id) on delete cascade, role text default 'member', primary key(conversation_id,user_id));
create table public.device_keys(id uuid primary key default gen_random_uuid(), user_id uuid not null references public.profiles(id), public_key text not null, created_at timestamptz default now());
`);
const migration = fileURLToPath(
  new URL(
    "../../supabase/migrations/20261121120000_group_key_delivery.sql",
    import.meta.url,
  ),
);
await db.exec(await readFile(migration, "utf8"));
const g = "11111111-1111-1111-1111-111111111111",
  a = "22222222-2222-2222-2222-222222222222",
  b = "33333333-3333-3333-3333-333333333333",
  e = "44444444-4444-4444-4444-444444444444";
await db.query("insert into profiles(id) values ($1),($2),($3)", [a, b, e]);
await db.query("insert into conversations(id,kind) values($1,'group')", [g]);
await db.query("insert into device_keys(user_id,public_key) values($1,$2)", [
  a,
  "alice-key",
]);
await db.query(
  "insert into conversation_participants(conversation_id,user_id) values($1,$2),($1,$3)",
  [g, a, b],
);
let q = await db.query(
  "select group_sender_key_version as epoch from conversations where id=$1",
  [g],
);
assert.equal(q.rows[0].epoch, 3);
await db.query(
  "insert into conversation_participants(conversation_id,user_id) values($1,$2) on conflict do nothing",
  [g, a],
);
q = await db.query(
  "select group_sender_key_version as epoch from conversations where id=$1",
  [g],
);
assert.equal(q.rows[0].epoch, 3);
await db.query(
  "update device_keys set created_at=now() + interval '1 second' where user_id=$1",
  [a],
);
q = await db.query(
  "select group_sender_key_version as epoch from conversations where id=$1",
  [g],
);
assert.equal(q.rows[0].epoch, 3);
await db.exec("begin");
await db.query(
  "insert into conversation_participants(conversation_id,user_id) values($1,$2)",
  [g, e],
);
q = await db.query(
  "select group_sender_key_version as epoch from conversations where id=$1",
  [g],
);
assert.equal(q.rows[0].epoch, 4);
await db.exec("rollback");
q = await db.query(
  "select group_sender_key_version as epoch from conversations where id=$1",
  [g],
);
assert.equal(q.rows[0].epoch, 3);
async function as(id) {
  await db.query("select set_config('request.jwt.claim.sub', $1, false)", [id]);
}
async function rows(sql, values) {
  return (await db.query(sql, values)).rows;
}
async function fails(sql, values, part) {
  await assert.rejects(db.query(sql, values), (x) => x.message.includes(part));
}
await as(a);
let snapshot = await rows("select * from get_group_key_snapshot($1)", [g]);
assert.equal(snapshot.length, 2);
assert.equal(snapshot.find((x) => x.member_id === b).public_key, null);
let deliveries = [
  { recipient_id: a, ciphertext: "ca", nonce: "na", sender_key_id: "alice" },
  { recipient_id: b, ciphertext: "cb", nonce: "nb", sender_key_id: "alice" },
];
await fails(
  "select publish_group_key_deliveries($1,$2,$3)",
  [g, 2, JSON.stringify(deliveries)],
  "stale_group_epoch",
);
await fails(
  "select publish_group_key_deliveries($1,$2,$3)",
  [g, 3, JSON.stringify(deliveries.slice(0, 1))],
  "invalid_group_delivery",
);
await fails(
  "select publish_group_key_deliveries($1,$2,$3)",
  [
    g,
    3,
    JSON.stringify([
      deliveries[0],
      { ...deliveries[1], recipient_id: "not-a-uuid" },
    ]),
  ],
  "invalid_group_delivery",
);
await fails(
  "select publish_group_key_deliveries($1,$2,$3)",
  [g, 3, JSON.stringify([deliveries[0], { ...deliveries[1], nonce: null }])],
  "invalid_group_delivery",
);
await fails(
  "select publish_group_key_deliveries($1,$2,$3)",
  [g, 3, JSON.stringify([deliveries[0], deliveries[0]])],
  "invalid_group_delivery",
);
await db.query("select publish_group_key_deliveries($1,$2,$3)", [
  g,
  3,
  JSON.stringify(deliveries),
]);
await db.query("select publish_group_key_deliveries($1,$2,$3)", [
  g,
  3,
  JSON.stringify(deliveries),
]);
await fails(
  "select publish_group_key_deliveries($1,$2,$3)",
  [
    g,
    3,
    JSON.stringify([
      deliveries[0],
      { ...deliveries[1], ciphertext: "changed" },
    ]),
  ],
  "group_key_already_published",
);
await as(b);
await db.exec("set role authenticated");
await fails("select * from group_key_deliveries", [], "permission denied");
let keys = await rows("select * from get_group_key_deliveries($1,$2)", [g, 3]);
await db.exec("reset role");
assert.equal(keys.length, 1);
assert.equal(keys[0].ciphertext, "cb");
await as(e);
assert.equal(
  (await rows("select * from get_group_key_snapshot($1)", [g])).length,
  0,
);
assert.equal(
  (await rows("select * from get_group_key_deliveries($1,$2)", [g, 3])).length,
  0,
);
await fails(
  "select publish_group_key_deliveries($1,$2,$3)",
  [g, 3, JSON.stringify(deliveries)],
  "conversation_not_found",
);
await db.query("insert into device_keys(user_id,public_key) values($1,$2)", [
  b,
  "bob-key",
]);
q = await db.query(
  "select group_sender_key_version as epoch from conversations where id=$1",
  [g],
);
assert.equal(q.rows[0].epoch, 4);
await as(a);
await fails(
  "select publish_group_key_deliveries($1,$2,$3)",
  [g, 3, JSON.stringify(deliveries)],
  "stale_group_epoch",
);
await db.query("update device_keys set public_key=$1 where user_id=$2", [
  "bob-new-key",
  b,
]);
q = await db.query(
  "select group_sender_key_version as epoch from conversations where id=$1",
  [g],
);
assert.equal(q.rows[0].epoch, 5);
await db.query(
  "delete from conversation_participants where conversation_id=$1 and user_id=$2",
  [g, b],
);
await as(b);
assert.equal(
  (await rows("select * from get_group_key_deliveries($1,$2)", [g, 3])).length,
  0,
);
await db.query(
  "insert into conversation_participants(conversation_id,user_id) values($1,$2)",
  [g, b],
);
assert.equal(
  (await rows("select * from get_group_key_deliveries($1,$2)", [g, 3])).length,
  0,
);
await as(a);
q = await db.query(
  "select group_sender_key_version as epoch from conversations where id=$1",
  [g],
);
assert.equal(q.rows[0].epoch, 7);
await fails(
  "select publish_group_key_deliveries($1,$2,$3)",
  [g, 3, JSON.stringify(deliveries)],
  "stale_group_epoch",
);
await db.query("select publish_group_key_deliveries($1,$2,$3)", [
  g,
  7,
  JSON.stringify(deliveries),
]);
await db.query(
  "delete from conversation_participants where conversation_id=$1 and user_id=$2",
  [g, a],
);
await as(b);
keys = await rows("select * from get_group_key_deliveries($1,$2)", [g, 7]);
assert.equal(keys.length, 1);
assert.equal(keys[0].ciphertext, "cb");
await db.query("insert into device_keys(user_id,public_key) values($1,$2)", [
  b,
  "bob-old-key",
]);
q = await db.query(
  "select group_sender_key_version as epoch from conversations where id=$1",
  [g],
);
assert.equal(q.rows[0].epoch, 9);
await db.query(
  "update device_keys set created_at=now() + interval '1 day' where user_id=$1 and public_key=$2",
  [b, "bob-new-key"],
);
q = await db.query(
  "select group_sender_key_version as epoch from conversations where id=$1",
  [g],
);
assert.equal(q.rows[0].epoch, 10);
await db.query("delete from device_keys where user_id=$1 and public_key=$2", [
  b,
  "bob-old-key",
]);
q = await db.query(
  "select group_sender_key_version as epoch from conversations where id=$1",
  [g],
);
assert.equal(q.rows[0].epoch, 11);
await db.query("delete from conversations where id=$1", [g]);
assert.equal((await rows("select * from group_key_deliveries", [])).length, 0);
await db.close();
console.log("Group key delivery isolated PostgreSQL tests passed");
