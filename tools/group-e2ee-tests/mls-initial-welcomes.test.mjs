import assert from "node:assert/strict";
import { createMlsDb } from "./mls-test-fixture.mjs";

// SQL relay only: these fixture wires are intentionally NOT real MLS messages. The test must
// prove the database does NOT treat an opaque Welcome as authorization to activate a group.
const db = await createMlsDb({ withWelcomes: true });
const group = "11111111-1111-1111-1111-111111111111";
const secondGroup = "22222222-2222-2222-2222-222222222222";
const alice = "33333333-3333-3333-3333-333333333333";
const bob = "44444444-4444-4444-4444-444444444444";
const outsider = "55555555-5555-5555-5555-555555555555";
const aliceSession = "66666666-6666-6666-6666-666666666666";
const aliceSecondSession = "77777777-7777-7777-7777-777777777777";
const bobSession = "88888888-8888-8888-8888-888888888888";
const outsiderSession = "99999999-9999-9999-9999-999999999999";
const aliceDevice = "alice-phone-01";
const aliceTablet = "alice-tablet-02";
const bobDevice = "bob-phone-01";
const bootstrapId = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
const secondId = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
const thirdId = "cccccccc-cccc-cccc-cccc-cccccccccccc";
const groupId = Buffer.alloc(32, 4).toString("base64");
const wire = (value) => Buffer.alloc(64, value).toString("base64");
const key = (value) => Buffer.alloc(32, value).toString("base64");
const packageRef = (value) => Buffer.alloc(32, value).toString("base64");
const expiry = new Date(Date.now() + 2 * 86400_000).toISOString();
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
};
const fails = (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});
const rosterOf = async (conversation = group) =>
  (await db.query("select current_mls_wire_roster($1) as roster", [conversation])).rows[0].roster;
const enroll = async (device, signature) => db.query("select register_mls_device($1,$2)", [device, signature]);
const publishPackage = async (device, ref) => db.query(
  "select publish_mls_key_packages($1,$2::jsonb)",
  [device, JSON.stringify([{
    package_ref: ref, key_package: wire(9), expires_at: expiry,
  }])],
);
const claimInitial = async ({
  conversation = group, bootstrap = conversation === secondGroup ? secondId : bootstrapId,
  recipient = bob, device = bobDevice, revision = 1, signature = key(2),
} = {}) => db.query("select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
  [aliceDevice, conversation, bootstrap, recipient, device, revision, signature]);
const post = ({
  senderDevice = aliceDevice, conversation = group, bootstrap = bootstrapId, gid = groupId,
  revision = 1, roster = currentRoster, recipients = targets,
  welcome = wire(11), version = 1,
} = {}) => db.query(
  `select w.* from publish_mls_initial_welcome(
       $1,$2,$3,$4,$5,$6::jsonb,$7::jsonb,$8,$9::smallint
   ) w`,
  [senderDevice, conversation, bootstrap, gid, revision, JSON.stringify(roster),
    JSON.stringify(recipients), welcome, version],
);

await db.query("insert into profiles(id) values($1),($2),($3)", [alice, bob, outsider]);
await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4),($5,$6),($7,$8)",
  [aliceSession, alice, aliceSecondSession, alice, bobSession, bob, outsiderSession, outsider]);
await db.query(
  "insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3),($4,$5,$6),($7,$8,$9),($10,$11,$12)",
  [alice, aliceSession, aliceDevice, alice, aliceSecondSession, aliceTablet,
    bob, bobSession, bobDevice, outsider, outsiderSession, "outsider-01"],
);
await db.query("insert into conversations(id,group_sender_key_version,mls_from_creation) values($1,1,true)", [group]);
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2),($1,$3)",
  [group, alice, bob]);
await as(alice, aliceSession);
await enroll(aliceDevice, key(1));
await as(alice, aliceSecondSession);
await enroll(aliceTablet, key(3));
await publishPackage(aliceTablet, packageRef(3));
await publishPackage(aliceTablet, packageRef(4));
await as(bob, bobSession);
await enroll(bobDevice, key(2));
await publishPackage(bobDevice, packageRef(5));
await publishPackage(bobDevice, packageRef(6));
await as(alice, aliceSession);
let currentRoster = await rosterOf();
assert.deepEqual(currentRoster.map((row) => row.device_id), [aliceDevice, aliceTablet, bobDevice]);
await fails(post({ recipients: [] }), "ML020"); // Empty Welcome is malformed.

const bobClaim = (await claimInitial()).rows[0];
const tabletClaim = (await claimInitial({
  recipient: alice, device: aliceTablet, revision: 2, signature: key(3),
})).rows[0];
assert.equal(bobClaim.package_ref, packageRef(5));
assert.equal(tabletClaim.package_ref, packageRef(3));
assert.equal((await claimInitial()).rows[0].package_ref, bobClaim.package_ref);
assert.equal((await claimInitial({
  recipient: alice, device: aliceTablet, revision: 2, signature: key(3),
})).rows[0].package_ref, tabletClaim.package_ref);
await fails(claimInitial({ recipient: bob, signature: key(1) }), "ML007");
await as(bob, bobSession);
await fails(claimInitial({ recipient: alice, device: aliceTablet, revision: 2, signature: key(3) }), "ML002");
await as(alice, aliceSession);
assert.deepEqual((await db.query(
  "select claimed_conversation_id,claimed_sender_device_id from mls_key_packages where package_ref=$1",
  [packageRef(5)],
)).rows[0], { claimed_conversation_id: group, claimed_sender_device_id: aliceDevice });

const targets = [
  { user_id: alice, device_id: aliceTablet, package_ref: tabletClaim.package_ref },
  { user_id: bob, device_id: bobDevice, package_ref: bobClaim.package_ref },
];
await fails(post({ recipients: targets.slice(0, 1) }), "ML017");
await fails(post({ recipients: [...targets, targets[1]] }), "ML017");
await fails(post({ recipients: targets.map((target) => ({ ...target, body: "unexpected plaintext" })) }), "ML020");
await fails(post({ recipients: [targets[0], { ...targets[1], package_ref: packageRef(6) }] }), "ML021");
await fails(post({ welcome: "plaintext" }), "ML020");
await fails(post({ bootstrap: thirdId }), "ML021");
await fails(post({ version: 2 }), "ML020");
await fails(post({ gid: "not-a-group" }), "ML020");
await fails(post({ senderDevice: bobDevice }), "ML002");

// The birth-mode guard closes legacy writes BEFORE a Welcome exists, not only after the
// first recipient has joined. A privileged orphan is still refused by the publication guard.
await fails(db.query("insert into messages(id,conversation_id,kind,body) values($1,$2,'text','old text')",
  [thirdId, group]), "ML012");
const legacyPath = `${group}/${alice}/${bootstrapId}/raw.jpg`;
await db.exec("set role authenticated");
await fails(db.query("insert into storage.objects(bucket_id,name) values('chat-media',$1)", [legacyPath]), "42501");
await db.exec("reset role");
await fails(db.query("update conversations set group_photo_path='old-group-photo' where id=$1", [group]), "ML012");
await fails(db.query("update conversations set title='Legacy plaintext group name' where id=$1", [group]), "ML012");
// Model an orphan left by a privileged storage operation, not a client upload.
await db.query("insert into storage.objects(bucket_id,name) values('chat-media',$1)", [legacyPath]);
await fails(post(), "ML024");
await db.query("delete from storage.objects where name=$1", [legacyPath]);

const batch = (await post()).rows[0];
assert.equal(batch.epoch, 1);
assert.equal(batch.welcome_wire, wire(11));
assert.equal(batch.recipients.length, 2);
assert.equal((await post()).rows[0].bootstrap_id, batch.bootstrap_id);
await fails(post({ welcome: wire(12) }), "ML022");
await fails(post({ bootstrap: secondId }), "ML024");
assert.equal((await db.query("select count(*)::int as n from mls_initial_welcome_recipients")).rows[0].n, 2);
assert.equal((await db.query("select count(*)::int as n from mls_conversation_sessions")).rows[0].n, 0);
assert.equal((await db.query("select * from get_mls_conversation_state($1)", [group])).rows.length, 0);
await db.exec("set role service_role");
assert.equal((await db.query("select is_mls_conversation_protected($1) as protected", [group])).rows[0].protected, true);
assert.equal((await db.query("select is_mls_conversation_protected($1) as protected", [secondGroup])).rows[0].protected, false);
await db.exec("reset role");

// The one-way birth-mode guard still holds after publication, while MLS sends are
// disabled and no recipient has joined or acknowledged the Welcome.
await fails(db.query(
  "insert into messages(id,conversation_id,kind,body) values($1,$2,'text','raw plaintext')",
  [thirdId, group],
), "ML012");
await fails(db.query(
  "insert into messages(id,conversation_id,kind,body) values($1,$2,'system','member added')",
  [thirdId, group],
), "ML012");
await fails(db.query(
  "insert into messages(id,conversation_id,kind,ciphertext,nonce,sender_key_id) values($1,$2,'text','old wire','nonce','key')",
  [thirdId, group],
), "ML012");
await fails(db.query("update conversations set group_photo_path='raw-photo' where id=$1", [group]), "ML012");
await fails(db.query("update conversations set title='unencrypted group name' where id=$1", [group]), "ML012");
await db.query("update conversations set group_photo_path=null,title=null where id=$1", [group]);
await db.exec("set role authenticated");
await fails(db.query("insert into storage.objects(bucket_id,name) values('chat-media',$1)", [legacyPath]), "42501");
await fails(db.query("select is_mls_conversation_protected($1)", [group]), "42501");
await db.exec("reset role");

await fails(db.query(
  "select * from send_mls_application_message($1,$2,$3,$4,1,1,$5::jsonb,$6,1::smallint)",
  [aliceDevice, group, bootstrapId, groupId, JSON.stringify(currentRoster), wire(9)],
), "ML014");
assert.equal((await db.query("select * from confirm_mls_initial_welcome($1,$2)", [group, bootstrapId])).rows[0].welcome_wire, wire(11));

await as(bob, bobSession);
const inbox = (device, createdAt = null, conversationId = null, limit = 50) => db.query(
  "select * from get_mls_initial_welcome_inbox($1,$2::timestamptz,$3::uuid,$4)",
  [device, createdAt, conversationId, limit],
);
await fails(inbox(bobDevice, null, null, 101), "ML026");
await fails(inbox(bobDevice, new Date().toISOString()), "ML026");
await fails(inbox(aliceTablet), "ML002");
assert.deepEqual((await inbox(bobDevice)).rows.map((row) => row.conversation_id), [group]);
const bobWelcome = (await db.query("select * from get_mls_initial_welcome($1,$2)", [group, bobDevice])).rows[0];
assert.equal(bobWelcome.package_ref, packageRef(5));
assert.equal(bobWelcome.welcome_wire, wire(11));
assert.deepEqual(bobWelcome.roster, currentRoster);
assert.equal((await db.query("select * from confirm_mls_initial_welcome($1,$2)", [group, bootstrapId])).rows.length, 0);
await fails(db.query("select * from get_mls_initial_welcome($1,$2)", [group, aliceTablet]), "ML002");
await fails(db.query("select ack_mls_initial_welcome($1,$2,$3)", [group, bootstrapId, aliceTablet]), "ML002");
await fails(db.query("select ack_mls_initial_welcome($1,$2,$3)", [group, thirdId, bobDevice]), "ML025");
assert.equal((await db.query("select ack_mls_initial_welcome($1,$2,$3) as ack", [group, bootstrapId, bobDevice])).rows[0].ack, true);
assert.equal((await db.query("select ack_mls_initial_welcome($1,$2,$3) as ack", [group, bootstrapId, bobDevice])).rows[0].ack, true);
assert.ok((await db.query("select * from get_mls_initial_welcome($1,$2)", [group, bobDevice])).rows[0].acknowledged_at);
assert.deepEqual((await inbox(bobDevice)).rows, [],
  "an ACKed Welcome remains available by exact ID but cannot poison the foreground inbox");
await as(alice, aliceSecondSession);
assert.equal((await db.query("select * from get_mls_initial_welcome($1,$2)", [group, aliceTablet])).rows[0].package_ref, packageRef(3));
assert.equal((await db.query("select ack_mls_initial_welcome($1,$2,$3) as ack", [group, bootstrapId, aliceTablet])).rows[0].ack, true);
await as(alice, aliceSession);
assert.equal((await db.query("select * from get_mls_initial_welcome($1,$2)", [group, aliceDevice])).rows.length, 0);
assert.equal((await db.query("select count(*)::int as n from mls_conversation_sessions")).rows[0].n, 0);

// An outsider cannot read anyone's Welcome, and the authenticated role has no table access.
await as(outsider, outsiderSession);
await fails(db.query("select * from get_mls_initial_welcome($1,$2)", [group, "outsider-01"]), "ML002");
await enroll("outsider-01", key(8));
await fails(post({ senderDevice: "outsider-01", bootstrap: thirdId }), "ML006");
await fails(db.query("select * from get_mls_initial_welcome($1,$2)", [group, "outsider-01"]), "ML006");
await fails(db.query("select * from confirm_mls_initial_welcome($1,$2)", [group, bootstrapId]), "ML006");
await as(alice, aliceSession);
await db.exec("set role authenticated");
await fails(db.query("select * from mls_initial_welcomes"), "42501");
await fails(db.query("update mls_initial_welcome_recipients set acknowledged_at=now()"), "42501");
assert.equal((await post()).rows[0].bootstrap_id, bootstrapId);
await db.exec("reset role");
await db.exec("set role anon");
await fails(inbox(bobDevice), "42501");
await fails(db.query("select * from confirm_mls_initial_welcome($1,$2)", [group, bootstrapId]), "42501");
await db.exec("reset role");

// A second conversation exercises cold-start device inbox pagination, including the sender's
// second installation and the recipient's own KeyPackage reference.
await db.query("insert into conversations(id,group_sender_key_version,mls_from_creation) values($1,1,true)", [secondGroup]);
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2),($1,$3)",
  [secondGroup, alice, bob]);
await as(bob, bobSession);
await publishPackage(bobDevice, packageRef(7));
await as(alice, aliceSession);
// The original pre-Welcome claim RPC is not proof that a package was used for this bootstrap.
const unbound = (await db.query("select * from claim_mls_key_package($1,$2,$3,$4,$5,$6)",
  [aliceDevice, secondGroup, bob, bobDevice, 1, key(2)])).rows[0];
assert.equal(unbound.package_ref, packageRef(6));
const nextTablet = (await claimInitial({
  conversation: secondGroup, recipient: alice, device: aliceTablet, revision: 2, signature: key(3),
})).rows[0];
await fails(post({
  conversation: secondGroup, bootstrap: secondId, gid: key(13), welcome: wire(12),
  recipients: [
    { user_id: alice, device_id: aliceTablet, package_ref: nextTablet.package_ref },
    { user_id: bob, device_id: bobDevice, package_ref: unbound.package_ref },
  ],
}), "ML021");
const nextBob = (await claimInitial({ conversation: secondGroup })).rows[0];
const nextWelcome = (await post({
  conversation: secondGroup, bootstrap: secondId, gid: key(13), welcome: wire(12),
  recipients: [
    { user_id: alice, device_id: aliceTablet, package_ref: nextTablet.package_ref },
    { user_id: bob, device_id: bobDevice, package_ref: nextBob.package_ref },
  ],
})).rows[0];
assert.equal(nextBob.package_ref, packageRef(7));
await as(bob, bobSession);
const firstPage = (await inbox(bobDevice, null, null, 1)).rows;
assert.deepEqual(firstPage.map((row) => row.conversation_id), [secondGroup]);
assert.equal(firstPage[0].welcome_wire, nextWelcome.welcome_wire);
assert.deepEqual((await inbox(bobDevice, firstPage[0].created_at, secondGroup, 1)).rows, [],
  "ACKed historical rows never consume a pending-page slot");
assert.deepEqual((await inbox(bobDevice, bobWelcome.created_at, group, 1)).rows, []);
await as(alice, aliceSecondSession);
assert.deepEqual((await inbox(aliceTablet)).rows.map((row) => row.conversation_id),
  [secondGroup]);
await as(outsider, outsiderSession);
assert.deepEqual((await inbox("outsider-01")).rows, []);
await as(alice, aliceSession);

// A newly signed-in installation is NOT silently dropped. Stale Welcomes stop until rekeyed.
await db.query("insert into auth.sessions(id,user_id) values($1,$2)", [secondId, bob]);
await fails(post({ bootstrap: thirdId }), "ML024");
await as(bob, bobSession);
await fails(db.query("select * from get_mls_initial_welcome($1,$2)", [group, bobDevice]), "ML017");
assert.deepEqual((await inbox(bobDevice)).rows, [],
  "one stale unacknowledged Welcome must not abort the entire device inbox");
await db.query("update device_sessions set revoked_at=now() where auth_session_id=$1", [bobSession]);
await fails(db.query("select * from get_mls_initial_welcome($1,$2)", [group, bobDevice]), "ML002");
await as(alice, aliceSession);
assert.equal((await post()).rows[0].bootstrap_id, bootstrapId); // exact lost-response retry

await db.close();
console.log("MLS initial Welcome routing, claims, retries and non-activation tests passed");
