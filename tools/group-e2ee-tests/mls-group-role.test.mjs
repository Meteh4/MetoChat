import assert from "node:assert/strict";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Real SQL authorization and ordering only. Opaque fixture bytes are NOT MLS signatures.
const db = await createMlsDb({ withGroupRoles: true });
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const carol = "33333333-3333-3333-3333-333333333333";
const group = "44444444-4444-4444-4444-444444444444";
const bootstrap = "55555555-5555-5555-5555-555555555555";
const rotation = "66666666-6666-6666-6666-666666666666";
const aliceSession = "11111111-aaaa-aaaa-aaaa-111111111111";
const bobSession = "22222222-bbbb-bbbb-bbbb-222222222222";
const carolSession = "33333333-cccc-cccc-cccc-333333333333";
const aliceDevice = "alice-phone-01";
const bobDevice = "bob-phone-01";
const carolDevice = "carol-phone-01";
const groupId = Buffer.alloc(32, 5).toString("base64");
const key = (n) => Buffer.alloc(32, n).toString("base64");
const wire = (n) => Buffer.alloc(64, n).toString("base64");
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
};
const fails = (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});
const role = (memberId, targetRole, device = aliceDevice) => db.query(
  "select set_mls_group_member_role($1,$2,$3,$4) as changed",
  [device, group, memberId, targetRole]);
const current = async (memberId) => (await db.query(
  "select role from conversation_participants where conversation_id=$1 and user_id=$2",
  [group, memberId])).rows[0].role;
const signalCount = async () => (await db.query(
  "select count(*)::integer as n from read_signals where conversation_id=$1", [group])).rows[0].n;

try {
  await db.query("insert into profiles(id) values($1),($2),($3)", [alice, bob, carol]);
  await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4),($5,$6)",
    [aliceSession, alice, bobSession, bob, carolSession, carol]);
  await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3),($4,$5,$6),($7,$8,$9)",
    [alice, aliceSession, aliceDevice, bob, bobSession, bobDevice,
      carol, carolSession, carolDevice]);
  await db.query("insert into conversations(id,kind,mls_from_creation) values($1,'group',true)", [group]);
  await db.query("insert into conversation_participants(conversation_id,user_id,role) values($1,$2,'admin'),($1,$3,'member')",
    [group, alice, bob]);
  await as(alice, aliceSession);
  await db.query("select register_mls_device($1,$2)", [aliceDevice, key(1)]);
  await as(bob, bobSession);
  await db.query("select register_mls_device($1,$2)", [bobDevice, key(2)]);
  await db.query("select publish_mls_key_packages($1,$2::jsonb)", [bobDevice, JSON.stringify([
    { package_ref: key(10), key_package: wire(10), expires_at: new Date(Date.now() + 86400_000).toISOString() },
  ])]);
  await as(carol, carolSession);
  await db.query("select register_mls_device($1,$2)", [carolDevice, key(3)]);
  await as(alice, aliceSession);
  const roster = (await db.query("select current_mls_wire_roster($1) as roster", [group])).rows[0].roster;
  const revision = (await db.query("select group_sender_key_version as version from conversations where id=$1", [group])).rows[0].version;
  assert.equal(revision, 3);
  const claimed = (await db.query("select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
    [aliceDevice, group, bootstrap, bob, bobDevice, roster[1].revision, key(2)])).rows[0];
  await db.query("select * from publish_mls_initial_welcome($1,$2,$3,$4,$5,$6::jsonb,$7::jsonb,$8,1::smallint)",
    [aliceDevice, group, bootstrap, groupId, revision, JSON.stringify(roster),
      JSON.stringify([{ user_id: bob, device_id: bobDevice, package_ref: claimed.package_ref }]), wire(11)]);
  await fails(role(bob, "admin"), "ML015", "a published but not yet activated Welcome cannot grant authority");
  await fails(db.query("update conversation_participants set role='admin' where conversation_id=$1 and user_id=$2",
    [group, bob]), "ML039");
  await as(bob, bobSession);
  await db.query("select ack_mls_initial_welcome($1,$2,$3)", [group, bootstrap, bobDevice]);
  await as(alice, aliceSession);
  await db.query("select activate_mls_initial_conversation($1,$2,$3)", [aliceDevice, group, bootstrap]);
  await as(bob, bobSession);
  await fails(role(alice, "member", bobDevice), "MC013", "a regular member cannot demote an admin");
  await as(carol, carolSession);
  await fails(role(bob, "admin", carolDevice), "ML017", "an outsider's signer is not in the MLS roster");
  await as(alice, aliceSession);
  await fails(role(bob, "owner"), "MC013");
  await fails(role(carol, "admin"), "ML006");
  await fails(role(alice, "member"), "MC013", "self-demotion is not a retry-safe UI action");
  assert.equal(await signalCount(), 0);
  assert.equal((await role(bob, "member")).rows[0].changed, true, "a role already held is an idempotent no-op");
  assert.equal(await signalCount(), 0);
  assert.equal((await role(bob, "admin")).rows[0].changed, true);
  assert.equal(await signalCount(), 1);
  await as(bob, bobSession);
  assert.equal((await role(alice, "admin", bobDevice)).rows[0].changed, true,
    "a promoted admin is recognized, but a same-role update is a no-op");
  await as(alice, aliceSession);
  assert.equal((await role(bob, "admin")).rows[0].changed, true, "a lost reply cannot emit a second mutation");
  assert.equal(await signalCount(), 1, "retry must not notify a second time");
  assert.equal(await current(bob), "admin");
  const state = (await db.query("select * from get_mls_conversation_state($1)", [group])).rows[0];
  assert.equal(state.epoch, 1);
  assert.equal(state.membership_revision, revision);
  assert.deepEqual(state.roster, roster, "role changes must not mutate the MLS tree");
  assert.equal(state.transition_pending, false, "a stable activated group has no pending transition");
  assert.equal((await db.query("select group_sender_key_version as n from conversations where id=$1", [group])).rows[0].n,
    revision, "a role is authorization metadata, not a membership epoch");
  // Supabase may grant table UPDATE by default. A signed-in client still has no UPDATE RLS
  // policy, even after setting the custom transaction marker used by the definer RPC.
  await db.exec(`alter table conversation_participants enable row level security;
    grant select, update on conversation_participants to authenticated;
    create policy fixture_participant_read on conversation_participants for select to authenticated
      using (public.is_conversation_participant(conversation_id));`);
  await db.exec("set role authenticated");
  await db.query("select set_config('metochat.mls_group_role',$1,false)", [`${group}:${bob}:member`]);
  assert.equal((await db.query("update conversation_participants set role='member' where conversation_id=$1 and user_id=$2",
    [group, bob])).affectedRows, 0, "a client cannot forge the definer's role-update marker through RLS");
  await db.exec("reset metochat.mls_group_role");
  assert.equal((await role(bob, "member")).rows[0].changed, true,
    "a signed-in admin can actually demote through the security-definer RPC under RLS");
  assert.equal((await role(bob, "admin")).rows[0].changed, true,
    "a signed-in admin can promote through the RPC under RLS");
  await fails(db.query("select * from mls_group_addition_intents"), "42501");
  await db.exec("reset role");
  await db.exec("set role anon");
  await fails(role(bob, "member"), "42501", "anonymous clients cannot execute the RPC");
  await fails(db.query("select * from get_mls_conversation_state($1)", [group]), "42501",
    "anonymous clients cannot read the pending transition or signer roster");
  await db.exec("reset role");
  assert.equal(await current(bob), "admin");

  const published = (await db.query(
    "select * from publish_mls_epoch_commit($1,$2,$3,1::bigint,$4,$5,$6::jsonb,$7,'[]'::jsonb,null,1::smallint)",
    [aliceDevice, group, rotation, groupId, revision, JSON.stringify(roster), wire(12)])).rows[0];
  assert.equal(published.to_epoch, 2);
  assert.equal((await db.query("select * from get_mls_conversation_state($1)", [group])).rows[0].transition_pending,
    true, "the old epoch must not appear stable while a Commit awaits ACKs");
  await fails(role(bob, "member"), "ML015", "no admin role changes while a Commit is pending");
  await fails(db.query("update conversation_participants set role='member' where conversation_id=$1 and user_id=$2",
    [group, bob]), "ML039", "privileged direct role writes cannot bypass the MLS RPC");
  await as(bob, bobSession);
  await db.query("select ack_mls_epoch_commit($1,$2,$3)", [group, rotation, bobDevice]);
  await as(alice, aliceSession);
  await db.query("select ack_mls_epoch_commit($1,$2,$3)", [group, rotation, aliceDevice]);
  assert.equal((await db.query("select activate_mls_epoch_commit($1,$2,$3) as activated",
    [aliceDevice, group, rotation])).rows[0].activated, true);
  const nextState = (await db.query("select * from get_mls_conversation_state($1)", [group])).rows[0];
  assert.equal(nextState.epoch, 2);
  assert.equal(nextState.transition_pending, false, "activation makes the successor epoch stable");
  const beforeDemotionSignals = await signalCount();
  assert.equal((await role(bob, "member")).rows[0].changed, true);
  assert.equal(await current(bob), "member");
  assert.equal(await signalCount(), beforeDemotionSignals + 1,
    "a successful demotion refreshes participants exactly once");
  assert.equal((await db.query("select count(*)::integer as n from messages where conversation_id=$1", [group])).rows[0].n, 0,
    "a role change must not write plaintext system activity");
  assert.equal((await db.query("select count(*)::integer as n from push_events")).rows[0].n, 0);
  await as(bob, bobSession);
  await db.query("update device_sessions set revoked_at=now() where user_id=$1 and device_id=$2",
    [bob, bobDevice]);
  await fails(role(alice, "admin", bobDevice), "ML002", "a revoked installation cannot change roles");
  await as(alice, aliceSession);
  await fails(role(bob, "admin"), "ML017", "directory drift cannot grant a role on a stale MLS roster");
  console.log("MLS group role SQL: exact installed-admin authorization, no plaintext event, pending Commit guard, no roster change OK");
} finally {
  await db.close();
}
