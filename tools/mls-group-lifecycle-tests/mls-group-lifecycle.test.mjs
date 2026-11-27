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
create type public.conversation_kind as enum ('direct', 'group');
create table public.profiles(id uuid primary key);
create table public.conversations(
  id uuid primary key,
  kind public.conversation_kind not null,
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
  signing_key_fingerprint text not null default 'fixture-fingerprint',
  primary key (user_id, device_id, key_version)
);
grant select on public.profiles, public.conversations, public.conversation_participants to authenticated;
`);

async function loadMigration(name) {
  const path = fileURLToPath(new URL(`../../supabase/migrations/${name}`, import.meta.url));
  const sql = await readFile(path, "utf8");
  try {
    await db.exec(sql);
  } catch (error) {
    throw new Error(`Migration ${name} failed: ${error.message}`);
  }
}

await loadMigration("20261114143539_mls_key_package_mailbox.sql");
await loadMigration("20261114143610_mls_group_lifecycle.sql");
await loadMigration("20261114143626_mls_group_welcome_acknowledgements.sql");
await loadMigration("20261114144144_mls_group_lifecycle_runtime_hardening.sql");
await loadMigration("20270118124900_mls_canonical_messages.sql");
await loadMigration("20270118131700_mls_group_commit_sequence.sql");
await loadMigration("20270118131800_mls_group_state_echoes.sql");
await loadMigration("20270118131900_mls_group_state_echo_reads.sql");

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
async function failsCode(promise, message, code) {
  await assert.rejects(promise, (error) => {
    assert.match(error.message, new RegExp(message));
    assert.equal(error.code, code);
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
assert.equal(accepted.rows[0].commit_seq, 1);
assert.equal(accepted.rows[0].claimed_prior_epoch, 0);
const event = (await db.query("select * from get_mls_group_commit_events($1,0,32,0)", [group])).rows[0];
assert.deepEqual(event.recipient_device_ids, [bobDevice]);
assert.equal(event.commit_hash, commitHash);
assert.equal(event.commit_seq, 1);
assert.equal(event.claimed_prior_epoch, 0);

// A rejected candidate is immutable and a replacement from the same prior epoch gets a new DS
// sequence. The DS accepts the opaque bytes and records only the explicit supersede pointer.
const replacementBytes = Buffer.alloc(32, 8);
const replacementText = replacementBytes.toString("base64");
const replacementHash = createHash("sha256").update(replacementBytes).digest("hex");
const replacement = await db.query(
  "select * from accept_mls_group_commit($1,$2,1,$3,$4,'',$5,'{}',0,1)",
  [group, groupId, replacementText, replacementHash, aliceDevice],
);
assert.equal(replacement.rows[0].commit_seq, 2);
assert.equal(replacement.rows[0].claimed_prior_epoch, 0);
assert.equal(replacement.rows[0].supersedes_seq, 1);
assert.equal(replacement.rows[0].epoch, 1);
const supersededEvents = await db.query(
  "select commit_seq,superseded_by_seq from get_mls_group_commit_events($1,0,32,0) order by commit_seq",
  [group],
);
assert.deepEqual(
  supersededEvents.rows.map((row) => [row.commit_seq, row.superseded_by_seq]),
  [[1, 2], [2, null]],
);

// The DS does not infer epoch truth from earlier events. A correctly shaped but future claim is
// ordered and returned; local OpenMLS adjacency remains the clients' verification boundary.
const futureBytes = Buffer.alloc(32, 9);
const futureText = futureBytes.toString("base64");
const futureHash = createHash("sha256").update(futureBytes).digest("hex");
await fails(
  db.query(
    "select * from accept_mls_group_commit($1,$2,9,$3,$4,'',$5,'{}',8,1)",
    [group, groupId, futureText, futureHash, aliceDevice],
  ),
  "mls_commit_conflict",
);
const future = await db.query(
  "select * from accept_mls_group_commit($1,$2,9,$3,$4,'',$5,'{}',8,null)",
  [group, groupId, futureText, futureHash, aliceDevice],
);
assert.equal(future.rows[0].commit_seq, 3);
assert.equal(future.rows[0].claimed_prior_epoch, 8);
assert.equal(future.rows[0].epoch, 9);
const afterFirstSequence = await db.query(
  "select * from get_mls_group_commit_events($1,0,32,1)",
  [group],
);
assert.deepEqual(afterFirstSequence.rows.map((row) => row.commit_seq), [2, 3]);
const futureEpochOnly = await db.query(
  "select * from get_mls_group_commit_events($1,8,32,0)",
  [group],
);
assert.deepEqual(futureEpochOnly.rows.map((row) => row.commit_seq), [3]);
assert.equal(futureEpochOnly.rows[0].claimed_prior_epoch, 8);

// The ordinary accept RPC deduplicates an exact request by conversation, current group and commit
// hash, and returns the original receipt while authorization and current binding still hold. This is
// not a general operation key or proof that the native staged candidate survives process death.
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

// Replay happens only *after* membership, device lifecycle and current group checks. This fixture
// changes those prerequisites as a privileged administrator solely to expose the existing order; it
// does not deploy or validate a group-rotation procedure. Restore everything after each experiment.
assert.deepEqual(repeated.rows[0], accepted.rows[0]);

// A locally executed design experiment, not a Supabase migration or a wired API.
const draftReceiptSql = await readFile(new URL("./p04-059-receipt-lookup-draft.sql", import.meta.url), "utf8");
await resetRole();
await db.exec(draftReceiptSql);
await as(alice);

// The prototype reads a committed receipt only for the exact sender and complete request.
// A miss is deliberately not interpreted as rejection: a concurrent accept may still commit.
const lookupSql = "select * from draft_exact_mls_commit_receipt($1,$2,$3,$4,$5,$6,$7,$8,$9,$10)";
const lookupArgs = [group, groupId, 1, commitText, commitHash, "welcome-envelope", aliceDevice, [packageText], 0, null];
assert.deepEqual((await db.query(lookupSql, lookupArgs)).rows[0], accepted.rows[0]);
assert.deepEqual((await db.query(lookupSql, [...lookupArgs.slice(0, 4), commitHash.toUpperCase(), ...lookupArgs.slice(5)])).rows[0], accepted.rows[0]);
for (const [index, value] of [
  [1, Buffer.from("wrong-group").toString("base64")],
  [3, replacementText], [4, replacementHash], [5, "different-welcome"],
  [7, []], [9, 1],
]) {
  const altered = [...lookupArgs];
  altered[index] = value;
  assert.equal((await db.query(lookupSql, altered)).rows.length, 0);
}
// Other active member cannot recover the sender's receipt by presenting its own device.
await resetRole();
await as(bob);
const otherDevice = [...lookupArgs]; otherDevice[6] = bobDevice;
assert.equal((await db.query(lookupSql, otherDevice)).rows.length, 0);
await failsCode(db.query(lookupSql, lookupArgs), "device_not_active", "EE025");
await resetRole();
// An active device with the same text ID in Bob's namespace still cannot read Alice's receipt.
await db.query("insert into mls_devices(user_id,device_id,key_version,lifecycle) values ($1,$2,1,'active')", [bob, aliceDevice]);
await as(bob);
assert.equal((await db.query(lookupSql, lookupArgs)).rows.length, 0);
await resetRole();
await db.query("delete from mls_devices where user_id=$1 and device_id=$2", [bob, aliceDevice]);
await as(alice);
const invalidEpoch = [...lookupArgs]; invalidEpoch[8] = 1;
await failsCode(db.query(lookupSql, invalidEpoch), "invalid_mls_commit", "EM016");
const otherEpoch = [...lookupArgs]; otherEpoch[2] = 2; otherEpoch[8] = 1;
assert.equal((await db.query(lookupSql, otherEpoch)).rows.length, 0);
const invalidPackages = [...lookupArgs]; invalidPackages[7] = [null];
await failsCode(db.query(lookupSql, invalidPackages), "invalid_mls_commit", "EM016");
const oversize = [...lookupArgs]; oversize[7] = Array(65).fill(packageText);
await failsCode(db.query(lookupSql, oversize), "invalid_mls_commit", "EM016");
await fails(db.query("select * from public.mls_group_commit_events"), "permission denied");

// Rolled-back acceptance has no surviving receipt. This single-connection transaction does not
// model a concurrent in-flight accept; an empty lookup is still never proof that none can commit.
const provisionalBytes = Buffer.alloc(32, 10);
const provisionalText = provisionalBytes.toString("base64");
const provisionalHash = createHash("sha256").update(provisionalBytes).digest("hex");
const provisionalArgs = [group, groupId, 10, provisionalText, provisionalHash, "", aliceDevice, [], 9, null];
assert.equal((await db.query(lookupSql, provisionalArgs)).rows.length, 0);
await db.exec("begin");
const provisional = await db.query(
  "select * from accept_mls_group_commit($1,$2,10,$3,$4,'',$5,'{}',9,null)",
  [group, groupId, provisionalText, provisionalHash, aliceDevice],
);
assert.deepEqual((await db.query(lookupSql, provisionalArgs)).rows[0], provisional.rows[0]);
await db.exec("rollback");
assert.equal((await db.query(lookupSql, provisionalArgs)).rows.length, 0);

// Account auth is not a cryptographic device credential. Alice's account can present Alice's
// active device ID and exact request regardless of which installation initiated this SQL call.
await resetRole();
await db.query("select set_config('request.jwt.claim.sub','',false)");
await db.exec("set role authenticated");
await failsCode(db.query(lookupSql, lookupArgs), "not_authenticated", "EE401");
await resetRole();
await db.exec("set role anon");
await fails(db.query(lookupSql, lookupArgs), "permission denied");
await resetRole();
await as(alice);
await fails(
  db.query(
    "select * from accept_mls_group_commit($1,$2,1,$3,$4,$5,$6,$7)",
    [group, groupId, commitText, commitHash, "welcome-envelope", aliceDevice, []],
  ),
  "mls_commit_conflict",
);
await resetRole();
await db.query("update mls_devices set lifecycle='revoked' where user_id=$1 and device_id=$2", [alice, aliceDevice]);
await as(alice);
await failsCode(
  db.query("select * from accept_mls_group_commit($1,$2,1,$3,$4,$5,$6,$7)",
    [group, groupId, commitText, commitHash, "welcome-envelope", aliceDevice, [packageText]]),
  "device_not_active", "EE025",
);
await failsCode(db.query(lookupSql, lookupArgs), "device_not_active", "EE025");
await resetRole();
await db.query("update mls_devices set lifecycle='active' where user_id=$1 and device_id=$2", [alice, aliceDevice]);
await db.query("delete from conversation_participants where conversation_id=$1 and user_id=$2", [group, alice]);
await as(alice);
await failsCode(
  db.query("select * from accept_mls_group_commit($1,$2,1,$3,$4,$5,$6,$7)",
    [group, groupId, commitText, commitHash, "welcome-envelope", aliceDevice, [packageText]]),
  "conversation_not_found", "EE007",
);
await failsCode(db.query(lookupSql, lookupArgs), "conversation_not_found", "EE007");
await resetRole();
await db.query("insert into conversation_participants(conversation_id,user_id) values ($1,$2)", [group, alice]);

// Make one locally simulated echo row using the RPC; the DS treats its frame as opaque.
await as(alice);
await db.query("select publish_mls_group_state_echo($1,$2,$3,1,1,$4,$5)",
  [group, groupId, aliceDevice, commitHash, Buffer.from("opaque-echo").toString("base64")]);
await resetRole();

// This schema does not allow an update while history references the old ID.
// This is a local fixture, not a live deployment or an authorization for a rotation.
const newGroupId = Buffer.from("another-opaque-group-id").toString("base64");
await failsCode(
  db.query("update mls_conversation_groups set group_id=$2 where conversation_id=$1", [group, newGroupId]),
  "mls_group_commit_events_group_id_fkey", "23503",
);

// Even removing the history FK is insufficient when echoes exist: the echo table independently
// references the old group ID. ALL constraint changes, binding updates and synthetic events below
// are rolled back. This is a failure witness, not a proposed schema or rotation protocol.
const oldLeafCount = (await db.query("select leaf_count from mls_conversation_groups where conversation_id=$1", [group])).rows[0].leaf_count;
assert.equal(oldLeafCount, 2); // owner and one previously claimed KeyPackage
await db.exec("begin");
await db.exec("alter table mls_group_commit_events drop constraint mls_group_commit_events_group_id_fkey");
await db.exec("savepoint before_echo_fk_check");
await failsCode(
  db.query("update mls_conversation_groups set group_id=$2 where conversation_id=$1", [group, newGroupId]),
  "mls_group_state_echoes_group_id_fkey", "23503",
);
await db.exec("rollback to savepoint before_echo_fk_check");
await db.exec("alter table mls_group_state_echoes drop constraint mls_group_state_echoes_group_id_fkey");
await db.query("update mls_conversation_groups set group_id=$2 where conversation_id=$1", [group, newGroupId]);
await as(alice);
// The current reader also rejects historical-group echoes after a hypothetical binding change.
await db.exec("savepoint before_old_echo_read");
await failsCode(db.query("select * from get_mls_group_state_echoes($1,$2)", [group, groupId]),
  "mls_group_state_echo_forbidden", "EE007");
await db.exec("rollback to savepoint before_old_echo_read");
assert.equal((await db.query("select * from get_mls_group_state_echoes($1,$2)", [group, newGroupId])).rows.length, 0);
await db.exec("savepoint before_old_replay");
await failsCode(
  db.query("select * from accept_mls_group_commit($1,$2,1,$3,$4,$5,$6,$7)",
    [group, groupId, commitText, commitHash, "welcome-envelope", aliceDevice, [packageText]]),
  "wrong_mls_group", "EM017",
);
await db.exec("rollback to savepoint before_old_replay");
// In this rollback-only hypothetical, the exact historical receipt can be read despite the
// changed binding. This does NOT make rotation possible under the actual constraints.
assert.deepEqual((await db.query(lookupSql, lookupArgs)).rows[0], accepted.rows[0]);
// Model a failed follow-up accept separately from the hypothetical binding update. Rolling back
// only the failed accept leaves the new binding with no event in this transaction; an independently
// committed switch would make that gap persistent. This does not exercise concurrent clients.
await db.exec("savepoint before_bad_new_accept");
await failsCode(
  db.query("select * from accept_mls_group_commit($1,$2,9,$3,$4,'',$5,'{}',0,null)",
    [group, newGroupId, replacementText, replacementHash, aliceDevice]),
  "invalid_mls_commit", "EM016",
);
await db.exec("rollback to savepoint before_bad_new_accept");
await resetRole();
const switchedBeforeCommit = (await db.query("select group_id,leaf_count from mls_conversation_groups where conversation_id=$1", [group])).rows[0];
assert.equal(switchedBeforeCommit.group_id, newGroupId);
assert.equal(switchedBeforeCommit.leaf_count, oldLeafCount);
assert.equal((await db.query("select count(*)::int as n from mls_group_commit_events where group_id=$1", [newGroupId])).rows[0].n, 0);
await as(alice);
const newGeneration = await db.query(
  "select * from accept_mls_group_commit($1,$2,1,$3,$4,'',$5,'{}',0,null)",
  [group, newGroupId, replacementText, replacementHash, aliceDevice],
);
assert.equal(newGeneration.rows[0].commit_seq, 1);
await resetRole();
assert.equal((await db.query("select leaf_count from mls_conversation_groups where conversation_id=$1", [group])).rows[0].leaf_count, oldLeafCount);
await as(alice);
const oldSequenceCursor = await db.query("select * from get_mls_group_commit_events($1,0,32,3)", [group]);
assert.equal(oldSequenceCursor.rows.some((row) => row.group_id === newGroupId), false);
const oldEpochCursor = await db.query("select * from get_mls_group_commit_events($1,8,32,0)", [group]);
assert.equal(oldEpochCursor.rows.some((row) => row.group_id === newGroupId), false);
const fromBeginning = await db.query("select * from get_mls_group_commit_events($1,0,32,0)", [group]);
assert.deepEqual(fromBeginning.rows.filter((row) => row.commit_seq === 1).map((row) => row.group_id).sort(), [groupId, newGroupId].sort());
await db.exec("rollback");
await resetRole();
const constraints = await db.query(
  "select conname from pg_constraint where conname = any($1::text[]) order by conname",
  [["mls_group_commit_events_group_id_fkey", "mls_group_state_echoes_group_id_fkey"]],
);
assert.equal(constraints.rows.length, 2);
assert.equal((await db.query("select count(*)::int as n from mls_group_state_echoes where conversation_id=$1", [group])).rows[0].n, 1);
assert.equal((await db.query("select count(*)::int as n from mls_group_commit_events where conversation_id=$1", [group])).rows[0].n, 3);
await as(alice);
assert.equal((await db.query("select * from get_mls_group_state_echoes($1,$2)", [group, groupId])).rows.length, 1);
const afterRollbackReplay = await db.query("select * from accept_mls_group_commit($1,$2,1,$3,$4,$5,$6,$7)",
  [group, groupId, commitText, commitHash, "welcome-envelope", aliceDevice, [packageText]]);
assert.deepEqual(afterRollbackReplay.rows[0], accepted.rows[0]);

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

console.log("MLS group lifecycle isolated PostgreSQL tests passed");
await db.close();
