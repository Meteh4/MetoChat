import assert from "node:assert/strict";
import { createMlsDb } from "./mls-test-fixture.mjs";

const db = await createMlsDb({ withNamedGroupBirth: true });
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const carol = "33333333-3333-3333-3333-333333333333";
const aliceSession = "44444444-4444-4444-4444-444444444444";
const bobSession = "55555555-5555-5555-5555-555555555555";
const requested = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const other = "bbbbbbbb-bbbb-4bbb-9bbb-bbbbbbbbbbbb";
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
};
const create = (id, members) => db.query(
  "select create_mls_group_conversation_with_id($1::uuid,$2::uuid[]) as id", [id, members],
);
const fails = (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});

await db.query("insert into profiles(id) values($1),($2),($3)", [alice, bob, carol]);
await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4)",
  [aliceSession, alice, bobSession, bob]);
await db.query("insert into friendships(requester_id,addressee_id,status) values($1,$2,'accepted')", [alice, bob]);
await as(alice, aliceSession);
await fails(create(null, [bob]), "ML017");
await fails(create("00000000-0000-0000-0000-000000000000", [bob]), "ML017");
await fails(create(requested, [null]), "ML017");
await fails(create(requested, Array(101).fill(bob)), "ML017");
await fails(create(requested, []), "ML017");
await fails(create(requested, [carol]), "ML006");
assert.equal((await db.query("select count(*)::int as n from conversations")).rows[0].n, 0);

assert.equal((await create(requested, [bob, bob, alice])).rows[0].id, requested);
assert.equal((await create(requested, [alice, bob])).rows[0].id, requested,
  "an uncertain response must return the original group, not insert an untitled duplicate");
assert.deepEqual((await db.query(
  "select kind,title,group_photo_path,mls_from_creation,created_by from conversations where id=$1", [requested],
)).rows[0], { kind: "group", title: null, group_photo_path: null,
  mls_from_creation: true, created_by: alice });
assert.deepEqual((await db.query(
  "select user_id,role from conversation_participants where conversation_id=$1 order by user_id", [requested],
)).rows, [{ user_id: alice, role: "admin" }, { user_id: bob, role: "member" }]);
assert.equal((await db.query("select count(*)::int as n from messages")).rows[0].n, 0);
assert.equal((await db.query("select get_conversation_mls_requirement($1) as protected", [requested])).rows[0].protected, true);
await fails(create(requested, [carol]), "ML016");
await fails(create(requested, [bob, carol]), "ML016");
await as(bob, bobSession);
await fails(create(requested, [alice]), "ML016", "a participant cannot hijack the creator's ID");
await as(alice, aliceSession);
await db.query("insert into friendships(requester_id,addressee_id,status) values($1,$2,'accepted')", [alice, carol]);
assert.equal((await create(other, [carol])).rows[0].id, other);
assert.equal((await db.query("select count(*)::int as n from conversations")).rows[0].n, 2);
await db.exec("set role authenticated");
await fails(db.query("select create_mls_group_conversation($1::uuid[])", [[bob]]), "42501");
await db.exec("reset role");
await db.exec("set role anon");
await fails(create(other, [carol]), "42501");
await db.exec("reset role");
await db.exec("set role service_role");
await fails(create(other, [carol]), "42501");
await db.exec("reset role");
await db.close();
console.log("MLS named group birth: idempotent, no title in relay, owner/member/role grants enforced");
