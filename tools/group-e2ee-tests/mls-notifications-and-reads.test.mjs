import assert from "node:assert/strict";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Real migration functions/triggers inside PostgreSQL; the wires are intentionally opaque test
// bytes, not a claim that a native MLS sender exists or that an APNs device received a push.
const db = await createMlsDb({ withNotifications: true });
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const charlie = "33333333-3333-3333-3333-333333333333";
const group = "44444444-4444-4444-4444-444444444444";
const legacy = "55555555-5555-5555-5555-555555555555";
const aliceSession = "66666666-6666-6666-6666-666666666666";
const bobSession = "77777777-7777-7777-7777-777777777777";
const charlieSession = "88888888-8888-8888-8888-888888888888";
const firstId = "99999999-9999-9999-9999-999999999999";
const secondId = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
const legacyId = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
const base64 = (value, size = 32) => Buffer.alloc(size, value).toString("base64");
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
};
const fails = (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});
const badge = async (user) =>
  (await db.query("select get_unread_message_count($1) as n", [user])).rows[0].n;
const read = async (conversation, id) =>
  db.query("select mark_conversation_read($1,$2)", [conversation, id]);
const send = async (clientId, value) => db.query(
  "select * from send_mls_application_message($1,$2,$3,$4,1,1,$5::jsonb,$6,1::smallint)",
  ["alice-phone-01", group, clientId, base64(4), JSON.stringify(roster), base64(value, 64)],
);

await db.query("insert into profiles(id) values($1),($2),($3)", [alice, bob, charlie]);
await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4),($5,$6)",
  [aliceSession, alice, bobSession, bob, charlieSession, charlie]);
await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3),($4,$5,$6)",
  [alice, aliceSession, "alice-phone-01", bob, bobSession, "bob-phone-01"]);
await db.query("insert into conversations(id,kind,mls_from_creation) values($1,'group',true),($2,'direct',false)",
  [group, legacy]);
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2),($1,$3),($4,$2),($4,$3)",
  [group, alice, bob, legacy]);
await as(alice, aliceSession);
await db.query("select register_mls_device($1,$2)", ["alice-phone-01", base64(1)]);
await as(bob, bobSession);
await db.query("select register_mls_device($1,$2)", ["bob-phone-01", base64(2)]);
const roster = (await db.query("select current_mls_wire_roster($1) as roster", [group])).rows[0].roster;
const bootstrap = "cccccccc-cccc-cccc-cccc-cccccccccccc";
await as(bob, bobSession);
await db.query("select publish_mls_key_packages($1,$2::jsonb)", [
  "bob-phone-01", JSON.stringify([{
    package_ref: base64(7), key_package: base64(8, 64),
    expires_at: new Date(Date.now() + 86400_000).toISOString(),
  }]),
]);
await as(alice, aliceSession);
const claim = (await db.query(
  "select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
  ["alice-phone-01", group, bootstrap, bob, "bob-phone-01", 1, base64(2)],
)).rows[0];
await db.query(
  "select * from publish_mls_initial_welcome($1,$2,$3,$4,1,$5::jsonb,$6::jsonb,$7,1::smallint)",
  ["alice-phone-01", group, bootstrap, base64(4), JSON.stringify(roster), JSON.stringify([{
    user_id: bob, device_id: "bob-phone-01", package_ref: claim.package_ref,
  }]), base64(9, 64)],
);
await as(bob, bobSession);
await db.query("select ack_mls_initial_welcome($1,$2,$3)", [group, bootstrap, "bob-phone-01"]);
await as(alice, aliceSession);
assert.equal((await db.query("select activate_mls_initial_conversation($1,$2,$3) as enabled",
  ["alice-phone-01", group, bootstrap])).rows[0].enabled, true);
const first = (await send(firstId, 9)).rows[0];
assert.equal(first.delivery_order > 0, true);
assert.equal(await badge(alice), 0);
assert.equal(await badge(bob), 1);
const events = (await db.query("select event from push_events")).rows;
assert.deepEqual(events, [{ event: {
  type: "mls_message", conversation_id: group, message_id: first.id,
} }]);
assert.equal((await send(firstId, 9)).rows[0].id, first.id);
assert.equal((await db.query("select count(*)::int as count from push_events")).rows[0].count, 1);

await as(bob, bobSession);
await read(group, first.id);
assert.equal(await badge(bob), 0);
assert.equal((await db.query("select mls_read_delivery_order, last_read_at from conversation_participants where conversation_id=$1 and user_id=$2",
  [group, bob])).rows[0].mls_read_delivery_order, first.delivery_order);
await fails(db.query("update conversation_participants set mls_read_delivery_order=0 where conversation_id=$1 and user_id=$2",
  [group, bob]), "ML029");
await read(legacy, first.id); // A different conversation cannot use the MLS wire to mark legacy reads.
assert.equal((await db.query("select last_read_at from conversation_participants where conversation_id=$1 and user_id=$2",
  [legacy, bob])).rows[0].last_read_at, null);

// The established legacy message/read path is unchanged by the MLS branch.
await db.query("insert into messages(id,conversation_id,sender_id,kind,body) values($1,$2,$3,'text','legacy')",
  [legacyId, legacy, alice]);
assert.equal(await badge(bob), 1);
await read(legacy, legacyId);
assert.equal(await badge(bob), 0);

// Clear is distinct from read: the peer sees no read receipt, but the badge no longer counts
// messages up to the last COMMITTED MLS delivery order.
await db.query("select delete_conversation($1)", [group]);
const afterClear = (await db.query("select mls_clear_delivery_order, mls_read_delivery_order from conversation_participants where conversation_id=$1 and user_id=$2",
  [group, bob])).rows[0];
assert.equal(afterClear.mls_clear_delivery_order, first.delivery_order);
assert.equal(afterClear.mls_read_delivery_order, first.delivery_order);
await fails(db.query("update conversation_participants set mls_clear_delivery_order=0 where conversation_id=$1 and user_id=$2",
  [group, bob]), "ML029");

await as(alice, aliceSession);
const second = (await send(secondId, 10)).rows[0];
assert.equal(second.delivery_order > first.delivery_order, true);
assert.equal(await badge(bob), 1);
await as(bob, bobSession);
await read(group, first.id); // Old read and clear cursors cannot retreat.
assert.equal(await badge(bob), 1);
await read(group, second.id);
assert.equal(await badge(bob), 0);

// A late webhook or read ID from before Charlie's join cannot give him the old wire or a badge.
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)", [group, charlie]);
await as(charlie, charlieSession);
assert.equal(await badge(charlie), 0);
await read(group, second.id);
assert.equal((await db.query("select mls_join_delivery_order, mls_read_delivery_order from conversation_participants where conversation_id=$1 and user_id=$2",
  [group, charlie])).rows[0].mls_read_delivery_order, 0);
await db.exec("set role authenticated");
await fails(db.query("select get_unread_message_count($1)", [charlie]), "42501");
await fails(db.query("select * from mls_application_messages"), "42501");
await db.exec("reset role");
await db.query("delete from auth.sessions where id=$1", [charlieSession]);
await fails(read(group, second.id), "MC028");

// The old group-invite trigger still runs for legacy groups, but never leaks an MLS group's
// membership (nor sends a premature invite before its first Welcome).
await as(alice, aliceSession);
const legacyGroup = "dddddddd-dddd-dddd-dddd-dddddddddddd";
await db.query("insert into conversations(id,kind) values($1,'group')", [legacyGroup]);
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)",
  [legacyGroup, bob]);
assert.deepEqual((await db.query("select event from push_events order by (event->>'type')")).rows
  .filter((row) => row.event.type === "group_member_added"), [{
    event: { type: "group_member_added", conversation_id: legacyGroup, member_id: bob, actor_id: alice },
  }]);
assert.equal((await db.query("select count(*)::int as n from push_events where event->>'type'='mls_message'"))
  .rows[0].n, 2);

await db.close();
console.log("MLS push event, ordered read/clear, legacy receipt and badge tests passed");
