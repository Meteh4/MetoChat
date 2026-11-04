import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Real migration/RPCs in isolated PostgreSQL. Opaque test bytes are NOT native MLS proof.
const db = await createMlsDb({ withGroupRemovals: true, withNamedGroupBirth: true });
await db.exec(`
create table public.device_keys(
    id uuid primary key default gen_random_uuid(), user_id uuid not null references profiles(id),
    public_key text not null, created_at timestamptz not null default now()
);
create table public.group_key_deliveries(group_id uuid not null references conversations(id));
`);
// Bring in the EXACT pre-fix legacy device-key trigger to reproduce a stranded Welcome.
const legacy = await readFile(new URL(
  "../../supabase/migrations/20261121120000_group_key_delivery.sql", import.meta.url,
), "utf8");
const start = legacy.indexOf("create function public.bump_group_key_epoch_on_device_key_change()");
const end = legacy.indexOf("-- A snapshot", start);
assert.ok(start > 0 && end > start);
await db.exec(legacy.slice(start, end));

const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const stranger = "33333333-3333-3333-3333-333333333333";
const sessionA = "44444444-4444-4444-4444-444444444444";
const sessionB = "55555555-5555-5555-5555-555555555555";
const group = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const legacyGroup = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
const bootstrap = "cccccccc-cccc-4ccc-8ccc-cccccccccccc";
const senderDevice = "alice-phone-01";
const receiverDevice = "bob-phone-01";
const key = (n) => Buffer.alloc(32, n).toString("base64");
const wire = Buffer.alloc(64, 9).toString("base64");
const expiry = new Date(Date.now() + 86400_000).toISOString();
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
};
const fails = (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});
const repair = (id = group, batch = bootstrap, device = senderDevice) => db.query(
  "select repair_mls_initial_group_revision($1,$2,$3) as repaired", [id, batch, device],
);
const revision = async (id) => (await db.query(
  "select group_sender_key_version as n from conversations where id=$1", [id],
)).rows[0].n;
const inbox = () => db.query("select * from get_mls_initial_welcome_inbox($1)", [receiverDevice]);

await db.query("insert into profiles(id) values($1),($2),($3)", [alice, bob, stranger]);
await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4)",
  [sessionA, alice, sessionB, bob]);
await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3),($4,$5,$6)",
  [alice, sessionA, senderDevice, bob, sessionB, receiverDevice]);
await db.query("insert into friendships(requester_id,addressee_id,status) values($1,$2,'accepted')", [alice, bob]);
await as(alice, sessionA);
await db.query("select register_mls_device($1,$2)", [senderDevice, key(1)]);
await as(bob, sessionB);
await db.query("select register_mls_device($1,$2)", [receiverDevice, key(2)]);
await db.query("select publish_mls_key_packages($1,$2::jsonb)", [receiverDevice,
  JSON.stringify([{ package_ref: key(3), key_package: wire, expires_at: expiry }])]);
await as(alice, sessionA);
assert.equal((await db.query("select create_mls_group_conversation_with_id($1,$2::uuid[]) as id",
  [group, [bob]])).rows[0].id, group);
assert.equal(await revision(group), 3, "only the two original membership inserts bump the version");
const roster = (await db.query("select current_mls_wire_roster($1) as roster", [group])).rows[0].roster;
const target = (await db.query(
  "select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
  [senderDevice, group, bootstrap, bob, receiverDevice, 1, key(2)],
)).rows[0];
await db.query(
  "select * from publish_mls_initial_welcome($1,$2,$3,$4,3,$5::jsonb,$6::jsonb,$7,1::smallint)",
  [senderDevice, group, bootstrap, key(4), JSON.stringify(roster),
    JSON.stringify([{ user_id: bob, device_id: receiverDevice, package_ref: target.package_ref }]), wire],
);
await as(bob, sessionB);
assert.equal((await inbox()).rows.length, 1, "the original target can see the immutable Welcome");
await db.query("insert into device_keys(user_id,public_key) values($1,'legacy-A'),($2,'legacy-B')", [alice, bob]);
assert.equal(await revision(group), 5, "the old trigger causes the exact MLS/legacy drift");
assert.equal((await inbox()).rows.length, 0, "the revision filter strands the Welcome before native join");
assert.equal((await db.query("select count(*)::int as n from mls_initial_welcome_recipients where acknowledged_at is not null")).rows[0].n, 0);

const migration = await readFile(new URL(
  "../../supabase/migrations/20270107120000_mls_group_revision_isolation.sql", import.meta.url,
), "utf8");
await db.exec(migration);
assert.equal(await revision(group), 5, "a migration must not silently rewrite an unknown group");
await fails(repair(group, bootstrap, receiverDevice), "ML006", "a participant is not the creator");
await db.exec("set role anon");
await fails(repair(), "42501");
await db.exec("reset role");
await as(alice, sessionA);
await fails(repair(group, "dddddddd-dddd-4ddd-8ddd-dddddddddddd"), "ML025");
await fails(repair(group, bootstrap, receiverDevice), "ML002");
await fails(repair(legacyGroup), "ML006");

// A session (including disabled), later membership, or legacy delivery makes rollback unsafe.
await db.exec("begin");
await db.query("insert into mls_conversation_sessions(conversation_id,group_id,epoch,membership_revision,roster,enabled) values($1,$2,1,3,$3::jsonb,false)",
  [group, key(4), JSON.stringify(roster)]);
await fails(repair(), "ML017");
await db.exec("rollback");
await db.exec("begin");
await db.query("update conversation_participants set joined_at=now()+interval '1 day' where conversation_id=$1 and user_id=$2", [group, bob]);
await fails(repair(), "ML017");
await db.exec("rollback");
await db.exec("begin");
await db.query("insert into group_key_deliveries(group_id) values($1)", [group]);
await fails(repair(), "ML017");
await db.exec("rollback");

assert.equal((await repair()).rows[0].repaired, true);
assert.equal(await revision(group), 3);
assert.equal((await repair()).rows[0].repaired, true, "an exact retry cannot rotate again");
assert.equal((await db.query("select count(*)::int as n from mls_conversation_sessions")).rows[0].n, 0,
  "recovery must not invent an MLS session");
await as(bob, sessionB);
assert.equal((await inbox()).rows.length, 1, "the ORIGINAL Welcome is visible after repair");
assert.equal((await db.query("select count(*)::int as n from mls_initial_welcome_recipients where acknowledged_at is not null")).rows[0].n, 0,
  "the target has NOT joined; recovery cannot fabricate its native ACK");
await as(alice, sessionA);
assert.equal((await db.query("select activate_mls_initial_conversation($1,$2,$3) as active",
  [senderDevice, group, bootstrap])).rows[0].active, true,
"the exact repaired Welcome can activate while the recipient is offline");
assert.equal((await db.query("select count(*)::int as n from mls_initial_welcome_recipients where acknowledged_at is not null")).rows[0].n, 0,
  "revision repair and sender activation must not invent a native join");
await as(bob, sessionB);
assert.equal((await inbox()).rows.length, 1, "the recipient can still join after sender activation");
await as(alice, sessionA);

// New independent legacy device changes rotate legacy groups, but never the repaired MLS group.
await db.query("insert into conversations(id,kind,created_by,mls_from_creation) values($1,'group',$2,false)",
  [legacyGroup, alice]);
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2),($1,$3)",
  [legacyGroup, alice, bob]);
const beforeLegacy = await revision(legacyGroup);
await db.query("insert into device_keys(user_id,public_key) values($1,'legacy-A2')", [alice]);
assert.equal(await revision(legacyGroup), beforeLegacy + 1);
assert.equal(await revision(group), 3);
await fails(repair(legacyGroup), "ML006", "a legacy group must never be repaired as MLS");
await db.exec("set role service_role");
await fails(repair(), "42501");
await db.exec("reset role");

await db.close();
console.log("MLS revision isolation/recovery: legacy rotation preserved; exact owner-only repair never fabricates native joins or sessions");
