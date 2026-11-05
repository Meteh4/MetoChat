import assert from "node:assert/strict";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Real RPCs, synthetic bytes: SQL tests delivery, authorization and liveness, NOT native
// OpenMLS joins, signatures, decryption, an authenticated human or device acceptance.
const db = await createMlsDb({ withCommits: true });
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const carol = "33333333-3333-3333-3333-333333333333";
const aliceSession = "44444444-4444-4444-4444-444444444444";
const bobSession = "55555555-5555-5555-5555-555555555555";
const carolSession = "66666666-6666-6666-6666-666666666666";
const newBobSession = "77777777-7777-7777-7777-777777777777";
const aliceDevice = "alice-phone-01";
const bobDevice = "bob-phone-01";
const carolDevice = "carol-phone-01";
const newBobDevice = "bob-tablet-02";
const direct = { id: "88888888-8888-8888-8888-888888888888", kind: "direct",
  groupId: 8, bootstrap: "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
  first: "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb1",
  second: "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2",
  firstApp: "cccccccc-cccc-cccc-cccc-ccccccccccc1",
  secondApp: "cccccccc-cccc-cccc-cccc-ccccccccccc2",
  lastApp: "cccccccc-cccc-cccc-cccc-ccccccccccc3" };
const group = { id: "99999999-9999-9999-9999-999999999999", kind: "group",
  groupId: 9, bootstrap: "dddddddd-dddd-dddd-dddd-dddddddddddd",
  first: "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeee1",
  addition: "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeee2",
  lastApp: "cccccccc-cccc-cccc-cccc-ccccccccccc4" };
const key = (n) => Buffer.alloc(32, n).toString("base64");
const wire = (n) => Buffer.alloc(64, n).toString("base64");
const expires = new Date(Date.now() + 86_400_000).toISOString();
const identity = [
  { user: alice, session: aliceSession, device: aliceDevice, signing: key(1) },
  { user: bob, session: bobSession, device: bobDevice, signing: key(2) },
  { user: carol, session: carolSession, device: carolDevice, signing: key(3) },
];
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
};
const fails = (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});
const roster = async (chat) => (await db.query(
  "select current_mls_wire_roster($1) as roster", [chat.id])).rows[0].roster;
const state = async (chat) => (await db.query(
  "select * from get_mls_conversation_state($1)", [chat.id])).rows[0];
const pending = (chat, device) => db.query(
  "select * from get_mls_pending_commit_inbox($1) where conversation_id=$2", [device, chat.id]);
const events = (chat, device, after = null) => db.query(
  "select * from get_mls_epoch_events_after($1,$2,$3::bigint,50)",
  [chat.id, device, after]);
const ackCommit = (chat, commit, device) => db.query(
  "select ack_mls_epoch_commit($1,$2,$3)", [chat.id, commit, device]);
const activate = (chat, commit) => db.query(
  "select activate_mls_epoch_commit($1,$2,$3) as active",
  [aliceDevice, chat.id, commit]);
const send = (chat, id, epoch, n) => db.query(
  "select * from send_mls_application_message($1,$2,$3,$4,$5,1,$6::jsonb,$7,1::smallint)",
  [aliceDevice, chat.id, id, key(chat.groupId), epoch, JSON.stringify(chat.roster), wire(n)]);
const rotation = (chat, id, epoch, n) => db.query(
  "select * from publish_mls_epoch_commit($1,$2,$3,$4,$5,1,$6::jsonb,$7,'[]'::jsonb,null,1::smallint)",
  [aliceDevice, chat.id, id, epoch, key(chat.groupId), JSON.stringify(chat.roster), wire(n)]);

async function bootstrap(chat, targets, acknowledgeTargets) {
  await db.query(
    "insert into conversations(id,kind,mls_from_creation,group_sender_key_version) values($1,$2,true,1)",
    [chat.id, chat.kind]);
  for (const account of [identity[0], ...targets]) {
    await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)",
      [chat.id, account.user]);
  }
  for (const [i, account] of targets.entries()) {
    await as(account.user, account.session);
    await db.query("select publish_mls_key_packages($1,$2::jsonb)",
      [account.device, JSON.stringify([{ package_ref: key(chat.groupId * 10 + i),
        key_package: wire(chat.groupId * 10 + i), expires_at: expires }])]);
  }
  await as(alice, aliceSession);
  chat.roster = await roster(chat);
  const welcomeTargets = [];
  for (const [i, account] of targets.entries()) {
    const entry = chat.roster.find((member) => member.user_id === account.user &&
      member.device_id === account.device);
    assert.ok(entry, "every recipient is in the complete published roster");
    const claimed = (await db.query(
      "select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
      [aliceDevice, chat.id, chat.bootstrap, account.user, account.device,
        entry.revision, account.signing])).rows[0];
    assert.equal(claimed.package_ref, key(chat.groupId * 10 + i));
    welcomeTargets.push({ user_id: account.user, device_id: account.device,
      package_ref: claimed.package_ref });
  }
  await db.query(
    "select * from publish_mls_initial_welcome($1,$2,$3,$4,1,$5::jsonb,$6::jsonb,$7,1::smallint)",
    [aliceDevice, chat.id, chat.bootstrap, key(chat.groupId),
      JSON.stringify(chat.roster), JSON.stringify(welcomeTargets), wire(chat.groupId)]);
  for (const account of acknowledgeTargets) {
    await as(account.user, account.session);
    await db.query("select ack_mls_initial_welcome($1,$2,$3)",
      [chat.id, chat.bootstrap, account.device]);
  }
  await as(alice, aliceSession);
  assert.equal((await db.query(
    "select activate_mls_initial_conversation($1,$2,$3) as active",
    [aliceDevice, chat.id, chat.bootstrap])).rows[0].active, true);
}

try {
  await db.query("insert into profiles(id) values($1),($2),($3)", [alice, bob, carol]);
  for (const account of identity) {
    await db.query("insert into auth.sessions(id,user_id) values($1,$2)",
      [account.session, account.user]);
    await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3)",
      [account.user, account.session, account.device]);
    await as(account.user, account.session);
    await db.query("select register_mls_device($1,$2)", [account.device, account.signing]);
  }
  // Even an initial target that has NEVER come online can receive its immutable Welcome
  // after successive same-membership rotations. The author cannot forge that device's ACK.
  await bootstrap(direct, [identity[1]], []);
  await bootstrap(group, [identity[1], identity[2]], [identity[1], identity[2]]);
  await as(alice, aliceSession);
  const firstSent = (await send(direct, direct.firstApp, 1, 30)).rows[0];
  await rotation(direct, direct.first, 1, 31);
  await fails(activate(direct, direct.first), "ML035", "the author has not ACKed natively");
  await fails(send(direct, "cccccccc-cccc-cccc-cccc-ccccccccccc5", 1, 32), "ML037");
  await ackCommit(direct, direct.first, aliceDevice);
  // Fixture-only tampering: neither a deleted offline row nor a same-count substitution
  // for the author's exact receipt may authorize early activation.
  await db.exec("begin");
  await db.query("delete from mls_epoch_commit_recipients where conversation_id=$1 and from_epoch=1 and user_id=$2",
    [direct.id, bob]);
  await fails(activate(direct, direct.first), "ML035");
  await db.exec("rollback");
  await db.exec("begin");
  await db.query("delete from mls_epoch_commit_recipients where conversation_id=$1 and from_epoch=1 and user_id=$2",
    [direct.id, bob]);
  await db.query("insert into mls_epoch_commit_recipients(conversation_id,from_epoch,user_id,device_id,acknowledged_at) values($1,1,$2,$3,now())",
    [direct.id, carol, carolDevice]);
  await fails(activate(direct, direct.first), "ML035", "count-preserving recipient substitution");
  await db.exec("rollback");
  await db.exec("begin");
  await db.query("delete from mls_epoch_commit_recipients where conversation_id=$1 and from_epoch=1 and user_id=$2",
    [direct.id, alice]);
  await db.query("insert into mls_epoch_commit_recipients(conversation_id,from_epoch,user_id,device_id,acknowledged_at) values($1,1,$2,$3,now())",
    [direct.id, carol, carolDevice]);
  await fails(activate(direct, direct.first), "ML035");
  await db.exec("rollback");
  assert.equal((await activate(direct, direct.first)).rows[0].active, true);
  assert.equal((await activate(direct, direct.first)).rows[0].active, true);
  assert.equal((await state(direct)).epoch, 2);
  assert.equal((await db.query("select count(*)::int as n from mls_epoch_commit_recipients where conversation_id=$1 and from_epoch=1 and acknowledged_at is null",
    [direct.id])).rows[0].n, 1, "activation never manufactures Bob's native receipt");
  const secondSent = (await send(direct, direct.secondApp, 2, 33)).rows[0];
  await rotation(direct, direct.second, 2, 34);
  await ackCommit(direct, direct.second, aliceDevice);
  await db.exec("set role authenticated");
  assert.equal((await activate(direct, direct.second)).rows[0].active, true,
    "the real authenticated role can activate only after the author's receipt");
  await db.exec("reset role");
  assert.equal((await state(direct)).epoch, 3);
  await as(bob, bobSession);
  const initial = (await db.query("select * from get_mls_initial_welcome_inbox($1)",
    [bobDevice])).rows.filter((row) => row.conversation_id === direct.id);
  assert.equal(initial.length, 1, "unchanged roster keeps the original encrypted Welcome available");
  assert.equal(initial[0].bootstrap_id, direct.bootstrap);
  const ordered = (await events(direct, bobDevice)).rows;
  assert.deepEqual(ordered.map((row) => row.event_type),
    ["application", "commit", "application", "commit"]);
  assert.equal(ordered[0].application_message.id, firstSent.id);
  assert.equal(ordered[2].application_message.id, secondSent.id);
  assert.deepEqual(ordered.filter((row) => row.event_type === "commit")
    .map((row) => row.epoch_commit.commit_id), [direct.first, direct.second]);
  assert.deepEqual((await pending(direct, bobDevice)).rows.map((row) => row.commit_id),
    [direct.second, direct.first], "newest-first hint is separate from ordered native replay");
  // SQL ACKs are fixture stand-ins for native-success-first calls; this test does not claim
  // a real recipient has opened or decrypted any of the rows above.
  await db.query("select ack_mls_initial_welcome($1,$2,$3)",
    [direct.id, direct.bootstrap, bobDevice]);
  await ackCommit(direct, direct.first, bobDevice);
  await ackCommit(direct, direct.second, bobDevice);
  assert.deepEqual((await pending(direct, bobDevice)).rows, []);
  await as(alice, aliceSession);
  const lastSent = (await send(direct, direct.lastApp, 3, 35)).rows[0];
  await as(bob, bobSession);
  assert.equal((await events(direct, bobDevice, ordered.at(-1).delivery_order)).rows[0]
    .application_message.id, lastSent.id);

  // A three-person group likewise allows an unchanged-roster self-update with TWO retained
  // offline recipients. In contrast, a device ADD remains all-ACK-gated for both the retained
  // members' Commit and the new installation's targeted Welcome.
  await as(alice, aliceSession);
  await rotation(group, group.first, 1, 40);
  await fails(activate(group, group.first), "ML035");
  await ackCommit(group, group.first, aliceDevice);
  assert.equal((await activate(group, group.first)).rows[0].active, true);
  assert.equal((await state(group)).epoch, 2);
  await db.query("insert into auth.sessions(id,user_id) values($1,$2)", [newBobSession, bob]);
  await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3)",
    [bob, newBobSession, newBobDevice]);
  await as(bob, newBobSession);
  await db.query("select register_mls_device($1,$2)", [newBobDevice, key(4)]);
  await db.query("select publish_mls_key_packages($1,$2::jsonb)",
    [newBobDevice, JSON.stringify([{ package_ref: key(99), key_package: wire(99),
      expires_at: expires }])]);
  await as(alice, aliceSession);
  const enlarged = await roster(group);
  const target = enlarged.find((entry) => entry.user_id === bob &&
    entry.device_id === newBobDevice);
  const claimed = (await db.query(
    "select * from claim_mls_epoch_key_package($1,$2,$3,2,$4,$5,$6,$7)",
    [aliceDevice, group.id, group.addition, bob, newBobDevice,
      target.revision, target.signature_key])).rows[0];
  assert.equal(claimed.package_ref, key(99));
  await db.query(
    "select * from publish_mls_epoch_commit($1,$2,$3,2,$4,1,$5::jsonb,$6,$7::jsonb,$8,1::smallint)",
    [aliceDevice, group.id, group.addition, key(group.groupId), JSON.stringify(enlarged), wire(41),
      JSON.stringify([{ user_id: bob, device_id: newBobDevice, package_ref: claimed.package_ref }]),
      wire(42)]);
  await ackCommit(group, group.addition, aliceDevice);
  await fails(activate(group, group.addition), "ML035", "unacknowledged Welcome blocks additions");
  await as(bob, newBobSession);
  await db.query("select ack_mls_epoch_welcome($1,$2,$3)",
    [group.id, group.addition, newBobDevice]);
  await as(alice, aliceSession);
  await fails(activate(group, group.addition), "ML035", "retained group devices still need ACKs");
  await as(bob, bobSession);
  assert.deepEqual((await pending(group, bobDevice)).rows.map((row) => row.commit_id),
    [group.addition, group.first]);
  await ackCommit(group, group.first, bobDevice);
  await ackCommit(group, group.addition, bobDevice);
  await as(carol, carolSession);
  await ackCommit(group, group.first, carolDevice);
  await ackCommit(group, group.addition, carolDevice);
  await as(alice, aliceSession);
  await db.exec("begin");
  await db.query("update mls_epoch_welcome_recipients set package_ref=$1 where conversation_id=$2 and from_epoch=2 and device_id=$3",
    [key(100), group.id, newBobDevice]);
  await fails(activate(group, group.addition), "ML035", "target package substitution");
  await db.exec("rollback");
  assert.equal((await activate(group, group.addition)).rows[0].active, true);
  assert.equal((await state(group)).epoch, 3);
  group.roster = enlarged;
  const groupSent = (await send(group, group.lastApp, 3, 43)).rows[0];
  await as(carol, carolSession);
  assert.equal((await events(group, carolDevice)).rows.at(-1).application_message.id,
    groupSent.id, "the server routes post-join wire after the ordered Commit backlog");
  await db.exec("set role anon");
  await fails(activate(group, group.addition), "42501");
  await db.exec("reset role");
  console.log("MLS offline same-roster rotations, late initial Welcome and changed-member ACK gate SQL tests passed");
} finally {
  await db.close();
}
