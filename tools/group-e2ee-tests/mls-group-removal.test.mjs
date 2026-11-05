import assert from "node:assert/strict";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Real PostgreSQL functions/triggers in an isolated PGlite database; wire bytes are placeholders
// and do NOT prove that OpenMLS processed a Commit or that a native sender reserved its intent.
const db = await createMlsDb({ withGroupRemovals: true, withPendingState: true });
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const outsider = "33333333-3333-3333-3333-333333333333";
const group = "44444444-4444-4444-4444-444444444444";
const bootstrap = "55555555-5555-5555-5555-555555555555";
const removal = "66666666-6666-6666-6666-666666666666";
const hijack = "77777777-7777-7777-7777-777777777777";
const aliceSession = "11111111-2222-3333-4444-555555555555";
const tabletSession = "11111111-2222-3333-4444-666666666666";
const bobSession = "22222222-3333-4444-5555-666666666666";
const outsiderSession = "33333333-4444-5555-6666-777777777777";
const aliceDevice = "alice-phone";
const tablet = "alice-tablet";
const bobDevice = "bob-phone";
const outsiderDevice = "other-phone";
const groupId = Buffer.alloc(32, 12).toString("base64");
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
const remove = (id, fromRevision, target, toRoster, device = aliceDevice) => db.query(
  "select remove_mls_group_member($1,$2,$3,1::bigint,$4,$5,$6::jsonb) as done",
  [device, group, id, fromRevision, target, JSON.stringify(toRoster)]);
const publish = (id, revision, toRoster, device = aliceDevice) => db.query(
  "select * from publish_mls_epoch_commit($1,$2,$3,1::bigint,$4,$5,$6::jsonb,$7,'[]'::jsonb,null,1::smallint)",
  [device, group, id, groupId, revision, JSON.stringify(toRoster), wire(17)]);

try {
  await db.query("insert into profiles(id) values($1),($2),($3)", [alice, bob, outsider]);
  await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4),($5,$6),($7,$8)",
    [aliceSession, alice, tabletSession, alice, bobSession, bob, outsiderSession, outsider]);
  await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3),($4,$5,$6),($7,$8,$9),($10,$11,$12)",
    [alice, aliceSession, aliceDevice, alice, tabletSession, tablet,
      bob, bobSession, bobDevice, outsider, outsiderSession, outsiderDevice]);
  await db.query("insert into conversations(id,kind,mls_from_creation) values($1,'group',true)", [group]);
  await db.query("insert into conversation_participants(conversation_id,user_id,role) values($1,$2,'admin'),($1,$3,'member')",
    [group, alice, bob]);
  await as(alice, aliceSession);
  await db.query("select register_mls_device($1,$2)", [aliceDevice, key(1)]);
  await as(alice, tabletSession);
  await db.query("select register_mls_device($1,$2)", [tablet, key(2)]);
  await db.query("select publish_mls_key_packages($1,$2::jsonb)", [tablet, JSON.stringify([
    { package_ref: key(7), key_package: wire(7), expires_at: expiresAt },
  ])]);
  await as(bob, bobSession);
  await db.query("select register_mls_device($1,$2)", [bobDevice, key(3)]);
  await db.query("select publish_mls_key_packages($1,$2::jsonb)", [bobDevice, JSON.stringify([
    { package_ref: key(8), key_package: wire(8), expires_at: expiresAt },
  ])]);
  await as(outsider, outsiderSession);
  await db.query("select register_mls_device($1,$2)", [outsiderDevice, key(4)]);
  await as(alice, aliceSession);
  const original = await roster();
  const fromRevision = original[0].membership_revision ||
    (await db.query("select group_sender_key_version as version from conversations where id=$1", [group])).rows[0].version;
  assert.equal(original.length, 3);
  assert.equal(fromRevision, 3, "the real participant trigger advanced the group revision twice");
  const tabletRow = original.find((item) => item.device_id === tablet);
  const bobRow = original.find((item) => item.device_id === bobDevice);
  const tabletClaim = (await db.query("select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
    [aliceDevice, group, bootstrap, alice, tablet, tabletRow.revision, key(2)])).rows[0];
  const bobClaim = (await db.query("select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
    [aliceDevice, group, bootstrap, bob, bobDevice, bobRow.revision, key(3)])).rows[0];
  await db.query("select * from publish_mls_initial_welcome($1,$2,$3,$4,$5,$6::jsonb,$7::jsonb,$8,1::smallint)",
    [aliceDevice, group, bootstrap, groupId, fromRevision, JSON.stringify(original), JSON.stringify([
      { user_id: alice, device_id: tablet, package_ref: tabletClaim.package_ref },
      { user_id: bob, device_id: bobDevice, package_ref: bobClaim.package_ref },
    ]), wire(10)]);
  await as(alice, tabletSession);
  await db.query("select ack_mls_initial_welcome($1,$2,$3)", [group, bootstrap, tablet]);
  await as(bob, bobSession);
  await db.query("select ack_mls_initial_welcome($1,$2,$3)", [group, bootstrap, bobDevice]);
  await as(alice, aliceSession);
  await db.query("select activate_mls_initial_conversation($1,$2,$3)", [aliceDevice, group, bootstrap]);
  assert.deepEqual((await state()).roster, original);
  assert.equal((await state()).transition_pending, false);

  const to = original.filter((item) => item.user_id !== bob);
  // Even if an intent is durable before the participant mutation, a still-matching old
  // roster cannot be used for a new wire. Removal is checked separately from addition.
  await db.query(`insert into mls_group_removal_intents(
    conversation_id,from_epoch,commit_id,author_id,author_device_id,target_id,
    from_revision,to_revision,from_roster,to_roster)
    values($1,1,$2,$3,$4,$5,$6,$7,$8::jsonb,$9::jsonb)`,
  [group, hijack, alice, aliceDevice, bob, fromRevision, fromRevision + 1,
    JSON.stringify(original), JSON.stringify(to)]);
  assert.equal((await state()).transition_pending, true);
  await fails(db.query(
    "select * from send_mls_application_message($1,$2,$3,$4,1::bigint,$5,$6::jsonb,$7,1::smallint)",
    [aliceDevice, group, "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", groupId,
      fromRevision, JSON.stringify(original), wire(23)]), "ML037");
  await fails(db.query(`insert into mls_application_messages(
    conversation_id,sender_id,sender_device_id,client_id,group_id,epoch,
    membership_revision,wire_version,wire,roster)
    values($1,$2,$3,$4,$5,1,$6,1,$7,$8::jsonb)`,
  [group, alice, aliceDevice, "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb", groupId,
    fromRevision, wire(24), JSON.stringify(original)]), "ML037");
  assert.equal((await db.query("select count(*)::integer as n from mls_application_messages")).rows[0].n, 0);
  await db.query("delete from mls_group_removal_intents where conversation_id=$1 and from_epoch=1", [group]);
  assert.equal((await state()).transition_pending, false);
  await fails(db.query("delete from conversation_participants where conversation_id=$1 and user_id=$2", [group, bob]), "ML039");
  await fails(db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)", [group, outsider]), "ML039");
  await fails(db.query("update conversation_participants set user_id=$1 where conversation_id=$2 and user_id=$3", [outsider, group, bob]), "ML039");
  await as(outsider, outsiderSession);
  await fails(state(), "ML006", "outsiders cannot inspect a reserved group transition");
  await fails(remove(removal, fromRevision, bob, to, outsiderDevice), "MC013");
  await as(bob, bobSession);
  await fails(remove(removal, fromRevision, alice, to, bobDevice), "MC013");
  await as(alice, aliceSession);
  await fails(remove(removal, fromRevision - 1, bob, to), "ML015");
  await fails(remove(removal, fromRevision, bob, to.map((item) => ({ ...item, signature_key: key(9) }))), "ML017");
  await db.query("update conversation_participants set role='admin' where conversation_id=$1 and user_id=$2", [group, bob]);
  await fails(remove(removal, fromRevision, bob, to), "MC013");
  await db.query("update conversation_participants set role='member' where conversation_id=$1 and user_id=$2", [group, bob]);
  assert.equal((await remove(removal, fromRevision, bob, to)).rows[0].done, true);
  assert.equal((await remove(removal, fromRevision, bob, to)).rows[0].done, true, "lost result retries exact ID");
  assert.deepEqual((await state()).roster, original, "the predecessor roster remains frozen until activation");
  assert.equal((await state()).transition_pending, true,
    "a reserved removal must hide the active old roster BEFORE its Commit is published");
  assert.deepEqual(await roster(), to);
  assert.equal((await db.query("select group_sender_key_version as version from conversations where id=$1", [group])).rows[0].version, fromRevision + 1);
  await fails(remove(hijack, fromRevision, bob, to), "ML032");
  await fails(publish(hijack, fromRevision + 1, to), "ML032");
  await fails(db.query("delete from conversation_participants where conversation_id=$1 and user_id=$2", [group, alice]), "ML039");
  const commit = (await publish(removal, fromRevision + 1, to)).rows[0];
  assert.equal(commit.from_membership_revision, fromRevision);
  assert.equal(commit.to_membership_revision, fromRevision + 1);
  assert.equal((await state()).transition_pending, true, "published removal remains pending until activation");
  await fails(db.query("select activate_mls_epoch_commit($1,$2,$3)",
    [aliceDevice, group, removal]), "ML035", "the author cannot skip its own native receipt");
  await as(alice, aliceSession);
  await db.query("select ack_mls_epoch_commit($1,$2,$3)", [group, removal, aliceDevice]);
  assert.equal((await db.query("select activate_mls_epoch_commit($1,$2,$3) as activated",
    [aliceDevice, group, removal])).rows[0].activated, true,
  "an offline retained tablet must not freeze a verified member removal");
  await as(alice, tabletSession);
  assert.deepEqual((await db.query("select * from get_mls_pending_commit_inbox($1)",
    [tablet])).rows.map((row) => row.commit_id), [removal]);
  assert.deepEqual((await db.query("select * from get_mls_epoch_events_after($1,$2,null::bigint,50)",
    [group, tablet])).rows.map((row) => row.epoch_commit?.commit_id), [removal]);
  await db.query("select ack_mls_epoch_commit($1,$2,$3)", [group, removal, tablet]);
  await as(alice, aliceSession);
  assert.deepEqual((await state()).roster, to);
  assert.equal((await state()).epoch, 2);
  assert.equal((await state()).transition_pending, false,
    "the completed removal's intent belongs to the predecessor epoch only");
  assert.equal((await remove(removal, fromRevision, bob, to)).rows[0].done, true);
  assert.equal((await db.query("select count(*)::integer as n from messages where conversation_id=$1", [group])).rows[0].n, 0);
  await as(bob, bobSession);
  await fails(state(), "ML006");
  console.log("MLS group removal SQL: admin-only intent, exact retry, no plaintext event, guarded writes, opaque Commit relay/ACK/activation OK");
} finally {
  await db.close();
}
