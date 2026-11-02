import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Isolated PostgreSQL membership and read-order metadata, not an MLS device/recipient test.
const db = await createMlsDb({ withNotifications: true });
for (const migration of ["20261229120000_mls_group_read_receipts.sql",
  "20261230120000_mls_direct_read_receipts.sql"]) {
  await db.exec(await readFile(new URL(`../../supabase/migrations/${migration}`, import.meta.url), "utf8"));
}
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const charlie = "33333333-3333-3333-3333-333333333333";
const direct = "44444444-4444-4444-4444-444444444444";
const legacy = "55555555-5555-5555-5555-555555555555";
const group = "66666666-6666-6666-6666-666666666666";
const malformed = "77777777-7777-7777-7777-777777777777";
const aliceSession = "88888888-8888-8888-8888-888888888888";
const bobSession = "99999999-9999-9999-9999-999999999999";
const charlieSession = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
};
const peerCursors = async (ids) => (await db.query(
  "select conversation_id,peer_id,read_delivery_order,join_delivery_order " +
    "from get_my_mls_direct_peer_read_cursors($1::uuid[]) order by conversation_id",
  [ids],
)).rows;
const fails = async (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});

await db.query("insert into profiles(id) values($1),($2),($3)", [alice, bob, charlie]);
await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4),($5,$6)",
  [aliceSession, alice, bobSession, bob, charlieSession, charlie]);
await db.query("insert into conversations(id,kind,mls_from_creation) values" +
  "($1,'direct',true),($2,'direct',false),($3,'group',true),($4,'direct',true)",
[direct, legacy, group, malformed]);
await db.query("insert into conversation_participants(conversation_id,user_id) values" +
  "($1,$5),($1,$6),($2,$5),($2,$6),($3,$5),($3,$6),($4,$5),($4,$6),($4,$7)",
  [direct, legacy, group, malformed, alice, bob, charlie]);
await as(alice, aliceSession);
const initial = { conversation_id: direct, peer_id: bob, read_delivery_order: 0, join_delivery_order: 0 };
assert.deepEqual(await peerCursors([direct, legacy, group, malformed]), [initial],
  "Only a protected, exactly two-person direct with a current viewer has a peer receipt");
await db.exec("set role authenticated");
assert.deepEqual(await peerCursors([direct]), [initial]);
await db.exec("reset role");
await fails(peerCursors([]), "22023");
await fails(peerCursors([direct, direct]), "22023");
await fails(peerCursors([direct, null]), "22023");
await fails(db.query("select * from get_my_mls_direct_peer_read_cursors(array_fill($1::uuid,array[101]))",
  [direct]), "22023");

// The read RPC is independently tested on actual ordered MLS wires in the notification suite.
// This privileged fixture update isolates only the peer-bound metadata projection and rollback.
await db.query("update conversation_participants set mls_read_delivery_order=40 " +
  "where conversation_id=$1 and user_id=$2", [direct, bob]);
assert.deepEqual(await peerCursors([direct]), [{ ...initial, read_delivery_order: 40 }]);
await fails(db.query("update conversation_participants set mls_read_delivery_order=39 " +
  "where conversation_id=$1 and user_id=$2", [direct, bob]), "ML029");
await as(bob, bobSession);
assert.deepEqual(await peerCursors([direct]), [{
  conversation_id: direct, peer_id: alice, read_delivery_order: 0, join_delivery_order: 0,
}]);
await as(charlie, charlieSession);
assert.deepEqual(await peerCursors([direct]), [], "A nonmember cannot inspect the peer's read");
assert.deepEqual(await peerCursors([malformed]), [], "Three-person direct cannot claim one peer");
await db.query("delete from auth.sessions where id=$1", [charlieSession]);
await fails(peerCursors([direct]), "MC028");
await as(alice, aliceSession);
await db.query("delete from conversation_participants where conversation_id=$1 and user_id=$2",
  [direct, bob]);
await as(bob, bobSession);
assert.deepEqual(await peerCursors([direct]), [], "Removed peer loses receipt visibility");
await db.exec("set role anon");
await fails(peerCursors([direct]), "42501");
await db.exec("reset role");
await db.close();
console.log("MLS direct peer read cursor: current pair, order, roles, revocation and bounds OK");
