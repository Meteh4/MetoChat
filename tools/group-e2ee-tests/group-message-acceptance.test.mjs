import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import assert from "node:assert/strict";

// Minimal stand-ins for the parts of the Supabase schema these migrations touch. PGlite runs a
// real PostgreSQL engine in-process, so triggers, constraints and PL/pgSQL are exercised for real;
// the fixture is not the production schema and RLS/roles are not covered here.
const db = new PGlite();
await db.exec(`
create role anon; create role authenticated;
create schema auth;
create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid $$;
create type public.conversation_kind as enum ('direct', 'group');
create type public.message_kind as enum ('text', 'image', 'video', 'voice', 'document', 'location', 'sticker', 'poll', 'system');
create table public.profiles(id uuid primary key);
create table public.conversations(id uuid primary key, kind public.conversation_kind not null, group_sender_key_version integer not null default 1);
create table public.conversation_participants(conversation_id uuid not null references public.conversations(id) on delete cascade, user_id uuid not null references public.profiles(id) on delete cascade, role text default 'member', primary key(conversation_id,user_id));
create table public.device_keys(id uuid primary key default gen_random_uuid(), user_id uuid not null references public.profiles(id), public_key text not null, created_at timestamptz default now());
create table public.messages(
    id uuid primary key default gen_random_uuid(),
    conversation_id uuid not null references public.conversations(id) on delete cascade,
    sender_id uuid not null references public.profiles(id) on delete cascade,
    client_id uuid not null,
    kind public.message_kind not null default 'text',
    body text not null default '',
    ciphertext text,
    nonce text,
    sender_key_id text,
    is_encrypted boolean not null default false,
    created_at timestamptz not null default now(),
    constraint messages_sender_client_key unique (sender_id, client_id)
);
`);

for (const name of [
  "20261121120000_group_key_delivery.sql",
  "20261122120000_group_message_acceptance.sql",
  "20261123120000_group_e2ee_state.sql",
  "20261124120000_group_e2ee_rollout.sql",
  "20261126120000_group_e2ee_system_rows.sql",
]) {
  const path = fileURLToPath(
    new URL(`../../supabase/migrations/${name}`, import.meta.url),
  );
  await db.exec(await readFile(path, "utf8"));
}

const group = "11111111-1111-1111-1111-111111111111";
const emptyGroup = "55555555-5555-5555-5555-555555555555";
const direct = "66666666-6666-6666-6666-666666666666";
const alice = "22222222-2222-2222-2222-222222222222";
const bob = "33333333-3333-3333-3333-333333333333";

await db.query("insert into profiles(id) values ($1),($2)", [alice, bob]);
await db.query(
  "insert into conversations(id,kind) values($1,'group'),($2,'group'),($3,'direct')",
  [group, emptyGroup, direct],
);
await db.query(
  "insert into conversation_participants(conversation_id,user_id) values($1,$2),($1,$3),($4,$2),($4,$3)",
  [group, alice, bob, emptyGroup],
);
await db.query(
  "insert into device_keys(user_id,public_key) values($1,'alice-key'),($2,'bob-key')",
  [alice, bob],
);
// A direct chat the caller belongs to, to prove the group RPC refuses a non-group target.
await db.query(
  "insert into conversation_participants(conversation_id,user_id) values($1,$2)",
  [direct, alice],
);

// Device-key inserts rotate every group those accounts are in, so read the epoch instead of
// assuming it: the fixture sequence above must not silently encode a specific bump count.
const epoch = (
  await db.query(
    "select group_sender_key_version as e from conversations where id=$1",
    [group],
  )
).rows[0].e;
const emptyEpoch = (
  await db.query(
    "select group_sender_key_version as e from conversations where id=$1",
    [emptyGroup],
  )
).rows[0].e;

async function as(id) {
  await db.query("select set_config('request.jwt.claim.sub', $1, false)", [id]);
}
async function fails(promise, part) {
  await assert.rejects(promise, (error) => {
    if (!error.message.includes(part)) {
      console.error(`expected "${part}", got "${error.message}"`);
      return false;
    }
    return true;
  });
}
const sendGroup = (clientId, extra = {}) =>
  db.query(
    "select * from send_group_encrypted_message($1,$2,$3,$4,$5,$6,$7,$8)",
    [
      extra.conversationId ?? group,
      clientId,
      extra.ciphertext ?? "ciphertext-a",
      "nonce-a",
      "sender-key-a",
      extra.signature ?? "signature-a",
      extra.epoch ?? epoch,
      extra.kind ?? "text",
    ],
  );
const plaintext = (conversationId, clientId, encrypted = false) =>
  db.query(
    "insert into messages(conversation_id,sender_id,client_id,body,is_encrypted,ciphertext,nonce,sender_key_id,signature,group_epoch) values($1,$2,$3,'hello',$4,$5,$6,$7,$8,$9)",
    [
      conversationId,
      alice,
      clientId,
      encrypted,
      encrypted ? "ciphertext" : null,
      encrypted ? "nonce" : null,
      encrypted ? "sender-key" : null,
      null,
      null,
    ],
  );

// Before the flag is flipped, legacy groups keep working and unsent groups cannot use the new RPC.
await plaintext(group, "00000000-0000-0000-0000-000000000001");
await as(alice);
await fails(
  sendGroup("00000000-0000-0000-0000-000000000002"),
  "group_encryption_unavailable",
);
// A direct-path ciphertext is not accepted for a group either, before or after the flag.
await fails(
  sendGroup("00000000-0000-0000-0000-000000000003"),
  "group_encryption_unavailable",
);

// Publishing the complete batch is a precondition for a signed group message.
const deliveries = [
  {
    recipient_id: alice,
    ciphertext: "ca",
    nonce: "na",
    sender_key_id: "alice",
  },
  { recipient_id: bob, ciphertext: "cb", nonce: "nb", sender_key_id: "alice" },
];
await db.query("select publish_group_key_deliveries($1,$2,$3)", [
  group,
  epoch,
  JSON.stringify(deliveries),
]);
await db.query(
  "update conversations set group_e2ee_enabled = true where id = $1",
  [group],
);

// Once enabled, no plaintext and no unsigned ciphertext may enter the group.
await fails(
  plaintext(group, "00000000-0000-0000-0000-000000000004"),
  "group_encryption_required",
);
await fails(
  plaintext(group, "00000000-0000-0000-0000-000000000005", true),
  "group_encryption_required",
);

// A signed message for the current epoch is accepted, and a retry returns the same row.
const sent = await sendGroup("00000000-0000-0000-0000-000000000006");
assert.equal(sent.rows.length, 1);
assert.equal(sent.rows[0].group_epoch, epoch);
assert.equal(sent.rows[0].signature, "signature-a");
assert.equal(sent.rows[0].is_encrypted, true);
const retried = await sendGroup("00000000-0000-0000-0000-000000000006");
assert.equal(retried.rows[0].id, sent.rows[0].id);
// A device that lost the answer re-seals the same draft; the stored row wins.
const resealed = await sendGroup("00000000-0000-0000-0000-000000000006", { ciphertext: "other", signature: "other" });
assert.equal(resealed.rows[0].id, sent.rows[0].id);
assert.equal(resealed.rows[0].ciphertext, "ciphertext-a");
// The same client id may not claim a different conversation.
await db.query("update conversations set group_e2ee_enabled = true where id = $1", [emptyGroup]);
await fails(
  db.query("select send_group_encrypted_message($1,$2,'c','n','k','s',(select group_sender_key_version from conversations where id=$1),'text')", [
    emptyGroup,
    "00000000-0000-0000-0000-000000000006",
  ]),
  "invalid_group_message",
);
await db.query("update conversations set group_e2ee_enabled = false where id = $1", [emptyGroup]);

// Stale epoch, missing batch, non-group target, malformed shape and non-membership all refuse.
await fails(
  sendGroup("00000000-0000-0000-0000-000000000007", { epoch: epoch + 1 }),
  "stale_group_epoch",
);
await db.query(
  "update conversations set group_e2ee_enabled = true where id = $1",
  [emptyGroup],
);
await fails(
  sendGroup("00000000-0000-0000-0000-000000000008", {
    conversationId: emptyGroup,
    epoch: emptyEpoch,
  }),
  "group_key_not_published",
);
await fails(
  sendGroup("00000000-0000-0000-0000-000000000009", { conversationId: direct }),
  "invalid_group_message",
);
await fails(
  sendGroup("00000000-0000-0000-0000-000000000010", { signature: "" }),
  "invalid_group_message",
);
await fails(
  sendGroup("00000000-0000-0000-0000-000000000011", { epoch: 0 }),
  "invalid_group_message",
);
await fails(
  sendGroup("00000000-0000-0000-0000-000000000012", { kind: "system" }),
  "invalid_group_message",
);
await as("77777777-7777-7777-7777-777777777777");
await db.query("insert into profiles(id) values ($1)", [
  "77777777-7777-7777-7777-777777777777",
]);
await fails(
  sendGroup("00000000-0000-0000-0000-000000000013"),
  "conversation_not_found",
);

// The client can read the rollout flag and the epoch without seeing foreign groups.
await as(alice);
const state = (await db.query("select * from get_group_e2ee_state($1)", [group])).rows[0];
assert.equal(state.enabled, true);
assert.equal(state.epoch, epoch);
assert.equal((await db.query("select * from get_group_e2ee_state($1)", [direct])).rows.length, 0);
await as(bob);
assert.equal((await db.query("select * from get_group_e2ee_state($1)", [group])).rows.length, 1);
await as("77777777-7777-7777-7777-777777777777");
assert.equal((await db.query("select * from get_group_e2ee_state($1)", [group])).rows.length, 0);
await as(alice);

// A membership change rotates the epoch, so the previously published batch no longer sends.
await as(alice);
await db.query("insert into profiles(id) values ($1)", [
  "88888888-8888-8888-8888-888888888888",
]);
await db.query(
  "insert into conversation_participants(conversation_id,user_id) values($1,$2)",
  [group, "88888888-8888-8888-8888-888888888888"],
);
await fails(
  sendGroup("00000000-0000-0000-0000-000000000014"),
  "stale_group_epoch",
);

// Rows cannot claim a group epoch inside a direct chat, nor an epoch without a signature.
await fails(
  db.query(
    "insert into messages(conversation_id,sender_id,client_id,body,ciphertext,nonce,sender_key_id,is_encrypted,signature,group_epoch) values($1,$2,$3,'x','c','n','k',true,'s',3)",
    [direct, alice, "00000000-0000-0000-0000-000000000015"],
  ),
  "invalid_group_message",
);
await fails(
  db.query(
    "insert into messages(conversation_id,sender_id,client_id,body,ciphertext,nonce,sender_key_id,is_encrypted,signature,group_epoch) values($1,$2,$3,'x','c','n','k',true,null,null)",
    [group, alice, "00000000-0000-0000-0000-000000000016"],
  ),
  "group_encryption_required",
);
await fails(
  db.query(
    "insert into messages(conversation_id,sender_id,client_id,body,ciphertext,nonce,sender_key_id,is_encrypted,signature,group_epoch) values($1,$2,$3,'x','c','n','k',false,'s',3)",
    [group, alice, "00000000-0000-0000-0000-000000000017"],
  ),
  "group_encryption_required",
);

// The rollout switch is server-side only: it returns the previous value and rotates the epoch.
const rolloutBase = (await db.query("select group_sender_key_version as e from conversations where id=$1", [group]))
  .rows[0].e;
const wasEnabled = (await db.query("select set_group_e2ee_enabled($1,false)", [group])).rows[0]
  .set_group_e2ee_enabled;
assert.equal(wasEnabled, true);
assert.equal(
  (await db.query("select group_sender_key_version as e from conversations where id=$1", [group])).rows[0].e,
  rolloutBase + 1,
);
const wasDisabled = (await db.query("select set_group_e2ee_enabled($1,true)", [group])).rows[0]
  .set_group_e2ee_enabled;
assert.equal(wasDisabled, false);
const rolloutEpoch = (
  await db.query("select group_sender_key_version as e from conversations where id=$1", [group])
).rows[0].e;
assert.equal(rolloutEpoch, rolloutBase + 2);
// Repeating the same call is a no-op on the epoch, so a second rollout pass cannot churn keys.
await db.query("select set_group_e2ee_enabled($1,true)", [group]);
assert.equal(
  (await db.query("select group_sender_key_version as e from conversations where id=$1", [group])).rows[0].e,
  rolloutEpoch,
);
await fails(db.query("select set_group_e2ee_enabled($1,true)", [direct]), "conversation_not_found");
await fails(db.query("select set_group_e2ee_enabled($1,null)", [group]), "invalid_group_message");

// Membership events still land in an encrypted group: they are the server's record of who is in
// it, and the row that says somebody joined must not need a key from the member who was removed.
await db.query(
  "insert into messages (conversation_id, sender_id, client_id, kind, body) values ($1,$2,gen_random_uuid(),'system',$3)",
  [group, bob, JSON.stringify({ event: "member_added", actor_name: "Alice", member_name: "Bob" })],
);
const events = await db.query(
  "select count(*)::int as n from messages where conversation_id=$1 and kind='system'",
  [group],
);
assert.equal(events.rows[0].n, 1);
// A user message still may not be stored in the clear there.
await fails(
  db.query(
    "insert into messages (conversation_id, sender_id, client_id, kind, body) values ($1,$2,gen_random_uuid(),'text','leak')",
    [group, bob],
  ),
  "group_encryption_required",
);

console.log("Group message acceptance isolated PostgreSQL tests passed");

// PGlite runs its engine in-process; closing it lets Node exit cleanly instead of the runtime
// tearing down mid-flight.
await db.close();
