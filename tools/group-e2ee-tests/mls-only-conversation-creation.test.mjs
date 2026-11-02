import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createMlsDb } from "./mls-test-fixture.mjs";

const db = await createMlsDb({ withWelcomes: true });
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const carol = "33333333-3333-3333-3333-333333333333";
const aliceSession = "44444444-4444-4444-4444-444444444444";
const bobSession = "55555555-5555-5555-5555-555555555555";
const oldConversation = "66666666-6666-6666-6666-666666666666";
const messageId = "77777777-7777-7777-7777-777777777777";
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
};
const fails = (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});
const createDirect = (friend) => db.query("select create_mls_direct_conversation($1) as id", [friend]);
const createGroup = (members) => db.query("select create_mls_group_conversation($1::uuid[]) as id", [members]);

await db.query("insert into profiles(id) values($1),($2),($3)", [alice, bob, carol]);
await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4)",
  [aliceSession, alice, bobSession, bob]);
await db.query("insert into friendships(requester_id,addressee_id,status) values($1,$2,'accepted')", [alice, bob]);
await as(alice, aliceSession);
await fails(createDirect(alice), "ML006");
await fails(createDirect(carol), "ML006");
await fails(createGroup([]), "ML017");
await fails(createGroup([null]), "ML017");
await fails(createGroup([carol]), "ML006");

const direct = (await createDirect(bob)).rows[0].id;
assert.equal((await createDirect(bob)).rows[0].id, direct); // Idempotent creation.
assert.deepEqual((await db.query(
  "select kind,title,mls_from_creation from conversations where id=$1", [direct],
)).rows[0], { kind: "direct", title: null, mls_from_creation: true });
assert.deepEqual((await db.query(
  "select user_id from conversation_participants where conversation_id=$1 order by user_id", [direct],
)).rows.map((row) => row.user_id), [alice, bob]);
assert.equal((await db.query("select * from get_mls_conversation_state($1)", [direct])).rows.length, 0);
// An empty MLS-from-birth conversation still requires MLS before any Welcome/session exists.
assert.equal((await db.query("select get_conversation_mls_requirement($1) as required", [direct])).rows[0].required, true);
await fails(db.query(
  "insert into mls_conversation_sessions(conversation_id,group_id,epoch,membership_revision,roster,enabled) values($1,$2,1,1,$3::jsonb,true)",
  [direct, Buffer.alloc(32, 8).toString("base64"), JSON.stringify([{ user_id: alice }])],
), "ML024");
await fails(db.query("update conversations set mls_from_creation=false where id=$1", [direct]), "ML018");
await fails(db.query("insert into messages(id,conversation_id,kind,body) values($1,$2,'text','plaintext')",
  [messageId, direct]), "ML012");
await fails(db.query("update conversations set title='plaintext' where id=$1", [direct]), "ML012");
await fails(db.query("update conversations set group_photo_path='raw-photo' where id=$1", [direct]), "ML012");

const group = (await createGroup([bob, bob, alice])).rows[0].id;
assert.deepEqual((await db.query(
  "select kind,title,mls_from_creation from conversations where id=$1", [group],
)).rows[0], { kind: "group", title: null, mls_from_creation: true });
assert.deepEqual((await db.query(
  "select user_id,role from conversation_participants where conversation_id=$1 order by user_id", [group],
)).rows, [{ user_id: alice, role: "admin" }, { user_id: bob, role: "member" }]);
assert.equal((await db.query("select count(*)::int as n from messages where conversation_id=$1", [group])).rows[0].n, 0);
const routingBatch = (ids) => db.query("select get_conversation_mls_requirements($1::uuid[]) as modes", [ids]);
assert.deepEqual((await routingBatch([direct, group])).rows[0].modes,
  { [direct]: true, [group]: true }, "an unjoined MLS-from-birth chat still requires MLS");
await fails(routingBatch([direct, oldConversation]), "ML006", "all IDs must belong to the same member");
await fails(routingBatch([direct, direct]), "ML028", "duplicates are not a partial snapshot");
await fails(routingBatch([direct, null]), "ML028", "null is not an unknown legacy route");
await fails(routingBatch([]), "ML028");
await fails(db.query(`select get_conversation_mls_requirements(
  array(select gen_random_uuid() from generate_series(1,201)))`), "ML028", "batches are bounded");
await fails(db.query("insert into messages(id,conversation_id,kind,body) values($1,$2,'system','member added')",
  [messageId, group]), "ML012");
await as(bob, bobSession);
assert.equal((await createDirect(alice)).rows[0].id, direct);
await as(alice, aliceSession);
await db.exec("set role authenticated");
await fails(db.query("select is_mls_conversation_protected($1)", [group]), "42501");
assert.equal((await db.query("select get_conversation_mls_requirement($1) as required", [group])).rows[0].required, true);
assert.deepEqual((await routingBatch([direct, group])).rows[0].modes, { [direct]: true, [group]: true });
await fails(db.query("select get_conversation_mls_requirement($1)", [oldConversation]), "ML006");
await fails(db.query("select get_conversation_mls_requirement(null)"), "ML006");
await fails(db.query("insert into storage.objects(bucket_id,name) values('chat-media',$1)",
  [`${group}/${alice}/${messageId}/raw.jpg`]), "42501");
assert.equal((await createDirect(bob)).rows[0].id, direct);
await db.exec("reset role");
await db.exec("set role service_role");
await fails(db.query("select get_conversation_mls_requirement($1)", [direct]), "42501");
await fails(routingBatch([direct]), "42501");
assert.equal((await db.query("select is_mls_conversation_protected($1) as protected", [direct])).rows[0].protected, true);
assert.equal((await db.query("select is_mls_conversation_protected($1) as protected", [group])).rows[0].protected, true);
await db.exec("reset role");
await db.exec("set role anon");
await fails(db.query("select get_conversation_mls_requirement($1)", [direct]), "42501");
await fails(routingBatch([direct]), "42501");
await fails(createDirect(bob), "42501");
await fails(createGroup([bob]), "42501");
await db.exec("reset role");

// A previously opened direct chat cannot be relabelled as an MLS-from-birth conversation,
// even if its messages and attachments have since been removed.
await db.query("insert into friendships(requester_id,addressee_id,status) values($1,$2,'accepted')", [alice, carol]);
await db.query("insert into conversations(id,kind,direct_key) values($1,'direct',$2)",
  [oldConversation, `${alice}:${carol}`]);
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)",
  [oldConversation, alice]);
await db.exec("set role authenticated");
assert.equal((await db.query("select get_conversation_mls_requirement($1) as required", [oldConversation])).rows[0].required, false);
assert.deepEqual((await routingBatch([oldConversation, direct, group])).rows[0].modes,
  { [oldConversation]: false, [direct]: true, [group]: true });
await as(bob, bobSession);
await fails(routingBatch([direct, oldConversation]), "ML006", "one missing membership rejects the whole batch");
await fails(db.query("select get_conversation_mls_requirement($1)", [oldConversation]), "ML006");
await as(alice, bobSession);
await fails(db.query("select get_conversation_mls_requirement($1)", [direct]), "MC028");
await fails(routingBatch([direct]), "MC028", "a borrowed session cannot classify local widget history");
await as(alice, aliceSession);
await db.exec("reset role");
await fails(createDirect(carol), "ML024");
await fails(db.query("update conversations set mls_from_creation=true where id=$1", [oldConversation]), "ML018");
assert.equal((await db.query("select mls_from_creation from conversations where id=$1", [oldConversation])).rows[0].mls_from_creation, false);
await fails(db.query(`
  insert into mls_initial_welcomes(
    conversation_id,bootstrap_id,sender_id,sender_device_id,group_id,
    membership_revision,roster,recipients,wire_version,welcome_wire
  ) values ($1,$2,$3,'alice-phone-01',$4,1,$5::jsonb,$6::jsonb,1,$7)`, [
  oldConversation, messageId, alice, Buffer.alloc(32, 2).toString("base64"),
  JSON.stringify([{ user_id: alice }, { user_id: carol }]),
  JSON.stringify([{ user_id: carol }]), Buffer.alloc(64, 2).toString("base64"),
]), "ML024");
await db.query("insert into user_blocks(blocker_id,blocked_id) values($1,$2)", [alice, bob]);
await fails(createDirect(bob), "ML006");

// The compact MLS fixture deliberately omits legacy RPC bodies; provide inert signatures to
// exercise the production migration's EXECUTE privileges (no legacy function is ever called as
// owner). Old authenticated clients must not be able to create plaintext-capable chats after
// cutover. The MLS-only RPCs remain callable by an authenticated device.
await db.exec(`
create function public.create_direct_conversation(uuid) returns uuid language sql as $$ select $1 $$;
create function public.create_group_conversation(text, uuid[]) returns uuid language sql as $$ select gen_random_uuid() $$;
create function public.rename_group_conversation(uuid, text) returns void language plpgsql as $$ begin end $$;
create function public.set_group_photo(uuid, text) returns void language plpgsql as $$ begin end $$;
create function public.add_group_members(uuid, uuid[]) returns void language plpgsql as $$ begin end $$;
create function public.remove_group_member(uuid, uuid) returns void language plpgsql as $$ begin end $$;
create function public.set_group_member_role(uuid, uuid, text) returns void language plpgsql as $$ begin end $$;
create function public.leave_group_conversation(uuid) returns void language plpgsql as $$ begin end $$;
grant execute on function public.create_direct_conversation(uuid) to authenticated;
grant execute on function public.create_group_conversation(text, uuid[]) to authenticated;
grant execute on function public.rename_group_conversation(uuid, text) to authenticated;
grant execute on function public.set_group_photo(uuid, text) to authenticated;
grant execute on function public.add_group_members(uuid, uuid[]) to authenticated;
grant execute on function public.remove_group_member(uuid, uuid) to authenticated;
grant execute on function public.set_group_member_role(uuid, uuid, text) to authenticated;
grant execute on function public.leave_group_conversation(uuid) to authenticated;
`);
await db.exec(await readFile(new URL(
  "../../supabase/migrations/20261209120000_mls_only_new_conversations.sql", import.meta.url,
), "utf8"));
await db.exec("set role authenticated");
await fails(db.query("select create_direct_conversation($1) as id", [bob]), "42501");
await fails(db.query("select create_group_conversation('plaintext', $1::uuid[]) as id", [[bob]]), "42501");
await fails(db.query("select rename_group_conversation($1,'plaintext')", [group]), "42501");
await fails(db.query("select set_group_photo($1,'raw-image')", [group]), "42501");
await fails(db.query("select add_group_members($1,$2::uuid[])", [group, [carol]]), "42501");
await fails(db.query("select remove_group_member($1,$2)", [group, bob]), "42501");
await fails(db.query("select set_group_member_role($1,$2,'admin')", [group, bob]), "42501");
await fails(db.query("select leave_group_conversation($1)", [group]), "42501");
assert.equal((await db.query("select has_function_privilege('create_mls_direct_conversation(uuid)', 'execute') as permitted")).rows[0].permitted, true);
assert.equal((await db.query("select has_function_privilege('create_mls_group_conversation(uuid[])', 'execute') as permitted")).rows[0].permitted, true);
await db.exec("reset role");

await db.close();
console.log("MLS-from-birth direct/group creation, legacy cutover and permissions tests passed");
