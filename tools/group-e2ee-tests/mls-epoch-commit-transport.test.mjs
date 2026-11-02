import assert from "node:assert/strict";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Opaque, NON-MLS placeholder bytes: these tests prove SQL ordering, targeting and bounds,
// never OpenMLS validity, actual device persistence, RLS concurrency or native trust.
const db = await createMlsDb({ withCommits: true });
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const outsider = "33333333-3333-3333-3333-333333333333";
const group = "44444444-4444-4444-4444-444444444444";
const aliceSession = "55555555-5555-5555-5555-555555555555";
const aliceTabletSession = "66666666-6666-6666-6666-666666666666";
const bobSession = "77777777-7777-7777-7777-777777777777";
const outsiderSession = "88888888-8888-8888-8888-888888888888";
const bootstrap = "99999999-9999-9999-9999-999999999999";
const epochTwo = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
const epochThree = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
const epochFour = "cccccccc-cccc-cccc-cccc-cccccccccccc";
const epochFive = "dddddddd-dddd-dddd-dddd-dddddddddddd";
const epochSix = "ffffffff-ffff-ffff-ffff-ffffffffffff";
const otherCommit = "10101010-1010-1010-1010-101010101010";
const bobTabletSession = "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee";
const aliceDevice = "alice-phone-01";
const aliceTablet = "alice-tablet-02";
const bobDevice = "bob-phone-01";
const bobTablet = "bob-tablet-02";
const outsiderDevice = "outsider-01";
const key = (n) => Buffer.alloc(32, n).toString("base64");
const wire = (n) => Buffer.alloc(64, n).toString("base64");
const groupId = key(4);
const expiresAt = new Date(Date.now() + 2 * 86400_000).toISOString();
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
};
const fails = (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});
const roster = async () => (await db.query("select current_mls_wire_roster($1) as roster", [group])).rows[0].roster;
const state = async () => (await db.query("select * from get_mls_conversation_state($1)", [group])).rows[0];
const publishPackage = (device, ref) => db.query("select publish_mls_key_packages($1,$2::jsonb)",
  [device, JSON.stringify([{ package_ref: ref, key_package: wire(30), expires_at: expiresAt }])]);
const initialClaim = (user, device, revision, signature) => db.query(
  "select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
  [aliceDevice, group, bootstrap, user, device, revision, signature]);
const claim = (id, epoch, user, device, revision, signature) => db.query(
  "select * from claim_mls_epoch_key_package($1,$2,$3,$4,$5,$6,$7,$8)",
  [aliceDevice, group, id, epoch, user, device, revision, signature]);
const send = (id, epoch, toRoster, n, sender = aliceDevice) => db.query(
  "select * from send_mls_application_message($1,$2,$3,$4,$5,$6,$7::jsonb,$8,1::smallint)",
  [sender, group, id, groupId, epoch, 1, JSON.stringify(toRoster), wire(n)]);
const post = (id, epoch, toRoster, n, { targets = [], welcome = null,
  senderDevice = aliceDevice, groupKey = groupId, revision = 1, version = 1 } = {}) => db.query(
  "select * from publish_mls_epoch_commit($1,$2,$3,$4,$5,$6,$7::jsonb,$8,$9::jsonb,$10,$11::smallint)",
  [senderDevice, group, id, epoch, groupKey, revision, JSON.stringify(toRoster), wire(n),
    JSON.stringify(targets), welcome, version]);
const activate = (id, sender = aliceDevice) => db.query(
  "select activate_mls_epoch_commit($1,$2,$3) as active", [sender, group, id]);
const ack = (id, device, welcome = false) => db.query(
  `select ${welcome ? "ack_mls_epoch_welcome" : "ack_mls_epoch_commit"}($1,$2,$3) as ack`,
  [group, id, device]);
const events = (device, after = null, limit = 50) => db.query(
  "select * from get_mls_epoch_events_after($1,$2,$3::bigint,$4)",
  [group, device, after, limit]);
const oldFeed = (after = null) => db.query(
  "select * from get_mls_application_messages_after($1,$2::bigint,50)", [group, after]);
const welcome = (id, device) => db.query("select * from get_mls_epoch_welcome($1,$2,$3)",
  [group, id, device]);
const pendingInbox = (device, beforeTime = null, beforeId = null, limit = 50) => db.query(
  "select * from get_mls_pending_commit_inbox($1,$2::timestamptz,$3::uuid,$4)",
  [device, beforeTime, beforeId, limit]);
const mediaPath = (user) => `${group}/${user}/${bootstrap}/0.bin`;

try {
  await db.query("insert into profiles(id) values($1),($2),($3)", [alice, bob, outsider]);
  await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4),($5,$6),($7,$8)",
    [aliceSession, alice, aliceTabletSession, alice, bobSession, bob, outsiderSession, outsider]);
  await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3),($4,$5,$6),($7,$8,$9),($10,$11,$12)",
    [alice, aliceSession, aliceDevice, alice, aliceTabletSession, aliceTablet,
      bob, bobSession, bobDevice, outsider, outsiderSession, outsiderDevice]);
  await db.query("insert into conversations(id,mls_from_creation,group_sender_key_version) values($1,true,1)", [group]);
  await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2),($1,$3)",
    [group, alice, bob]);
  await as(alice, aliceSession);
  await db.query("select register_mls_device($1,$2)", [aliceDevice, key(1)]);
  await as(alice, aliceTabletSession);
  await db.query("select register_mls_device($1,$2)", [aliceTablet, key(2)]);
  await publishPackage(aliceTablet, key(7));
  await as(bob, bobSession);
  await db.query("select register_mls_device($1,$2)", [bobDevice, key(3)]);
  await publishPackage(bobDevice, key(8));
  await as(outsider, outsiderSession);
  await db.query("select register_mls_device($1,$2)", [outsiderDevice, key(5)]);
  await as(alice, aliceSession);
  const initialRoster = await roster();
  const first = (await initialClaim(alice, aliceTablet, 2, key(2))).rows[0];
  const second = (await initialClaim(bob, bobDevice, 1, key(3))).rows[0];
  const initialTargets = [
    { user_id: alice, device_id: aliceTablet, package_ref: first.package_ref },
    { user_id: bob, device_id: bobDevice, package_ref: second.package_ref },
  ];
  await db.query("select * from publish_mls_initial_welcome($1,$2,$3,$4,1,$5::jsonb,$6::jsonb,$7,1::smallint)",
    [aliceDevice, group, bootstrap, groupId, JSON.stringify(initialRoster),
      JSON.stringify(initialTargets), wire(11)]);
  await as(alice, aliceTabletSession);
  await db.query("select ack_mls_initial_welcome($1,$2,$3)", [group, bootstrap, aliceTablet]);
  await as(bob, bobSession);
  await db.query("select ack_mls_initial_welcome($1,$2,$3)", [group, bootstrap, bobDevice]);
  await as(alice, aliceSession);
  assert.equal((await db.query("select activate_mls_initial_conversation($1,$2,$3) as active",
    [aliceDevice, group, bootstrap])).rows[0].active, true);
  assert.deepEqual((await state()).roster, initialRoster);
  await as(outsider, outsiderSession);
  await fails(state(), "ML006"); // The frozen predecessor is participant-scoped.
  await as(alice, aliceSession);

  const app1 = (await send("00000000-0000-0000-0000-000000000001", 1, initialRoster, 12)).rows[0];
  await fails(post(epochTwo, 3, initialRoster, 14), "ML015");
  await fails(post(epochTwo, 1, initialRoster, 14, { groupKey: key(13) }), "ML015");
  await fails(post(epochTwo, 1, initialRoster, 14, { version: 2 }), "ML030");
  await fails(post(epochTwo, 1, initialRoster, 14, { targets: [{ user_id: bob, device_id: bobDevice, package_ref: key(7) }] }), "ML033");
  await fails(db.query("update mls_conversation_sessions set epoch=2 where conversation_id=$1", [group]), "ML036");
  const rotated = (await post(epochTwo, 1, initialRoster, 14)).rows[0];
  assert.equal(rotated.to_epoch, 2);
  assert.ok(rotated.delivery_order > app1.delivery_order);
  // The retained installation finds ONLY its pending ID while the chat is closed. A hint
  // neither exposes signed bytes nor marks the native/relay ACK; the old send remains blocked.
  const ownHint = (await pendingInbox(aliceDevice, null, null, 1)).rows[0];
  assert.deepEqual(Object.keys(ownHint), ["conversation_id", "commit_id", "created_at", "delivery_order"]);
  assert.equal(ownHint.conversation_id, group);
  assert.equal(ownHint.commit_id, epochTwo);
  assert.equal(ownHint.delivery_order, rotated.delivery_order);
  assert.deepEqual((await pendingInbox(aliceDevice, ownHint.created_at, epochTwo, 1)).rows, []);
  await fails(pendingInbox(aliceTablet), "ML002");
  await fails(pendingInbox(aliceDevice, ownHint.created_at), "ML026");
  await fails(pendingInbox(aliceDevice, null, null, 0), "ML026");
  await fails(pendingInbox(aliceDevice, null, null, 101), "ML026");
  await as(alice, aliceTabletSession);
  assert.equal((await pendingInbox(aliceTablet)).rows[0].commit_id, epochTwo);
  await as(outsider, outsiderSession);
  assert.deepEqual((await pendingInbox(outsiderDevice)).rows, []);
  await fails(pendingInbox(aliceDevice), "ML002");
  await as(alice, aliceSession);
  assert.equal((await post(epochTwo, 1, initialRoster, 14)).rows[0].delivery_order, rotated.delivery_order);
  assert.equal((await db.query("select * from confirm_mls_epoch_commit($1,$2,$3)",
    [group, epochTwo, aliceDevice])).rows[0].commit_wire, wire(14));
  await fails(post(epochTwo, 1, initialRoster, 15), "ML032");
  await fails(post(epochThree, 1, initialRoster, 16), "ML015");
  await fails(send("00000000-0000-0000-0000-000000000002", 1, initialRoster, 18), "ML037");
  await fails(db.query("insert into mls_application_messages(conversation_id,sender_id,sender_device_id,client_id,group_id,epoch,membership_revision,wire_version,wire,roster) values($1,$2,$3,$4,$5,1,1,1,$6,$7::jsonb)",
    [group, alice, aliceDevice, "00000000-0000-0000-0000-000000000003", groupId, wire(19), JSON.stringify(initialRoster)]), "ML037");
  assert.equal((await send(app1.client_id, 1, initialRoster, 12)).rows[0].delivery_order, app1.delivery_order);
  await fails(oldFeed(app1.delivery_order), "ML038");
  await fails(oldFeed(rotated.delivery_order), "ML038"); // A forged advanced cursor is not native proof.
  await fails(activate(epochTwo), "ML035");
  const page1 = (await events(aliceDevice, null, 1)).rows;
  assert.equal(page1[0].event_type, "application");
  assert.equal(page1[0].application_message.id, app1.id);
  const page2 = (await events(aliceDevice, page1[0].delivery_order, 1)).rows;
  assert.equal(page2[0].event_type, "commit");
  assert.equal(page2[0].epoch_commit.commit_wire, wire(14));
  assert.equal(page2[0].epoch_commit.welcome_wire, undefined);
  assert.equal(page2[0].epoch_commit.welcome_recipients, undefined);
  await fails(events(aliceDevice, 0), "ML028");
  await fails(events(aliceDevice, null, 101), "ML028");
  await as(outsider, outsiderSession);
  await fails(events(outsiderDevice), "ML006");
  await fails(ack(epochTwo, outsiderDevice), "ML006");
  await fails(welcome(epochTwo, outsiderDevice), "ML006");
  await as(bob, bobSession);
  assert.equal((await events(bobDevice, app1.delivery_order)).rows[0].event_type, "commit");
  await fails(ack(epochTwo, aliceTablet), "ML002");
  assert.equal((await pendingInbox(bobDevice)).rows[0].commit_id, epochTwo);
  assert.equal((await ack(epochTwo, bobDevice)).rows[0].ack, true);
  assert.deepEqual((await pendingInbox(bobDevice)).rows, [], "a durable recipient ACK clears only its inbox");
  assert.equal((await ack(epochTwo, bobDevice)).rows[0].ack, true);
  await as(alice, aliceTabletSession);
  await ack(epochTwo, aliceTablet);
  assert.deepEqual((await pendingInbox(aliceTablet)).rows, []);
  await as(alice, aliceSession);
  assert.equal((await pendingInbox(aliceDevice)).rows[0].commit_id, epochTwo);
  await fails(activate(epochTwo), "ML035"); // The author must also merge + ACK locally.
  await ack(epochTwo, aliceDevice);
  assert.equal((await activate(epochTwo)).rows[0].active, true);
  assert.equal((await activate(epochTwo)).rows[0].active, true);
  assert.equal((await state()).epoch, 2);
  assert.deepEqual((await pendingInbox(aliceDevice)).rows, []);
  await fails(db.query("update mls_conversation_sessions set epoch=4 where conversation_id=$1", [group]), "ML036");
  await fails(send("00000000-0000-0000-0000-000000000004", 1, initialRoster, 20), "ML015");
  const app2 = (await send("00000000-0000-0000-0000-000000000005", 2, initialRoster, 21)).rows[0];
  assert.ok(app2.delivery_order > rotated.delivery_order);
  await fails(db.query("insert into mls_application_messages(conversation_id,sender_id,sender_device_id,client_id,group_id,epoch,membership_revision,wire_version,wire,roster) values($1,$2,$3,$4,$5,1,1,1,$6,$7::jsonb)",
    [group, alice, aliceDevice, "00000000-0000-0000-0000-00000000000b", groupId, wire(22), JSON.stringify(initialRoster)]), "ML015");
  assert.equal((await events(aliceDevice, rotated.delivery_order)).rows[0].application_message.id, app2.id);
  await fails(oldFeed(app1.delivery_order), "ML038");

  // A new installation consumes its OWN bound KeyPackage; existing devices process the
  // Commit in order. A same-account old device cannot read the new device's Welcome.
  await db.query("insert into auth.sessions(id,user_id) values($1,$2)", [bobTabletSession, bob]);
  await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3)",
    [bob, bobTabletSession, bobTablet]);
  await as(bob, bobTabletSession);
  await db.query("select register_mls_device($1,$2)", [bobTablet, key(6)]);
  await publishPackage(bobTablet, key(9));
  await as(alice, aliceSession);
  const addedRoster = await roster();
  assert.equal(addedRoster.length, 4);
  await fails(send("00000000-0000-0000-0000-000000000006", 2, initialRoster, 22), "ML017");
  await fails(claim(epochThree, 2, bob, bobDevice, 2, key(3)), "ML007");
  await fails(claim(epochThree, 1, bob, bobTablet, 2, key(6)), "ML015");
  const bobRevision = addedRoster.find((entry) => entry.device_id === bobTablet).revision;
  await fails(claim(epochThree, 2, bob, bobTablet, bobRevision - 1, key(6)), "ML007");
  const newClaim = (await claim(epochThree, 2, bob, bobTablet, bobRevision, key(6))).rows[0];
  assert.equal(newClaim.package_ref, key(9));
  assert.equal((await claim(epochThree, 2, bob, bobTablet, bobRevision, key(6))).rows[0].package_ref, key(9));
  const target = [{ user_id: bob, device_id: bobTablet, package_ref: newClaim.package_ref }];
  await fails(post(epochThree, 2, addedRoster, 23), "ML033");
  await fails(post(epochThree, 2, addedRoster, 23, { targets: target }), "ML033");
  await fails(post(epochThree, 2, addedRoster, 23, { targets: [{ ...target[0], package_ref: key(10) }], welcome: wire(25) }), "ML021");
  await fails(post(epochThree, 2, addedRoster, 23, { targets: [...target, target[0]], welcome: wire(25) }), "ML033");
  const added = (await post(epochThree, 2, addedRoster, 23,
    { targets: target, welcome: wire(25) })).rows[0];
  assert.ok(added.delivery_order > app2.delivery_order);
  assert.equal((await claim(epochThree, 2, bob, bobTablet, bobRevision, key(6))).rows[0].package_ref, key(9));
  await fails(claim(epochFour, 2, bob, bobTablet, bobRevision, key(6)), "ML015");
  await fails(activate(epochThree), "ML035");
  assert.equal((await db.query("select mls_media_allowed($1,true) as allowed", [mediaPath(alice)])).rows[0].allowed, false);
  assert.equal((await db.query("select mls_media_allowed($1,false) as allowed", [mediaPath(alice)])).rows[0].allowed, true);
  assert.equal((await events(aliceDevice, app2.delivery_order)).rows[0].epoch_commit.welcome_wire, undefined);
  assert.equal((await welcome(epochThree, aliceDevice)).rows.length, 0);
  await as(bob, bobSession);
  assert.equal((await welcome(epochThree, bobDevice)).rows.length, 0);
  await as(bob, bobTabletSession);
  assert.deepEqual((await pendingInbox(bobTablet)).rows, [],
    "a new installation joins through its own Welcome, not a retained-device Commit");
  assert.equal((await welcome(epochThree, bobTablet)).rows[0].welcome_wire, wire(25));
  assert.equal((await db.query("select * from get_mls_epoch_welcome_inbox($1,null::timestamptz,null::uuid,50)",
    [bobTablet])).rows[0].commit_id, epochThree);
  assert.equal((await events(bobTablet)).rows.length, 0); // No epoch-1/2 keys or old Commit.
  await fails(ack(epochThree, bobTablet), "ML034");
  await as(bob, bobSession);
  await fails(welcome(epochThree, bobTablet), "ML002");
  await fails(ack(epochThree, bobTablet, true), "ML002");
  await as(bob, bobTabletSession);
  await ack(epochThree, bobTablet, true);
  assert.equal((await db.query("select * from get_mls_epoch_welcome_inbox($1,null::timestamptz,null::uuid,50)",
    [bobTablet])).rows.length, 0, "an acknowledged Welcome must leave the target inbox");
  await as(bob, bobSession);
  await ack(epochThree, bobDevice);
  await as(alice, aliceTabletSession);
  await ack(epochThree, aliceTablet);
  await as(alice, aliceSession);
  await fails(activate(epochThree), "ML035");
  await ack(epochThree, aliceDevice);
  await activate(epochThree);
  assert.equal((await state()).epoch, 3);
  assert.deepEqual((await state()).roster, addedRoster);
  const app3 = (await send("00000000-0000-0000-0000-000000000007", 3, addedRoster, 26)).rows[0];
  await as(bob, bobTabletSession);
  assert.deepEqual((await events(bobTablet, added.delivery_order)).rows.map((row) => row.application_message.id), [app3.id]);

  // Revoke and sign out an installation BEFORE publishing its removal. Remaining devices
  // process the Commit. A still-live revoked GoTrue session would make the directory incomplete
  // (no signature key), so the publisher MUST NOT silently omit it.
  await as(bob, bobSession);
  await db.query("select revoke_mls_device($1)", [bobDevice]);
  await fails(pendingInbox(bobDevice), "ML002");
  await as(alice, aliceSession);
  await fails(post(epochFour, 3, await roster(), 28), "ML017");
  await db.query("delete from auth.sessions where id=$1", [bobSession]); // isolated fixture only
  const removedRoster = await roster();
  assert.equal(removedRoster.length, 3);
  const removed = (await post(epochFour, 3, removedRoster, 28)).rows[0];
  assert.equal(removed.welcome_wire, null);
  assert.equal((await db.query("select count(*)::int as n from mls_epoch_commit_recipients where from_epoch=3")).rows[0].n, 3);
  await as(bob, bobSession);
  await fails(events(bobDevice), "MC028");
  await as(bob, bobTabletSession);
  assert.equal((await events(bobTablet, app3.delivery_order)).rows[0].event_type, "commit");
  await ack(epochFour, bobTablet);
  await as(alice, aliceTabletSession);
  await ack(epochFour, aliceTablet);
  await as(alice, aliceSession);
  await ack(epochFour, aliceDevice);
  await activate(epochFour);
  assert.deepEqual((await state()).roster, removedRoster);
  // Fixture-only simulation of an unacknowledged epoch-three target after its roster became
  // stale. The exact read must STILL reject ML017; the inbox must skip it before pagination.
  // Production ACKs are never reset and no real recipient/Storage data is touched here.
  await db.query("update mls_epoch_welcome_recipients set acknowledged_at=null where conversation_id=$1 and from_epoch=2 and user_id=$2 and device_id=$3",
    [group, bob, bobTablet]);
  await as(bob, bobTabletSession);
  await fails(welcome(epochThree, bobTablet), "ML017");
  assert.deepEqual((await db.query(
    "select * from get_mls_epoch_welcome_inbox($1,null::timestamptz,null::uuid,50)",
    [bobTablet],
  )).rows, []);
  await db.query("update mls_epoch_welcome_recipients set acknowledged_at=now() where conversation_id=$1 and from_epoch=2 and user_id=$2 and device_id=$3",
    [group, bob, bobTablet]);
  await as(alice, aliceSession);
  const app4 = (await send("00000000-0000-0000-0000-000000000008", 4, removedRoster, 29)).rows[0];
  assert.ok(app4.delivery_order > removed.delivery_order);
  await db.query("insert into auth.sessions(id,user_id) values($1,$2)", [bobSession, bob]);
  await as(bob, bobSession);
  await fails(events(bobDevice, removed.delivery_order), "ML002");
  await fails(oldFeed(removed.delivery_order), "ML002");
  await fails(db.query("select * from get_mls_application_messages($1)", [group]), "ML002");
  assert.equal((await db.query("select mls_media_allowed($1,false) as allowed", [mediaPath(bob)])).rows[0].allowed, false);
  await db.query("delete from auth.sessions where id=$1", [bobSession]);

  // An account removal is also an ordered Commit. A rejoin after that Commit cannot page back
  // across the membership boundary even if there was no application message after removal.
  await as(alice, aliceSession);
  await db.query("delete from conversation_participants where conversation_id=$1 and user_id=$2", [group, bob]);
  const onlyAlice = await roster();
  assert.equal(onlyAlice.length, 2);
  const removedAccount = (await post(epochFive, 4, onlyAlice, 31)).rows[0];
  await as(bob, bobTabletSession);
  await fails(events(bobTablet), "ML006");
  await fails(welcome(epochFive, bobTablet), "ML006");
  await as(alice, aliceTabletSession);
  await ack(epochFive, aliceTablet);
  await as(alice, aliceSession);
  await ack(epochFive, aliceDevice);
  await activate(epochFive);
  const app5 = (await send("00000000-0000-0000-0000-000000000009", 5, onlyAlice, 32)).rows[0];

  // Add an entirely new account: it has no old group state and receives only its own Welcome.
  // Its join boundary is after the earlier application/Commit and its first ordered application
  // wire becomes visible only after all existing devices and the new target acknowledge.
  await as(outsider, outsiderSession);
  await publishPackage(outsiderDevice, key(10));
  await as(alice, aliceSession);
  await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)",
    [group, outsider]);
  const outsiderJoinOrder = (await db.query("select mls_join_delivery_order from conversation_participants where conversation_id=$1 and user_id=$2",
    [group, outsider])).rows[0].mls_join_delivery_order;
  assert.equal(outsiderJoinOrder, Math.max(app5.delivery_order, removedAccount.delivery_order));
  const newAccountRoster = await roster();
  const outsiderRevision = newAccountRoster.find((entry) => entry.device_id === outsiderDevice).revision;
  const outsiderClaim = (await claim(epochSix, 5, outsider, outsiderDevice,
    outsiderRevision, key(5))).rows[0];
  const newAccountTarget = [{ user_id: outsider, device_id: outsiderDevice,
    package_ref: outsiderClaim.package_ref }];
  await fails(post(otherCommit, 5, newAccountRoster, 33,
    { targets: newAccountTarget, welcome: wire(34) }), "ML021");
  const addedAccount = (await post(epochSix, 5, newAccountRoster, 33,
    { targets: newAccountTarget, welcome: wire(34) })).rows[0];
  await as(outsider, outsiderSession);
  assert.equal((await welcome(epochSix, outsiderDevice)).rows[0].package_ref, key(10));
  assert.deepEqual((await events(outsiderDevice)).rows, []);
  await fails(oldFeed(), "ML038");
  await ack(epochSix, outsiderDevice, true);
  await as(alice, aliceTabletSession);
  await ack(epochSix, aliceTablet);
  await as(alice, aliceSession);
  await ack(epochSix, aliceDevice);
  await activate(epochSix);
  const app6 = (await send("00000000-0000-0000-0000-00000000000a", 6,
    newAccountRoster, 36)).rows[0];
  assert.ok(app6.delivery_order > addedAccount.delivery_order);
  await as(outsider, outsiderSession);
  assert.deepEqual((await events(outsiderDevice)).rows.map((row) => row.application_message.id), [app6.id]);

  // Rejoining Bob cannot page across either the earlier member removal or the account add.
  await as(alice, aliceSession);
  await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)", [group, bob]);
  const joined = (await db.query("select mls_join_delivery_order from conversation_participants where conversation_id=$1 and user_id=$2",
    [group, bob])).rows[0].mls_join_delivery_order;
  assert.equal(joined, Math.max(app6.delivery_order, addedAccount.delivery_order));
  await as(bob, bobTabletSession);
  assert.deepEqual((await events(bobTablet)).rows, []);
  await fails(oldFeed(), "ML038");
  await db.exec("set role authenticated");
  assert.deepEqual((await events(bobTablet)).rows, []); // The granted RPC remains usable.
  await fails(oldFeed(), "ML038");
  await fails(db.query("select * from mls_epoch_commits"), "42501");
  await fails(db.query("update mls_epoch_commit_recipients set acknowledged_at=now()"), "42501");
  await fails(db.query("select * from mls_epoch_welcome_recipients"), "42501");
  assert.deepEqual((await pendingInbox(bobTablet)).rows, [], "authenticated RPC stays callable");
  await db.exec("reset role");
  await db.exec("set role anon");
  await fails(events(bobTablet), "42501");
  await fails(pendingInbox(bobTablet), "42501");
  await fails(post(epochFive, 5, onlyAlice, 35), "42501");
  await db.exec("reset role");
  console.log("MLS epoch Commit/Welcome ordering, lifecycle and fail-closed SQL tests passed");
} finally {
  await db.close();
}
