import assert from "node:assert/strict";
import { createMlsDb } from "./mls-test-fixture.mjs";

// These are isolated PostgreSQL authorization/ordering assertions with placeholder opaque
// bytes, NOT a native signature, KeyPackage or recipient Welcome verification test.
const db = await createMlsDb({ withGroupAdditions: true, withPendingState: true });
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const carol = "33333333-3333-3333-3333-333333333333";
const group = "44444444-4444-4444-4444-444444444444";
const bootstrap = "55555555-5555-5555-5555-555555555555";
const addition = "66666666-6666-6666-6666-666666666666";
const wrongCommit = "77777777-7777-7777-7777-777777777777";
const aliceSession = "11111111-aaaa-aaaa-aaaa-111111111111";
const bobSession = "22222222-bbbb-bbbb-bbbb-222222222222";
const carolSession = "33333333-cccc-cccc-cccc-333333333333";
const tabletSession = "33333333-dddd-dddd-dddd-333333333333";
const aliceDevice = "alice-phone-01";
const bobDevice = "bob-phone-01";
const carolDevice = "carol-phone-01";
const tabletDevice = "carol-tablet-02";
const groupId = Buffer.alloc(32, 4).toString("base64");
const key = (n) => Buffer.alloc(32, n).toString("base64");
const wire = (n) => Buffer.alloc(64, n).toString("base64");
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
const plan = (device = aliceDevice, target = carol) => db.query(
  "select * from plan_mls_group_addition($1,$2,$3)", [device, group, target]);
const apply = (id, epoch, revision, target, toRoster, device = aliceDevice) => db.query(
  "select add_mls_group_member($1,$2,$3,$4::bigint,$5,$6,$7::jsonb) as done",
  [device, group, id, epoch, revision, target, JSON.stringify(toRoster)]);
const packageFor = (device, ref) => db.query("select publish_mls_key_packages($1,$2::jsonb)",
  [device, JSON.stringify([{ package_ref: ref, key_package: wire(33), expires_at: expiresAt }])]);

try {
  await db.query("insert into profiles(id) values($1),($2),($3)", [alice, bob, carol]);
  await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4),($5,$6),($7,$8)",
    [aliceSession, alice, bobSession, bob, carolSession, carol, tabletSession, carol]);
  await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3),($4,$5,$6),($7,$8,$9),($10,$11,$12)",
    [alice, aliceSession, aliceDevice, bob, bobSession, bobDevice,
      carol, carolSession, carolDevice, carol, tabletSession, tabletDevice]);
  await db.query("insert into conversations(id,kind,mls_from_creation) values($1,'group',true)", [group]);
  await db.query("insert into conversation_participants(conversation_id,user_id,role) values($1,$2,'admin'),($1,$3,'member')",
    [group, alice, bob]);
  await as(alice, aliceSession);
  await db.query("select register_mls_device($1,$2)", [aliceDevice, key(1)]);
  await as(bob, bobSession);
  await db.query("select register_mls_device($1,$2)", [bobDevice, key(2)]);
  await packageFor(bobDevice, key(10));
  await as(alice, aliceSession);
  const oldRoster = await roster();
  const revision = (await db.query("select group_sender_key_version as n from conversations where id=$1", [group])).rows[0].n;
  assert.equal(revision, 3, "the actual participant trigger advances the membership revision");
  const claimed = (await db.query("select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
    [aliceDevice, group, bootstrap, bob, bobDevice, oldRoster[1].revision, key(2)])).rows[0];
  await db.query("select * from publish_mls_initial_welcome($1,$2,$3,$4,$5,$6::jsonb,$7::jsonb,$8,1::smallint)",
    [aliceDevice, group, bootstrap, groupId, revision, JSON.stringify(oldRoster),
      JSON.stringify([{ user_id: bob, device_id: bobDevice, package_ref: claimed.package_ref }]), wire(11)]);
  await as(bob, bobSession);
  await db.query("select ack_mls_initial_welcome($1,$2,$3)", [group, bootstrap, bobDevice]);
  await as(alice, aliceSession);
  assert.equal((await db.query("select activate_mls_initial_conversation($1,$2,$3) as active",
    [aliceDevice, group, bootstrap])).rows[0].active, true);
  const oldMessage = (await db.query(
    "select * from send_mls_application_message($1,$2,$3,$4,1::bigint,$5,$6::jsonb,$7,1::smallint)",
    [aliceDevice, group, "88888888-8888-8888-8888-888888888888", groupId,
      revision, JSON.stringify(oldRoster), wire(12)])).rows[0];
  await fails(db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)",
    [group, carol]), "ML039");

  await as(carol, carolSession);
  await db.query("select register_mls_device($1,$2)", [carolDevice, key(3)]);
  await packageFor(carolDevice, key(13));
  await as(bob, bobSession);
  await fails(plan(bobDevice), "MC013");
  await as(alice, aliceSession);
  await fails(plan(), "MC006", "not an accepted friend");
  await db.query("insert into friendships(requester_id,addressee_id,status) values($1,$2,'accepted')", [alice, carol]);
  await fails(plan(), "ML007", "an unregistered second GoTrue installation cannot be dropped");
  await as(carol, tabletSession);
  await db.query("select register_mls_device($1,$2)", [tabletDevice, key(4)]);
  await as(alice, aliceSession);
  await fails(plan(), "ML005", "an enrolled target tablet without packages must block the addition");
  assert.deepEqual(await roster(), oldRoster, "failed planning must not change group membership");
  await as(carol, tabletSession);
  await packageFor(tabletDevice, key(14));
  await as(alice, aliceSession);
  const planned = (await plan()).rows[0];
  assert.equal(planned.group_id, groupId);
  assert.equal(planned.from_epoch, 1);
  assert.equal(planned.from_membership_revision, revision);
  assert.equal(planned.to_membership_revision, revision + 1);
  assert.deepEqual(planned.from_roster, oldRoster);
  assert.equal(planned.to_roster.length, 4);
  assert.deepEqual(planned.to_roster.filter((item) => item.user_id === carol).map((item) => item.device_id),
    [carolDevice, tabletDevice]);
  assert.deepEqual((await state()).roster, oldRoster, "planning changes no participant or epoch");
  assert.equal((await state()).transition_pending, false,
    "an unactioned addition plan must not hide a stable group");
  // Simulate a durable reservation whose participant mutation has not yet occurred. Normal
  // RPCs do both atomically, but the INSERT guard must reject the frozen old roster on its
  // own rather than relying on the changed participant set or a published Commit.
  await db.query(`insert into mls_group_addition_intents(
    conversation_id,from_epoch,commit_id,author_id,author_device_id,target_id,
    from_revision,to_revision,from_roster,to_roster)
    values($1,1,$2,$3,$4,$5,$6,$7,$8::jsonb,$9::jsonb)`,
  [group, wrongCommit, alice, aliceDevice, carol, revision, revision + 1,
    JSON.stringify(oldRoster), JSON.stringify(planned.to_roster)]);
  assert.equal((await state()).transition_pending, true);
  await fails(db.query(
    "select * from send_mls_application_message($1,$2,$3,$4,1::bigint,$5,$6::jsonb,$7,1::smallint)",
    [aliceDevice, group, "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", groupId,
      revision, JSON.stringify(oldRoster), wire(21)]), "ML037");
  await fails(db.query(`insert into mls_application_messages(
    conversation_id,sender_id,sender_device_id,client_id,group_id,epoch,
    membership_revision,wire_version,wire,roster)
    values($1,$2,$3,$4,$5,1,$6,1,$7,$8::jsonb)`,
  [group, alice, aliceDevice, "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb", groupId,
    revision, wire(22), JSON.stringify(oldRoster)]), "ML037");
  const retry = (await db.query(
    "select * from send_mls_application_message($1,$2,$3,$4,1::bigint,$5,$6::jsonb,$7,1::smallint)",
    [aliceDevice, group, oldMessage.client_id, groupId,
      revision, JSON.stringify(oldRoster), wire(12)])).rows[0];
  assert.equal(retry.id, oldMessage.id, "exact lost-response retry must not create a new wire");
  assert.equal((await db.query("select count(*)::integer as n from mls_application_messages")).rows[0].n, 1);
  await db.query("delete from mls_group_addition_intents where conversation_id=$1 and from_epoch=1", [group]);
  assert.equal((await state()).transition_pending, false);
  await fails(apply(addition, 1, revision, carol, planned.to_roster.map((item) =>
    item.user_id === bob ? { ...item, signature_key: key(9) } : item)), "ML017");
  await fails(apply(addition, 1, revision - 1, carol, planned.to_roster), "ML017");
  assert.equal((await apply(addition, 1, revision, carol, planned.to_roster)).rows[0].done, true);
  assert.equal((await apply(addition, 1, revision, carol, planned.to_roster)).rows[0].done, true,
    "a lost participant-mutation reply retries the same Commit ID");
  await fails(apply(wrongCommit, 1, revision, carol, planned.to_roster), "ML032");
  assert.deepEqual((await state()).roster, oldRoster, "MLS predecessor remains frozen until activation");
  assert.equal((await state()).transition_pending, true,
    "the changed-roster reservation must close the old lock even before a Commit exists");
  assert.deepEqual(await roster(), planned.to_roster);
  assert.equal((await db.query("select group_sender_key_version as n from conversations where id=$1", [group])).rows[0].n,
    revision + 1);
  assert.equal((await db.query("select count(*)::integer as n from messages where conversation_id=$1", [group])).rows[0].n, 0,
    "the mutation wrote no legacy system event");

  const firstTarget = planned.to_roster.find((item) => item.user_id === carol &&
    item.device_id === carolDevice);
  await as(bob, bobSession);
  await db.exec("set role authenticated");
  await fails(db.query("select * from claim_mls_key_package($1,$2,$3,$4,$5,$6)",
    [bobDevice, group, carol, carolDevice, firstTarget.revision,
      firstTarget.signature_key]), "42501", "unbound package claims are not exposed");
  await db.exec("reset role");
  await fails(db.query("select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
    [bobDevice, group, wrongCommit, carol, carolDevice,
      firstTarget.revision, firstTarget.signature_key]), "ML024",
    "a fake bootstrap cannot drain packages after activation");
  await fails(db.query(
    "select * from claim_mls_epoch_key_package($1,$2,$3,1::bigint,$4,$5,$6,$7)",
    [bobDevice, group, wrongCommit, carol, carolDevice,
      firstTarget.revision, firstTarget.signature_key]), "ML032");
  assert.equal((await db.query("select claimed_at from mls_key_packages where package_ref=$1", [key(13)])).rows[0].claimed_at,
    null, "a rejected rival claim must not consume a one-time package");
  await as(alice, aliceSession);
  const targets = [];
  for (const item of planned.to_roster.filter((row) => row.user_id === carol)) {
    const claimedTarget = (await db.query(
      "select * from claim_mls_epoch_key_package($1,$2,$3,1::bigint,$4,$5,$6,$7)",
      [aliceDevice, group, addition, carol, item.device_id, item.revision, item.signature_key])).rows[0];
    targets.push({ user_id: carol, device_id: item.device_id, package_ref: claimedTarget.package_ref });
  }
  const published = (await db.query(
    "select * from publish_mls_epoch_commit($1,$2,$3,1::bigint,$4,$5,$6::jsonb,$7,$8::jsonb,$9,1::smallint)",
    [aliceDevice, group, addition, groupId, revision + 1,
      JSON.stringify(planned.to_roster), wire(18), JSON.stringify(targets), wire(19)])).rows[0];
  assert.ok(published.delivery_order > oldMessage.delivery_order);
  assert.equal((await state()).transition_pending, true,
    "the published addition Commit remains pending while target Welcomes are unacked");
  await as(carol, carolSession);
  assert.equal((await db.query("select * from get_mls_epoch_welcome($1,$2,$3)",
    [group, addition, carolDevice])).rows[0].welcome_wire, wire(19));
  assert.equal((await db.query("select * from get_mls_epoch_events_after($1,$2,null::bigint,50)",
    [group, carolDevice])).rows.length, 0, "a new device cannot read the prior MLS epoch");
  await db.query("select ack_mls_epoch_welcome($1,$2,$3)", [group, addition, carolDevice]);
  await as(carol, tabletSession);
  await db.query("select ack_mls_epoch_welcome($1,$2,$3)", [group, addition, tabletDevice]);
  await as(bob, bobSession);
  await db.query("select ack_mls_epoch_commit($1,$2,$3)", [group, addition, bobDevice]);
  await as(alice, aliceSession);
  await db.query("select ack_mls_epoch_commit($1,$2,$3)", [group, addition, aliceDevice]);
  assert.equal((await db.query("select activate_mls_epoch_commit($1,$2,$3)",
    [aliceDevice, group, addition])).rows[0].activate_mls_epoch_commit, true);
  assert.deepEqual((await state()).roster, planned.to_roster);
  assert.equal((await state()).epoch, 2);
  assert.equal((await state()).transition_pending, false,
    "an activated addition no longer blocks the successor roster");
  const newMessage = (await db.query(
    "select * from send_mls_application_message($1,$2,$3,$4,2::bigint,$5,$6::jsonb,$7,1::smallint)",
    [aliceDevice, group, "99999999-9999-9999-9999-999999999999", groupId,
      revision + 1, JSON.stringify(planned.to_roster), wire(20)])).rows[0];
  await as(carol, carolSession);
  const feed = (await db.query("select * from get_mls_epoch_events_after($1,$2,null::bigint,50)",
    [group, carolDevice])).rows;
  assert.deepEqual(feed.map((item) => item.application_message?.id), [newMessage.id]);
  console.log("MLS group addition SQL: complete target roster, admin/friend guard, retry, no plaintext event, Welcome boundary OK");
} finally {
  await db.close();
}
