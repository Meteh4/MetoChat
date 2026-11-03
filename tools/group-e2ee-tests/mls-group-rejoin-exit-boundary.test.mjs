import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Execute the REAL ordered SQL and placeholder transport bytes. These are NOT OpenMLS proofs.
const db = await createMlsDb({ withGroupRoles: true, withSelfLeave: true, withImmediateLeave: true });
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const outsider = "33333333-3333-3333-3333-333333333333";
const group = "eeeeeeee-1111-1111-1111-111111111111";
const second = "eeeeeeee-2222-2222-2222-222222222222";
const remove = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
const add = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
const sessions = [
  "aaaaaaaa-1111-1111-1111-111111111111",
  "bbbbbbbb-2222-2222-2222-222222222222",
  "cccccccc-3333-3333-3333-333333333333",
];
const devices = ["alice-phone-01", "bob-phone-01", "other-phone-01"];
const key = n => Buffer.alloc(32, n).toString("base64");
const wire = n => Buffer.alloc(64, n).toString("base64");
const groupId = key(51);
const as = async (user, index) => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [sessions[index]]);
};
const fails = (promise, code) => assert.rejects(promise, error => {
  assert.equal(error.code, code, error.message);
  return true;
});
const proof = (device, id, commit, ref) => db.query(
  "select * from get_mls_group_rejoin_exit_boundary($1,$2,$3,$4)",
  [device, id, commit, ref]);

try {
  for (const [index, user] of [alice, bob, outsider].entries()) {
    await db.query("insert into profiles(id) values($1)", [user]);
    await db.query("insert into auth.sessions(id,user_id) values($1,$2)", [sessions[index], user]);
    await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3)",
      [user, sessions[index], devices[index]]);
    await as(user, index);
    await db.query("select register_mls_device($1,$2)", [devices[index], key(index + 1)]);
  }
  await as(alice, 0);
  await db.query("insert into conversations(id,kind,mls_from_creation) values($1,'group',true)", [group]);
  for (const user of [alice, bob]) {
    await db.query("insert into conversation_participants(conversation_id,user_id,role) values($1,$2,$3)",
      [group, user, user === alice ? "admin" : "member"]);
  }
  const initial = (await db.query("select current_mls_wire_roster($1) as roster", [group])).rows[0].roster;
  const revision = (await db.query("select group_sender_key_version from conversations where id=$1", [group])).rows[0].group_sender_key_version;
  const bootstrap = "dddddddd-dddd-dddd-dddd-dddddddddddd";
  await as(bob, 1);
  await db.query("select publish_mls_key_packages($1,$2::jsonb)", [devices[1], JSON.stringify([
    { package_ref: key(31), key_package: wire(31),
      expires_at: new Date(Date.now() + 86400_000).toISOString() },
  ])]);
  await as(alice, 0);
  const recipient = initial.find(member => member.user_id === bob);
  const first = (await db.query(
    "select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
    [devices[0], group, bootstrap, bob, devices[1], recipient.revision, recipient.signature_key])).rows[0];
  await db.query("select * from publish_mls_initial_welcome($1,$2,$3,$4,$5,$6::jsonb,$7::jsonb,$8,1::smallint)",
    [devices[0], group, bootstrap, groupId, revision, JSON.stringify(initial),
      JSON.stringify([{ user_id: bob, device_id: devices[1], package_ref: first.package_ref }]), wire(1)]);
  await as(bob, 1);
  await db.query("select ack_mls_initial_welcome($1,$2,$3)", [group, bootstrap, devices[1]]);
  await as(alice, 0);
  await db.query("select activate_mls_initial_conversation($1,$2,$3)", [devices[0], group, bootstrap]);
  await as(bob, 1);
  assert.equal((await db.query("select request_mls_group_leave($1,$2) as result", [devices[1], group])).rows[0].result,
    "left");

  // Simulate upgrading a DB that already holds a completed server exit. The live consent row
  // is cleared when Bob is later re-invited, but its independently protected boundary survives.
  await db.exec(await readFile(new URL(
    "../../supabase/migrations/20270111120000_mls_group_rejoin_exit_boundary.sql", import.meta.url), "utf8"));
  const grants = (await db.query(`select
    has_table_privilege('authenticated','public.mls_group_exit_history','SELECT') as table_read,
    has_table_privilege('authenticated','public.mls_group_exit_history','INSERT') as table_write,
    has_function_privilege('anon','public.get_mls_group_rejoin_exit_boundary(text,uuid,uuid,text)','EXECUTE') as anon_proof,
    has_function_privilege('authenticated','public.get_mls_group_rejoin_exit_boundary(text,uuid,uuid,text)','EXECUTE') as member_proof`)).rows[0];
  assert.deepEqual(grants, { table_read: false, table_write: false, anon_proof: false, member_proof: true });
  assert.equal((await db.query("select count(*)::integer as n from mls_group_exit_history where member_id=$1", [bob])).rows[0].n,
    1, "existing exits are backfilled before rejoin clears the live consent");
  await fails(proof(devices[1], group, add, key(32)), "ML006",
    "a former member cannot ask for a Welcome or its exit boundary");

  await as(alice, 0);
  const aliceOnly = initial.filter(member => member.user_id === alice);
  await db.query("select reserve_mls_group_departure_commit($1,$2,$3,1::bigint,$4,$5::jsonb)",
    [devices[0], group, remove, revision, JSON.stringify(aliceOnly)]);
  await db.query("select * from publish_mls_epoch_commit($1,$2,$3,1::bigint,$4,$5,$6::jsonb,$7,'[]'::jsonb,null,1::smallint)",
    [devices[0], group, remove, groupId, revision + 1, JSON.stringify(aliceOnly), wire(4)]);
  await db.query("select ack_mls_epoch_commit($1,$2,$3)", [group, remove, devices[0]]);
  await db.query("select activate_mls_epoch_commit($1,$2,$3)", [devices[0], group, remove]);
  await db.query("insert into friendships(requester_id,addressee_id,status) values($1,$2,'accepted')", [alice, bob]);
  await as(bob, 1);
  await db.query("select publish_mls_key_packages($1,$2::jsonb)", [devices[1], JSON.stringify([
    { package_ref: key(32), key_package: wire(32),
      expires_at: new Date(Date.now() + 86400_000).toISOString() },
  ])]);
  await as(alice, 0);
  const planned = (await db.query("select * from plan_mls_group_addition($1,$2,$3)",
    [devices[0], group, bob])).rows[0];
  await db.query("select add_mls_group_member($1,$2,$3,2::bigint,$4,$5,$6::jsonb)",
    [devices[0], group, add, revision + 1, bob, JSON.stringify(planned.to_roster)]);
  const newBob = planned.to_roster.find(member => member.user_id === bob);
  const claimed = (await db.query("select * from claim_mls_epoch_key_package($1,$2,$3,2::bigint,$4,$5,$6,$7)",
    [devices[0], group, add, bob, devices[1], newBob.revision, newBob.signature_key])).rows[0];
  await db.query("select * from publish_mls_epoch_commit($1,$2,$3,2::bigint,$4,$5,$6::jsonb,$7,$8::jsonb,$9,1::smallint)",
    [devices[0], group, add, groupId, revision + 2, JSON.stringify(planned.to_roster), wire(5),
      JSON.stringify([{ user_id: bob, device_id: devices[1], package_ref: claimed.package_ref }]), wire(6)]);
  assert.equal((await db.query("select count(*)::integer as n from mls_group_immediate_leaves where conversation_id=$1",
    [group])).rows[0].n, 0, "old consent is cleared for the newly admitted member");
  await as(bob, 1);
  assert.deepEqual((await proof(devices[1], group, add, claimed.package_ref)).rows,
    [{ from_epoch: 1, from_membership_revision: revision }],
    "the same installation recovers the immutable exit after a crash and real re-invitation");
  assert.deepEqual((await proof(devices[1], group, remove, claimed.package_ref)).rows, []);
  assert.deepEqual((await proof(devices[1], group, add, key(35))).rows, [],
    "a different one-time package never receives this boundary");
  await fails(proof(devices[0], group, add, claimed.package_ref), "ML002",
    "the recipient device must be bound to the signed-in session");
  await as(outsider, 2);
  await fails(proof(devices[2], group, add, claimed.package_ref), "ML006");
  await as(bob, 1);
  await db.query("select ack_mls_epoch_welcome($1,$2,$3)", [group, add, devices[1]]);
  assert.deepEqual((await proof(devices[1], group, add, claimed.package_ref)).rows, [],
    "a consumed Welcome does not serve as a new overwrite permit");

  await as(alice, 0);
  await db.query("insert into conversations(id,kind,mls_from_creation) values($1,'group',true)", [second]);
  for (const user of [alice, bob]) {
    await db.query("insert into conversation_participants(conversation_id,user_id,role) values($1,$2,$3)",
      [second, user, user === alice ? "admin" : "member"]);
  }
  // Trigger coverage: later exits produce a durable boundary without editing the old record.
  const secondRoster = (await db.query("select current_mls_wire_roster($1) as roster", [second])).rows[0].roster;
  const secondRevision = (await db.query("select group_sender_key_version from conversations where id=$1", [second])).rows[0].group_sender_key_version;
  const secondBootstrap = "cccccccc-cccc-cccc-cccc-cccccccccccc";
  await as(bob, 1);
  await db.query("select publish_mls_key_packages($1,$2::jsonb)", [devices[1], JSON.stringify([
    { package_ref: key(33), key_package: wire(33), expires_at: new Date(Date.now() + 86400_000).toISOString() },
  ])]);
  await as(alice, 0);
  const secondMember = secondRoster.find(member => member.user_id === bob);
  const secondClaim = (await db.query("select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
    [devices[0], second, secondBootstrap, bob, devices[1], secondMember.revision, secondMember.signature_key])).rows[0];
  await db.query("select * from publish_mls_initial_welcome($1,$2,$3,$4,$5,$6::jsonb,$7::jsonb,$8,1::smallint)",
    [devices[0], second, secondBootstrap, key(52), secondRevision, JSON.stringify(secondRoster),
      JSON.stringify([{ user_id: bob, device_id: devices[1], package_ref: secondClaim.package_ref }]), wire(7)]);
  await as(bob, 1);
  await db.query("select ack_mls_initial_welcome($1,$2,$3)", [second, secondBootstrap, devices[1]]);
  await as(alice, 0);
  await db.query("select activate_mls_initial_conversation($1,$2,$3)", [devices[0], second, secondBootstrap]);
  await as(bob, 1);
  await db.query("select request_mls_group_leave($1,$2)", [devices[1], second]);
  assert.equal((await db.query("select count(*)::integer as n from mls_group_exit_history where member_id=$1", [bob])).rows[0].n,
    2, "an exit after the migration is also recorded by the trigger");
  console.log("MLS rejoin exit boundary: backfill, device/session/Welcome binding, clear-on-rejoin and trigger OK");
} finally {
  await db.close();
}
