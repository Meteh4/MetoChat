import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import assert from "node:assert/strict";

// Group poll ballots (ADR 0057, `20261128120000_group_polls.sql`). PGlite runs a real PostgreSQL,
// so the checks, the epoch lock and the return shape are exercised for real. The fixture is the
// smallest schema those two functions touch: the direct-ballot form they replace, the message row
// they lock, and the signal they broadcast.
const db = new PGlite();
await db.exec(`
create role anon; create role authenticated;
create schema auth;
create table auth.users(id uuid primary key);
create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid $$;
create type public.conversation_kind as enum ('direct', 'group');
create type public.message_kind as enum ('text', 'poll', 'system');
create table public.profiles(id uuid primary key);
create table public.conversations(
    id uuid primary key,
    kind public.conversation_kind not null,
    group_sender_key_version integer not null default 1,
    group_e2ee_enabled boolean not null default false
);
create table public.conversation_participants(
    conversation_id uuid not null references public.conversations(id) on delete cascade,
    user_id uuid not null references public.profiles(id) on delete cascade,
    cleared_at timestamptz,
    primary key(conversation_id, user_id)
);
create table public.messages(
    id uuid primary key default gen_random_uuid(),
    conversation_id uuid not null references public.conversations(id) on delete cascade,
    sender_id uuid not null references public.profiles(id) on delete cascade,
    kind public.message_kind not null default 'text',
    is_encrypted boolean not null default false,
    group_epoch integer,
    deleted_at timestamptz,
    created_at timestamptz not null default now()
);
create table public.message_hidden(message_id uuid not null, user_id uuid not null, primary key(message_id, user_id));
create table public.encrypted_poll_ballots (
    message_id uuid not null references public.messages(id) on delete cascade,
    voter_id uuid not null references auth.users(id) on delete cascade,
    ciphertext text not null check (char_length(ciphertext) between 1 and 65536),
    nonce text not null check (char_length(nonce) between 1 and 256),
    sender_key_id text not null check (char_length(sender_key_id) between 1 and 256),
    updated_at timestamptz not null default now(),
    primary key (message_id, voter_id)
);
`);

// The two functions the migration replaces, and the helpers it calls. The stubs are deliberately
// useless: if the migration leaves any of them in place, the tests below fail.
await db.exec(`
create function public.set_encrypted_poll_ballot(p_message_id uuid, p_ciphertext text, p_nonce text, p_sender_key_id text)
returns void language plpgsql as $$ begin raise exception 'the old direct-only ballot function is still installed'; end $$;
create function public.get_encrypted_poll_ballots(p_conversation_id uuid, p_message_ids uuid[])
returns table(message_id uuid, voter_id uuid, ciphertext text, nonce text, sender_key_id text)
language sql as $$ select null::uuid, null::uuid, null::text, null::text, null::text where false $$;
create function public.broadcast_signal(p_channel text, p_event text, p_payload jsonb) returns void
language plpgsql as $$ begin return; end $$;
create function public.lock_message_of_participant(p_message_id uuid)
returns public.messages language plpgsql as $$
declare found public.messages;
begin
    select m.* into found from public.messages m
    join public.conversation_participants cp on cp.conversation_id = m.conversation_id and cp.user_id = auth.uid()
    where m.id = p_message_id;
    if found.id is null then raise exception 'message_not_found' using errcode = 'MC404'; end if;
    return found;
end $$;
`);

const path = fileURLToPath(
  new URL("../../supabase/migrations/20261128120000_group_polls.sql", import.meta.url),
);
await db.exec(await readFile(path, "utf8"));

const group = "11111111-1111-1111-1111-111111111111";
const sealedGroup = "22222222-2222-2222-2222-222222222222";
const direct = "33333333-3333-3333-3333-333333333333";
const alice = "44444444-4444-4444-4444-444444444444";
const bob = "55555555-5555-5555-5555-555555555555";
const outsider = "66666666-6666-6666-6666-666666666666";

await db.query("insert into profiles(id) values ($1),($2),($3)", [alice, bob, outsider]);
// The ballot's voter column references `auth.users` in production; the fixture carries both.
await db.query("insert into auth.users(id) values ($1),($2),($3)", [alice, bob, outsider]);
await db.query(
  "insert into conversations(id, kind, group_e2ee_enabled) values ($1,'group',false),($2,'group',true),($3,'direct',false)",
  [group, sealedGroup, direct],
);
await db.query(
  `insert into conversation_participants(conversation_id, user_id)
   values ($1,$4),($1,$5),($2,$4),($2,$5),($3,$4),($3,$5)`,
  [group, sealedGroup, direct, alice, bob],
);
const pollOf = async (conversationId, extra = {}) =>
  (
    await db.query(
      `insert into messages(conversation_id, sender_id, kind, is_encrypted, group_epoch)
       values ($1, $2, 'poll', true, $3) returning id`,
      [conversationId, alice, extra.groupEpoch ?? null],
    )
  ).rows[0].id;
const sealedPoll = await pollOf(sealedGroup, { groupEpoch: 1 });
const legacyPoll = await pollOf(group);
const directPoll = await pollOf(direct);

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
const ballot = (messageId, extra = {}) =>
  db.query("select set_encrypted_poll_ballot($1,$2,$3,$4,$5,$6)", [
    messageId,
    extra.ciphertext ?? "ciphertext-a",
    "nonce-a",
    "sender-key-a",
    extra.signature ?? null,
    extra.epoch ?? null,
  ]);

// A direct chat is unchanged: the ballot is sealed for the peer key and carries no group columns.
await as(alice);
await ballot(directPoll, { ciphertext: "direct-ballot" });
const directRow = (
  await db.query(
    "select signature, group_epoch from encrypted_poll_ballots where message_id = $1",
    [directPoll],
  )
).rows[0];
assert.equal(directRow.signature, null);
assert.equal(directRow.group_epoch, null);
// ... and pretending a direct ballot is a group one is refused, not stored beside silent nulls.
await fails(ballot(directPoll, { signature: "signature-a", epoch: 1 }), "invalid_message");

// An enabled group takes a signed ballot for the current epoch, and stores the epoch with it.
await as(alice);
await ballot(sealedPoll, { ciphertext: "group-ballot", signature: "signature-a", epoch: 1 });
const groupRow = (
  await db.query(
    "select ciphertext, signature, group_epoch from encrypted_poll_ballots where message_id = $1 and voter_id = $2",
    [sealedPoll, alice],
  )
).rows[0];
assert.equal(groupRow.ciphertext, "group-ballot");
assert.equal(groupRow.signature, "signature-a");
assert.equal(groupRow.group_epoch, 1);

// Re-voting replaces the previous ballot for that voter instead of adding a second one.
await ballot(sealedPoll, { ciphertext: "group-ballot-2", signature: "signature-b", epoch: 1 });
const ballots = await db.query(
  "select ciphertext from encrypted_poll_ballots where message_id = $1",
  [sealedPoll],
);
assert.equal(ballots.rows.length, 1);
assert.equal(ballots.rows[0].ciphertext, "group-ballot-2");

// A group ballot without a signature, or for an epoch the group has moved past, is refused.
await fails(ballot(sealedPoll, { epoch: 1 }), "invalid_group_message");
await fails(ballot(sealedPoll, { signature: "signature-a" }), "invalid_group_message");
await db.query("update conversations set group_sender_key_version = 2 where id = $1", [sealedGroup]);
await fails(ballot(sealedPoll, { signature: "signature-a", epoch: 1 }), "stale_group_epoch");
// The current epoch is accepted again, so a rotation does not lock the poll.
await ballot(sealedPoll, { signature: "signature-c", epoch: 2 });

// A group that has not been switched on cannot be voted in at all: no plaintext fallback.
await fails(ballot(legacyPoll, { signature: "signature-a", epoch: 1 }), "group_encryption_unavailable");

// The ballots of a poll come back with the columns an opener needs, to members only.
await as(bob);
const read = await db.query("select * from get_encrypted_poll_ballots($1, $2)", [
  sealedGroup,
  [sealedPoll],
]);
assert.equal(read.rows.length, 1);
assert.equal(read.rows[0].signature, "signature-c");
assert.equal(read.rows[0].group_epoch, 2);
// ... while a non-member is refused, and cannot learn that the poll exists.
await as(outsider);
await fails(
  db.query("select * from get_encrypted_poll_ballots($1, $2)", [sealedGroup, [sealedPoll]]),
  "conversation_not_found",
);

console.log("Group poll ballot isolated PostgreSQL tests passed");
await db.close();
