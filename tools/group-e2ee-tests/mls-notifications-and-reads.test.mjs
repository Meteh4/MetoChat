import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Real migration functions/triggers inside PostgreSQL; the wires are intentionally opaque test
// bytes, not a claim that a native MLS sender exists or that an APNs device received a push.
const db = await createMlsDb({ withNotifications: true });
const confirmedReadMigration = new URL("../../supabase/migrations/20261215120000_mls_confirmed_read.sql", import.meta.url);
await db.exec(await readFile(confirmedReadMigration, "utf8"));
await db.exec(await readFile(new URL("../../supabase/migrations/20261229120000_mls_group_read_receipts.sql", import.meta.url), "utf8"));
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const charlie = "33333333-3333-3333-3333-333333333333";
const group = "44444444-4444-4444-4444-444444444444";
const legacy = "55555555-5555-5555-5555-555555555555";
const aliceSession = "66666666-6666-6666-6666-666666666666";
const bobSession = "77777777-7777-7777-7777-777777777777";
const charlieSession = "88888888-8888-8888-8888-888888888888";
const firstId = "99999999-9999-9999-9999-999999999999";
// Non-reserved historical UUIDv8 values must keep the ordinary notification behavior.
const secondId = "aaaaaaaa-aaaa-8aaa-8aaa-aaaaaaaaaaaa";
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
const confirmedRead = async (conversation, id) =>
  (await db.query("select mark_mls_conversation_read_confirmed($1,$2) as position", [conversation, id]))
    .rows[0].position;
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
await db.query("insert into device_tokens(user_id,platform) values($1,'android')", [bob]);
const readEvents = async () => (await db.query(
  "select event from push_events where event->>'type'='conversation_read' order by (event->>'read_delivery_order')::bigint",
)).rows.map((row) => row.event);
const signalCount = async () => (await db.query("select count(*)::int as n from read_signals")).rows[0].n;
const beforeReadSignal = await signalCount();
const listCounts = async (ids) => (await db.query(
  "select conversation_id,unread_count from get_my_mls_unread_counts($1::uuid[]) order by conversation_id",
  [ids],
)).rows;
const groupCursors = async (ids) => (await db.query(
  "select conversation_id,user_id,read_delivery_order,join_delivery_order " +
    "from get_my_mls_group_read_cursors($1::uuid[]) order by conversation_id,user_id",
  [ids],
)).rows;

assert.deepEqual(await groupCursors([group, legacy]), [alice, bob].map((user_id) => ({
  conversation_id: group, user_id, read_delivery_order: 0, join_delivery_order: 0,
})), "A legacy conversation never exposes MLS receipt metadata");
await db.exec("set role authenticated");
assert.equal((await groupCursors([group])).length, 2,
  "A signed-in current group member can read the bounded metadata RPC");
await db.exec("reset role");
await as(charlie, charlieSession);
assert.deepEqual(await groupCursors([group]), [], "A nonmember must not see another group's cursors");
await fails(groupCursors([group, group]), "22023");
await fails(groupCursors([]), "22023");
await fails(groupCursors([group, null]), "22023");
await fails(db.query("select * from get_my_mls_group_read_cursors(array_fill($1::uuid, array[101]))",
  [group]), "22023");
await as(bob, bobSession);
assert.deepEqual(await listCounts([group, legacy]), [
  { conversation_id: group, unread_count: 1 },
  { conversation_id: legacy, unread_count: 0 },
]);
assert.equal(await confirmedRead(group, first.id), first.delivery_order);
assert.deepEqual(await groupCursors([group]), [
  { conversation_id: group, user_id: alice, read_delivery_order: 0, join_delivery_order: 0 },
  { conversation_id: group, user_id: bob, read_delivery_order: first.delivery_order, join_delivery_order: 0 },
], "Only the reader's monotonic relay cursor advances");
assert.equal(await confirmedRead(group, first.id), first.delivery_order,
  "An exact retry confirms an already committed read without emitting another push");
assert.equal(await badge(bob), 0);
assert.deepEqual(await listCounts([group]), [{ conversation_id: group, unread_count: 0 }]);
assert.equal(await signalCount(), beforeReadSignal + 1);
assert.deepEqual(await readEvents(), [{
  type: "conversation_read", protocol: "mls", conversation_id: group, user_id: bob,
  read_delivery_order: first.delivery_order,
}]);
assert.equal((await db.query("select mls_read_delivery_order, last_read_at from conversation_participants where conversation_id=$1 and user_id=$2",
  [group, bob])).rows[0].mls_read_delivery_order, first.delivery_order);
await fails(db.query("update conversation_participants set mls_read_delivery_order=0 where conversation_id=$1 and user_id=$2",
  [group, bob]), "ML029");
await read(legacy, first.id); // A different conversation cannot use the MLS wire to mark legacy reads.
assert.equal(await confirmedRead(legacy, first.id), 0, "Unrelated chat cannot confirm an MLS read");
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
assert.equal(await signalCount(), beforeReadSignal + 1, "Clearing is not a read receipt to peers");
assert.equal((await readEvents()).length, 2, "Clearing dismisses notifications on the user's other devices");
await fails(db.query("update conversation_participants set mls_clear_delivery_order=0 where conversation_id=$1 and user_id=$2",
  [group, bob]), "ML029");

await as(alice, aliceSession);
// An action is still an ordered, fetchable MLS wire. Only its public client UUID version
// distinguishes its notification QoS; the server neither reads nor learns which action it is.
const silentId = "12121212-1212-8e2e-8121-121212121212";
const beforeSilentLastMessage = (await db.query(
  "select last_message_at from conversations where id=$1", [group],
)).rows[0].last_message_at;
const beforeSilentPushes = (await db.query(
  "select count(*)::int as n from push_events where event->>'type'='mls_message'",
)).rows[0].n;
const beforeSilentSignal = await signalCount();
const silent = (await send(silentId, 11)).rows[0];
assert.equal(silent.client_id, silentId);
assert.equal(silent.delivery_order > first.delivery_order, true);
assert.equal(await badge(bob), 0, "An action alone must not leave a phantom badge");
assert.equal(Date.parse((await db.query(
  "select last_message_at from conversations where id=$1", [group],
)).rows[0].last_message_at), Date.parse(beforeSilentLastMessage),
"A ballot must not reorder the chat list");
assert.equal((await db.query(
  "select count(*)::int as n from push_events where event->>'type'='mls_message'",
)).rows[0].n, beforeSilentPushes, "No push was even queued for a silent action");
assert.equal(await signalCount(), beforeSilentSignal + 1,
  "Active clients still refresh the authenticated poll/reaction projection");
await as(bob, bobSession);
assert.deepEqual(await listCounts([group]), [{ conversation_id: group, unread_count: 0 }]);
assert.deepEqual((await db.query(
  "select client_id from get_mls_application_messages_after($1,$2)",
  [group, first.delivery_order],
)).rows.map((row) => row.client_id), [silentId], "The recipient must receive the action wire");
await as(alice, aliceSession);
assert.equal((await send(silentId, 11)).rows[0].id, silent.id, "An exact retry changes nothing");
assert.equal((await db.query(
  "select count(*)::int as n from push_events where event->>'type'='mls_message'",
)).rows[0].n, beforeSilentPushes);
const second = (await send(secondId, 10)).rows[0];
assert.equal(second.delivery_order > first.delivery_order, true);
// Model overlapping writer transactions: the later delivery can have an older transaction-start
// timestamp. Read/clear and the push badge must be based on delivery_order, not created_at.
await db.query("update mls_application_messages set created_at=$1 where id=$2",
  ["2030-01-01T00:00:00Z", first.id]);
assert.equal(Date.parse((await db.query("select created_at from mls_application_messages where id=$1",
  [first.id])).rows[0].created_at) > Date.parse(second.created_at), true);
assert.equal(await badge(bob), 1);
await as(bob, bobSession);
assert.deepEqual(await listCounts([group]), [{ conversation_id: group, unread_count: 1 }]);
const beforeSecondReadSignal = await signalCount();
await read(group, first.id); // A newer timestamp is still an OLDER delivery, so it cannot catch up.
assert.equal(await confirmedRead(group, first.id), first.delivery_order,
  "The confirm RPC may return an older already-committed position, never the newer wire");
assert.equal(await badge(bob), 1);
assert.equal((await readEvents()).length, 2, "An old read must not dismiss the new alert");
assert.equal(await signalCount(), beforeSecondReadSignal);
assert.equal(await confirmedRead(group, second.id), second.delivery_order);
assert.equal((await groupCursors([group])).find((row) => row.user_id === bob).read_delivery_order,
  second.delivery_order, "A reversed wall clock cannot make a newer receipt look older");
assert.equal(await badge(bob), 0);
assert.deepEqual(await listCounts([group]), [{ conversation_id: group, unread_count: 0 }]);
assert.equal(await signalCount(), beforeSecondReadSignal + 1);
assert.deepEqual((await readEvents()).at(-1), {
  type: "conversation_read", protocol: "mls", conversation_id: group, user_id: bob,
  read_delivery_order: second.delivery_order,
});

// A late webhook or read ID from before Charlie's join cannot give him the old wire or a badge.
// This fixture inserts a participant directly to exercise the SQL join trigger, NOT a signed
// MLS membership Commit. Real multi-device addition remains unaccepted.
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)", [group, charlie]);
assert.deepEqual((await groupCursors([group])).find((row) => row.user_id === charlie), {
  conversation_id: group, user_id: charlie, read_delivery_order: 0,
  join_delivery_order: second.delivery_order,
});
await as(charlie, charlieSession);
assert.equal((await groupCursors([group])).length, 3);
assert.equal(await badge(charlie), 0);
await read(group, second.id);
assert.equal(await confirmedRead(group, second.id), 0,
  "A newly joined participant cannot confirm a pre-join read");
assert.equal((await db.query("select mls_join_delivery_order, mls_read_delivery_order from conversation_participants where conversation_id=$1 and user_id=$2",
  [group, charlie])).rows[0].mls_read_delivery_order, 0);
await db.exec("set role authenticated");
assert.deepEqual(await listCounts([group]), [{ conversation_id: group, unread_count: 0 }]);
assert.deepEqual(await listCounts([legacy]), [], "A non-member cannot query another chat's MLS counts");
await fails(db.query("select * from get_my_mls_unread_counts(array_fill($1::uuid, array[101]))",
  [group]), "22023");
await fails(db.query("select get_unread_message_count($1)", [charlie]), "42501");
await fails(db.query("select * from mls_application_messages"), "42501");
await db.exec("reset role");
await db.query("delete from auth.sessions where id=$1", [charlieSession]);
await fails(read(group, second.id), "MC028");
await fails(confirmedRead(group, second.id), "MC028");
await fails(listCounts([group]), "MC028");
await fails(groupCursors([group]), "MC028");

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

await db.query("delete from conversation_participants where conversation_id=$1 and user_id=$2", [group, bob]);
await as(bob, bobSession);
await db.exec("set role authenticated");
assert.equal(await confirmedRead(group, second.id), 0,
  "A removed participant's void legacy read might succeed, but it cannot confirm a current read");
assert.deepEqual(await groupCursors([group]), [], "A removed member cannot read current receipts");
await db.exec("reset role");
await db.exec("set role anon");
await fails(confirmedRead(group, second.id), "42501");
await fails(groupCursors([group]), "42501");
await db.exec("reset role");
await db.close();
console.log("MLS push event, confirmed/ordered read, clear, legacy receipt and badge tests passed");
