import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";
import assert from "node:assert/strict";

const migrationPath = new URL("../../supabase/migrations/20270118124900_mls_canonical_messages.sql", import.meta.url);
const migration = await readFile(migrationPath, "utf8");

// This is a fresh PostgreSQL execution test, not a SQL text-only duplicate check.
const db = new PGlite();
await db.exec(`
create role anon;
create role authenticated;
create schema auth;
create function public.gen_random_uuid() returns uuid language sql volatile as $$
  select (substr(md5(random()::text || clock_timestamp()::text),1,8) || '-' ||
          substr(md5(random()::text || clock_timestamp()::text),1,4) || '-4' ||
          substr(md5(random()::text || clock_timestamp()::text),1,3) || '-8' ||
          substr(md5(random()::text || clock_timestamp()::text),1,3) || '-' ||
          substr(md5(random()::text || clock_timestamp()::text),1,12))::uuid
$$;
create table public.profiles(id uuid primary key);
create table public.conversations(id uuid primary key);
`);

await db.exec(migration);

// The migration is additive: it creates its own ledger and does not replace or rewrite the current
// messages table/RPC boundary. Keep this assertion close to the executable schema test so a future
// edit cannot silently turn P03-040 into a change of the P03-039 route.
assert.doesNotMatch(migration, /alter\s+table\s+public\.messages/i);
assert.doesNotMatch(migration, /send_mls_message\s*\(/i);

const alice = "11111111-1111-4111-8111-111111111111";
const bob = "22222222-2222-4222-8222-222222222222";
const conversation = "33333333-3333-4333-8333-333333333333";
const secondConversation = "44444444-4444-4444-8444-444444444444";
const clientA = "55555555-5555-4555-8555-555555555555";
const clientB = "66666666-6666-4666-8666-666666666666";
const clientC = "77777777-7777-4777-8777-777777777777";
const group = "b3duZXItZ3JvdXA";
const otherGroup = "b3RoZXItZ3JvdXA";
const transport = "TVRDTQIB";
const digest = "A".repeat(43);

await db.query("insert into public.profiles(id) values ($1), ($2)", [alice, bob]);
await db.query("insert into public.conversations(id) values ($1), ($2)", [conversation, secondConversation]);

async function insertRow({
  conversationId = conversation,
  senderId = alice,
  groupId = group,
  epoch = 7,
  clientId = clientA,
  mlsTransport = transport,
  mlsMessageDigest = digest,
} = {}) {
  return db.query(
    `insert into public.mls_messages
       (conversation_id, sender_id, group_id, epoch, client_id, mls_transport, mls_message_digest)
     values ($1, $2, $3, $4, $5, $6, $7)
     returning id, conversation_id, group_id, epoch, client_id`,
    [conversationId, senderId, groupId, epoch, clientId, mlsTransport, mlsMessageDigest],
  );
}

async function failsWithCode(operation, code) {
  await assert.rejects(operation, (error) => {
    assert.equal(error.code, code, error.message);
    return true;
  });
}

async function failsWithConstraint(operation, constraint) {
  await assert.rejects(operation, (error) => {
    assert.equal(error.code, "23505", error.message);
    assert.equal(error.constraint, constraint, error.message);
    return true;
  });
}

const first = await insertRow();
assert.equal(first.rows.length, 1);
assert.equal(first.rows[0].group_id, group);
assert.equal(first.rows[0].epoch, 7);
assert.equal(first.rows[0].client_id, clientA);

// The exact four-part P03-040 identity rejects a duplicate even when its payload differs.
await failsWithConstraint(
  insertRow({ mlsTransport: "TVRDTQID", mlsMessageDigest: "B".repeat(43) }),
  "mls_messages_conversation_group_epoch_client_key",
);

// Other canonical IDs in the same epoch are valid distinct rows.
await insertRow({ clientId: clientB });

// Reusing a canonical client ID at another epoch or GroupId is still rejected. This is the
// narrower boundary needed to prevent a lost response from becoming a new encrypted attempt.
await failsWithConstraint(
  insertRow({ epoch: 8 }),
  "mls_messages_conversation_client_key",
);
await failsWithConstraint(
  insertRow({ groupId: otherGroup }),
  "mls_messages_conversation_client_key",
);

// The conversation is part of the identity: the same canonical client ID in another conversation
// does not collide with this conversation's row.
await insertRow({ conversationId: secondConversation, clientId: clientA });

// Foreign keys keep the canonical row attached to an existing conversation and sender.
await failsWithCode(
  insertRow({ clientId: clientC, senderId: "88888888-8888-4888-8888-888888888888" }),
  "23503",
);
await failsWithCode(
  insertRow({ clientId: clientC, conversationId: "99999999-9999-4999-8999-999999999999" }),
  "23503",
);

// Binding checks reject malformed canonical fields before a row can enter the ledger.
await failsWithCode(insertRow({ clientId: clientC, groupId: "x" }), "23514");
await failsWithCode(insertRow({ clientId: clientC, epoch: -1 }), "23514");
await failsWithCode(insertRow({ clientId: clientC, mlsTransport: "not base64+url" }), "23514");
await failsWithCode(insertRow({ clientId: clientC, mlsMessageDigest: "short" }), "23514");

// The ledger is an internal RPC target, not a client table contract.
await db.exec("set role authenticated");
await failsWithCode(
  db.query("select * from public.mls_messages"),
  "42501",
);
await db.exec("reset role");

const constraints = await db.query(`
  select conname, pg_get_constraintdef(oid) as definition
    from pg_constraint
   where conrelid = 'public.mls_messages'::regclass
     and conname in (
       'mls_messages_conversation_group_epoch_client_key',
       'mls_messages_conversation_client_key'
     )
   order by conname
`);
assert.deepEqual(
  constraints.rows.map((row) => row.conname),
  [
    "mls_messages_conversation_client_key",
    "mls_messages_conversation_group_epoch_client_key",
  ],
);
assert.match(constraints.rows[0].definition, /conversation_id, client_id/);
assert.match(constraints.rows[1].definition, /conversation_id, group_id, epoch, client_id/);

// The current table/RPC is intentionally outside this migration's dependency surface.
const table = await db.query(`
  select column_name
    from information_schema.columns
   where table_schema = 'public' and table_name = 'mls_messages'
   order by ordinal_position
`);
assert.deepEqual(
  table.rows.map((row) => row.column_name),
  [
    "id",
    "conversation_id",
    "sender_id",
    "group_id",
    "epoch",
    "client_id",
    "mls_transport",
    "mls_message_digest",
    "accepted_at",
  ],
);

console.log("P03-040 additive canonical MLS message PostgreSQL tests passed");
await db.close();
