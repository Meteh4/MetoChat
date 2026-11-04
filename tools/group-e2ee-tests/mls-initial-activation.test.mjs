import assert from "node:assert/strict";
import { createMlsDb } from "./mls-test-fixture.mjs";

// These are opaque fixture wires, NOT native MLS ciphertext. SQL tests prove authorization,
// ordering and no plaintext fallback, not that a native device can join or decrypt the group.
const db = await createMlsDb({ withActivation: true });
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const third = "33333333-3333-3333-3333-333333333333";
const group = "44444444-4444-4444-4444-444444444444";
const aliceSession = "55555555-5555-5555-5555-555555555555";
const tabletSession = "66666666-6666-6666-6666-666666666666";
const bobSession = "77777777-7777-7777-7777-777777777777";
const thirdSession = "88888888-8888-8888-8888-888888888888";
const bootstrap = "99999999-9999-9999-9999-999999999999";
const wrongBootstrap = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
const messageId = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
const device = "alice-phone-01";
const tablet = "alice-tablet-02";
const recipient = "bob-phone-01";
const key = (n) => Buffer.alloc(32, n).toString("base64");
const wire = (n) => Buffer.alloc(64, n).toString("base64");
const expiry = new Date(Date.now() + 2 * 86400_000).toISOString();
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
};
const fails = (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});
const activate = (senderDevice = device, id = bootstrap) =>
  db.query("select activate_mls_initial_conversation($1,$2,$3) as enabled", [senderDevice, group, id]);
const publishPackage = async (installation, ref) => db.query(
  "select publish_mls_key_packages($1,$2::jsonb)",
  [installation, JSON.stringify([{ package_ref: ref, key_package: wire(6), expires_at: expiry }])],
);

await db.query("insert into profiles(id) values($1),($2),($3)", [alice, bob, third]);
await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4),($5,$6),($7,$8)",
  [aliceSession, alice, tabletSession, alice, bobSession, bob, thirdSession, third]);
await db.query(
  "insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3),($4,$5,$6),($7,$8,$9),($10,$11,$12)",
  [alice, aliceSession, device, alice, tabletSession, tablet,
    bob, bobSession, recipient, third, thirdSession, "third-phone-01"],
);
await db.query("insert into conversations(id,mls_from_creation,group_sender_key_version) values($1,true,1)", [group]);
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2),($1,$3)",
  [group, alice, bob]);
await as(alice, aliceSession);
await db.query("select register_mls_device($1,$2)", [device, key(1)]);
await fails(activate(), "ML025"); // Cannot enable an unpublished conversation.
await as(alice, tabletSession);
await db.query("select register_mls_device($1,$2)", [tablet, key(2)]);
await publishPackage(tablet, key(7));
await as(bob, bobSession);
await db.query("select register_mls_device($1,$2)", [recipient, key(3)]);
await publishPackage(recipient, key(8));
await as(alice, aliceSession);
const roster = (await db.query("select current_mls_wire_roster($1) as roster", [group])).rows[0].roster;
const claim = async (user, installation, revision, signature) => (await db.query(
  "select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
  [device, group, bootstrap, user, installation, revision, signature],
)).rows[0];
const tabletClaim = await claim(alice, tablet, 2, key(2));
const bobClaim = await claim(bob, recipient, 1, key(3));
const targets = [
  { user_id: alice, device_id: tablet, package_ref: tabletClaim.package_ref },
  { user_id: bob, device_id: recipient, package_ref: bobClaim.package_ref },
];
await db.query(
  "select * from publish_mls_initial_welcome($1,$2,$3,$4,1,$5::jsonb,$6::jsonb,$7,1::smallint)",
  [device, group, bootstrap, key(4), JSON.stringify(roster), JSON.stringify(targets), wire(9)],
);
await fails(activate(device, wrongBootstrap), "ML025");
await fails(activate(tablet), "ML002");
// A missing frozen recipient row cannot be treated as an offline device. Roll back only
// this fixture's tampering; the published original Welcome remains immutable.
await db.exec("begin");
await db.query("delete from mls_initial_welcome_recipients where conversation_id=$1 and device_id=$2",
  [group, tablet]);
await fails(activate(), "ML027");
await db.exec("rollback");
assert.equal((await db.query("select count(*)::int as n from mls_conversation_sessions")).rows[0].n, 0);
await as(bob, bobSession);
await fails(activate(recipient), "ML025");
await as(alice, aliceSession);

await db.query("update conversations set group_sender_key_version=2 where id=$1", [group]);
await fails(activate(), "ML017");
await db.query("update conversations set group_sender_key_version=1 where id=$1", [group]);
// An extra GoTrue installation that has not enrolled blocks activation, not an optional target.
await db.query("insert into auth.sessions(id,user_id) values($1,$2)", [wrongBootstrap, bob]);
await fails(activate(), "ML017");
await db.query("delete from auth.sessions where id=$1", [wrongBootstrap]);

await as(third, thirdSession);
await db.query("select register_mls_device($1,$2)", ["third-phone-01", key(5)]);
await fails(activate("third-phone-01"), "ML006");
await db.exec("set role anon");
await fails(activate(), "42501");
await db.exec("reset role");
await as(alice, aliceSession);
assert.equal((await activate()).rows[0].enabled, true);
assert.equal((await activate()).rows[0].enabled, true); // Exact idempotent retry.
const state = (await db.query("select * from get_mls_conversation_state($1)", [group])).rows[0];
assert.equal(state.group_id, key(4));
assert.equal(state.enabled, true);
assert.equal(state.epoch, 1);
assert.deepEqual((await db.query("select roster from mls_conversation_sessions where conversation_id=$1", [group])).rows[0].roster, roster);
assert.equal((await db.query(
  "select count(*)::int as n from mls_initial_welcome_recipients where acknowledged_at is not null"
)).rows[0].n, 0, "activation must NOT forge either offline installation's native receipt");
const sent = (await db.query(
  "select * from send_mls_application_message($1,$2,$3,$4,1,1,$5::jsonb,$6,1::smallint)",
  [device, group, messageId, key(4), JSON.stringify(roster), wire(10)],
)).rows[0];
assert.equal(sent.client_id, messageId);
// An offline recipient can still fetch the ORIGINAL target-only Welcome and then the
// already-sent opaque epoch-1 ciphertext. In production its native join precedes the ACK.
await as(bob, bobSession);
const bobWelcome = (await db.query("select * from get_mls_initial_welcome_inbox($1)", [recipient])).rows;
assert.equal(bobWelcome.length, 1);
assert.equal(bobWelcome[0].bootstrap_id, bootstrap);
assert.equal(bobWelcome[0].acknowledged_at, null);
assert.deepEqual((await db.query("select * from get_mls_application_messages_after($1)", [group])).rows.map((r) => r.id),
  [sent.id]);
await db.query("select ack_mls_initial_welcome($1,$2,$3)", [group, bootstrap, recipient]);
assert.equal((await db.query("select * from get_mls_initial_welcome_inbox($1)", [recipient])).rows.length, 0);
await as(alice, tabletSession);
assert.equal((await db.query("select * from get_mls_initial_welcome_inbox($1)", [tablet])).rows.length, 1);
await db.query("select ack_mls_initial_welcome($1,$2,$3)", [group, bootstrap, tablet]);
await as(alice, aliceSession);
// The receive feed is a serialization order, not the server display timestamp: a waiting
// writer's now() can predate an earlier COMMITTED writer. Do not cursor by created_at or UUID.
const after = (deliveryOrder = null, limit = 50) => db.query(
  "select * from get_mls_application_messages_after($1,$2::bigint,$3)",
  [group, deliveryOrder, limit],
);
await fails(after(0), "ML028");
await fails(after(-1), "ML028");
await fails(after(null, 0), "ML028");
await fails(after(null, 101), "ML028");
const otherId = "cccccccc-cccc-cccc-cccc-cccccccccccc";
const thirdId = "dddddddd-dddd-dddd-dddd-dddddddddddd";
for (const [clientId, n] of [[otherId, 11], [thirdId, 12]]) {
  await db.query("select * from send_mls_application_message($1,$2,$3,$4,1,1,$5::jsonb,$6,1::smallint)",
    [device, group, clientId, key(4), JSON.stringify(roster), wire(n)]);
}
// Simulate a transaction that started earlier but inserted/committed later: timestamp order
// disagrees with send order. Even a random UUID cannot repair this once the cursor advanced.
await db.query("update mls_application_messages set created_at=$1::timestamptz+interval '5 minutes' where id=$2",
  [sent.created_at, sent.id]);
const expectedOrder = (await db.query(
  "select id from mls_application_messages where conversation_id=$1 order by delivery_order", [group],
)).rows.map((row) => row.id);
const timestampOrder = (await db.query(
  "select id from mls_application_messages where conversation_id=$1 order by created_at,id", [group],
)).rows.map((row) => row.id);
assert.notDeepEqual(timestampOrder, expectedOrder);
const pages = [];
let cursor = null;
for (let page = 0; page < expectedOrder.length; page++) {
  const row = (await after(cursor?.delivery_order, 1)).rows;
  assert.equal(row.length, 1);
  pages.push(row[0].id);
  cursor = row[0];
}
assert.deepEqual(pages, expectedOrder);
assert.deepEqual((await after(cursor.delivery_order, 1)).rows, []);
await as(bob, bobSession);
assert.deepEqual((await after()).rows.map((row) => row.id), expectedOrder);
await as(third, thirdSession);
await fails(after(), "ML006");
await as(alice, aliceSession);
// Joining after the sends must not expose old opaque wire metadata, even when the oldest
// message's created_at is later than joined_at (a transaction-start clock anomaly).
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)", [group, third]);
assert.equal((await db.query(
  "select mls_join_delivery_order from conversation_participants where conversation_id=$1 and user_id=$2",
  [group, third],
)).rows[0].mls_join_delivery_order, cursor.delivery_order);
await fails(db.query("update conversation_participants set mls_join_delivery_order=0 where conversation_id=$1 and user_id=$2",
  [group, third]), "ML029");
await as(third, thirdSession);
assert.deepEqual((await after()).rows, []);
assert.deepEqual((await db.query("select * from get_mls_application_messages($1)", [group])).rows, []);
await as(alice, aliceSession);
await fails(db.query("insert into messages(id,conversation_id,kind,body) values($1,$2,'text','fallback')",
  [wrongBootstrap, group]), "ML012");
await db.exec("set role authenticated");
await fails(db.query("update mls_conversation_sessions set enabled=false"), "42501");
await db.exec("reset role");
await db.query("update device_sessions set revoked_at=now() where auth_session_id=$1", [aliceSession]);
await fails(activate(), "ML002");

await db.close();
console.log("MLS initial offline-peer activation, late Welcome join, complete roster and send cutover tests passed");
