import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { PGlite } from "@electric-sql/pglite";

const db = new PGlite();

// Only the tables and privileges referenced by the retention migrations are needed.
await db.exec(`
  create role anon;
  create role authenticated;
  create schema storage;
  create table public.profiles (id uuid primary key);
  create table public.messages (id uuid primary key);
  create table public.message_tombstones (message_id uuid primary key, deleted_at timestamptz not null);
  create table public.message_hidden (
    user_id uuid not null references public.profiles(id) on delete cascade,
    message_id uuid not null references public.messages(id) on delete cascade,
    hidden_at timestamptz not null default now(),
    primary key (user_id, message_id)
  );
  create index message_hidden_user_time_idx on public.message_hidden (user_id, hidden_at);
  create table public.message_attachments (storage_path text, thumbnail_path text);
  create table public.sticker_pack_items (storage_path text);
  create table storage.objects (
    id uuid primary key default gen_random_uuid(),
    bucket_id text not null,
    name text not null
  );
`);

async function migrate(name) {
  const path = new URL(`../../supabase/migrations/${name}`, import.meta.url);
  await db.exec(await readFile(path, "utf8"));
}

async function runJob() {
  const result = (await db.query("select public.retention_run() as result")).rows[0].result;
  return typeof result === "string" ? JSON.parse(result) : result;
}

async function canSee(userId, messageId) {
  const result = await db.query(`
    select m.id from public.messages m
    where m.id = $1
      and not exists (
        select 1 from public.message_hidden h
        where h.user_id = $2 and h.message_id = m.id
      )
  `, [messageId, userId]);
  return result.rows.length === 1;
}

async function markerCount(messageId) {
  return Number((await db.query(
    "select count(*) as count from public.message_hidden where message_id = $1",
    [messageId],
  )).rows[0].count);
}

const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const oldMessage = "33333333-3333-3333-3333-333333333333";
const recentMessage = "44444444-4444-4444-4444-444444444444";
const firstTombstone = "55555555-5555-5555-5555-555555555555";
const nextTombstone = "66666666-6666-6666-6666-666666666666";
const accountMessage = "77777777-7777-7777-7777-777777777777";

await migrate("20261108120000_retention_job.sql");
await db.query("insert into public.profiles(id) values ($1), ($2)", [alice, bob]);
await db.query("insert into public.messages(id) values ($1), ($2), ($3)", [oldMessage, recentMessage, firstTombstone]);
await db.query(`
  insert into public.message_hidden (user_id, message_id, hidden_at) values
    ($1, $2, now() - interval '91 days'),
    ($1, $3, now() - interval '5 days'),
    ($1, $4, now() - interval '91 days')
`, [alice, oldMessage, recentMessage, firstTombstone]);
await db.query(
  "insert into public.message_tombstones (message_id, deleted_at) values ($1, now() - interval '31 days')",
  [firstTombstone],
);
assert.equal(await canSee(alice, oldMessage), false);
assert.equal(await canSee(bob, oldMessage), true);

// Reproduce the old job's privacy regression before loading the corrective migration.
const before = await runJob();
assert.equal(before.tombstones_deleted, 1);
assert.equal(before.hidden_deleted, 1);
assert.equal(await canSee(alice, oldMessage), true);
assert.equal(await canSee(alice, recentMessage), false);
assert.equal(await markerCount(firstTombstone), 0);

await migrate("20261110120000_restrict_retention_job.sql");
await migrate("20261129120000_preserve_message_hidden.sql");

const config = (await db.query(
  "select key from public.retention_config order by key",
)).rows.map((row) => row.key);
assert.deepEqual(config, ["retention_storage_orphan_cleanup_enabled", "retention_tombstone_ttl_days"]);
await assert.rejects(
  db.query("insert into public.retention_config(key, value) values ('retention_hidden_ttl_days', '90')"),
  /retention_config_key_check/,
);
const indexes = (await db.query(
  "select indexname from pg_indexes where schemaname = 'public' and tablename = 'message_hidden'",
)).rows.map((row) => row.indexname);
assert.ok(indexes.includes("message_hidden_user_time_idx"), "Sync needs the (user_id, hidden_at) index");
assert.ok(indexes.includes("message_hidden_message_id_idx"), "Message deletion needs the reverse FK index");

// The old run erased Alice's intent; only a new delete action can recreate it.
await db.query(`
  insert into public.message_hidden (user_id, message_id, hidden_at)
  values ($1, $2, now() - interval '91 days')
`, [alice, oldMessage]);
await db.query("insert into public.messages(id) values ($1)", [nextTombstone]);
await db.query(`
  insert into public.message_hidden (user_id, message_id, hidden_at)
  values ($1, $2, now() - interval '91 days')
`, [alice, nextTombstone]);
await db.query(
  "insert into public.message_tombstones (message_id, deleted_at) values ($1, now() - interval '31 days')",
  [nextTombstone],
);
await db.query(
  "insert into storage.objects (bucket_id, name) values ('chat-media', 'orphan.jpg')",
);

const after = await runJob();
assert.deepEqual(after, {
  tombstones_deleted: 1,
  hidden_deleted: 0,
  storage_orphans_deleted: 1,
  status: "completed",
});
assert.equal(await canSee(alice, oldMessage), false, "An old delete-for-me marker must not expire");
assert.equal(await canSee(bob, oldMessage), true, "One user's delete must not hide the peer's message");
assert.equal(await canSee(alice, recentMessage), false);
assert.equal(await markerCount(oldMessage), 1);
assert.equal(await markerCount(nextTombstone), 0, "Deleting the message must cascade its marker");
assert.equal((await db.query("select count(*) as count from public.message_tombstones")).rows[0].count, 0);
assert.equal((await db.query("select count(*) as count from storage.objects")).rows[0].count, 0);

const nextDay = await runJob();
assert.deepEqual(nextDay, {
  tombstones_deleted: 0,
  hidden_deleted: 0,
  storage_orphans_deleted: 0,
  status: "completed",
});
assert.equal(await markerCount(oldMessage), 1, "Repeated jobs must keep the marker");
const history = (await db.query(
  "select hidden_deleted from public.retention_run_log order by started_at, id",
)).rows.map((row) => row.hidden_deleted).sort();
assert.deepEqual(history, [0, 0, 1], "Historical audit counts must not be rewritten");

await db.query("insert into public.messages(id) values ($1)", [accountMessage]);
await db.query("insert into public.message_hidden(user_id,message_id) values($1,$2)", [bob, accountMessage]);
await db.query("delete from public.profiles where id = $1", [bob]);
assert.equal(await markerCount(accountMessage), 0, "Deleting the account must cascade its markers");
assert.equal(await canSee(alice, oldMessage), false);

for (const role of ["authenticated", "anon"]) {
  await db.exec(`set role ${role}`);
  try {
    await assert.rejects(db.query("select public.retention_run()"), /permission denied/i);
    await assert.rejects(db.query("select * from public.retention_run_log"), /permission denied/i);
  } finally {
    await db.exec("reset role");
  }
}

await db.close();
console.log("Retention migration: legacy regression reproduced, new privacy behavior and access verified.");
