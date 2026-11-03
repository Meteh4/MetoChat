import assert from "node:assert/strict";
import { createMlsDb } from "./mls-test-fixture.mjs";

// The real migration/functions/triggers run in isolated PostgreSQL. The bytes here are NOT
// native MLS signatures: the native sender and recipients still have to process a real Commit.
const db = await createMlsDb({ withGroupRoles: true, withSelfLeave: true, withImmediateLeave: true });
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const carol = "33333333-3333-3333-3333-333333333333";
const outsider = "44444444-4444-4444-4444-444444444444";
const first = "55555555-5555-5555-5555-555555555555";
const second = "66666666-6666-6666-6666-666666666666";
const third = "77777777-7777-7777-7777-777777777777";
const fourth = "88888888-8888-8888-8888-888888888888";
const fifth = "99999999-9999-9999-9999-999999999999";
const sixth = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
const seventh = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
const eighth = "cccccccc-cccc-cccc-cccc-cccccccccccc";
const sessions = new Map([
  [alice, "aaaaaaaa-1111-1111-1111-111111111111"],
  [bob, "bbbbbbbb-2222-2222-2222-222222222222"],
  [carol, "cccccccc-3333-3333-3333-333333333333"],
  [outsider, "dddddddd-4444-4444-4444-444444444444"],
]);
const devices = new Map([
  [alice, "alice-phone-01"], [bob, "bob-phone-01"],
  [carol, "carol-phone-01"], [outsider, "other-phone-01"],
]);
const key = n => Buffer.alloc(32, n).toString("base64");
const wire = n => Buffer.alloc(64, n).toString("base64");
const groupId = n => Buffer.alloc(32, n).toString("base64");
const expiry = new Date(Date.now() + 86400_000).toISOString();
const as = async user => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [sessions.get(user)]);
};
const fails = (promise, code) => assert.rejects(promise, error => {
  assert.equal(error.code, code, error.message);
  return true;
});
const request = async (device, group) => (await db.query(
  "select request_mls_group_leave($1,$2) as status", [device, group])).rows[0].status;
const finish = async (device, group) => (await db.query(
  "select finish_existing_mls_group_leave($1,$2) as status", [device, group])).rows[0].status;
const status = async (device, group) => (await db.query(
  "select mls_group_leave_status($1,$2) as status", [device, group])).rows[0].status;
const pending = async (device, group) => (await db.query(
  "select mls_group_pending_departures($1,$2) as accounts", [device, group])).rows[0].accounts;
const next = async (device, group) => (await db.query(
  "select next_mls_group_leave_request($1,$2) as account", [device, group])).rows[0].account;
const roster = async group => (await db.query(
  "select current_mls_wire_roster($1) as members", [group])).rows[0].members;
const state = async group => (await db.query(
  "select * from get_mls_conversation_state($1)", [group])).rows[0];
const version = async group => (await db.query(
  "select group_sender_key_version as revision from conversations where id=$1", [group])).rows[0].revision;
const reserve = (device, group, commit, revision, members) => db.query(
  "select reserve_mls_group_departure_commit($1,$2,$3,1::bigint,$4,$5::jsonb) as ok",
  [device, group, commit, revision, JSON.stringify(members)]);
const publish = (device, group, commit, rev, members, n) => db.query(
  "select * from publish_mls_epoch_commit($1,$2,$3,1::bigint,$4,$5,$6::jsonb,$7,'[]'::jsonb,null,1::smallint)",
  [device, group, commit, groupId(n), rev, JSON.stringify(members), wire(9)]);
const activate = async (device, group, commit) => {
  await db.query("select ack_mls_epoch_commit($1,$2,$3)", [group, commit, device]);
  assert.equal((await db.query("select activate_mls_epoch_commit($1,$2,$3) as ok",
    [device, group, commit])).rows[0].ok, true);
};
const send = (device, group, id, rev, members, n, epoch = 1) => db.query(
  "select * from send_mls_application_message($1,$2,$3,$4,$5::bigint,$6,$7::jsonb,$8,1::smallint)",
  [device, group, id, groupId(n), epoch, rev, JSON.stringify(members), wire(19)]);

// Each initial Welcome is a real SQL activation and exact (placeholder) recipient ACK.
const bootstrap = async (group, memberIds, n) => {
  const bootstrapId = `${String(n).repeat(8)}-aaaa-bbbb-cccc-${String(n).repeat(12)}`;
  await as(alice);
  await db.query("insert into conversations(id,kind,mls_from_creation) values($1,'group',true)", [group]);
  for (const user of memberIds) {
    await db.query("insert into conversation_participants(conversation_id,user_id,role) values($1,$2,$3)",
      [group, user, user === alice ? "admin" : "member"]);
  }
  const initial = await roster(group);
  const revision = await version(group);
  for (const user of memberIds.filter(user => user !== alice)) {
    await as(user);
    await db.query("select publish_mls_key_packages($1,$2::jsonb)",
      [devices.get(user), JSON.stringify([{ package_ref: key(n * 10 + memberIds.indexOf(user)),
        key_package: wire(n * 10 + memberIds.indexOf(user)), expires_at: expiry }])]);
  }
  await as(alice);
  const recipients = [];
  for (const user of memberIds.filter(user => user !== alice)) {
    const member = initial.find(row => row.user_id === user);
    const claimed = (await db.query(
      "select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
      [devices.get(alice), group, bootstrapId, user, devices.get(user),
        member.revision, member.signature_key])).rows[0];
    recipients.push({ user_id: user, device_id: devices.get(user), package_ref: claimed.package_ref });
  }
  await db.query("select * from publish_mls_initial_welcome($1,$2,$3,$4,$5,$6::jsonb,$7::jsonb,$8,1::smallint)",
    [devices.get(alice), group, bootstrapId, groupId(n), revision,
      JSON.stringify(initial), JSON.stringify(recipients), wire(n)]);
  for (const user of memberIds.filter(user => user !== alice)) {
    await as(user);
    await db.query("select ack_mls_initial_welcome($1,$2,$3)",
      [group, bootstrapId, devices.get(user)]);
  }
  await as(alice);
  await db.query("select activate_mls_initial_conversation($1,$2,$3)",
    [devices.get(alice), group, bootstrapId]);
  return { initial, revision };
};

try {
  const grants = (await db.query(`select
    has_table_privilege('authenticated','public.mls_group_immediate_leaves','SELECT') as leaves_read,
    has_table_privilege('authenticated','public.mls_group_immediate_removal_intents','INSERT') as intent_insert,
    has_function_privilege('authenticated','public.request_mls_group_leave_before_immediate(text,uuid)','EXECUTE') as old_request,
    has_function_privilege('authenticated','public.request_mls_group_leave(text,uuid)','EXECUTE') as own_request,
    has_function_privilege('anon','public.reserve_mls_group_departure_commit(text,uuid,uuid,bigint,integer,jsonb)','EXECUTE') as anon_reserve`)).rows[0];
  assert.deepEqual(grants, { leaves_read: false, intent_insert: false, old_request: false,
    own_request: true, anon_reserve: false });
  for (const [i, user] of [alice, bob, carol, outsider].entries()) {
    await db.query("insert into profiles(id) values($1)", [user]);
    await db.query("insert into auth.sessions(id,user_id) values($1,$2)", [sessions.get(user), user]);
    await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3)",
      [user, sessions.get(user), devices.get(user)]);
    await as(user);
    await db.query("select register_mls_device($1,$2)", [devices.get(user), key(i + 1)]);
  }
  const setup = await bootstrap(first, [alice, bob], 5);
  await as(bob);
  assert.equal(await status(devices.get(bob), first), null, "status cannot cause exit");
  await fails(finish(devices.get(bob), first), "ML006", "worker cannot invent consent");
  await fails(request(devices.get(alice), first), "ML002", "a foreign session cannot leave for anyone else");
  await as(outsider);
  await fails(request(devices.get(outsider), first), "ML006");
  await as(bob);
  assert.equal(await request(devices.get(bob), first), "left", "no peer has to approve the exit");
  assert.equal(await request(devices.get(bob), first), "left", "lost response is idempotent");
  assert.equal(await status(devices.get(bob), first), "left");
  assert.equal((await db.query("select count(*)::integer as n from conversation_participants where conversation_id=$1", [first])).rows[0].n, 1);
  assert.equal((await db.query("select epoch,roster from mls_conversation_sessions where conversation_id=$1", [first])).rows[0].epoch, 1,
    "the relay does not pretend that a signed MLS Commit already exists");
  assert.equal(await version(first), setup.revision + 1);
  await fails(state(first), "ML006", "exited account loses the server MLS state");
  await fails(db.query("select * from get_mls_epoch_events_after($1,$2,null,50)",
    [first, devices.get(bob)]), "ML006", "exited account cannot fetch past or future MLS wires");
  await fails(send(devices.get(bob), first, "aaaa0000-0000-0000-0000-000000000000",
    setup.revision, setup.initial, 5), "ML006");
  await fails(db.query("delete from conversation_participants where conversation_id=$1 and user_id=$2",
    [first, alice]), "ML039", "the protected membership guard stays active");
  await as(outsider);
  await fails(pending(devices.get(outsider), first), "ML006");
  await as(alice);
  assert.deepEqual(await pending(devices.get(alice), first), [bob]);
  assert.equal(await next(devices.get(alice), first), bob);
  assert.equal((await state(first)).transition_pending, true);
  await assert.rejects(send(devices.get(alice), first,
    "bbbb0000-0000-0000-0000-000000000000", setup.revision, setup.initial, 5),
    error => error.code?.startsWith("ML") === true,
    "a retained member cannot send an old-epoch ciphertext before rekey");
  const aliceOnly = setup.initial.filter(member => member.user_id === alice);
  const commit = "eeee0000-0000-0000-0000-000000000000";
  await fails(publish(devices.get(alice), first, commit, setup.revision + 1, aliceOnly, 5), "ML032",
    "no unrelated native Commit may bypass the departure reservation");
  await fails(reserve(devices.get(alice), first, commit, setup.revision, setup.initial), "ML017");
  await as(bob);
  await fails(reserve(devices.get(bob), first, commit, setup.revision, aliceOnly), "ML006");
  await as(alice);
  assert.equal((await reserve(devices.get(alice), first, commit, setup.revision, aliceOnly)).rows[0].ok, true);
  assert.equal((await reserve(devices.get(alice), first, commit, setup.revision, aliceOnly)).rows[0].ok, true);
  await fails(reserve(devices.get(alice), first,
    "ffff0000-0000-0000-0000-000000000000", setup.revision, aliceOnly), "ML032");
  await publish(devices.get(alice), first, commit, setup.revision + 1, aliceOnly, 5);
  await activate(devices.get(alice), first, commit);
  assert.deepEqual(await pending(devices.get(alice), first), []);
  assert.equal((await state(first)).transition_pending, false);
  assert.equal(await status(devices.get(alice), first), null);
  assert.equal((await send(devices.get(alice), first,
    "cccc0000-0000-0000-0000-000000000000", setup.revision + 1, aliceOnly, 5, 2)).rows.length, 1,
  "the retained one-account successor can publish encrypted wires after native rekey");
  await as(bob);
  assert.equal(await status(devices.get(bob), first), "left", "old consent cannot be lost by rekey");
  assert.equal((await db.query("select count(*)::integer as n from messages where conversation_id=$1", [first])).rows[0].n,
    0, "there is no plaintext system message");
  // A fresh, authenticated rejoin to the SAME group must erase old leave consent; a past
  // immediate exit cannot authorize removing the newly admitted membership again.
  await db.query("insert into friendships(requester_id,addressee_id,status) values($1,$2,'accepted')",
    [alice, bob]);
  await db.query("select publish_mls_key_packages($1,$2::jsonb)", [devices.get(bob),
    JSON.stringify([{ package_ref: key(112), key_package: wire(112), expires_at: expiry }])]);
  await as(alice);
  const planned = (await db.query("select * from plan_mls_group_addition($1,$2,$3)",
    [devices.get(alice), first, bob])).rows[0];
  const rejoinCommit = "eeee3333-0000-0000-0000-000000000000";
  assert.equal((await db.query(
    "select add_mls_group_member($1,$2,$3,2::bigint,$4,$5,$6::jsonb) as ok",
    [devices.get(alice), first, rejoinCommit, setup.revision + 1,
      bob, JSON.stringify(planned.to_roster)])).rows[0].ok, true);
  assert.equal((await db.query("select count(*)::integer as n from mls_group_immediate_leaves where conversation_id=$1",
    [first])).rows[0].n, 0, "rejoin clears the old exit proof with its own consent");
  const newBob = planned.to_roster.find(row => row.user_id === bob);
  const claim = (await db.query(
    "select * from claim_mls_epoch_key_package($1,$2,$3,2::bigint,$4,$5,$6,$7)",
    [devices.get(alice), first, rejoinCommit, bob, devices.get(bob),
      newBob.revision, newBob.signature_key])).rows[0];
  await db.query("select * from publish_mls_epoch_commit($1,$2,$3,2::bigint,$4,$5,$6::jsonb,$7,$8::jsonb,$9,1::smallint)",
    [devices.get(alice), first, rejoinCommit, groupId(5), setup.revision + 2,
      JSON.stringify(planned.to_roster), wire(10), JSON.stringify([
        { user_id: bob, device_id: devices.get(bob), package_ref: claim.package_ref },
      ]), wire(11)]);
  await as(bob);
  await db.query("select ack_mls_epoch_welcome($1,$2,$3)", [first, rejoinCommit, devices.get(bob)]);
  await as(alice);
  await activate(devices.get(alice), first, rejoinCommit);
  await as(bob);
  assert.equal(await status(devices.get(bob), first), null, "the new membership has no old leave consent");

  const batch = await bootstrap(second, [alice, bob, carol], 6);
  await as(bob);
  assert.equal(await request(devices.get(bob), second), "left");
  await as(carol);
  assert.equal(await request(devices.get(carol), second), "left",
    "a second user can also leave before the first peer opens the app");
  await as(alice);
  assert.deepEqual(await pending(devices.get(alice), second), [bob, carol]);
  assert.equal((await state(second)).transition_pending, true);
  assert.equal(await version(second), batch.revision + 2);
  const alone = batch.initial.filter(member => member.user_id === alice);
  const batchCommit = "eeee1111-0000-0000-0000-000000000000";
  await fails(reserve(devices.get(alice), second, batchCommit, batch.revision,
    batch.initial.filter(member => member.user_id !== bob)), "ML017");
  assert.equal((await reserve(devices.get(alice), second, batchCommit, batch.revision, alone)).rows[0].ok, true);
  await publish(devices.get(alice), second, batchCommit, batch.revision + 2, alone, 6);
  await activate(devices.get(alice), second, batchCommit);
  await as(carol);
  assert.equal(await status(devices.get(carol), second), "left");
  await as(alice);
  assert.equal((await state(second)).epoch, 2);
  assert.equal(await request(devices.get(alice), second), "left",
    "a clean one-account successor still uses the original singleton shutdown");
  assert.equal(await status(devices.get(alice), second), "left");

  const closing = await bootstrap(third, [alice, bob, carol], 7);
  await as(bob);
  assert.equal(await request(devices.get(bob), third), "left");
  await as(carol);
  assert.equal(await request(devices.get(carol), third), "left");
  await as(alice);
  assert.equal(await request(devices.get(alice), third), "left",
    "the final participant can close even while earlier exits have not been rekeyed");
  assert.equal((await db.query("select count(*)::integer as n from conversation_participants where conversation_id=$1", [third])).rows[0].n, 0);
  assert.equal((await db.query("select count(*)::integer as n from mls_epoch_commits where conversation_id=$1", [third])).rows[0].n,
    0, "no fabricated zero-leaf Commit");
  assert.equal((await db.query("select epoch,roster from mls_conversation_sessions where conversation_id=$1", [third])).rows[0].roster.length,
    closing.initial.length, "the historical MLS snapshot is not rolled back or forged");
  await as(bob);
  assert.equal(await status(devices.get(bob), third), "left");
  await as(alice);
  assert.equal(await status(devices.get(alice), third), "left");

  await bootstrap(fourth, [alice, bob], 8);
  // A request that was already pending on the previous installed schema can be completed
  // on the upgraded server without asking the user to consent or wait a second time.
  await db.query("insert into mls_group_leave_requests(conversation_id,requester_id) values($1,$2)",
    [fourth, alice]);
  assert.equal(await status(devices.get(alice), fourth), "pending");
  assert.equal(await finish(devices.get(alice), fourth), "left");
  assert.equal(await status(devices.get(alice), fourth), "left");
  await fails(db.query("insert into mls_group_immediate_leaves(conversation_id,member_id,from_epoch,from_revision,from_roster) values($1,$2,1,1,'[]'::jsonb)",
    [fourth, bob]), "23503", "a nonexistent consent cannot create an exit record");

  const conflict = await bootstrap(fifth, [alice, bob], 9);
  await as(bob);
  assert.equal(await request(devices.get(bob), fifth), "left");
  await as(alice);
  const pendingCommit = "eeee2222-0000-0000-0000-000000000000";
  assert.equal((await reserve(devices.get(alice), fifth, pendingCommit, conflict.revision,
    conflict.initial.filter(member => member.user_id === alice))).rows[0].ok, true);
  assert.equal(await request(devices.get(alice), fifth), "left",
    "the last account never waits for an already reserved peer rekey");
  assert.equal((await db.query("select count(*)::integer as n from conversation_participants where conversation_id=$1", [fifth])).rows[0].n, 0);
  await fails(publish(devices.get(alice), fifth, pendingCommit, conflict.revision + 1,
    conflict.initial.filter(member => member.user_id === alice), 9), "ML006",
  "a former member cannot publish an abandoned pending Commit after terminal shutdown");
  assert.equal(await status(devices.get(alice), fifth), "left");
  const published = await bootstrap(seventh, [alice, bob], 3);
  await as(bob);
  assert.equal(await request(devices.get(bob), seventh), "left");
  await as(alice);
  const publishedCommit = "eeee5555-0000-0000-0000-000000000000";
  const selfOnly = published.initial.filter(member => member.user_id === alice);
  assert.equal((await reserve(devices.get(alice), seventh, publishedCommit,
    published.revision, selfOnly)).rows[0].ok, true);
  await publish(devices.get(alice), seventh, publishedCommit, published.revision + 1, selfOnly, 3);
  assert.equal(await request(devices.get(alice), seventh), "left",
    "the final member never needs to ACK an in-flight Commit for an empty group");
  await fails(db.query("select activate_mls_epoch_commit($1,$2,$3)",
    [devices.get(alice), seventh, publishedCommit]), "ML006");
  assert.equal(await status(devices.get(alice), seventh), "left");
  assert.equal((await db.query("select epoch from mls_conversation_sessions where conversation_id=$1",
    [seventh])).rows[0].epoch, 1, "a dead group cannot pretend to activate a Commit");

  const oldQueue = await bootstrap(eighth, [alice, bob], 2);
  await db.query("insert into mls_group_leave_requests(conversation_id,requester_id) values($1,$2)",
    [eighth, bob]); // Before the new migration this was a pending multi-member request.
  const oldCommit = "eeee6666-0000-0000-0000-000000000000";
  const withoutBob = oldQueue.initial.filter(member => member.user_id === alice);
  assert.equal((await db.query(
    "select remove_mls_group_member($1,$2,$3,1::bigint,$4,$5,$6::jsonb) as ok",
    [devices.get(alice), eighth, oldCommit, oldQueue.revision, bob,
      JSON.stringify(withoutBob)])).rows[0].ok, true);
  await as(bob);
  assert.equal(await status(devices.get(bob), eighth), "left",
    "an older peer mutation already revoked server access before MLS activation");
  await as(alice);
  assert.equal(await request(devices.get(alice), eighth), "left",
    "the final account can close even with an older in-flight peer Commit");
  assert.equal(await status(devices.get(alice), eighth), "left");

  const promoted = await bootstrap(sixth, [alice, bob], 4);
  assert.equal(await request(devices.get(alice), sixth), "left");
  assert.equal((await db.query("select role from conversation_participants where conversation_id=$1 and user_id=$2",
    [sixth, bob])).rows[0].role, "admin", "the last admin promotes a remaining member atomically");
  await as(bob);
  assert.deepEqual(await pending(devices.get(bob), sixth), [alice]);
  const promotedCommit = "eeee4444-0000-0000-0000-000000000000";
  const bobOnly = promoted.initial.filter(member => member.user_id === bob);
  assert.equal((await reserve(devices.get(bob), sixth, promotedCommit, promoted.revision, bobOnly)).rows[0].ok, true);
  await publish(devices.get(bob), sixth, promotedCommit, promoted.revision + 1, bobOnly, 4);
  await activate(devices.get(bob), sixth, promotedCommit);
  await as(alice);
  assert.equal(await status(devices.get(alice), sixth), "left");
  const direct = "dddddddd-0000-0000-0000-000000000000";
  await db.query("insert into conversations(id,kind) values($1,'direct')", [direct]);
  await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)", [direct, alice]);
  assert.deepEqual(await pending(devices.get(alice), direct), [], "a direct chat is not a group exit queue");
  console.log("MLS immediate self-leave: atomic revoke, frozen sends, batch rekey, final shutdown, retries and denials OK");
} finally {
  await db.close();
}
