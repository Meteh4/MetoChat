import assert from "node:assert/strict";
import { createMlsDb } from "./mls-test-fixture.mjs";

const db = await createMlsDb({ withExport: true });
const chat = "11111111-1111-1111-1111-111111111111";
const anotherChat = "22222222-2222-2222-2222-222222222222";
const alice = "33333333-3333-3333-3333-333333333333";
const bob = "44444444-4444-4444-4444-444444444444";
const stranger = "55555555-5555-5555-5555-555555555555";
const groupId = Buffer.alloc(32, 9).toString("base64");
const wire = Buffer.alloc(64, 21).toString("base64");
const ids = [
  "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
  "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
  "cccccccc-cccc-cccc-cccc-cccccccccccc",
  "dddddddd-dddd-dddd-dddd-dddddddddddd",
  "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee",
];
const fails = (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});
const exported = (user, conversation = chat, after = null, limit = 200) => db.query(
  "select * from export_mls_application_messages($1,$2,$3,$4)",
  [user, conversation, after, limit],
);
const insert = async (id, conversation = chat, createdAt = "2026-11-01T00:00:00Z") =>
  (await db.query(
    `insert into mls_application_messages(
       id,conversation_id,sender_id,sender_device_id,client_id,group_id,epoch,
       membership_revision,wire_version,wire,roster,created_at
     ) values ($1,$2,$3,'alice-phone-01',$1,$4,1,1,1,$5,'[]'::jsonb,$6)
     returning delivery_order`,
    [id, conversation, alice, groupId, wire, createdAt],
  )).rows[0].delivery_order;

await db.query("insert into profiles(id) values ($1),($2),($3)", [alice, bob, stranger]);
await db.query("insert into conversations(id) values ($1),($2)", [chat, anotherChat]);
await db.query(
  "insert into conversation_participants(conversation_id,user_id) values ($1,$3),($1,$4),($2,$3)",
  [chat, anotherChat, alice, bob],
);
const firstOrder = await insert(ids[0]);
await insert(ids[4], anotherChat);

await db.exec("set role authenticated");
await fails(exported(bob), "42501");
await db.exec("set role anon");
await fails(exported(bob), "42501");
await db.exec("reset role");
await db.exec("set role service_role");
assert.deepEqual((await exported(alice)).rows.map((row) => row.id), [ids[0]]);
assert.deepEqual((await exported(bob)).rows.map((row) => row.id), [ids[0]]);
assert.deepEqual((await exported(alice, anotherChat)).rows.map((row) => row.id), [ids[4]]);
await fails(exported(stranger), "ML006");
await fails(exported(bob, anotherChat), "ML006");
await fails(exported(alice, chat, 0), "ML028");
await fails(exported(alice, chat, null, 0), "ML028");
await db.exec("reset role");

// Clearing uses delivery order, NOT created_at: transaction-start timestamps may invert.
await db.query("update conversation_participants set mls_clear_delivery_order=$3 where conversation_id=$1 and user_id=$2",
  [chat, alice, firstOrder]);
const secondOrder = await insert(ids[1], chat, "2026-10-30T00:00:00Z");
await db.exec("set role service_role");
assert.deepEqual((await exported(alice)).rows.map((row) => row.id), [ids[1]]);
assert.deepEqual((await exported(bob)).rows.map((row) => row.id), [ids[0], ids[1]]);
assert.deepEqual((await exported(bob, chat, firstOrder, 1)).rows.map((row) => row.id), [ids[1]]);
await db.exec("reset role");

// Removing the participant between job enumeration and a page MUST NOT let the service-role
// worker bypass current membership, even though it has unrestricted raw table access.
await db.query("delete from conversation_participants where conversation_id=$1 and user_id=$2", [chat, bob]);
await insert(ids[2]);
await db.exec("set role service_role");
await fails(exported(bob, chat, secondOrder), "ML006");
await db.exec("reset role");
await db.query("insert into conversation_participants(conversation_id,user_id) values ($1,$2)", [chat, bob]);
const rejoined = (await db.query(
  "select mls_join_delivery_order from conversation_participants where conversation_id=$1 and user_id=$2",
  [chat, bob],
)).rows[0].mls_join_delivery_order;
assert.ok(rejoined > secondOrder);
await insert(ids[3], chat, "2026-10-29T00:00:00Z");
await db.exec("set role service_role");
assert.deepEqual((await exported(bob)).rows.map((row) => row.id), [ids[3]]);
assert.deepEqual((await exported(alice, chat, secondOrder)).rows.map((row) => row.id), [ids[2], ids[3]]);
await db.exec("reset role");

await db.close();
console.log("MLS opaque export membership, join/clear, role and pagination tests passed");
