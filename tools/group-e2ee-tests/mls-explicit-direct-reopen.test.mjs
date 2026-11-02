import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createMlsDb } from "./mls-test-fixture.mjs";

// This is a visibility-only SQL test. Synthetic IDs do not prove a native MLS join or enable
// sending: the application invokes this RPC only after checking its own signed local group.
const db = await createMlsDb({ withWelcomes: true, withNotifications: true });
await db.exec(await readFile(new URL(
  "../../supabase/migrations/20270106120000_mls_explicit_direct_reopen.sql", import.meta.url,
), "utf8"));
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const outsider = "33333333-3333-3333-3333-333333333333";
const aliceSession = "44444444-4444-4444-4444-444444444444";
const bobSession = "55555555-5555-5555-5555-555555555555";
const outsiderSession = "66666666-6666-6666-6666-666666666666";
const legacy = "77777777-7777-7777-7777-777777777777";
const cut = "2026-11-02T21:58:17.497581Z";
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
};
const reopen = (id) => db.query("select reopen_mls_direct_conversation($1) as result", [id]);
const fails = (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});
const participants = async (conversation) => (await db.query(`
  select user_id, hidden_at is not null as hidden, cleared_at is not null as cleared,
         archived_at is not null as archived, mls_clear_delivery_order
  from conversation_participants where conversation_id=$1 order by user_id
`, [conversation])).rows;

await db.query("insert into profiles(id) values($1),($2),($3)", [alice, bob, outsider]);
await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4),($5,$6)",
  [aliceSession, alice, bobSession, bob, outsiderSession, outsider]);
await db.query("insert into friendships(requester_id,addressee_id,status) values($1,$2,'accepted')",
  [alice, bob]);
await as(alice, aliceSession);
const conversation = (await db.query("select create_mls_direct_conversation($1) as id", [bob])).rows[0].id;
await db.query(`update conversation_participants set hidden_at=$2, cleared_at=$2,
  mls_clear_delivery_order=7 where conversation_id=$1`, [conversation, cut]);
await db.query("update conversation_participants set archived_at=$2 where conversation_id=$1 and user_id=$3",
  [conversation, cut, alice]);
// The server must not imply a new message or touch the other participant's deletion.
assert.equal((await db.query("select last_message_at from conversations where id=$1", [conversation]))
  .rows[0].last_message_at, null);
assert.deepEqual((await participants(conversation)).map((row) => row.hidden), [true, true]);
await as(outsider, outsiderSession);
await fails(reopen(conversation), "ML006");
await as(alice, aliceSession);
await fails(reopen(null), "ML006");
await db.query("insert into conversations(id,kind) values($1,'direct')", [legacy]);
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)", [legacy, alice]);
await fails(reopen(legacy), "ML006");
await as(alice, outsiderSession);
await fails(reopen(conversation), "MC028");
await as(alice, aliceSession);
await db.exec("set role authenticated");
await reopen(conversation);
await db.exec("reset role");
assert.deepEqual(await participants(conversation), [
  { user_id: alice, hidden: false, cleared: true, archived: false, mls_clear_delivery_order: 7 },
  { user_id: bob, hidden: true, cleared: true, archived: false, mls_clear_delivery_order: 7 },
]);
await db.exec("set role authenticated");
await reopen(conversation); // An already-visible chat stays visible without changing history.
await db.exec("reset role");
await as(bob, bobSession);
await db.exec("set role authenticated");
await reopen(conversation);
await db.exec("reset role");
assert.deepEqual((await participants(conversation)).map((row) => row.hidden), [false, false]);
assert.equal((await db.query(`select bool_and(cleared_at=$2::timestamptz) as preserved
  from conversation_participants where conversation_id=$1`, [conversation, cut])).rows[0].preserved, true);
assert.equal((await db.query("select last_message_at from conversations where id=$1", [conversation]))
  .rows[0].last_message_at, null);
await db.exec("set role anon");
await fails(reopen(conversation), "42501");
await db.exec("reset role");
await db.close();
console.log("MLS explicit direct reopen: caller-only, history-preserving authorization passed");
