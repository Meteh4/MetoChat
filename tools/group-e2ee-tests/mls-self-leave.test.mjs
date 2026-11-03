import assert from "node:assert/strict";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Isolated real SQL/functions/triggers. Placeholder wires are NOT native MLS proofs: the
// accompanying Rust test covers OpenMLS processing of an actual one-leaf Remove Commit.
const db = await createMlsDb({ withGroupRoles: true, withSelfLeave: true });
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const outsider = "33333333-3333-3333-3333-333333333333";
const first = "44444444-4444-4444-4444-444444444444";
const second = "55555555-5555-5555-5555-555555555555";
const third = "66666666-6666-6666-6666-666666666666";
const fourth = "77777777-7777-7777-7777-777777777777";
const aliceSession = "11111111-2222-3333-4444-555555555555";
const bobSession = "22222222-3333-4444-5555-666666666666";
const outsiderSession = "33333333-4444-5555-6666-777777777777";
const aliceDevice = "alice-phone";
const bobDevice = "bob-phone";
const outsiderDevice = "other-phone";
const groupIdFor = group => Buffer.alloc(32,
  group === first ? 12 : group === second ? 13 : group === third ? 14 : 15).toString("base64");
const bootstrapIdFor = group => group === first
  ? "77777777-7777-7777-7777-777777777777"
  : group === second ? "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
  : group === third ? "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"
  : "cccccccc-cccc-cccc-cccc-cccccccccccc";
const key = (n) => Buffer.alloc(32, n).toString("base64");
const wire = (n) => Buffer.alloc(64, n).toString("base64");
const expires = new Date(Date.now() + 86400_000).toISOString();
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
};
const fails = (promise, code) => assert.rejects(promise, error => {
  assert.equal(error.code, code, error.message);
  return true;
});
const status = async (device, group) => (await db.query(
  "select mls_group_leave_status($1,$2) as status", [device, group])).rows[0].status;
const request = async (device, group) => (await db.query(
  "select request_mls_group_leave($1,$2) as status", [device, group])).rows[0].status;
const finish = async (device, group) => (await db.query(
  "select finish_existing_mls_group_leave($1,$2) as status", [device, group])).rows[0].status;
const next = async (device, group) => (await db.query(
  "select next_mls_group_leave_request($1,$2) as requester", [device, group])).rows[0].requester;
const roster = async group => (await db.query(
  "select current_mls_wire_roster($1) as roster", [group])).rows[0].roster;
const leave = (device, group, commit, revision, target, to) => db.query(
  "select remove_mls_group_member($1,$2,$3,1::bigint,$4,$5,$6::jsonb) as done",
  [device, group, commit, revision, target, JSON.stringify(to)]);
const publish = (device, group, commit, revision, to) => db.query(
  "select * from publish_mls_epoch_commit($1,$2,$3,1::bigint,$4,$5,$6::jsonb,$7,'[]'::jsonb,null,1::smallint)",
  [device, group, commit, groupIdFor(group), revision, JSON.stringify(to), wire(17)]);
const activate = async (device, group, commit) => {
  await db.query("select ack_mls_epoch_commit($1,$2,$3)", [group, commit, device]);
  assert.equal((await db.query("select activate_mls_epoch_commit($1,$2,$3) as done",
    [device, group, commit])).rows[0].done, true);
};
const bootstrap = async (group, tag) => {
  await as(alice, aliceSession);
  await db.query("insert into conversations(id,kind,mls_from_creation) values($1,'group',true)", [group]);
  await db.query("insert into conversation_participants(conversation_id,user_id,role) values($1,$2,'admin'),($1,$3,'member')", [group, alice, bob]);
  const current = await roster(group);
  assert.equal(current.length, 2);
  const revision = (await db.query("select group_sender_key_version as revision from conversations where id=$1", [group])).rows[0].revision;
  assert.equal(revision, 3);
  const packageRef = key(tag);
  await as(bob, bobSession);
  await db.query("select publish_mls_key_packages($1,$2::jsonb)", [bobDevice, JSON.stringify([
    { package_ref: packageRef, key_package: wire(tag), expires_at: expires },
  ])]);
  await as(alice, aliceSession);
  const claimed = (await db.query("select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
    [aliceDevice, group, bootstrapIdFor(group), bob, bobDevice,
      current.find(row => row.user_id === bob).revision, key(2)])).rows[0];
  await db.query("select * from publish_mls_initial_welcome($1,$2,$3,$4,$5,$6::jsonb,$7::jsonb,$8,1::smallint)",
    [aliceDevice, group, bootstrapIdFor(group), groupIdFor(group), revision,
      JSON.stringify(current), JSON.stringify([
        { user_id: bob, device_id: bobDevice, package_ref: claimed.package_ref },
      ]), wire(10)]);
  await as(bob, bobSession);
  await db.query("select ack_mls_initial_welcome($1,$2,$3)",
    [group, bootstrapIdFor(group), bobDevice]);
  await as(alice, aliceSession);
  await db.query("select activate_mls_initial_conversation($1,$2,$3)",
    [aliceDevice, group, bootstrapIdFor(group)]);
  return { current, revision };
};

try {
  const grants = (await db.query(`select
    has_table_privilege('authenticated','public.mls_group_leave_requests','SELECT') as table_read,
    has_table_privilege('authenticated','public.mls_group_terminal_leaves','SELECT') as terminal_read,
    has_function_privilege('authenticated','public.request_mls_group_leave_before_shutdown(text,uuid)','EXECUTE') as old_request,
    has_function_privilege('anon','public.finish_existing_mls_group_leave(text,uuid)','EXECUTE') as anonymous_finish,
    has_function_privilege('anon','public.request_mls_group_leave(text,uuid)','EXECUTE') as anonymous_request,
    has_function_privilege('authenticated','public.request_mls_group_leave(text,uuid)','EXECUTE') as member_request,
    has_function_privilege('anon','public.next_mls_group_leave_request(text,uuid)','EXECUTE') as anonymous_queue`)).rows[0];
  assert.deepEqual(grants, { table_read: false, terminal_read: false, old_request: false,
    anonymous_finish: false, anonymous_request: false, member_request: true, anonymous_queue: false });
  await db.query("insert into profiles(id) values($1),($2),($3)", [alice, bob, outsider]);
  await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4),($5,$6)",
    [aliceSession, alice, bobSession, bob, outsiderSession, outsider]);
  await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3),($4,$5,$6),($7,$8,$9)",
    [alice, aliceSession, aliceDevice, bob, bobSession, bobDevice,
      outsider, outsiderSession, outsiderDevice]);
  for (const [user, session, device, n] of [
    [alice, aliceSession, aliceDevice, 1], [bob, bobSession, bobDevice, 2],
    [outsider, outsiderSession, outsiderDevice, 3],
  ]) {
    await as(user, session);
    await db.query("select register_mls_device($1,$2)", [device, key(n)]);
  }

  const setup = await bootstrap(first, 6);
  await as(alice, aliceSession);
  assert.equal(await status(aliceDevice, first), null, "opening settings must not request leave");
  assert.equal(await next(aliceDevice, first), null);
  const direct = "cccccccc-cccc-cccc-cccc-cccccccccccc";
  await db.query("insert into conversations(id,kind) values($1,'direct')", [direct]);
  await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)",
    [direct, alice]);
  assert.equal(await next(aliceDevice, direct), null,
    "the foreground worker can scan an own direct chat without a group-leave failure");
  await as(outsider, outsiderSession);
  await fails(next(outsiderDevice, first), "ML006");
  await fails(status(outsiderDevice, first), "ML006");
  await as(bob, bobSession);
  await fails(request(aliceDevice, first), "ML002", "another session cannot impersonate a device");
  const bobOnly = setup.current.filter(row => row.user_id === bob);
  const firstCommit = "88888888-8888-8888-8888-888888888888";
  await fails(leave(bobDevice, first, firstCommit, setup.revision, alice, bobOnly), "MC013");
  await as(alice, aliceSession);
  assert.equal(await request(aliceDevice, first), "pending");
  assert.equal(await request(aliceDevice, first), "pending", "retry never creates another request");
  assert.equal(await next(aliceDevice, first), null, "no member commits their own removal");
  await as(bob, bobSession);
  assert.equal(await next(bobDevice, first), alice);
  assert.equal((await leave(bobDevice, first, firstCommit, setup.revision, alice, bobOnly)).rows[0].done, true);
  const signals = (await db.query("select count(*)::integer as n from read_signals where conversation_id=$1",
    [first])).rows[0].n;
  assert.equal((await leave(bobDevice, first, firstCommit, setup.revision, alice, bobOnly)).rows[0].done, true,
    "lost response retries the exact same native intent without deleting a second time");
  assert.equal((await db.query("select count(*)::integer as n from read_signals where conversation_id=$1",
    [first])).rows[0].n, signals, "exact retry must not emit another role/membership refresh");
  await fails(leave(bobDevice, first, "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
    setup.revision, alice, bobOnly), "ML032");
  assert.equal((await db.query("select role from conversation_participants where conversation_id=$1 and user_id=$2",
    [first, bob])).rows[0].role, "admin", "remaining member is promoted atomically");
  assert.equal((await db.query("select group_sender_key_version as revision from conversations where id=$1",
    [first])).rows[0].revision, setup.revision + 1);
  assert.equal(await next(bobDevice, first), null);
  await as(alice, aliceSession);
  assert.equal(await status(aliceDevice, first), "pending", "participant deletion is not activation");
  assert.equal(await request(aliceDevice, first), "pending");
  await as(bob, bobSession);
  assert.equal((await publish(bobDevice, first, firstCommit, setup.revision + 1, bobOnly)).rows[0].to_epoch, 2);
  await activate(bobDevice, first, firstCommit);
  assert.equal((await db.query("select epoch, roster from mls_conversation_sessions where conversation_id=$1",
    [first])).rows[0].roster.length, 1);
  assert.equal(await status(bobDevice, first), null, "a singleton does not close without consent");
  assert.equal(await next(bobDevice, first), null, "the worker cannot invent consent");
  await fails(finish(bobDevice, first), "ML006", "a forged queue cannot create leave consent");
  assert.equal((await db.query(
    "select * from send_mls_application_message($1,$2,$3,$4,2::bigint,$5,$6::jsonb,$7,1::smallint)",
    [bobDevice, first, "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb", groupIdFor(first),
      setup.revision + 1, JSON.stringify(bobOnly), wire(27)])).rows.length, 1,
  "retained sole member can still send encrypted MLS application wires");
  await as(alice, aliceSession);
  await fails(db.query(
    "select * from send_mls_application_message($1,$2,$3,$4,1::bigint,$5,$6::jsonb,$7,1::smallint)",
    [aliceDevice, first, "cccccccc-cccc-cccc-cccc-cccccccccccc", groupIdFor(first),
      setup.revision, JSON.stringify(setup.current), wire(28)]), "ML006");
  assert.equal(await status(aliceDevice, first), "left");
  assert.equal(await request(aliceDevice, first), "left");
  assert.equal((await db.query("select count(*)::integer as n from messages where conversation_id=$1",
    [first])).rows[0].n, 0, "no plaintext system message");

  // A fresh account can join a genuine one-leaf successor; the initial Welcome still
  // required two people. Placeholder wires do not prove native OpenMLS interoperability.
  await db.query("insert into friendships(requester_id,addressee_id,status) values($1,$2,'accepted')",
    [bob, outsider]);
  await as(outsider, outsiderSession);
  await db.query("select publish_mls_key_packages($1,$2::jsonb)", [outsiderDevice, JSON.stringify([
    { package_ref: key(15), key_package: wire(15), expires_at: expires },
  ])]);
  await as(bob, bobSession);
  const planned = (await db.query("select * from plan_mls_group_addition($1,$2,$3)",
    [bobDevice, first, outsider])).rows[0];
  assert.equal(planned.from_roster.length, 1);
  assert.equal(planned.to_roster.length, 2);
  const addition = "dddddddd-dddd-dddd-dddd-dddddddddddd";
  assert.equal((await db.query(
    "select add_mls_group_member($1,$2,$3,2::bigint,$4,$5,$6::jsonb) as done",
    [bobDevice, first, addition, setup.revision + 1, outsider,
      JSON.stringify(planned.to_roster)])).rows[0].done, true);
  const target = planned.to_roster.find(row => row.user_id === outsider);
  const claimed = (await db.query(
    "select * from claim_mls_epoch_key_package($1,$2,$3,2::bigint,$4,$5,$6,$7)",
    [bobDevice, first, addition, outsider, outsiderDevice, target.revision,
      target.signature_key])).rows[0];
  await db.query(
    "select * from publish_mls_epoch_commit($1,$2,$3,2::bigint,$4,$5,$6::jsonb,$7,$8::jsonb,$9,1::smallint)",
    [bobDevice, first, addition, groupIdFor(first), setup.revision + 2,
      JSON.stringify(planned.to_roster), wire(29), JSON.stringify([
        { user_id: outsider, device_id: outsiderDevice, package_ref: claimed.package_ref },
      ]), wire(30)]);
  await as(outsider, outsiderSession);
  await db.query("select ack_mls_epoch_welcome($1,$2,$3)", [first, addition, outsiderDevice]);
  await as(bob, bobSession);
  await db.query("select ack_mls_epoch_commit($1,$2,$3)", [first, addition, bobDevice]);
  assert.equal((await db.query("select activate_mls_epoch_commit($1,$2,$3) as done",
    [bobDevice, first, addition])).rows[0].done, true);
  assert.equal((await db.query("select roster from mls_conversation_sessions where conversation_id=$1",
    [first])).rows[0].roster.length, 2);

  const other = await bootstrap(second, 7);
  await as(bob, bobSession);
  assert.equal(await request(bobDevice, second), "pending", "regular member can request own exit");
  await as(alice, aliceSession);
  assert.equal(await next(aliceDevice, second), bob);
  const aliceOnly = other.current.filter(row => row.user_id === alice);
  const secondCommit = "99999999-9999-9999-9999-999999999999";
  assert.equal((await leave(aliceDevice, second, secondCommit, other.revision, bob, aliceOnly)).rows[0].done, true);
  await publish(aliceDevice, second, secondCommit, other.revision + 1, aliceOnly);
  await activate(aliceDevice, second, secondCommit);
  await as(bob, bobSession);
  assert.equal(await status(bobDevice, second), "left");
  // A later real protected participant INSERT cannot inherit an earlier leave consent.
  await db.query("insert into friendships(requester_id,addressee_id,status) values($1,$2,'accepted')",
    [alice, bob]);
  await db.query("select publish_mls_key_packages($1,$2::jsonb)", [bobDevice, JSON.stringify([
    { package_ref: key(16), key_package: wire(16), expires_at: expires },
  ])]);
  await as(alice, aliceSession);
  const rejoin = (await db.query("select * from plan_mls_group_addition($1,$2,$3)",
    [aliceDevice, second, bob])).rows[0];
  assert.equal(rejoin.from_roster.length, 1);
  assert.equal((await db.query(
    "select add_mls_group_member($1,$2,$3,2::bigint,$4,$5,$6::jsonb) as done",
    [aliceDevice, second, "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee",
      other.revision + 1, bob, JSON.stringify(rejoin.to_roster)])).rows[0].done, true);
  assert.equal((await db.query("select count(*)::integer as n from mls_group_leave_requests where conversation_id=$1",
    [second])).rows[0].n, 0, "an old leave must never authorize removal of a new membership");
  assert.equal(await next(aliceDevice, second), null);
  await as(bob, bobSession);
  assert.equal(await status(bobDevice, second), null,
    "rejoin is not complete yet; cleared consent is not a native Welcome ACK");
  // Two members consent independently. The old member's signed removal must activate
  // BEFORE the last one's prior request can terminate the now-empty-recipient group.
  const both = await bootstrap(third, 8);
  await as(bob, bobSession);
  assert.equal(await request(bobDevice, third), "pending");
  await as(alice, aliceSession);
  assert.equal(await request(aliceDevice, third), "pending");
  const last = both.current.filter(row => row.user_id === alice);
  const thirdCommit = "dddddddd-eeee-eeee-eeee-eeeeeeeeeeee";
  assert.equal(await next(aliceDevice, third), bob);
  assert.equal((await leave(aliceDevice, third, thirdCommit, both.revision, bob, last)).rows[0].done, true);
  assert.equal(await next(aliceDevice, third), null,
    "an incomplete peer Commit cannot be misread as a terminal singleton");
  await fails(request(aliceDevice, third), "ML015", "no shutdown before epoch activation");
  assert.equal((await db.query("select count(*)::integer as n from mls_group_terminal_leaves where conversation_id=$1",
    [third])).rows[0].n, 0);
  await publish(aliceDevice, third, thirdCommit, both.revision + 1, last);
  await activate(aliceDevice, third, thirdCommit);
  assert.equal(await status(aliceDevice, third), "pending", "a status read must not close a group");
  assert.equal(await next(aliceDevice, third), alice, "foreground can finish the earlier own consent");
  assert.equal(await finish(aliceDevice, third), "left");
  assert.equal(await request(aliceDevice, third), "left", "a lost terminal response is idempotent");
  assert.equal(await status(aliceDevice, third), "left");
  await as(bob, bobSession);
  assert.equal(await status(bobDevice, third), "left", "activated peer exit stays verifiable");
  assert.equal((await db.query("select count(*)::integer as n from conversation_participants where conversation_id=$1",
    [third])).rows[0].n, 0);
  assert.equal((await db.query("select count(*)::integer as n from mls_group_terminal_leaves where conversation_id=$1",
    [third])).rows[0].n, 1);
  assert.equal((await db.query("select epoch,roster from mls_conversation_sessions where conversation_id=$1",
    [third])).rows[0].roster.length, 1, "a terminal exit is not a fake zero-leaf MLS Commit");
  await as(alice, aliceSession);
  await fails(db.query(
    "select * from send_mls_application_message($1,$2,$3,$4,2::bigint,$5,$6::jsonb,$7,1::smallint)",
    [aliceDevice, third, "cccccccc-dddd-eeee-ffff-ffffffffffff", groupIdFor(third),
      both.revision + 1, JSON.stringify(last), wire(30)]), "ML006",
  "even the retained old epoch cannot send after all participant rows are removed");

  // An existing singleton without a prior request may also consent and close immediately;
  // neither an outsider nor another device session can perform that transition.
  const single = await bootstrap(fourth, 9);
  await as(alice, aliceSession);
  assert.equal(await request(aliceDevice, fourth), "pending");
  await as(bob, bobSession);
  const fourthCommit = "abababab-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
  const bobLast = single.current.filter(row => row.user_id === bob);
  assert.equal((await leave(bobDevice, fourth, fourthCommit, single.revision, alice, bobLast)).rows[0].done, true);
  await publish(bobDevice, fourth, fourthCommit, single.revision + 1, bobLast);
  await activate(bobDevice, fourth, fourthCommit);
  assert.equal(await status(bobDevice, fourth), null);
  assert.equal(await next(bobDevice, fourth), null);
  await fails(finish(bobDevice, fourth), "ML006", "a worker cannot create first-time consent");
  await fails(db.query("delete from conversation_participants where conversation_id=$1 and user_id=$2",
    [fourth, bob]), "ML039", "direct table writes cannot bypass terminal authorization");
  await as(outsider, outsiderSession);
  await fails(request(outsiderDevice, fourth), "ML006");
  await fails(finish(outsiderDevice, fourth), "ML006");
  await as(alice, aliceSession);
  await fails(request(bobDevice, fourth), "ML002", "session swapping cannot close the group");
  await fails(finish(bobDevice, fourth), "ML002");
  await as(bob, bobSession);
  assert.equal(await request(bobDevice, fourth), "left", "first explicit singleton consent is terminal");
  assert.equal(await status(bobDevice, fourth), "left");
  assert.equal(await finish(bobDevice, fourth), "left", "existing-consent retry is exact and harmless");
  assert.equal((await db.query("select count(*)::integer as n from messages where conversation_id=$1",
    [fourth])).rows[0].n, 0, "never synthesize a plaintext departure");
  console.log("MLS self-leave SQL: authenticated peer Commit, singleton successor/re-add and last-member terminal shutdown OK");
} finally {
  await db.close();
}
