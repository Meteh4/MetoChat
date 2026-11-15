import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";
import { createHash } from "node:crypto";
import { fileURLToPath } from "node:url";
import assert from "node:assert/strict";

const root = fileURLToPath(new URL("../..", import.meta.url));
const migration = async (name) =>
  readFile(`${root}/supabase/migrations/${name}`, "utf8");

const conversation = "33333333-3333-4333-8333-333333333333";
const alice = "11111111-1111-4111-8111-111111111111";
const bob = "22222222-2222-4222-8222-222222222222";
const stranger = "88888888-8888-4888-8888-888888888888";
const clientA = "55555555-5555-4555-8555-555555555555";
const clientB = "66666666-6666-4666-8666-666666666666";
const clientC = "77777777-7777-4777-8777-777777777777";
const clientD = "99999999-9999-4999-8999-999999999999";
const senderDevice = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const groupBytes = Buffer.from("opaque-group-id");
const groupId = groupBytes.toString("base64url");
const storedGroupId = groupBytes.toString("base64");
const messageBytes = Buffer.alloc(32, 7);
const alternateMessageBytes = Buffer.alloc(32, 8);
const messageDigestHex = createHash("sha256").update(messageBytes).digest("hex");
const messageDigest = Buffer.from(messageDigestHex, "hex").toString("base64url");
const alternateMessageDigestHex = createHash("sha256").update(alternateMessageBytes).digest("hex");
const alternateMessageDigest = Buffer.from(alternateMessageDigestHex, "hex").toString("base64url");

function field(value) {
  const bytes = Buffer.isBuffer(value) ? value : Buffer.from(value);
  const length = Buffer.alloc(4);
  length.writeUInt32BE(bytes.length);
  return Buffer.concat([length, bytes]);
}

function transport({
  clientId = clientA,
  suite = 0x0001,
  epoch = 0,
  group = groupBytes,
  message = messageBytes,
} = {}) {
  const header = Buffer.from([0x4d, 0x54, 0x43, 0x4d, 0x02, suite >> 8, suite & 0xff]);
  const encodedEpoch = Buffer.alloc(8);
  encodedEpoch.writeBigUInt64BE(BigInt(epoch));
  return Buffer.concat([
    header,
    field(conversation),
    field(group),
    field(senderDevice),
    field(clientId),
    field(encodedEpoch),
    field(message),
  ]).toString("base64url");
}

const db = new PGlite();
await db.exec(`
create role anon;
create role authenticated;
create schema auth;
create schema extensions;
create type public.conversation_kind as enum ('direct', 'group');
create function public.gen_random_uuid() returns uuid language sql volatile as $$
  select (substr(md5(random()::text || clock_timestamp()::text),1,8) || '-' ||
          substr(md5(random()::text || clock_timestamp()::text),1,4) || '-4' ||
          substr(md5(random()::text || clock_timestamp()::text),1,3) || '-8' ||
          substr(md5(random()::text || clock_timestamp()::text),1,3) || '-' ||
          substr(md5(random()::text || clock_timestamp()::text),1,12))::uuid
$$;
create function auth.uid() returns uuid language sql stable as $$
  select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid
$$;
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
create table public.mls_conversation_groups(
  conversation_id uuid primary key references public.conversations(id) on delete cascade,
  group_id text not null unique,
  created_by uuid not null references public.profiles(id) on delete cascade
);
create table public.mls_group_commit_events(
  conversation_id uuid not null,
  group_id text not null,
  epoch bigint not null
);
`);

// PGlite's fixture has no pgcrypto extension. The SQL function returns the known SHA-256 bytes for
// this test message, while production resolves extensions.digest from the Supabase extension.
await db.exec(`
create function extensions.digest(value bytea, algorithm text) returns bytea
language sql immutable as $$
  select case encode(value, 'hex')
    when '${messageBytes.toString('hex')}' then decode('${messageDigestHex}', 'hex')
    when '${alternateMessageBytes.toString('hex')}' then decode('${alternateMessageDigestHex}', 'hex')
    else decode('${alternateMessageDigestHex}', 'hex')
  end
$$;
`);
await db.exec(await migration("20270118124900_mls_canonical_messages.sql"));
await db.exec(await migration("20270118125000_mls_message_commit.sql"));
await db.exec(await migration("20270118125100_mls_message_commit_idempotency.sql"));
await db.exec(await migration("20270118125200_mls_message_conflict.sql"));
await db.exec(await migration("20270118125300_mls_message_confirmation.sql"));

await db.query("insert into public.profiles(id) values ($1), ($2)", [alice, bob]);
await db.query(
  "insert into public.conversations(id, kind, group_e2ee_enabled) values ($1, 'group', true)",
  [conversation],
);
await db.query(
  "insert into public.conversation_participants(conversation_id, user_id) values ($1, $2), ($1, $3)",
  [conversation, alice, bob],
);
await db.query(
  "insert into public.mls_conversation_groups(conversation_id, group_id, created_by) values ($1, $2, $3)",
  [conversation, storedGroupId, alice],
);

async function as(userId) {
  await db.query("select set_config('request.jwt.claim.sub', $1, false)", [userId]);
  await db.exec("set role authenticated");
}
async function resetRole() {
  await db.exec("reset role");
}
async function countRows() {
  await resetRole();
  const result = await db.query("select count(*)::integer as count from public.mls_messages");
  await as(alice);
  return result.rows[0].count;
}
async function commit({
  clientId = clientA,
  submittedClientId = clientId,
  suite = 0x0001,
  envelopeEpoch = 0,
  submittedEpoch = envelopeEpoch,
  submittedGroupId = groupId,
  message = messageBytes,
  submittedDigest = message === messageBytes ? messageDigest : alternateMessageDigest,
  conversationId = conversation,
} = {}) {
  return db.query(
    `select * from public.commit_mls_message($1, $2, $3, $4, $5, $6)`,
    [
      conversationId,
      submittedClientId,
      transport({ clientId, suite, epoch: envelopeEpoch, message }),
      submittedGroupId,
      submittedEpoch,
      submittedDigest,
    ],
  );
}
async function confirm({
  clientId = clientA,
  message = messageBytes,
  submittedGroupId = groupId,
  submittedEpoch = 0,
  submittedDigest = message === messageBytes ? messageDigest : alternateMessageDigest,
  conversationId = conversation,
} = {}) {
  return db.query(
    `select * from public.confirm_mls_message($1, $2, $3, $4, $5, $6)`,
    [
      conversationId,
      clientId,
      transport({ clientId, epoch: submittedEpoch, message }),
      submittedGroupId,
      submittedEpoch,
      submittedDigest,
    ],
  );
}

async function failsWithCode(operation, code) {
  await assert.rejects(operation, (error) => {
    assert.equal(error.code, code, error.message);
    return true;
  });
}

await as(alice);
const accepted = await commit();
assert.equal(accepted.rows.length, 1);
assert.equal(accepted.rows[0].conversation_id, conversation);
assert.equal(accepted.rows[0].sender_id, alice);
assert.equal(accepted.rows[0].group_id, groupId);
assert.equal(accepted.rows[0].epoch, 0);
assert.equal(accepted.rows[0].client_id, clientA);
assert.equal(accepted.rows[0].mls_message_digest, messageDigest);
assert.equal(await countRows(), 1);

// An exact retry returns the original canonical row rather than creating a second ledger row.
const retried = await commit();
assert.equal(retried.rows.length, 1);
assert.equal(retried.rows[0].id, accepted.rows[0].id);
assert.equal(retried.rows[0].mls_transport, accepted.rows[0].mls_transport);
assert.equal(retried.rows[0].mls_message_digest, accepted.rows[0].mls_message_digest);
assert.equal(await countRows(), 1);

// Confirmation returns the canonical row only when every binding matches the pending attempt.
const confirmed = await confirm();
assert.equal(confirmed.rows.length, 1);
assert.equal(confirmed.rows[0].id, accepted.rows[0].id);
assert.equal(confirmed.rows[0].mls_transport, accepted.rows[0].mls_transport);
assert.equal(confirmed.rows[0].mls_message_digest, accepted.rows[0].mls_message_digest);

await failsWithCode(
  confirm({ message: alternateMessageBytes }),
  "EM027",
);
await failsWithCode(
  confirm({ submittedDigest: "B".repeat(43) }),
  "EM027",
);
const unknownConfirmation = await confirm({ clientId: clientC });
assert.equal(unknownConfirmation.rows.length, 0);
assert.equal(await countRows(), 1);

// A valid re-encryption under the already-used client ID is a conflict, not a new row.
await failsWithCode(
  commit({ clientId: clientA, message: alternateMessageBytes }),
  "EM027",
);
assert.equal(await countRows(), 1);

// A different canonical client ID in the same enabled participant conversation is accepted.
await commit({ clientId: clientB });
assert.equal(await countRows(), 2);

// Membership is checked before the opaque payload is parsed.
await as(stranger);
await failsWithCode(commit({ clientId: clientC }), "EE007");
await failsWithCode(confirm(), "EE007");
await as(alice);

// The selected MTCM v2 suite is 0x0001. A different suite is rejected and creates no row.
await failsWithCode(commit({ clientId: clientC, suite: 0x0003 }), "EM015");
assert.equal(await countRows(), 2);

// The explicit binding fields cannot name a different client ID, epoch, GroupId, or digest than
// the bytes inside the envelope.
await failsWithCode(commit({ clientId: clientC, submittedClientId: clientD }), "EM015");
await failsWithCode(commit({ clientId: clientC, submittedEpoch: 1 }), "EM015");
await failsWithCode(commit({ clientId: clientC, submittedGroupId: "b3RoZXItZ3JvdXA" }), "EM015");
await failsWithCode(commit({ clientId: clientC, submittedDigest: "B".repeat(43) }), "EM015");

// The direct table surface remains unavailable to an authenticated client; only the validated RPC
// can create the canonical row.
await failsWithCode(db.query("select * from public.mls_messages"), "42501");
await resetRole();

// An unauthenticated caller cannot use the SECURITY DEFINER function as a write oracle.
await db.query("select set_config('request.jwt.claim.sub', '', false)");
await failsWithCode(
  db.query(
    "select * from public.commit_mls_message($1, $2, $3, $4, $5, $6)",
    [conversation, clientD, transport({ clientId: clientD }), groupId, 0, messageDigest],
  ),
  "EM401",
);
await failsWithCode(
  db.query(
    "select * from public.confirm_mls_message($1, $2, $3, $4, $5, $6)",
    [conversation, clientA, transport({ clientId: clientA }), groupId, 0, messageDigest],
  ),
  "EM401",
);

// Once the server has accepted a membership commit, an application message must use that current
// epoch rather than an older one. Epoch zero is valid only before the first commit event.
await db.query(
  "insert into public.mls_group_commit_events(conversation_id, group_id, epoch) values ($1, $2, 1)",
  [conversation, storedGroupId],
);
await as(alice);
const lateRetry = await commit();
assert.equal(lateRetry.rows.length, 1);
assert.equal(lateRetry.rows[0].id, accepted.rows[0].id);
const postEpochConfirmation = await confirm();
assert.equal(postEpochConfirmation.rows.length, 1);
assert.equal(postEpochConfirmation.rows[0].id, accepted.rows[0].id);
assert.equal(await countRows(), 2);
await failsWithCode(commit({ clientId: clientD }), "EM020");
const currentEpoch = await commit({ clientId: clientD, envelopeEpoch: 1, submittedEpoch: 1 });
assert.equal(currentEpoch.rows[0].epoch, 1);

console.log("P03-044 MLS message confirmation PostgreSQL tests passed");
await db.close();
