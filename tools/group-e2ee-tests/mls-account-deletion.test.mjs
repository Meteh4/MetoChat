import assert from "node:assert/strict";
import test from "node:test";
import { readFile } from "node:fs/promises";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Isolated PGlite: real MLS migrations/triggers and the real delete_account RPC body, with
// minimal tables for the unrelated social/Storage features. No real account, mail or media.
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const carol = "33333333-3333-3333-3333-333333333333";
const group = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
const second = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
const commit = "cccccccc-cccc-cccc-cccc-cccccccccccc";
const sessions = new Map([
  [alice, "aaaaaaaa-1111-1111-1111-111111111111"],
  [bob, "bbbbbbbb-2222-2222-2222-222222222222"],
  [carol, "cccccccc-3333-3333-3333-333333333333"],
]);
const devices = new Map([
  [alice, "alice-phone-01"], [bob, "bob-phone-01"], [carol, "carol-phone-01"],
]);
const email = user => `${user === alice ? "alice" : user === bob ? "bob" : "carol"}@example.test`;
const code = "123456";
const hash = value => Buffer.from(value).toString("hex");
const wire = n => Buffer.alloc(64, n).toString("base64");
const groupId = n => Buffer.alloc(32, n).toString("base64");
const key = n => Buffer.alloc(32, n).toString("base64");
const expiry = new Date(Date.now() + 86_400_000).toISOString();

async function initialize() {
  const db = await createMlsDb({ withGroupRoles: true, withSelfLeave: true,
    withImmediateLeave: true, withRejoinExitBoundary: true });
  await db.exec(`
create schema extensions;
-- The fixture checks OTP equality/freshness, not GoTrue's SHA-224 implementation.
create function extensions.digest(value bytea, algorithm text) returns bytea
    language sql immutable as $$ select value $$;
create type auth.one_time_token_type as enum ('reauthentication_token');
create table auth.users(
    id uuid primary key, email text not null, reauthentication_token text,
    reauthentication_sent_at timestamptz
);
create table auth.one_time_tokens(
    user_id uuid not null references auth.users(id) on delete cascade,
    token_type auth.one_time_token_type not null, token_hash text not null,
    created_at timestamptz not null default now()
);
alter table public.profiles add column username text;
alter table public.profiles add column display_name text;
alter table public.profiles add constraint profiles_id_fkey
    foreign key(id) references auth.users(id) on delete cascade;
alter table auth.sessions add constraint sessions_user_id_fkey
    foreign key(user_id) references auth.users(id) on delete cascade;
alter table public.device_sessions add constraint device_sessions_user_id_fkey
    foreign key(user_id) references public.profiles(id) on delete cascade;
alter table storage.objects add column owner uuid;
alter table storage.objects add column owner_id text;
alter table public.messages add column updated_at timestamptz not null default now();
alter table public.message_attachments add column thumbnail_path text;
alter table public.friendships add column responded_at timestamptz;
create table public.message_tombstones(
    message_id uuid primary key, conversation_id uuid not null
        references public.conversations(id) on delete cascade, deleted_at timestamptz not null
);
create table public.message_reactions(message_id uuid, user_id uuid);
create table public.message_poll_votes(message_id uuid, user_id uuid);
create table public.message_stars(message_id uuid, user_id uuid);
create table public.sticker_pack_items(user_id uuid);
create table public.sticker_packs(user_id uuid);
create table public.user_reports(reporter_id uuid, reported_id uuid);
create table public.notification_preferences(user_id uuid);
create table public.dsar_export_jobs(user_id uuid);
create function public.is_system_event_for_user(text,text,uuid,text,text)
returns boolean language sql immutable as $$ select false $$;
`);
  const old = await readFile(new URL("../../supabase/migrations/20261031120000_dsar_data_export.sql", import.meta.url), "utf8");
  const start = old.indexOf("create or replace function public.delete_account(\n");
  const end = old.indexOf("comment on function public.delete_account(text, text)", start);
  assert.ok(start > 0 && end > start, "Load the original deletion orchestrator, not a test copy");
  await db.exec(old.slice(start, end));
  return db;
}

async function migrate(db) {
  await db.exec(await readFile(new URL(
    "../../supabase/migrations/20270114120000_account_deletion_mls_group_exit.sql", import.meta.url,
  ), "utf8"));
}

async function as(db, user) {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [sessions.get(user)]);
}

async function makeUser(db, user, n) {
  const address = email(user);
  await db.query(`insert into auth.users(id,email,reauthentication_token,reauthentication_sent_at)
    values($1,$2,$3,now())`, [user, address, hash(address + code)]);
  await db.query("insert into profiles(id,username,display_name) values($1,$2,$3)",
    [user, `user${n}`, `User ${n}`]);
  await db.query("insert into auth.sessions(id,user_id) values($1,$2)", [sessions.get(user), user]);
  await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3)",
    [user, sessions.get(user), devices.get(user)]);
  await as(db, user);
  await db.query("select register_mls_device($1,$2)", [devices.get(user), key(n)]);
}

async function bootstrap(db, id, members, n) {
  const bootstrapId = `${String(n).repeat(8)}-aaaa-bbbb-cccc-${String(n).repeat(12)}`;
  await as(db, alice);
  await db.query("insert into conversations(id,kind,mls_from_creation) values($1,'group',true)", [id]);
  for (const user of members) {
    await db.query("insert into conversation_participants(conversation_id,user_id,role) values($1,$2,$3)",
      [id, user, user === alice ? "admin" : "member"]);
  }
  const roster = (await db.query("select current_mls_wire_roster($1) as members", [id])).rows[0].members;
  const rev = (await db.query("select group_sender_key_version as rev from conversations where id=$1", [id])).rows[0].rev;
  for (const user of members.filter(user => user !== alice)) {
    await as(db, user);
    await db.query("select publish_mls_key_packages($1,$2::jsonb)", [devices.get(user),
      JSON.stringify([{ package_ref: key(n * 10 + members.indexOf(user)),
        key_package: wire(n * 10 + members.indexOf(user)), expires_at: expiry }])]);
  }
  await as(db, alice);
  const recipients = [];
  for (const user of members.filter(user => user !== alice)) {
    const member = roster.find(row => row.user_id === user);
    const claimed = (await db.query("select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
      [devices.get(alice), id, bootstrapId, user, devices.get(user),
        member.revision, member.signature_key])).rows[0];
    recipients.push({ user_id: user, device_id: devices.get(user), package_ref: claimed.package_ref });
  }
  await db.query("select * from publish_mls_initial_welcome($1,$2,$3,$4,$5,$6::jsonb,$7::jsonb,$8,1::smallint)",
    [devices.get(alice), id, bootstrapId, groupId(n), rev, JSON.stringify(roster),
      JSON.stringify(recipients), wire(n)]);
  for (const user of members.filter(user => user !== alice)) {
    await as(db, user);
    await db.query("select ack_mls_initial_welcome($1,$2,$3)", [id, bootstrapId, devices.get(user)]);
  }
  await as(db, alice);
  await db.query("select activate_mls_initial_conversation($1,$2,$3)",
    [devices.get(alice), id, bootstrapId]);
  return { roster, rev };
}

async function fails(promise, code) {
  await assert.rejects(promise, error => {
    assert.equal(error.code, code, error.message);
    return true;
  });
}

async function number(db, table, field, value) {
  // Only fixed names in this test; no external SQL input.
  const result = await db.query(`select count(*)::integer as total from ${table} where ${field}=$1`, [value]);
  return result.rows[0].total;
}

test("OTP-gated MLS account erasure freezes surviving groups until their native Remove Commit", async () => {
  const db = await initialize();
  try {
    for (const [n, user] of [alice, bob, carol].entries()) await makeUser(db, user, n + 1);
    const first = await bootstrap(db, group, [alice, bob], 5);
    await bootstrap(db, second, [alice, carol], 6);
    await as(db, alice);
    await db.query("insert into storage.objects(bucket_id,name,owner) values ('avatars',$1,$2)",
      [`${alice}/avatar.png`, alice]);
    await db.query("select * from send_mls_application_message($1,$2,$3,$4,1::bigint,$5,$6::jsonb,$7,1::smallint)",
      [devices.get(alice), group, "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee",
        groupId(5), first.rev, JSON.stringify(first.roster), wire(8)]);
    await fails(db.query("select delete_account($1,$2)", [email(alice), code]), "ML039");
    assert.equal(await number(db, "auth.users", "id", alice), 1, "The failing RPC rolls everything back");
    assert.equal(await number(db, "storage.objects", "owner", alice), 1);

    await migrate(db);
    const grants = (await db.query(`select
      has_function_privilege('authenticated','public.leave_mls_group_for_account_deletion(uuid)','EXECUTE') as helper,
      has_function_privilege('authenticated','public.delete_account(text,text)','EXECUTE') as rpc,
      has_table_privilege('authenticated','public.mls_group_immediate_leaves','INSERT') as marker`)).rows[0];
    assert.deepEqual(grants, { helper: false, rpc: true, marker: false });
    await fails(db.query("select delete_account($1,$2)", [email(alice), "000000"]), "MC023");
    await fails(db.query("select delete_account($1,$2)", [email(bob), code]), "MC022");
    assert.equal(await number(db, "conversation_participants", "user_id", alice), 2);
    await db.query("select delete_account($1,$2)", [email(alice), code]);
    assert.equal(await number(db, "auth.users", "id", alice), 0);
    assert.equal(await number(db, "profiles", "id", alice), 0);
    assert.equal(await number(db, "storage.objects", "owner", alice), 0);
    assert.equal(await number(db, "mls_application_messages", "sender_id", alice), 0);
    assert.equal(await number(db, "conversation_participants", "user_id", alice), 0);
    assert.equal(await number(db, "mls_group_immediate_leaves", "member_id", alice), 2);
    assert.equal(await number(db, "mls_group_leave_requests", "requester_id", alice), 2,
      "The pending departures must outlive the deleted profile, or the send freeze disappears");
    await as(db, bob);
    const state = (await db.query("select * from get_mls_conversation_state($1)", [group])).rows[0];
    assert.equal(state.epoch, 1, "The relay must not forge a Commit");
    assert.equal(state.transition_pending, true);
    const postExitRoster = (await db.query("select current_mls_wire_roster($1) as members",
      [group])).rows[0].members;
    await fails(db.query(`update mls_conversation_sessions set epoch=2,
      membership_revision=$2, roster=$3::jsonb where conversation_id=$1`,
      [group, first.rev + 1, JSON.stringify(postExitRoster)]), "ML036");
    assert.deepEqual((await db.query("select mls_group_pending_departures($1,$2) as ids",
      [devices.get(bob), group])).rows[0].ids, [alice]);
    await fails(db.query("select * from send_mls_application_message($1,$2,$3,$4,1::bigint,$5,$6::jsonb,$7,1::smallint)",
      [devices.get(bob), group, "ffffffff-ffff-ffff-ffff-ffffffffffff", groupId(5),
        first.rev + 1, JSON.stringify(first.roster), wire(9)]), "ML015");
    // Even a privileged direct table insert cannot publish on the stale membership revision.
    await fails(db.query(`insert into mls_application_messages(
      id,conversation_id,sender_id,sender_device_id,client_id,group_id,epoch,
      membership_revision,wire_version,wire,roster)
      values($1,$2,$3,$4,$5,$6,1,$7,1,$8,$9::jsonb)`,
      ["ffffffff-ffff-ffff-ffff-ffffffffffff", group, bob, devices.get(bob),
        "dddddddd-dddd-dddd-dddd-dddddddddddd", groupId(5), first.rev + 1,
        wire(9), JSON.stringify(first.roster)]), "ML015");
    await fails(db.query("delete from conversation_participants where conversation_id=$1 and user_id=$2",
      [group, bob]), "ML039");
    const current = postExitRoster;
    await db.query("select reserve_mls_group_departure_commit($1,$2,$3,1::bigint,$4,$5::jsonb)",
      [devices.get(bob), group, commit, first.rev, JSON.stringify(current)]);
    await db.query("select * from publish_mls_epoch_commit($1,$2,$3,1::bigint,$4,$5,$6::jsonb,$7,'[]'::jsonb,null,1::smallint)",
      [devices.get(bob), group, commit, groupId(5), first.rev + 1,
        JSON.stringify(current), wire(10)]);
    await db.query("select ack_mls_epoch_commit($1,$2,$3)", [group, commit, devices.get(bob)]);
    await db.query("select activate_mls_epoch_commit($1,$2,$3)", [devices.get(bob), group, commit]);
    assert.equal(await number(db, "mls_group_leave_requests", "requester_id", alice), 1,
      "Activated groups purge only their completed orphaned departure");
    assert.equal((await db.query("select * from get_mls_conversation_state($1)", [group])).rows[0].transition_pending,
      false);
    assert.equal(await number(db, "conversation_participants", "user_id", bob), 1);
  } finally {
    await db.close();
  }
});

test("deleting the last live group member also removes abandoned and unfinished groups", async () => {
  const db = await initialize();
  try {
    await makeUser(db, alice, 1);
    await makeUser(db, bob, 2);
    await bootstrap(db, group, [alice, bob], 5);
    await as(db, bob);
    assert.equal((await db.query("select request_mls_group_leave($1,$2) as result",
      [devices.get(bob), group])).rows[0].result, "left");
    await as(db, alice);
    await db.query("insert into conversations(id,kind,mls_from_creation) values($1,'group',true)", [second]);
    await db.query("insert into conversation_participants(conversation_id,user_id,role) values($1,$2,'admin'),($1,$3,'member')",
      [second, alice, bob]);
    await migrate(db);
    await db.query("select delete_account($1,$2)", [email(alice), code]);
    assert.equal(await number(db, "auth.users", "id", alice), 0);
    assert.equal(await number(db, "auth.users", "id", bob), 1);
    assert.equal(await number(db, "conversations", "id", group), 0);
    assert.equal(await number(db, "conversations", "id", second), 0);
    assert.equal(await number(db, "mls_group_immediate_leaves", "member_id", bob), 0);
    assert.equal(await number(db, "mls_group_leave_requests", "requester_id", bob), 0);
  } finally {
    await db.close();
  }
});

test("an in-flight MLS membership intent cannot be silently overwritten by deletion", async () => {
  const db = await initialize();
  try {
    await makeUser(db, alice, 1);
    await makeUser(db, bob, 2);
    const old = await bootstrap(db, group, [alice, bob], 5);
    await migrate(db);
    await as(db, alice);
    await db.query(`insert into mls_group_removal_intents(
      conversation_id,from_epoch,commit_id,author_id,author_device_id,target_id,
      from_revision,to_revision,from_roster,to_roster)
      values($1,1,$2,$3,$4,$5,$6,$7,$8::jsonb,$9::jsonb)`,
    [group, commit, alice, devices.get(alice), bob, old.rev, old.rev + 1,
      JSON.stringify(old.roster), JSON.stringify(old.roster.filter(row => row.user_id === alice))]);
    await fails(db.query("select delete_account($1,$2)", [email(alice), code]), "ML015");
    assert.equal(await number(db, "auth.users", "id", alice), 1);
    assert.equal(await number(db, "conversation_participants", "user_id", alice), 1);
    assert.equal(await number(db, "mls_group_immediate_leaves", "member_id", alice), 0,
      "The failed deletion must not record a ghost exit without revoking membership");
    await fails(db.query("insert into mls_group_leave_requests(conversation_id,requester_id) values($1,$2)",
      [group, carol]), "ML006"); // No profile: the replacement for the dropped FK.
    await fails(db.query("delete from profiles where id=$1", [alice]), "ML039");
    assert.equal(await number(db, "auth.users", "id", alice), 1);
  } finally {
    await db.close();
  }
});
