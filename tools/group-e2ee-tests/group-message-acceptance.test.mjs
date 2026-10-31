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
create type public.message_kind as enum ('text', 'image', 'multi_image', 'video', 'audio', 'audio_file', 'document', 'location', 'sticker', 'poll', 'system');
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
    body text,
    latitude double precision,
    longitude double precision,
    location_label text,
    reply_to_id uuid,
    link_preview jsonb,
    link_preview_suppressed boolean not null default false,
    ciphertext text,
    nonce text,
    sender_key_id text,
    is_encrypted boolean not null default false,
    created_at timestamptz not null default now(),
    edited_at timestamptz,
    deleted_at timestamptz,
    updated_at timestamptz not null default now(),
    constraint messages_sender_client_key unique (sender_id, client_id),
    constraint messages_body_by_kind check (
        case
            when deleted_at is not null or is_encrypted then body is null
            when kind = 'text' then body is not null
            when kind in ('audio', 'location') then body is null
            else true
        end
    ),
    constraint messages_location_by_kind check (
        (latitude is null) = (longitude is null)
        and (kind = 'location' and deleted_at is null) = (latitude is not null)
        and (latitude is null or latitude between -90 and 90)
        and (longitude is null or longitude between -180 and 180)
        and (location_label is null or (latitude is not null and char_length(location_label) between 1 and 200))
    ),
    constraint messages_deleted_not_edited check (deleted_at is null or edited_at is null),
    constraint messages_deleted_no_reply check (deleted_at is null or reply_to_id is null),
    -- A subset of the production shape check. A valid server preview may coexist with a sealed
    -- text row in the old schema, so the new INSERT guard must reject it in an enabled group.
    constraint messages_link_preview_shape check (
        link_preview is null or (deleted_at is null and kind = 'text'
            and not link_preview_suppressed and jsonb_typeof(link_preview) = 'object'
            and jsonb_typeof(link_preview -> 'url') = 'string'
            and jsonb_typeof(link_preview -> 'domain') = 'string')
    ),
    constraint e2ee_content_exclusivity check (
        case
            when deleted_at is not null then body is null and ciphertext is null and nonce is null and sender_key_id is null
            when is_encrypted then body is null and ciphertext is not null and ciphertext <> ''
                and nonce is not null and nonce <> '' and sender_key_id is not null and sender_key_id <> ''
            else ciphertext is null and nonce is null and sender_key_id is null
        end
    )
);
`);

async function loadMigration(name) {
  const path = fileURLToPath(
    new URL(`../../supabase/migrations/${name}`, import.meta.url),
  );
  await db.exec(await readFile(path, "utf8"));
}

for (const name of [
  "20261121120000_group_key_delivery.sql",
  "20261122120000_group_message_acceptance.sql",
  "20261123120000_group_e2ee_state.sql",
  "20261124120000_group_e2ee_rollout.sql",
  "20261126120000_group_e2ee_system_rows.sql",
]) {
  await loadMigration(name);
}
// The encrypted-polls migration defines the latest direct send RPC, but its ballot tables and
// other functions need production-only tables. Load just the actual RPC body into this fixture.
const pollMigration = await readFile(
  new URL("../../supabase/migrations/20261120120000_encrypted_polls.sql", import.meta.url),
  "utf8",
);
const directRpc = pollMigration.match(
  /^create or replace function public\.send_encrypted_message\([\s\S]*?^\$\$;/m,
)?.[0];
assert.ok(directRpc, "production direct send RPC must be present in the polls migration");
await db.exec(directRpc);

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
async function fails(promise, part, code) {
  await assert.rejects(promise, (error) => {
    if (!error.message.includes(part) || (code && error.code !== code)) {
      console.error(`expected "${part}" (${code ?? "any SQLSTATE"}), got "${error.message}" (${error.code})`);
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
const mixedGroupLocation = (epoch) =>
  db.query(
    `insert into messages(
        conversation_id,sender_id,client_id,kind,ciphertext,nonce,sender_key_id,
        is_encrypted,signature,group_epoch,latitude,longitude,location_label
     ) values($1,$2,$3,'location','cipher','nonce','key',true,'signature',$4,41.3,36.3,'Old location')
     returning id`,
    [group, alice, "00000000-0000-0000-0000-000000000024", epoch],
  );
const mixedGroupPreview = (epoch) =>
  db.query(
    `insert into messages(
        conversation_id,sender_id,client_id,ciphertext,nonce,sender_key_id,
        is_encrypted,signature,group_epoch,link_preview
     ) values($1,$2,$3,'cipher','nonce','key',true,'signature',$4,$5::jsonb)
     returning id`,
    [
      group,
      alice,
      "00000000-0000-0000-0000-000000000025",
      epoch,
      JSON.stringify({ url: "https://example.invalid", domain: "example.invalid", title: "Plaintext preview" }),
    ],
  );

// Before the flag is flipped, legacy groups keep working and unsent groups cannot use the new RPC.
await plaintext(group, "00000000-0000-0000-0000-000000000001");
const legacyId = (
  await db.query("select id from messages where sender_id=$1 and client_id=$2", [
    alice,
    "00000000-0000-0000-0000-000000000001",
  ])
).rows[0].id;
await db.query(
  `insert into messages(conversation_id,sender_id,client_id,kind,latitude,longitude,location_label)
   values($1,$2,$3,'location',41.3,36.3,'Old location')`,
  [group, alice, "00000000-0000-0000-0000-000000000018"],
);
const locationId = (
  await db.query("select id from messages where sender_id=$1 and client_id=$2", [
    alice,
    "00000000-0000-0000-0000-000000000018",
  ])
).rows[0].id;
await db.query(
  "insert into messages(conversation_id,sender_id,client_id,body,reply_to_id) values($1,$2,$3,'Old quote',$4)",
  [group, alice, "00000000-0000-0000-0000-000000000019", legacyId],
);
const quoteId = (
  await db.query("select id from messages where sender_id=$1 and client_id=$2", [
    alice,
    "00000000-0000-0000-0000-000000000019",
  ])
).rows[0].id;
// The old direct-encryption RPC could write unsigned ciphertext to a disabled group.
const unsignedId = (
  await db.query(
    `insert into messages(conversation_id,sender_id,client_id,ciphertext,nonce,sender_key_id,is_encrypted)
     values($1,$2,$3,'old-cipher','old-nonce','old-key',true) returning id`,
    [group, alice, "00000000-0000-0000-0000-000000000023"],
  )
).rows[0].id;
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

// Regression reproduction: the existing INSERT-only guard does not protect legacy plaintext
// rows when an old client edits them after rollout. The real edit_message RPC also updates body.
const unguardedEdit = await db.query(
  "update messages set body='new plaintext from an old client',edited_at=now() where id=$1 returning body",
  [legacyId],
);
assert.equal(unguardedEdit.rows[0].body, "new plaintext from an old client");
await db.query("update messages set body='hello',edited_at=null where id=$1", [legacyId]);
// Even a signed ciphertext could include cleartext coordinates or a server-visible preview.
// Both insertions satisfy the old guard and the relevant production-shaped CHECKs.
const mixedLocationId = (await mixedGroupLocation(rolloutEpoch)).rows[0].id;
const mixedPreviewId = (await mixedGroupPreview(rolloutEpoch)).rows[0].id;
await db.query("delete from messages where id in ($1,$2)", [mixedLocationId, mixedPreviewId]);
// The INSERT-only guard also misses UPDATEs that *move* an old direct row into the group.
await plaintext(direct, "00000000-0000-0000-0000-000000000027");
const directLegacyId = (
  await db.query("select id from messages where sender_id=$1 and client_id=$2", [
    alice,
    "00000000-0000-0000-0000-000000000027",
  ])
).rows[0].id;
const unguardedMove = await db.query(
  "update messages set conversation_id=$2 where id=$1 returning conversation_id",
  [directLegacyId, group],
);
assert.equal(unguardedMove.rows[0].conversation_id, group);
await db.query("update messages set conversation_id=$2 where id=$1", [directLegacyId, direct]);

// Load the forward-only fix. The same raw UPDATE is now refused, even by the privileged SQL
// writer used by this fixture. No live Supabase database or test data is touched.
await loadMigration("20261130120000_message_security_write_guard.sql");
await fails(
  db.query(
    "insert into messages (conversation_id,sender_id,client_id,body) values ($1,$2,gen_random_uuid(),'new plaintext')",
    [group, alice],
  ),
  "group_encryption_required",
);
await fails(mixedGroupLocation(rolloutEpoch), "group_encryption_required", "EG013");
await fails(mixedGroupPreview(rolloutEpoch), "group_encryption_required", "EG013");
const postGuardSealed = await db.query(
  `insert into messages(
      conversation_id,sender_id,client_id,ciphertext,nonce,sender_key_id,
      is_encrypted,signature,group_epoch
   ) values($1,$2,$3,'new-cipher','new-nonce','new-key',true,'new-signature',$4) returning id`,
  [group, alice, "00000000-0000-0000-0000-000000000026", rolloutEpoch],
);
assert.equal(postGuardSealed.rows.length, 1);
await db.query(
  `insert into messages (conversation_id,sender_id,client_id,kind,body)
   values ($1,$2,gen_random_uuid(),'system','membership_changed')`,
  [group, bob],
);
await fails(
  db.query("update messages set body='new plaintext from an old client' where id=$1", [legacyId]),
  "group_encryption_required",
  "EG013",
);
await fails(
  db.query("update messages set conversation_id=$2 where id=$1", [directLegacyId, group]),
  "invalid_message",
  "EE008",
);
await fails(
  db.query(
    "update messages set is_encrypted=true,body=null,ciphertext='c',nonce='n',sender_key_id='k' where id=$1",
    [directLegacyId],
  ),
  "invalid_message",
);
await fails(
  db.query("update messages set latitude=42.0 where id=$1", [locationId]),
  "group_encryption_required",
);
await fails(
  db.query("update messages set reply_to_id=$2 where id=$1", [legacyId, quoteId]),
  "group_encryption_required",
);
await fails(
  db.query("update messages set link_preview=$2::jsonb where id=$1", [legacyId, '{"title":"leak"}']),
  "group_encryption_required",
);
await fails(
  db.query("update messages set kind='system',body='bypass' where id=$1", [legacyId]),
  "invalid_message",
);
await fails(
  db.query(
    `update messages set body=null,ciphertext='c',nonce='n',sender_key_id='k',
        is_encrypted=true,signature='s',group_epoch=$2 where id=$1`,
    [legacyId, epoch],
  ),
  "invalid_message",
);
assert.equal((await db.query("select body from messages where id=$1", [legacyId])).rows[0].body, "hello");

// Normal metadata changes and erasure remain possible: account deletion can scrub reply links
// without writing a new quote, and delete-for-everyone clears the content of the old row.
await db.query("update messages set updated_at=now() where id=$1", [legacyId]);
await db.query("update messages set reply_to_id=null,updated_at=now() where id=$1", [quoteId]);
assert.equal((await db.query("select reply_to_id from messages where id=$1", [quoteId])).rows[0].reply_to_id, null);
await db.query("update messages set body=null,deleted_at=now(),updated_at=now() where id=$1", [legacyId]);
assert.equal((await db.query("select body,deleted_at from messages where id=$1", [legacyId])).rows[0].body, null);
await fails(
  db.query("update messages set deleted_at=null,body='resurrected' where id=$1", [legacyId]),
  "invalid_message",
);
await db.query(
  "update messages set latitude=null,longitude=null,location_label=null,deleted_at=now() where id=$1",
  [locationId],
);
assert.equal((await db.query("select latitude,location_label from messages where id=$1", [locationId])).rows[0].latitude, null);

// Server-owned membership events remain possible, but cannot be changed into user messages.
const systemId = (
  await db.query("select id from messages where conversation_id=$1 and kind='system'", [group])
).rows[0].id;
await db.query("update messages set body='member_changed' where id=$1", [systemId]);
await fails(
  db.query("update messages set kind='text',body='bypass' where id=$1", [systemId]),
  "invalid_message",
);

// A previously unsigned ciphertext can be refreshed or deleted but not edited inside a group
// that now requires group signatures. It cannot acquire a seal retroactively under the old id.
await db.query("update messages set updated_at=now() where id=$1", [unsignedId]);
await fails(
  db.query("update messages set ciphertext='new-unsigned' where id=$1", [unsignedId]),
  "group_encryption_required",
);
await fails(
  db.query("update messages set signature='fake',group_epoch=$2 where id=$1", [unsignedId, rolloutEpoch]),
  "invalid_message",
);

// Signed edits preserve the row's identity, but a sealed row can never be downgraded, lose its
// group seal or keep ciphertext on a tombstone. This holds after a group rollout is turned off.
await db.query(
  `update messages set ciphertext='ciphertext-b',nonce='nonce-b',signature='signature-b',
      group_epoch=$2,edited_at=now() where id=$1`,
  [sent.rows[0].id, rolloutEpoch],
);
const editedSealed = (await db.query("select ciphertext from messages where id=$1", [sent.rows[0].id])).rows[0];
assert.equal(editedSealed.ciphertext, "ciphertext-b");
await fails(
  db.query("update messages set signature=null,group_epoch=null where id=$1", [sent.rows[0].id]),
  "invalid_message",
  "EE008",
);
await fails(
  db.query("update messages set reply_to_id=$2 where id=$1", [sent.rows[0].id, quoteId]),
  "invalid_message",
);
await db.query("select set_group_e2ee_enabled($1,false)", [group]);
await fails(
  db.query(
    `update messages set is_encrypted=false,ciphertext=null,nonce=null,sender_key_id=null,
        signature=null,group_epoch=null,body='downgraded' where id=$1`,
    [sent.rows[0].id],
  ),
  "invalid_message",
);
await db.query(
  `update messages set deleted_at=now(),edited_at=null,ciphertext=null,nonce=null,
      sender_key_id=null,updated_at=now() where id=$1`,
  [sent.rows[0].id],
);
const tombstone = (
  await db.query("select is_encrypted,ciphertext,deleted_at from messages where id=$1", [sent.rows[0].id])
).rows[0];
assert.equal(tombstone.is_encrypted, true);
assert.equal(tombstone.ciphertext, null);
assert.notEqual(tombstone.deleted_at, null);
await fails(
  db.query(
    "update messages set deleted_at=null,ciphertext='resurrected',nonce='n',sender_key_id='k' where id=$1",
    [sent.rows[0].id],
  ),
  "invalid_message",
);

// Still dual-mode before the protocol cutover: plain direct and disabled-group rows may be edited;
// however a direct ciphertext cannot become plaintext on UPDATE either.
await plaintext(direct, "00000000-0000-0000-0000-000000000020");
await plaintext(group, "00000000-0000-0000-0000-000000000021");
await db.query("update messages set body='updated before cutover' where client_id=$1", ["00000000-0000-0000-0000-000000000020"]);
await db.query("update messages set body='updated before cutover' where client_id=$1", ["00000000-0000-0000-0000-000000000021"]);
const directSealedId = (
  await db.query(
    `insert into messages(conversation_id,sender_id,client_id,ciphertext,nonce,sender_key_id,is_encrypted)
     values($1,$2,$3,'cipher','nonce','key',true) returning id`,
    [direct, alice, "00000000-0000-0000-0000-000000000022"],
  )
).rows[0].id;
await db.query("update messages set ciphertext='edited-direct-cipher' where id=$1", [directSealedId]);
await fails(
  db.query(
    "update messages set is_encrypted=false,ciphertext=null,nonce=null,sender_key_id=null,body='downgraded' where id=$1",
    [directSealedId],
  ),
  "invalid_message",
);
await fails(
  db.query("update messages set signature='fake',group_epoch=1 where id=$1", [directSealedId]),
  "invalid_message",
);
await db.query("update messages set body=null,deleted_at=now() where id=$1", [directLegacyId]);
await fails(
  db.query("update messages set body='restored',deleted_at=null where id=$1", [directLegacyId]),
  "invalid_message",
  "EE008",
);

// The existing shape constraint requires *plaintext coordinates* for every live location row,
// even one with ciphertext. Both encrypted RPCs send only the sealed envelope, so neither can
// persist a location until the constraint distinguishes plaintext from sealed messages.
const sendDirectLocation = (clientId) =>
  db.query("select * from send_encrypted_message($1,$2,$3,$4,$5,$6)", [
    direct, clientId, "cipher", "nonce", "key", "location",
  ]);
const directLocationId = "00000000-0000-0000-0000-000000000028";
await fails(sendDirectLocation(directLocationId), "messages_location_by_kind");

await db.query("select set_group_e2ee_enabled($1,true)", [group]);
const locationEpoch = (
  await db.query("select group_sender_key_version as e from conversations where id=$1", [group])
).rows[0].e;
const thirdMember = "88888888-8888-8888-8888-888888888888";
await as(alice);
await db.query("select publish_group_key_deliveries($1,$2,$3)", [
  group,
  locationEpoch,
  JSON.stringify([alice, bob, thirdMember].map((recipient_id) => ({
    recipient_id, ciphertext: "key-envelope", nonce: "nonce", sender_key_id: "sender-key",
  }))),
]);
const groupLocationId = "00000000-0000-0000-0000-000000000029";
await fails(sendGroup(groupLocationId, { kind: "location", epoch: locationEpoch }), "messages_location_by_kind");

// A privileged direct-chat writer could satisfy the old constraint only by leaking coordinates.
// An existing row of this shape must block the migration rather than being silently rewritten.
const leakedDirectLocation = (clientId) =>
  db.query(
    `insert into messages(conversation_id,sender_id,client_id,kind,is_encrypted,
                          ciphertext,nonce,sender_key_id,latitude,longitude,location_label)
     values($1,$2,$3,'location',true,'cipher','nonce','key',41.3,36.3,'Cleartext place')
     returning id`,
    [direct, alice, clientId],
  );
const leakedId = (await leakedDirectLocation("00000000-0000-0000-0000-000000000030")).rows[0].id;
const locationConstraint = async () => (
  await db.query(`select pg_get_constraintdef(oid) as definition from pg_constraint
                  where conrelid = 'messages'::regclass and conname = 'messages_location_by_kind'`)
).rows[0].definition;
const oldDefinition = await locationConstraint();
await fails(loadMigration("20261201120000_encrypted_location_shape.sql"), "messages_location_by_kind");
assert.equal(await locationConstraint(), oldDefinition, "failed migration must preserve the old constraint");
assert.equal((await db.query("select latitude from messages where id=$1", [leakedId])).rows[0].latitude, 41.3);
await db.query("delete from messages where id=$1", [leakedId]); // Isolated, disposable PGlite row only.

await loadMigration("20261201120000_encrypted_location_shape.sql");
const sealedDirectLocation = (await sendDirectLocation(directLocationId)).rows[0];
assert.equal(sealedDirectLocation.kind, "location");
assert.equal(sealedDirectLocation.is_encrypted, true);
assert.equal(sealedDirectLocation.body, null);
assert.equal(sealedDirectLocation.latitude, null);
assert.equal(sealedDirectLocation.longitude, null);
assert.equal(sealedDirectLocation.location_label, null);
const sealedGroupLocation = await sendGroup(groupLocationId, { kind: "location", epoch: locationEpoch });
assert.equal(sealedGroupLocation.rows[0].is_encrypted, true);
assert.equal(sealedGroupLocation.rows[0].latitude, null);
assert.equal(sealedGroupLocation.rows[0].longitude, null);
assert.equal(sealedGroupLocation.rows[0].location_label, null);
await fails(
  leakedDirectLocation("00000000-0000-0000-0000-000000000031"),
  "messages_location_by_kind",
);
// Direct and group UPDATEs are additionally guarded before the new constraint is evaluated.
await fails(
  db.query("update messages set latitude=41.3, longitude=36.3 where id=$1", [sealedDirectLocation.id]),
  "invalid_message",
  "EE008",
);
await fails(
  db.query("update messages set location_label='Public place' where id=$1", [sealedDirectLocation.id]),
  "invalid_message",
  "EE008",
);

// Legacy plaintext locations continue to require a valid coordinate pair, and deleted sealed
// locations are still content-free tombstones.
await db.query(
  `insert into messages(conversation_id,sender_id,client_id,kind,latitude,longitude,location_label)
   values($1,$2,$3,'location',41.3,36.3,'Public place')`,
  [direct, alice, "00000000-0000-0000-0000-000000000032"],
);
await fails(
  db.query(
    "insert into messages(conversation_id,sender_id,client_id,kind) values($1,$2,$3,'location')",
    [direct, alice, "00000000-0000-0000-0000-000000000033"],
  ),
  "messages_location_by_kind",
);
await db.query(
  "update messages set ciphertext=null,nonce=null,sender_key_id=null,deleted_at=now() where id=$1",
  [sealedGroupLocation.rows[0].id],
);
assert.equal(
  (await db.query("select ciphertext,latitude from messages where id=$1", [sealedGroupLocation.rows[0].id])).rows[0].ciphertext,
  null,
);

console.log("Group message acceptance isolated PostgreSQL tests passed");

// PGlite runs its engine in-process; closing it lets Node exit cleanly instead of the runtime
// tearing down mid-flight.
await db.close();
