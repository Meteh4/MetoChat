import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";
import assert from "node:assert/strict";

// Isolated PostgreSQL engine, with only the existing chat/session tables used by the real
// migrations. No fake SQL logic: all MLS directory and transport functions/triggers run as written.
const db = new PGlite();
await db.exec(`
create role anon;
create role authenticated;
create role service_role;
create schema auth;
create schema storage;
create table storage.objects(bucket_id text not null, name text not null);
alter table storage.objects enable row level security;
grant usage on schema storage to authenticated;
grant insert, select on storage.objects to authenticated;
create function storage.foldername(text) returns text[] language sql immutable as $$
    select (string_to_array($1,'/'))[1:3]
$$;
create function public.chat_media_conversation_id(text) returns uuid language sql immutable as $$
    select (string_to_array($1,'/'))[1]::uuid
$$;

create table public.profiles(id uuid primary key);
create table auth.sessions(id uuid primary key, user_id uuid not null);
create table public.device_sessions(
    user_id uuid not null, auth_session_id uuid not null, device_id text, revoked_at timestamptz
);
create table public.conversations(
    id uuid primary key, group_sender_key_version integer not null default 1,
    group_photo_path text, last_message_at timestamptz
);
create table public.conversation_participants(
    conversation_id uuid not null references public.conversations(id) on delete cascade,
    user_id uuid not null references public.profiles(id) on delete cascade,
    joined_at timestamptz not null default now(),
    primary key(conversation_id,user_id)
);
create table public.messages(
    id uuid primary key, conversation_id uuid not null references public.conversations(id),
    kind text not null, body text, ciphertext text, nonce text, sender_key_id text,
    signature text, group_epoch integer, is_encrypted boolean not null default false,
    reply_to_id uuid, deleted_at timestamptz, latitude double precision, longitude double precision,
    location_label text, link_preview jsonb
);
create table public.message_attachments(
    message_id uuid not null references public.messages(id), storage_path text not null
);
create function auth.uid() returns uuid language sql stable as $$
    select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid
$$;
create function public.is_conversation_participant(uuid) returns boolean language sql stable security definer as $$
    select exists (select 1 from public.conversation_participants cp
        where cp.conversation_id=$1 and cp.user_id=auth.uid())
$$;
create policy "Participants can upload chat media into their own folder"
    on storage.objects for insert to authenticated
    with check (bucket_id='chat-media' and
        (storage.foldername(name))[2]=(select auth.uid())::text and
        array_length(storage.foldername(name),1)=3 and
        public.is_conversation_participant(public.chat_media_conversation_id(name)));
create function public.require_auth_session() returns uuid language plpgsql stable as $$
declare session_id uuid := nullif(current_setting('request.jwt.claim.session_id', true), '')::uuid;
begin
    if not exists (select 1 from auth.sessions s where s.id = session_id and s.user_id = auth.uid()) then
        raise exception 'device_session_ended' using errcode = 'MC028';
    end if;
    return session_id;
end;
$$;
create function public.broadcast_signal(text, text, jsonb) returns void language plpgsql as $$ begin end; $$;
create function public.signal_conversation_participants(uuid) returns void language plpgsql as $$ begin end; $$;
`);
for (const name of [
  "20261202120000_mls_device_key_packages.sql",
  "20261203120000_mls_application_transport.sql",
]) {
  await db.exec(await readFile(new URL(`../../supabase/migrations/${name}`, import.meta.url), "utf8"));
}

const group = "11111111-1111-1111-1111-111111111111";
const direct = "22222222-2222-2222-2222-222222222222";
const alice = "33333333-3333-3333-3333-333333333333";
const bob = "44444444-4444-4444-4444-444444444444";
const outsider = "55555555-5555-5555-5555-555555555555";
const aliceSession = "66666666-6666-6666-6666-666666666666";
const bobSession = "77777777-7777-7777-7777-777777777777";
const outsiderSession = "88888888-8888-8888-8888-888888888888";
const bobSecondSession = "99999999-9999-9999-9999-999999999999";
const aliceDevice = "alice-phone-01";
const bobDevice = "bob-phone-01";
const bobSecondDevice = "bob-tablet-02";
const groupId = Buffer.alloc(32, 4).toString("base64");
const wire = (value) => Buffer.alloc(64, value).toString("base64");
const key = (value) => Buffer.alloc(32, value).toString("base64");
const firstId = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
const secondId = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
const thirdId = "cccccccc-cccc-cccc-cccc-cccccccccccc";
const eventId = "dddddddd-dddd-dddd-dddd-dddddddddddd";
const directClientId = "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee";
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub', $1, false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id', $1, false)", [session]);
};
const fails = (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});
const rosterOf = async (conversation = group) =>
  (await db.query("select current_mls_wire_roster($1) as roster", [conversation])).rows[0].roster;
const send = ({
  userDevice = aliceDevice, conversation = group, clientId = firstId, gid = groupId,
  epoch = 1, revision = 5, roster = currentRoster, bytes = wire(11), version = 1,
} = {}) => db.query(
  `select m.* from send_mls_application_message(
      $1,$2,$3,$4,$5,$6,$7::jsonb,$8,$9::smallint
  ) m`,
  [userDevice, conversation, clientId, gid, epoch, revision, JSON.stringify(roster), bytes, version],
);

await db.query("insert into profiles(id) values ($1),($2),($3)", [alice, bob, outsider]);
await db.query("insert into auth.sessions(id,user_id) values ($1,$2),($3,$4),($5,$6)",
  [aliceSession, alice, bobSession, bob, outsiderSession, outsider]);
await db.query(
  `insert into device_sessions(user_id,auth_session_id,device_id)
   values ($1,$2,$3),($4,$5,$6),($7,$8,$9)`,
  [alice, aliceSession, aliceDevice, bob, bobSession, bobDevice, outsider, outsiderSession, "outsider-01"],
);
await db.query("insert into conversations(id,group_sender_key_version,group_photo_path) values($1,5,'old-photo'),($2,1,null)", [group, direct]);
await db.query(
  `insert into conversation_participants(conversation_id,user_id)
   values ($1,$3),($1,$4),($2,$3),($2,$4)`,
  [group, direct, alice, bob],
);
await as(alice, aliceSession);
await db.query("select register_mls_device($1,$2)", [aliceDevice, key(1)]);
await as(bob, bobSession);
await db.query("select register_mls_device($1,$2)", [bobDevice, key(2)]);
await as(alice, aliceSession);
// A row created before activation may be erased, never edited with new user content afterward.
await db.query("insert into messages(id,conversation_id,kind,body) values($1,$2,'text','old')", [thirdId, group]);
await db.query("insert into messages(id,conversation_id,kind,body) values($1,$2,'system','member_added')", [eventId, group]);
let currentRoster = await rosterOf();
assert.equal(currentRoster.length, 2);
assert.deepEqual(currentRoster.map((entry) => entry.device_id), [aliceDevice, bobDevice]);

await fails(send(), "ML014");
assert.equal((await db.query("select count(*)::int as n from mls_application_messages")).rows[0].n, 0);
await fails(db.query(
  `insert into mls_conversation_sessions(conversation_id,group_id,epoch,membership_revision,roster,enabled)
   values($1,$2,1,4,$3::jsonb,true)`,
  [group, groupId, JSON.stringify(currentRoster)],
), "ML015");
await fails(db.query(
  `insert into mls_conversation_sessions(conversation_id,group_id,epoch,membership_revision,roster,enabled)
   values($1,$2,1,5,$3::jsonb,true)`,
  [group, groupId, JSON.stringify(currentRoster.slice(0, 1))],
), "ML017");
await db.query(
  `insert into mls_conversation_sessions(conversation_id,group_id,epoch,membership_revision,roster,enabled)
   values($1,$2,1,5,$3::jsonb,true)`,
  [group, groupId, JSON.stringify(currentRoster)],
);
assert.equal((await db.query("select * from get_mls_conversation_state($1)", [group])).rows[0].enabled, true);
await db.exec("set role authenticated");
await fails(db.query(
  "insert into storage.objects(bucket_id,name) values('chat-media',$1)",
  [`${group}/${alice}/${firstId}/raw-photo.jpg`],
), "42501");
await db.query(
  "insert into storage.objects(bucket_id,name) values('chat-media',$1)",
  [`${direct}/${alice}/${firstId}/pre-cutover-photo.jpg`],
);
await db.exec("reset role");
await db.exec("set role service_role");
assert.equal((await db.query("select is_mls_conversation_enabled($1) as enabled", [group])).rows[0].enabled, true);
assert.equal((await db.query("select is_mls_conversation_enabled($1) as enabled", [direct])).rows[0].enabled, false);
await db.exec("reset role");
await fails(db.query("update conversations set group_photo_path='unencrypted-photo' where id=$1", [group]), "ML012");
await db.query("update conversations set group_photo_path=null where id=$1", [group]);

// A cut-over conversation refuses plaintext, the former stateless-encrypted message RPC, AND
// old plaintext system events. Membership changes need a native MLS Commit instead.
await fails(db.query(
  "insert into messages(id,conversation_id,kind,body) values($1,$2,'text','plaintext')",
  [firstId, group],
), "ML012");
await fails(db.query(
  "insert into messages(id,conversation_id,kind,ciphertext,nonce,sender_key_id) values($1,$2,'text','old','nonce','key')",
  [firstId, group],
), "ML012");
await fails(db.query("update messages set body='edited' where id=$1", [thirdId]), "ML012");
await fails(db.query("update messages set link_preview='{}'::jsonb where id=$1", [thirdId]), "ML012");
await fails(db.query("update messages set reply_to_id=$2 where id=$1", [thirdId, firstId]), "ML012");
await db.query("update messages set deleted_at=deleted_at where id=$1", [thirdId]);
await db.query("update messages set body=null,deleted_at=now() where id=$1", [thirdId]);
await fails(db.query(
  "insert into messages(id,conversation_id,kind,body) values($1,$2,'system','member_added')",
  [firstId, group],
), "ML012");
await db.query("insert into messages(id,conversation_id,kind,body) values($1,$2,'text','legacy')", [secondId, direct]);
await fails(db.query("insert into message_attachments(message_id,storage_path) values($1,'old-file')", [thirdId]), "ML012");
await db.query("insert into message_attachments(message_id,storage_path) values($1,'direct-file')", [secondId]);
await db.query("delete from message_attachments where message_id=$1", [secondId]);
await db.query("update messages set body=null,deleted_at=now() where id=$1", [secondId]);

await fails(send({ bytes: "not-base64" }), "ML013");
await fails(send({ version: 2 }), "ML013");
await fails(send({ gid: "malformed" }), "ML013");
await fails(send({ userDevice: bobDevice }), "ML002");
await fails(send({ epoch: 2 }), "ML015");
await fails(send({ revision: 4 }), "ML015");
await fails(send({ gid: key(9) }), "ML015");
await fails(send({ roster: currentRoster.slice(0, 1) }), "ML017");
const first = (await send()).rows[0];
assert.equal(first.wire, wire(11));
assert.equal(first.sender_device_id, aliceDevice);
assert.equal(first.membership_revision, 5);
assert.deepEqual(first.roster, currentRoster);
assert.equal((await send()).rows[0].id, first.id);
assert.equal((await db.query(
  "select * from confirm_mls_application_message($1,$2)", [group, firstId],
)).rows[0].wire, wire(11));
assert.equal((await db.query(
  "select * from confirm_mls_application_message($1,$2)", [group, secondId],
)).rows.length, 0);
await fails(send({ bytes: wire(12) }), "ML016");
await fails(send({ conversation: direct }), "ML014");
assert.equal((await db.query("select count(*)::int as n from mls_application_messages")).rows[0].n, 1);
assert.equal((await db.query("select * from get_mls_application_messages($1,null,null,1)", [group])).rows.length, 1);
await as(bob, bobSession);
assert.equal((await db.query("select * from get_mls_application_messages($1)", [group])).rows.length, 1);
assert.equal((await db.query("select * from confirm_mls_application_message($1,$2)", [group, firstId])).rows.length, 0);

await as(outsider, outsiderSession);
await fails(db.query("select * from get_mls_application_messages($1)", [group]), "ML006");
await fails(db.query("select * from get_mls_conversation_state($1)", [group]), "ML006");
await fails(db.query("select * from confirm_mls_application_message($1,$2)", [group, firstId]), "ML006");
await fails(send({ userDevice: "outsider-01", clientId: thirdId }), "ML002");
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)", [group, outsider]);
assert.equal((await db.query("select * from get_mls_application_messages($1)", [group])).rows.length, 0);
await db.query("delete from conversation_participants where conversation_id=$1 and user_id=$2", [group, outsider]);
await as(alice, aliceSession);
await db.exec("set role authenticated");
await fails(db.query("select * from mls_application_messages"), "42501");
await fails(db.query("update mls_conversation_sessions set enabled=false"), "42501");
await fails(db.query("select is_mls_conversation_enabled($1)", [group]), "42501");
assert.equal((await db.query("select * from get_mls_conversation_state($1)", [group])).rows[0].enabled, true);
assert.equal((await send()).rows[0].id, first.id);
assert.equal((await db.query(
  "select * from confirm_mls_application_message($1,$2)", [group, firstId],
)).rows[0].id, first.id);
await db.exec("reset role");

await as(alice, aliceSession);
await fails(db.query("update mls_conversation_sessions set enabled=false where conversation_id=$1", [group]), "ML018");
await fails(db.query("update mls_conversation_sessions set roster='[]'::jsonb where conversation_id=$1", [group]), "ML018");
await fails(db.query("update mls_conversation_sessions set epoch=0 where conversation_id=$1", [group]), "ML018");

// A brand-new authenticated device is visible even BEFORE it has a mirror/MLS key. Sending stops
// and a retry of the previously committed ciphertext remains exactly idempotent.
await db.query("insert into auth.sessions(id,user_id) values ($1,$2)", [bobSecondSession, bob]);
await fails(send({ clientId: secondId }), "ML017");
assert.equal((await send()).rows[0].id, first.id);
await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values ($1,$2,$3)",
  [bob, bobSecondSession, bobSecondDevice]);
await fails(send({ clientId: secondId }), "ML017");
await as(bob, bobSecondSession);
assert.equal((await db.query("select register_mls_device($1,$2) as revision", [bobSecondDevice, key(3)])).rows[0].revision, 3);
await as(alice, aliceSession);
await fails(send({ clientId: secondId }), "ML017");

// Only after a separate, authenticated MLS Commit can a privileged process advance the epoch
// and bind the new roster. The transport does not fabricate or accept that Commit itself.
currentRoster = await rosterOf();
await db.query("update mls_conversation_sessions set epoch=2,roster=$2::jsonb where conversation_id=$1",
  [group, JSON.stringify(currentRoster)]);
await fails(send({ clientId: secondId, epoch: 1, roster: currentRoster }), "ML015");
const second = (await send({ clientId: secondId, epoch: 2, roster: currentRoster })).rows[0];
assert.equal(second.epoch, 2);
assert.notEqual(first.id, second.id);
assert.equal((await send({ clientId: firstId, epoch: 1, roster: first.roster })).rows[0].id, first.id);
assert.equal((await db.query(
  "select * from confirm_mls_application_message($1,$2)", [group, firstId],
)).rows[0].id, first.id);

await db.query("update conversations set group_sender_key_version=6 where id=$1", [group]);
await fails(send({ clientId: thirdId, epoch: 2, roster: currentRoster }), "ML015");
await db.query("update mls_conversation_sessions set epoch=3,membership_revision=6 where conversation_id=$1", [group]);
const third = (await send({ clientId: thirdId, epoch: 3, revision: 6, roster: currentRoster })).rows[0];
assert.equal(third.epoch, 3);
assert.equal((await db.query("select count(*)::int as n from mls_application_messages")).rows[0].n, 3);

// Direct chats also use a multi-device MLS group, not the old per-account direct-message scheme.
const directRoster = await rosterOf(direct);
const directGroupId = key(8);
await db.query(
  `insert into mls_conversation_sessions(conversation_id,group_id,epoch,membership_revision,roster,enabled)
   values($1,$2,1,1,$3::jsonb,true)`,
  [direct, directGroupId, JSON.stringify(directRoster)],
);
const directMessage = (await send({
  conversation: direct, clientId: directClientId, gid: directGroupId,
  epoch: 1, revision: 1, roster: directRoster, bytes: wire(22),
})).rows[0];
assert.equal(directMessage.conversation_id, direct);
assert.deepEqual(directMessage.roster, directRoster);
await fails(db.query(
  "insert into messages(id,conversation_id,kind,body) values($1,$2,'text','no fallback')",
  [directClientId, direct],
), "ML012");

await db.close();
console.log("MLS application transport isolation, roster, retry and downgrade tests passed");
