import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createMlsDb } from "./mls-test-fixture.mjs";

const db = await createMlsDb();
await db.exec(await readFile(new URL(
  "../../supabase/migrations/20261212120000_mls_encrypted_media.sql", import.meta.url,
), "utf8"));

const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const outsider = "33333333-3333-3333-3333-333333333333";
const conversation = "44444444-4444-4444-4444-444444444444";
const legacy = "55555555-5555-5555-5555-555555555555";
const client = "66666666-6666-6666-6666-666666666666";
const aliceSession = "77777777-7777-7777-7777-777777777777";
const bobSession = "88888888-8888-8888-8888-888888888888";
const outsiderSession = "99999999-9999-9999-9999-999999999999";
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub', $1, false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id', $1, false)", [session]);
};
const path = (group = conversation, user = alice, file = "0.bin") => `${group}/${user}/${client}/${file}`;
const insert = (bucket, name) => db.query("insert into storage.objects(bucket_id,name) values($1,$2)", [bucket, name]);
const fails = (promise, code = "42501") => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});

assert.deepEqual((await db.query("select public,file_size_limit,allowed_mime_types from storage.buckets where id='mls-media'"))
  .rows[0], { public: false, file_size_limit: 52428800, allowed_mime_types: ["application/octet-stream"] });
await db.query("insert into profiles(id) values($1),($2),($3)", [alice, bob, outsider]);
await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4),($5,$6)",
  [aliceSession, alice, bobSession, bob, outsiderSession, outsider]);
await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,'alice-phone'),($3,$4,'bob-phone')",
  [alice, aliceSession, bob, bobSession]);
await db.query("insert into conversations(id) values($1),($2)", [conversation, legacy]);
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$3),($1,$4),($2,$3)",
  [conversation, legacy, alice, bob]);
await as(alice, aliceSession);
await db.query("select register_mls_device('alice-phone', $1)", [Buffer.alloc(32, 1).toString("base64")]);
await as(bob, bobSession);
await db.query("select register_mls_device('bob-phone', $1)", [Buffer.alloc(32, 2).toString("base64")]);
await as(alice, aliceSession);
await db.exec("set role authenticated");
// Not even a participant may upload MLS media before the native initial group is activated.
await fails(insert("mls-media", path()));
await fails(insert("mls-media", path(legacy)));
await db.exec("reset role");
const roster = (await db.query("select current_mls_wire_roster($1) as roster", [conversation])).rows[0].roster;
await db.query(`insert into mls_conversation_sessions(conversation_id,group_id,epoch,membership_revision,roster,enabled)
  values($1,$2,1,1,$3::jsonb,true)`,
[conversation, Buffer.alloc(32, 4).toString("base64"), JSON.stringify(roster)]);
await db.exec("set role authenticated");
assert.equal((await db.query("select mls_media_allowed($1,true) as allowed", [path()])).rows[0].allowed, true);
await insert("mls-media", path());
// A different sender's folder, extra path component, traversal, alias, or an unactivated
// conversation is not an upload route, even if the caller is a chat participant.
for (const bad of [
  path(conversation, bob), path(conversation, alice, "0.jpg"), `${path()}/extra`, `${conversation}/${alice}/${client}/../0.bin`,
  `${conversation}/${alice}/${client}/raw photo.jpg`, path(legacy),
]) await fails(insert("mls-media", bad));
// The legacy bucket remains available only for genuinely legacy conversations.
await fails(insert("chat-media", path()));
await insert("chat-media", path(legacy, alice, "0.jpg"));
assert.deepEqual((await db.query("select name from storage.objects where bucket_id='mls-media'"))
  .rows.map((row) => row.name), [path()]);
await fails(db.query("delete from storage.objects where bucket_id='mls-media' and name=$1", [path()]));
await db.exec("reset role");

await as(bob, bobSession);
await db.exec("set role authenticated");
await insert("mls-media", path(conversation, bob, "1.bin"));
assert.equal((await db.query("select count(*)::int as n from storage.objects where bucket_id='mls-media'"))
  .rows[0].n, 2);
await db.exec("reset role");

await as(outsider, outsiderSession);
await db.exec("set role authenticated");
await fails(insert("mls-media", path(conversation, outsider)));
assert.equal((await db.query("select count(*)::int as n from storage.objects where bucket_id='mls-media'"))
  .rows[0].n, 0);
await db.exec("reset role");

await db.query("delete from conversation_participants where conversation_id=$1 and user_id=$2", [conversation, bob]);
await as(bob, bobSession);
await db.exec("set role authenticated");
await fails(insert("mls-media", path(conversation, bob, "2.bin")));
assert.equal((await db.query("select count(*)::int as n from storage.objects where bucket_id='mls-media'"))
  .rows[0].n, 0);
await db.exec("reset role");

await as(alice, aliceSession);
// The existing MLS guard also forbids downgrading an activated session to get a legacy upload.
await fails(db.query("update mls_conversation_sessions set enabled=false where conversation_id=$1", [conversation]), "ML018");
await db.exec("set role authenticated");
await fails(insert("chat-media", path()));
await db.exec("reset role");
await db.close();
console.log("MLS ciphertext-only Storage routing, participant and downgrade policy tests passed");
