import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";
import { createHash } from "node:crypto";
import { fileURLToPath } from "node:url";
import assert from "node:assert/strict";

// This is a fresh PostgreSQL execution test, not a mock parser. The fixture contains only the
// production columns and relations these additive MLS migrations rely on.
const db = new PGlite();
await db.exec(`
create role anon;
create role authenticated;
create schema auth;
-- PGlite does not ship pgcrypto. These deterministic fixture helpers let the migration execute;
-- the live Supabase project is separately checked with PostgreSQL's real pgcrypto implementation.
create function public.gen_random_uuid() returns uuid language sql volatile as $$
  select (substr(md5(random()::text || clock_timestamp()::text),1,8) || '-' ||
          substr(md5(random()::text || clock_timestamp()::text),1,4) || '-4' ||
          substr(md5(random()::text || clock_timestamp()::text),1,3) || '-8' ||
          substr(md5(random()::text || clock_timestamp()::text),1,3) || '-' ||
          substr(md5(random()::text || clock_timestamp()::text),1,12))::uuid
$$;
create function public.sha256(value bytea) returns bytea language sql immutable as $$ select value $$;
create function auth.uid() returns uuid language sql stable as $$
  select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid
$$;
create table public.profiles(id uuid primary key);
create table public.conversations(
  id uuid primary key,
  kind text not null,
  group_e2ee_enabled boolean not null default true
);
create table public.conversation_participants(
  conversation_id uuid not null references public.conversations(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  primary key (conversation_id, user_id)
);
create table public.mls_devices(
  user_id uuid not null references public.profiles(id) on delete cascade,
  device_id text not null,
  key_version integer not null,
  lifecycle text not null,
  primary key (user_id, device_id, key_version)
);
grant select on public.profiles, public.conversations, public.conversation_participants to authenticated;
`);

async function loadMigration(name) {
  const path = fileURLToPath(new URL(`../../supabase/migrations/${name}`, import.meta.url));
  await db.exec(await readFile(path, "utf8"));
}

await loadMigration("20270118124300_mls_key_package_mailbox.sql");
await loadMigration("20270118124400_mls_group_lifecycle.sql");
await loadMigration("20270118124500_mls_group_welcome_acknowledgements.sql");
await loadMigration("20270118124600_mls_group_lifecycle_runtime_hardening.sql");

const alice = "11111111-1111-4111-8111-111111111111";
const bob = "22222222-2222-4222-8222-222222222222";
const group = "33333333-3333-4333-8333-333333333333";
const aliceDevice = "44444444-4444-4444-8444-444444444444";
const bobDevice = "55555555-5555-4555-8555-555555555555";
const packageBytes = "public-key-package-for-bob";
const packageText = Buffer.from(packageBytes).toString("base64");
const commitBytes = Buffer.alloc(32, 7);
const commitText = commitBytes.toString("base64");
const commitHash = createHash("sha256").update(commitBytes).digest("hex");

await db.query("insert into profiles(id) values ($1),($2)", [alice, bob]);
await db.query("insert into conversations(id,kind) values ($1,'group')", [group]);
await db.query(
  "insert into conversation_participants(conversation_id,user_id) values ($1,$2),($1,$3)",
  [group, alice, bob],
);
await db.query(
  "insert into mls_devices(user_id,device_id,key_version,lifecycle) values ($1,$2,1,'active'),($3,$4,1,'active')",
  [alice, aliceDevice, bob, bobDevice],
);
await db.query(
  "insert into mls_conversation_groups(conversation_id,group_id,created_by) values ($1,$2,$3)",
  [group, Buffer.from("opaque-group-id").toString("base64"), alice],
);

async function as(userId) {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [userId]);
  await db.exec("set role authenticated");
}
async function resetRole() {
  await db.exec("reset role");
}
async function fails(promise, message) {
  await assert.rejects(promise, (error) => {
    assert.match(error.message, new RegExp(message));
    return true;
  });
}

await as(bob);
const published = await db.query(
  "select publish_mls_key_package($1,1,$2,$3) as id",
  [bobDevice, "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519", packageText],
);
assert.ok(published.rows[0].id);
await resetRole();
await as(alice);
const visible = await db.query("select * from get_mls_key_packages($1)", [group]);
assert.equal(visible.rows.length, 1);
assert.equal(visible.rows[0].device_id, bobDevice);

// The raw tables remain unavailable to the client role; only the validated RPCs are callable.
await fails(db.query("select * from public.mls_key_packages"), "permission denied");
await resetRole();

const groupId = Buffer.from("opaque-group-id").toString("base64");
const accepted = await db.query(
  "select * from accept_mls_group_commit($1,$2,1,$3,$4,$5,$6,$7)",
  [group, groupId, commitText, commitHash, "welcome-envelope", aliceDevice, [packageText]],
);
assert.equal(accepted.rows.length, 1);
assert.equal(accepted.rows[0].epoch, 1);
const event = (await db.query("select * from get_mls_group_commit_events($1,0)", [group])).rows[0];
assert.deepEqual(event.recipient_device_ids, [bobDevice]);
assert.equal(event.commit_hash, commitHash);

// The accepted receipt is a durable idempotency key: the exact request returns the same event,
// while a same-epoch request with different public material is rejected as a conflict.
await resetRole();
await as(alice);
const repeated = await db.query(
  "select * from accept_mls_group_commit($1,$2,1,$3,$4,$5,$6,$7)",
  [group, groupId, commitText, commitHash, "welcome-envelope", aliceDevice, [packageText]],
);
assert.equal(repeated.rows[0].receipt_id, accepted.rows[0].receipt_id);
await fails(
  db.query(
    "select * from accept_mls_group_commit($1,$2,1,$3,$4,$5,$6,$7)",
    [group, groupId, commitText, commitHash, "different-welcome", aliceDevice, [packageText]],
  ),
  "mls_commit_conflict",
);

// A consumed package cannot be reopened by publishing the same bytes again.
await resetRole();
await as(bob);
await db.query(
  "select publish_mls_key_package($1,1,$2,$3)",
  [bobDevice, "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519", packageText],
);
await resetRole();
await as(alice);
assert.equal((await db.query("select * from get_mls_key_packages($1)", [group])).rows.length, 0);

await resetRole();
await as(alice);
await fails(
  db.query(
    "select acknowledge_mls_group_commit($1,$2,1,$3,$4)",
    [event.receipt_id, groupId, commitHash, aliceDevice],
  ),
  "mls_ack_not_recipient",
);
await resetRole();
await as(bob);
const acknowledged = await db.query(
  "select acknowledge_mls_group_commit($1,$2,1,$3,$4) as acknowledged",
  [event.receipt_id, groupId, commitHash, bobDevice],
);
assert.equal(acknowledged.rows[0].acknowledged, true);
const retried = await db.query(
  "select acknowledge_mls_group_commit($1,$2,1,$3,$4) as acknowledged",
  [event.receipt_id, groupId, commitHash, bobDevice],
);
assert.equal(retried.rows[0].acknowledged, true);
await resetRole();
await as(alice);

await fails(
  db.query("select * from accept_mls_group_commit($1,$2,3,$3,$4,$5,$6,'{}')", [
    group,
    groupId,
    Buffer.alloc(32, 8).toString("base64"),
    createHash("sha256").update(Buffer.alloc(32, 8)).digest("hex"),
    "welcome-2",
    aliceDevice,
  ]),
  "mls_epoch_conflict",
);

console.log("MLS group lifecycle isolated PostgreSQL tests passed");
await db.close();
