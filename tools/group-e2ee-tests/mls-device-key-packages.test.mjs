import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";
import assert from "node:assert/strict";

// Real PostgreSQL functions/RLS, with only the session/conversation tables the migration uses.
// PGlite is not a substitute for concurrent multi-connection Postgres or an MLS implementation.
const db = new PGlite();
await db.exec(`
create role anon;
create role authenticated;
create schema auth;
create table public.profiles(id uuid primary key);
create table auth.sessions(id uuid primary key, user_id uuid not null);
create table public.device_sessions(
    user_id uuid not null,
    auth_session_id uuid not null,
    device_id text,
    revoked_at timestamptz,
    last_seen_at timestamptz not null default now()
);
create table public.conversations(
    id uuid primary key,
    group_sender_key_version integer not null default 1
);
create table public.conversation_participants(
    conversation_id uuid not null references public.conversations(id),
    user_id uuid not null references public.profiles(id) on delete cascade,
    primary key(conversation_id,user_id)
);
create function auth.uid() returns uuid language sql stable as $$
    select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid
$$;
create function public.require_auth_session() returns uuid language plpgsql stable as $$
declare
    session_id uuid := nullif(current_setting('request.jwt.claim.session_id', true), '')::uuid;
begin
    if not exists (select 1 from auth.sessions s where s.id = session_id and s.user_id = auth.uid()) then
        raise exception 'device_session_ended' using errcode = 'MC028';
    end if;
    return session_id;
end;
$$;
`);
const migration = new URL(
  "../../supabase/migrations/20261202120000_mls_device_key_packages.sql",
  import.meta.url,
);
await db.exec(await readFile(migration, "utf8"));
await db.exec(await readFile(new URL(
  "../../supabase/migrations/20261211120000_mls_key_package_availability.sql",
  import.meta.url,
), "utf8"));

const direct = "11111111-1111-1111-1111-111111111111";
const group = "22222222-2222-2222-2222-222222222222";
const alice = "33333333-3333-3333-3333-333333333333";
const bob = "44444444-4444-4444-4444-444444444444";
const outsider = "55555555-5555-5555-5555-555555555555";
const aliceSession = "66666666-6666-6666-6666-666666666666";
const aliceSecondSession = "77777777-7777-7777-7777-777777777777";
const bobSession = "88888888-8888-8888-8888-888888888888";
const outsiderSession = "99999999-9999-9999-9999-999999999999";
const bobSecondSession = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
const legacyAliceSession = "cccccccc-cccc-cccc-cccc-cccccccccccc";
const aliceDevice = "alice-phone-01";
const aliceSecondDevice = "alice-laptop-02";
const bobDevice = "bob-phone-01";
const bobSecondDevice = "bob-laptop-02";
const outsiderDevice = "outsider-01";
const signingKey = (number) => Buffer.alloc(32, number).toString("base64");
const packageRef = (number) => Buffer.alloc(32, number).toString("base64");
const packageBytes = (number) => Buffer.alloc(96, number).toString("base64");
const expiry = new Date(Date.now() + 3600_000).toISOString();
const item = (number) => ({
  package_ref: packageRef(number),
  key_package: packageBytes(number),
  expires_at: expiry,
});
const register = (device, key) => db.query("select register_mls_device($1,$2) as revision", [device, key]);
const revoke = (device) => db.query("select revoke_mls_device($1) as revision", [device]);
const publish = (device, items) =>
  db.query("select publish_mls_key_packages($1,$2::jsonb)", [device, JSON.stringify(items)]);
const available = async (device) => (await db.query(
  "select get_mls_available_key_package_count($1) as count", [device],
)).rows[0].count;
const confirm = async (device, items) => (await db.query(
  "select confirm_mls_key_package_publications($1,$2::jsonb) as refs",
  [device, JSON.stringify(items)],
)).rows[0].refs;
const directory = async (conversationId = group) =>
  (await db.query("select * from get_mls_device_directory($1)", [conversationId])).rows;
const claim = (device, revision, key, conversationId = group, recipient = bob, senderDevice = aliceDevice) =>
  db.query(
    "select * from claim_mls_key_package($1,$2,$3,$4,$5,$6)",
    [senderDevice, conversationId, recipient, device, revision, key],
  );
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub', $1, false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id', $1, false)", [session]);
};
const fails = (promise, code) =>
  assert.rejects(promise, (error) => {
    assert.equal(error.code, code, error.message);
    return true;
  });

await db.query("insert into profiles(id) values ($1),($2),($3)", [alice, bob, outsider]);
await db.query(
  "insert into auth.sessions(id,user_id) values ($1,$2),($3,$2),($4,$5),($6,$7)",
  [aliceSession, alice, aliceSecondSession, bobSession, bob, outsiderSession, outsider],
);
await db.query(
  `insert into device_sessions(user_id,auth_session_id,device_id) values
   ($1,$2,$3),($1,$4,$5),($6,$7,$8),($9,$10,$11)`,
  [
    alice, aliceSession, aliceDevice, aliceSecondSession, aliceSecondDevice,
    bob, bobSession, bobDevice, outsider, outsiderSession, outsiderDevice,
  ],
);
await db.query(
  "insert into conversations(id,group_sender_key_version) values ($1,5),($2,1)",
  [group, direct],
);
await db.query(
  `insert into conversation_participants(conversation_id,user_id)
   values ($1,$3),($1,$4),($2,$3),($2,$4)`,
  [group, direct, alice, bob],
);

await as(alice, "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
await fails(register(aliceDevice, signingKey(1)), "MC028");
await fails(available(aliceDevice), "MC028");
await fails(directory(), "MC028");
await as(alice, aliceSession);
await fails(available(aliceDevice), "ML002");
await fails(available("invalid device!"), "ML001");
await fails(confirm(aliceDevice, [item(1)]), "ML002");
const missing = await directory();
assert.equal(missing.length, 3, "all three live sessions need a directory row before enrollment");
assert.ok(missing.every((row) => row.signature_key === null && row.revision === 0));
assert.deepEqual(missing.map((row) => row.device_id), [aliceSecondDevice, aliceDevice, bobDevice]);
await fails(register(bobDevice, signingKey(3)), "ML002");
await fails(register(aliceDevice, "not a valid Ed25519 public key"), "ML001");
assert.equal((await register(aliceDevice, signingKey(1))).rows[0].revision, 1);
assert.equal((await register(aliceDevice, signingKey(1))).rows[0].revision, 1);
assert.equal(await available(aliceDevice), 0);
await fails(available(bobDevice), "ML002");
await fails(register(aliceDevice, signingKey(2)), "ML003");
await fails(publish(aliceSecondDevice, [item(1)]), "ML002");
await as(alice, aliceSecondSession);
assert.equal((await register(aliceSecondDevice, signingKey(2))).rows[0].revision, 2);
await as(bob, bobSession);
assert.equal((await register(bobDevice, signingKey(3))).rows[0].revision, 1);
await fails(register("bob-laptop-02", signingKey(3)), "ML002");
await db.query("update device_sessions set last_seen_at=now() where auth_session_id=$1", [bobSession]);
assert.equal((await directory()).find((row) => row.user_id === bob).revision, 1);

await as(alice, aliceSession);
const roster = await directory();
assert.equal(roster.length, 3);
assert.deepEqual(roster.map((row) => row.user_id), [alice, alice, bob]);
assert.deepEqual(roster.map((row) => row.revision), [2, 2, 1]);
assert.ok(roster.every((row) => row.membership_revision === 5));
assert.equal(roster[2].credential_identity, `metochat:mls:v1:${bob}:${bobDevice}`);
assert.equal((await directory(direct))[2].membership_revision, 1);
await fails(directory("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"), "ML006");

// A participant can consume a package only when the exact directory key and revision still match.
await fails(claim(bobDevice, 1, signingKey(3)), "ML009");
await as(bob, bobSession);
await fails(publish(bobDevice, []), "ML004");
await fails(publish(bobDevice, [item(4), item(4)]), "ML004");
await fails(publish(bobDevice, [{ ...item(4), expires_at: new Date(Date.now() - 1).toISOString() }]), "ML004");
await fails(publish(bobDevice, [{ ...item(4), package_ref: "invalid!" }]), "ML004");
await publish(bobDevice, [item(4), item(5)]);
assert.equal(await available(bobDevice), 2);
assert.deepEqual(await confirm(bobDevice, [item(4), item(5), item(100)]),
  [packageRef(4), packageRef(5)]);
await fails(confirm(bobDevice, [{ ...item(4), key_package: packageBytes(7) }]), "ML005");
await fails(confirm(bobDevice, [item(4), item(4)]), "ML004");
await publish(bobDevice, [item(4)]); // exact, unclaimed re-publish is idempotent
assert.equal(await available(bobDevice), 2);
await as(alice, aliceSession);
await fails(available(bobDevice), "ML002");
await fails(confirm(bobDevice, [item(4)]), "ML002");
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)", [group, outsider]);
await fails(claim(bobDevice, 1, signingKey(3)), "ML011"); // another group member lacks MLS keys
await db.query("delete from conversation_participants where conversation_id=$1 and user_id=$2", [group, outsider]);

// A second signed-in device must NOT disappear, even before the mirror has a device row.
// Even a valid KeyPackage for Bob's phone cannot be claimed until the new laptop enrolls.
await db.query("insert into auth.sessions(id,user_id) values ($1,$2)", [bobSecondSession, bob]);
await as(alice, aliceSession);
const missingMirror = (await directory()).find((row) => row.user_id === bob && row.device_id === null);
assert.equal(missingMirror.signature_key, null);
await fails(claim(bobDevice, 1, signingKey(3)), "ML011");
await db.query(
  "insert into device_sessions(user_id,auth_session_id,device_id) values ($1,$2,$3)",
  [bob, bobSecondSession, bobSecondDevice],
);
const missingBob = (await directory()).find((row) => row.device_id === bobSecondDevice);
assert.equal(missingBob.signature_key, null);
assert.equal(missingBob.credential_identity, null);
assert.equal(missingBob.revision, 2);
await fails(claim(bobDevice, 2, signingKey(3)), "ML011");
await as(bob, bobSecondSession);
assert.equal((await register(bobSecondDevice, signingKey(7))).rows[0].revision, 3);
await as(alice, aliceSession);
await fails(claim(bobDevice, 1, signingKey(3)), "ML007");
assert.equal((await directory()).find((row) => row.device_id === bobSecondDevice).signature_key, signingKey(7));
await fails(claim(bobDevice, 4, signingKey(3)), "ML007");
await fails(claim(bobDevice, 3, signingKey(2)), "ML007");
await fails(claim(bobDevice, 3, signingKey(3), group, outsider), "ML006");
const first = (await claim(bobDevice, 3, signingKey(3))).rows[0];
assert.equal(first.package_ref, packageRef(4));
assert.equal(first.key_package, packageBytes(4));
assert.equal(first.signature_key, signingKey(3));
assert.equal(first.credential_identity, `metochat:mls:v1:${bob}:${bobDevice}`);
const second = (await claim(bobDevice, 3, signingKey(3))).rows[0];
assert.equal(second.package_ref, packageRef(5));
await fails(claim(bobDevice, 3, signingKey(3)), "ML009");
await as(bob, bobSession);
assert.equal(await available(bobDevice), 0, "claimed packages are never available again");
assert.deepEqual(await confirm(bobDevice, [item(4), item(5)]),
  [packageRef(4), packageRef(5)], "lost publish replies can be confirmed after a claim");
await as(alice, aliceSession);

// A pre-MLS session without a device ID also stays visible and blocks a one-device send.
await db.query("insert into auth.sessions(id,user_id) values ($1,$2)", [legacyAliceSession, alice]);
await db.query(
  "insert into device_sessions(user_id,auth_session_id,device_id) values ($1,$2,null)",
  [alice, legacyAliceSession],
);
assert.ok((await directory()).some((row) => row.user_id === alice && row.device_id === null && row.signature_key === null));
await fails(claim(bobDevice, 3, signingKey(3)), "ML011");
await db.query("update device_sessions set revoked_at=now() where auth_session_id=$1", [legacyAliceSession]);
assert.equal((await directory()).find((row) => row.device_id === aliceDevice).revision, 4);
await as(bob, bobSession);
await fails(publish(bobDevice, [item(4)]), "ML005");
await fails(publish(bobDevice, [{ ...item(5), key_package: packageBytes(7) }]), "ML005");
await as(alice, aliceSession);
await fails(publish(aliceDevice, [item(4)]), "ML005");

// SQL RLS and grants matter: PostgREST must not expose raw package bytes, revisions or a reset.
await db.exec("set role authenticated");
await fails(db.query("select * from mls_key_packages"), "42501");
await fails(db.query("update mls_device_directory set revoked_at=null"), "42501");
await db.exec("reset role");
await as(outsider, outsiderSession);
await register(outsiderDevice, signingKey(6));
await fails(directory(), "ML006");
await fails(claim(bobDevice, 1, signingKey(3), group, bob, outsiderDevice), "ML006");
await db.exec("set role anon");
await fails(directory(), "42501");
await fails(available(aliceDevice), "42501");
await fails(confirm(aliceDevice, [item(4)]), "42501");
await db.exec("reset role");

// The account owner can revoke an installation from another signed-in device. Neither replay nor
// a new sign-in under the same ID can resurrect its signing key or its already claimed packages.
await as(bob, bobSession);
assert.equal((await revoke(bobDevice)).rows[0].revision, 4);
assert.equal((await revoke(bobDevice)).rows[0].revision, 4);
await fails(available(bobDevice), "ML002");
await fails(confirm(bobDevice, [item(4)]), "ML002");
await fails(register(bobDevice, signingKey(3)), "ML003");
await fails(publish(bobDevice, [item(6)]), "ML002");
await fails(claim(aliceDevice, 1, signingKey(1), group, alice, bobDevice), "ML002");
await as(alice, aliceSession);
const afterRevoke = await directory();
assert.deepEqual(afterRevoke.filter((row) => row.user_id === bob).map((row) => row.device_id), [bobSecondDevice, bobDevice]);
assert.equal(afterRevoke.find((row) => row.device_id === bobDevice).signature_key, null);
await fails(claim(bobDevice, 2, signingKey(3)), "ML007");
// A revoked MLS key still belongs to a signed-in device until that session also ends; it must
// prevent a group claim. Bob's remaining enrolled laptop remains eligible afterwards.
await db.query("update device_sessions set revoked_at=now() where auth_session_id=$1", [bobSession]);
assert.deepEqual((await directory()).filter((row) => row.user_id === bob).map((row) => row.device_id), [bobSecondDevice]);

// Signing out also removes a device from the live directory, even without an explicit MLS revoke.
await db.query("update device_sessions set revoked_at=now() where auth_session_id=$1", [aliceSecondSession]);
assert.deepEqual((await directory()).filter((row) => row.user_id === alice).map((row) => row.device_id), [aliceDevice]);

// A failed transaction leaves no published reference. Expiry is checked at claim time, not only
// upload time; a deleted claimant never makes its previously consumed reference available again.
await db.exec("begin");
await publish(aliceDevice, [item(202)]);
await db.exec("rollback");
assert.equal((await db.query("select count(*)::int as count from mls_key_packages where package_ref=$1", [packageRef(202)])).rows[0].count, 0);
await publish(aliceDevice, [item(200), item(201)]);
await db.query("update mls_key_packages set expires_at=now()-interval '1 second' where package_ref=$1", [packageRef(200)]);
assert.equal(await available(aliceDevice), 1, "expired packages do not count toward replenishment");
const expiredAt = (await db.query(
  "select expires_at from mls_key_packages where package_ref=$1", [packageRef(200)],
)).rows[0].expires_at;
assert.deepEqual(await confirm(aliceDevice, [{ ...item(200), expires_at: new Date(expiredAt).toISOString() }]),
  [packageRef(200)], "an expired matching package is confirmable, never claimable again");
await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2)", [group, outsider]);
await as(outsider, outsiderSession);
assert.equal((await claim(aliceDevice, 5, signingKey(1), group, alice, outsiderDevice)).rows[0].package_ref, packageRef(201));
await db.query("delete from profiles where id=$1", [outsider]);
const consumed = (await db.query(
  "select claimed_by,claimed_at from mls_key_packages where package_ref=$1", [packageRef(201)],
)).rows[0];
assert.equal(consumed.claimed_by, null);
assert.ok(consumed.claimed_at !== null);

await as(alice, aliceSession);
assert.equal(await available(aliceDevice), 0, "deleted claimant cannot make a claimed package reusable");
for (let start = 10; start < 110; start += 25) {
  await publish(aliceDevice, Array.from({ length: 25 }, (_, index) => item(start + index)));
}
await fails(publish(aliceDevice, [item(110)]), "ML008");
assert.equal((await db.query(
  "select count(*)::int as count from mls_key_packages where user_id=$1 and claimed_at is null and expires_at>now()",
  [alice],
)).rows[0].count, 100);
await db.close();
console.log("MLS device directory and one-time KeyPackage RPC tests passed");
