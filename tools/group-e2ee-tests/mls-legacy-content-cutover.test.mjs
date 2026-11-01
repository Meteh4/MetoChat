import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Isolated PostgreSQL permissions and RLS; stubbed legacy functions exercise the real
// name-based revoke across overloads. They do NOT model the bodies of the old RPCs.
const db = await createMlsDb({ withActivation: true });
await db.exec(await readFile(new URL(
  "../../supabase/migrations/20261212120000_mls_encrypted_media.sql", import.meta.url,
), "utf8"));

const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const session = "33333333-3333-3333-3333-333333333333";
const legacy = "44444444-4444-4444-4444-444444444444";
const client = "55555555-5555-5555-5555-555555555555";
const legacyPath = `${legacy}/${alice}/${client}/photo.jpg`;
const oldRpcNames = [
  "send_message", "send_encrypted_message", "send_group_encrypted_message",
  "edit_message", "edit_encrypted_message", "edit_group_encrypted_message",
  "forward_message", "set_message_reaction", "create_poll", "vote_poll",
  "set_encrypted_poll_ballot", "publish_group_sender_key", "rotate_group_sender_keys",
  "publish_group_key_deliveries", "search_messages", "search_my_conversations",
  "search_my_group_conversations",
];
const fails = (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});
for (const name of oldRpcNames) {
  await db.exec(`create function public.${name}(text) returns text language sql security definer as $$ select $1 $$;
    grant execute on function public.${name}(text) to authenticated;`);
}
// A second signature MUST also be cut off, even when a prior migration left it executable.
await db.exec(`create function public.send_message(uuid, text) returns text language sql
  security definer as $$ select $2 $$;
  grant execute on function public.send_message(uuid, text) to authenticated;
  create function public.delete_message_for_everyone(uuid) returns void language sql as $$ select null::void $$;
  create policy "Legacy media read fixture" on storage.objects for select to authenticated
    using (bucket_id='chat-media' and
      public.is_conversation_participant(public.chat_media_conversation_id(name)));`);

await db.query("insert into profiles(id) values($1),($2)", [alice, bob]);
await db.query("insert into auth.sessions(id,user_id) values($1,$2)", [session, alice]);
await db.query("insert into friendships(requester_id,addressee_id,status) values($1,$2,'accepted')", [alice, bob]);
await db.query("insert into conversations(id,kind,title) values($1,'group','Historical legacy')", [legacy]);
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)", [legacy, alice]);
await db.query("select set_config('request.jwt.claim.sub',$1,false)", [alice]);
await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
await db.exec("set role authenticated");
assert.equal((await db.query("select public.send_message('old writable RPC') as content")).rows[0].content,
  "old writable RPC");
await db.query("insert into storage.objects(bucket_id,name) values('chat-media',$1)", [legacyPath]);
await db.exec("reset role");

const migration = await readFile(new URL(
  "../../supabase/migrations/20261216120000_mls_legacy_content_cutover.sql", import.meta.url,
), "utf8");
await db.exec(migration);

for (const name of oldRpcNames) {
  for (const role of ["authenticated", "anon"]) {
    assert.equal((await db.query(
      "select has_function_privilege($1,$2::regprocedure,'EXECUTE') as allowed",
      [role, `public.${name}(text)`],
    )).rows[0].allowed, false, `${role} must not execute ${name}`);
  }
}
assert.equal((await db.query(`select has_function_privilege('authenticated',
  'public.send_message(uuid,text)'::regprocedure,'EXECUTE') as allowed`)).rows[0].allowed, false);
// A privilege is the boundary, not merely an internal MLS check in the old function body.
await db.exec("set role authenticated");
await fails(db.query("select public.send_message('plaintext')"), "42501");
await fails(db.query("select public.send_message($1::uuid,'plaintext')", [legacy]), "42501");
await fails(db.query("select public.search_messages('secret query')"), "42501");
await fails(db.query("insert into storage.objects(bucket_id,name) values('chat-media',$1)",
  [`${legacy}/${alice}/${client}/new.jpg`]), "42501");
assert.deepEqual((await db.query(
  "select name from storage.objects where bucket_id='chat-media'",
)).rows.map((row) => row.name), [legacyPath], "the old object remains readable and was not deleted");
assert.equal((await db.query(`select has_function_privilege('authenticated',
  'public.create_mls_direct_conversation(uuid)'::regprocedure,'EXECUTE') as allowed`)).rows[0].allowed, true);
assert.equal((await db.query(`select has_function_privilege('authenticated',
  'public.send_mls_application_message(text,uuid,uuid,text,bigint,integer,jsonb,text,smallint)'::regprocedure,
  'EXECUTE') as allowed`)).rows[0].allowed, true);
assert.equal((await db.query(`select has_table_privilege('authenticated','storage.objects','INSERT')
  as allowed`)).rows[0].allowed, true, "the separate MLS media upload policy remains usable");
assert.equal((await db.query(`select count(*)::int as n from pg_policies
  where schemaname='storage' and tablename='objects'
  and policyname='Members can upload MLS ciphertext media into their own folder'`)).rows[0].n, 1);
assert.equal((await db.query(`select has_function_privilege('authenticated',
  'public.delete_message_for_everyone(uuid)'::regprocedure,'EXECUTE') as allowed`)).rows[0].allowed,
true, "historical erasure must remain available");
const fresh = (await db.query("select create_mls_direct_conversation($1) as id", [bob])).rows[0].id;
await db.exec("reset role");
assert.deepEqual((await db.query("select mls_from_creation,title,group_photo_path from conversations where id=$1", [fresh])).rows[0],
  { mls_from_creation: true, title: null, group_photo_path: null });
// Privileged writes before a Welcome must never seed server-readable metadata.
await fails(db.query("insert into conversations(kind,title,mls_from_creation) values('group','raw title',true)"), "ML012");
await fails(db.query("insert into conversations(kind,group_photo_path,mls_from_creation) values('group','raw/photo',true)"), "ML012");
assert.equal((await db.query("select count(*)::int as n from storage.objects where bucket_id='chat-media'"))
  .rows[0].n, 1);
await db.close();
console.log("MLS legacy RPC, Storage upload and metadata-insert cutover tests passed");
