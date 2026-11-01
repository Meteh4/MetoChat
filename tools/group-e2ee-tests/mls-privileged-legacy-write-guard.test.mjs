import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Privilege revocation alone does not constrain SECURITY DEFINER functions or service-role
// scripts. Use the real SQL triggers, not a stub, to exercise both boundaries and erasure.
const db = await createMlsDb({ withActivation: true });
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const session = "33333333-3333-3333-3333-333333333333";
const legacy = "44444444-4444-4444-4444-444444444444";
const oldPoll = "55555555-5555-5555-5555-555555555555";
const oldQuote = "66666666-6666-6666-6666-666666666666";
const option = "77777777-7777-7777-7777-777777777777";
const fails = (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});
const migration = async (name) => db.exec(await readFile(new URL(
  `../../supabase/migrations/${name}.sql`, import.meta.url,
), "utf8"));

// The compact fixture contains only the legacy columns used by MLS tests. Add the shipped
// tombstone/preview and sidecar shapes so the migration can check every written surface.
await db.exec(`
alter table public.messages
  add column edited_at timestamptz, add column updated_at timestamptz default now(),
  add column link_preview_suppressed boolean not null default false,
  add column future_unreviewed_content text;
create table public.message_mentions(message_id uuid references public.messages(id), user_id uuid);
create table public.message_reactions(message_id uuid references public.messages(id), user_id uuid, emoji text);
create table public.message_polls(message_id uuid primary key references public.messages(id));
create table public.message_poll_options(id uuid primary key, message_id uuid references public.messages(id), text text);
create table public.message_poll_votes(option_id uuid references public.message_poll_options(id),
    message_id uuid references public.messages(id), user_id uuid);
create table public.encrypted_poll_ballots(message_id uuid references public.messages(id),
    voter_id uuid, ciphertext text);
create table public.link_preview_cache(url_hash text primary key, normalized_url text,
    status text, preview jsonb);
grant all on public.link_preview_cache to service_role;
grant all on public.conversations, public.messages, public.message_attachments,
  public.message_mentions, public.message_reactions, public.message_polls,
  public.message_poll_options, public.message_poll_votes, public.encrypted_poll_ballots
  to authenticated, service_role;
grant usage on schema storage to service_role;
grant all on storage.objects to service_role;
create policy "Service writer fixture" on storage.objects for all to service_role
  using (true) with check (true);
`);
await db.query("insert into storage.objects(bucket_id,name) values('chat-media','old/object')");
await db.query("insert into link_preview_cache(url_hash,normalized_url,status) values('old','https://example.com/old','empty')");
await db.query("insert into profiles(id) values($1),($2)", [alice, bob]);
await db.query("insert into auth.sessions(id,user_id) values($1,$2)", [session, alice]);
await db.query("insert into friendships(requester_id,addressee_id,status) values($1,$2,'accepted')", [alice, bob]);
await db.query("insert into conversations(id,kind,title,group_photo_path) values($1,'group','Old name','old/photo')", [legacy]);
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)", [legacy, alice]);
await db.query("insert into messages(id,conversation_id,sender_id,kind,body,link_preview) values($1,$2,$3,'text','Old poll question',$4::jsonb)",
  [oldPoll, legacy, alice, '{"url":"https://example.com/old"}']);
await db.query("insert into messages(id,conversation_id,sender_id,kind,body,reply_to_id) values($1,$2,$3,'text','Old reply',$4)",
  [oldQuote, legacy, alice, oldPoll]);
await db.query("insert into message_attachments(message_id,storage_path) values($1,'old/photo')", [oldPoll]);
await db.query("insert into message_mentions(message_id,user_id) values($1,$2)", [oldPoll, bob]);
await db.query("insert into message_reactions(message_id,user_id,emoji) values($1,$2,'heart')", [oldPoll, bob]);
await db.query("insert into message_polls(message_id) values($1)", [oldPoll]);
await db.query("insert into message_poll_options(id,message_id,text) values($1,$2,'Old choice')", [option, oldPoll]);
await db.query("insert into message_poll_votes(option_id,message_id,user_id) values($1,$2,$3)", [option, oldPoll, bob]);
await db.query("insert into encrypted_poll_ballots(message_id,voter_id,ciphertext) values($1,$2,'old ballot')", [oldPoll, bob]);
await migration("20261216120000_mls_legacy_content_cutover");
await migration("20261217120000_mls_privileged_legacy_write_guard");

const sidecars = ["message_attachments", "message_mentions", "message_reactions", "message_polls",
  "message_poll_options", "message_poll_votes", "encrypted_poll_ballots"];
const countFor = async (table) => (await db.query(`select count(*)::int as n from public.${table} where message_id=$1`,
  [oldPoll])).rows[0].n;
// No migration rewrites or removes historical user content.
for (const table of sidecars) assert.equal(await countFor(table), 1, table);
assert.equal((await db.query("select body from public.messages where id=$1", [oldPoll])).rows[0].body,
  "Old poll question");
assert.equal((await db.query("select count(*)::int as n from storage.objects where bucket_id='chat-media'"))
  .rows[0].n, 1, "an old object must survive migration without any rewrite");

await db.exec("set role authenticated");
await fails(db.query("insert into public.messages(id,conversation_id,kind,body) values($1,$2,'text','raw')",
  [option, legacy]), "42501");
await fails(db.query("update public.conversations set title='new plaintext' where id=$1", [legacy]), "42501");
for (const table of sidecars) {
  assert.equal((await db.query("select has_table_privilege('authenticated',$1,'INSERT') as allowed",
    [`public.${table}`])).rows[0].allowed, false, table);
}
await db.exec("reset role");

// Bypass the revoked PostgREST role (as a service-role function would). The ROW triggers must
// still reject every old writer, including encrypted-but-NOT-MLS ballots and system rows.
await db.exec("set role service_role");
await fails(db.query("insert into public.conversations(id,kind,title) values($1,'group','raw name')",
  [option]), "ML012");
await fails(db.query("insert into public.conversations(id,kind,title) values($1,'group',null)",
  [option]), "ML012");
await fails(db.query("update public.conversations set title='raw rename' where id=$1", [legacy]), "ML012");
await fails(db.query("update public.conversations set group_photo_path='raw/replacement' where id=$1", [legacy]), "ML012");
await fails(db.query("insert into public.messages(id,conversation_id,sender_id,kind,body) values($1,$2,$3,'system','raw event')",
  [option, legacy, alice]), "ML012");
await fails(db.query("insert into public.messages(id,conversation_id,sender_id,kind,ciphertext) values($1,$2,$3,'text','non-MLS cipher')",
  [option, legacy, alice]), "ML012");
await fails(db.query("update public.messages set body='edited old text' where id=$1", [oldPoll]), "ML012");
await fails(db.query("update public.messages set future_unreviewed_content='new field' where id=$1",
  [oldPoll]), "ML012");
await fails(db.query("update public.messages set ciphertext='new old-mode bytes' where id=$1", [oldPoll]), "ML012");
await fails(db.query("update public.messages set link_preview=$2::jsonb where id=$1",
  [oldPoll, '{"url":"https://example.com/new"}']), "ML012");
await fails(db.query("update public.messages set reply_to_id=$2 where id=$1", [oldQuote, oldQuote]), "ML012");
await fails(db.query("insert into public.message_mentions(message_id,user_id) values($1,$2)",
  [oldPoll, alice]), "ML012");
await fails(db.query("insert into public.message_poll_options(id,message_id,text) values($1,$2,'Raw choice')",
  [oldQuote, oldPoll]), "ML012");
await fails(db.query("update public.message_reactions set emoji='smile' where message_id=$1", [oldPoll]), "ML012");
await fails(db.query("insert into public.encrypted_poll_ballots(message_id,voter_id,ciphertext) values($1,$2,'not MLS')",
  [oldQuote, bob]), "ML012");
for (const table of sidecars) {
  await fails(db.query(`update public.${table} set message_id=$1 where message_id=$1`, [oldPoll]), "ML012");
  assert.equal(await countFor(table), 1, table);
}
await fails(db.query("insert into public.link_preview_cache(url_hash,normalized_url,status) values('new','https://example.com/private','empty')"), "ML012");
await fails(db.query("update public.link_preview_cache set normalized_url='https://example.com/changed' where url_hash='old'"), "ML012");
assert.equal((await db.query("select normalized_url from public.link_preview_cache where url_hash='old'"))
  .rows[0].normalized_url, "https://example.com/old");
await fails(db.query("insert into storage.objects(bucket_id,name) values('chat-media','new/raw')"), "ML012");
await fails(db.query("insert into storage.objects(bucket_id,name) values('link-previews','public/raw')"), "ML012");
await fails(db.query("update storage.objects set name='changed/object' where name='old/object'"), "ML012");
await db.query("insert into storage.objects(bucket_id,name) values('mls-media','opaque/example.bin')");
assert.equal((await db.query("select name from storage.objects where bucket_id='chat-media'"))
  .rows[0].name, "old/object", "historical objects remain readable");

// An admin or a user-triggered deletion may NULL old metadata, redact a preview/quote, and
// tombstone a message. Purge ALL attached options/votes/mentions and old media references on
// that deletion, without touching the Storage bucket itself.
await db.query("update public.conversations set title=null,group_photo_path=null where id=$1", [legacy]);
await db.query("update public.messages set link_preview=null,updated_at=now() where id=$1", [oldPoll]);
await db.query("update public.messages set reply_to_id=null,updated_at=now() where id=$1", [oldQuote]);
await db.query("update public.messages set updated_at=now() where id=$1", [oldPoll]);
await db.query("update public.messages set body=null,link_preview_suppressed=false,deleted_at=now(),updated_at=now() where id=$1",
  [oldPoll]);
for (const table of sidecars) assert.equal(await countFor(table), 0, table);
await fails(db.query("update public.messages set deleted_at=null,body='resurrected' where id=$1", [oldPoll]), "ML012");
await fails(db.query("update public.messages set body='leak' where id=$1", [oldPoll]), "ML012");
assert.equal((await db.query("select body from public.messages where id=$1", [oldQuote])).rows[0].body,
  "Old reply", "historical reads must survive the cutover");
await db.exec("reset role");

await db.query("select set_config('request.jwt.claim.sub',$1,false)", [alice]);
await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
await db.exec("set role authenticated");
const created = (await db.query("select public.create_mls_direct_conversation($1) as id", [bob])).rows[0].id;
const createdGroup = (await db.query("select public.create_mls_group_conversation($1::uuid[]) as id", [[bob]])).rows[0].id;
await db.exec("reset role");
for (const id of [created, createdGroup]) {
  assert.deepEqual((await db.query("select mls_from_creation,title,group_photo_path from public.conversations where id=$1",
    [id])).rows[0], { mls_from_creation: true, title: null, group_photo_path: null });
}
assert.equal((await db.query("select count(*)::int as n from public.messages")).rows[0].n, 2);
await db.close();
console.log("MLS privileged legacy writers and historical erasure guard tests passed");
