import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Real initial-Welcome migrations with placeholder public MLS wires, not a native MLS test.
const db = await createMlsDb({ withWelcomes: true });
const migration = await readFile(new URL(
  "../../supabase/migrations/20270105120000_mls_atomic_initial_package_claims.sql",
  import.meta.url,
), "utf8");
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const outsider = "33333333-3333-3333-3333-333333333333";
const conversation = "44444444-4444-4444-4444-444444444444";
const bootstrap = "55555555-5555-5555-5555-555555555555";
const rival = "66666666-6666-6666-6666-666666666666";
const aliceSession = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
const tabletSession = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
const bobSession = "cccccccc-cccc-cccc-cccc-cccccccccccc";
const outsiderSession = "dddddddd-dddd-dddd-dddd-dddddddddddd";
const sender = "alice-phone-01";
const tablet = "alice-tablet-02";
const peer = "bob-phone-01";
const key = (n) => Buffer.alloc(32, n).toString("base64");
const wire = Buffer.alloc(64, 9).toString("base64");
const expiry = new Date(Date.now() + 86400_000).toISOString();
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
};
const publish = (device, ref) => db.query("select publish_mls_key_packages($1,$2::jsonb)", [
  device, JSON.stringify([{ package_ref: ref, key_package: wire, expires_at: expiry }]),
]);
const fails = (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});

try {
  await db.exec(migration);
  await db.query("insert into profiles(id) values($1),($2),($3)", [alice, bob, outsider]);
  await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4),($5,$6),($7,$8)",
    [aliceSession, alice, tabletSession, alice, bobSession, bob, outsiderSession, outsider]);
  await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3),($4,$5,$6),($7,$8,$9),($10,$11,$12)",
    [alice, aliceSession, sender, alice, tabletSession, tablet,
      bob, bobSession, peer, outsider, outsiderSession, "outsider-01"]);
  await db.query("insert into conversations(id,mls_from_creation) values($1,true)", [conversation]);
  await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2),($1,$3)",
    [conversation, alice, bob]);
  await as(alice, aliceSession);
  await db.query("select register_mls_device($1,$2)", [sender, key(1)]);
  await as(alice, tabletSession);
  await db.query("select register_mls_device($1,$2)", [tablet, key(2)]);
  await publish(tablet, key(10));
  await as(bob, bobSession);
  await db.query("select register_mls_device($1,$2)", [peer, key(3)]);
  await as(alice, aliceSession);
  const roster = (await db.query("select current_mls_wire_roster($1) as roster", [conversation])).rows[0].roster;
  const targets = roster.filter((member) => member.device_id !== sender);
  assert.deepEqual(targets.map((member) => member.device_id), [tablet, peer]);
  const claim = (devices = targets, id = bootstrap, senderDevice = sender) => db.query(
    "select * from claim_mls_initial_key_packages($1,$2,$3,$4::jsonb)",
    [senderDevice, conversation, id, JSON.stringify(devices)],
  );
  await fails(claim(targets.slice().reverse()), "ML007");
  await fails(claim(targets.slice(0, 1)), "ML020");
  await fails(claim(targets.map((member) => ({ ...member, signature_key: key(5) }))), "ML007");
  await as(bob, bobSession);
  await fails(claim(targets, bootstrap, peer), "ML007", "a participant cannot claim another sender's target set");
  await as(outsider, outsiderSession);
  await fails(claim(), "ML002");
  await as(alice, aliceSession);
  await fails(claim(), "ML009", "missing last target must roll back the tablet claim");
  const tabletState = () => db.query("select claimed_at,claimed_bootstrap_id from mls_key_packages where package_ref=$1", [key(10)]);
  assert.equal((await tabletState()).rows[0].claimed_at, null);
  assert.equal((await tabletState()).rows[0].claimed_bootstrap_id, null);
  await as(bob, bobSession);
  await publish(peer, key(11));
  await as(alice, aliceSession);
  const rows = (await claim()).rows;
  assert.deepEqual(rows.map((row) => row.package_ref), [key(10), key(11)]);
  assert.deepEqual((await claim()).rows.map((row) => row.package_ref),
    rows.map((row) => row.package_ref), "exact bootstrap retry cannot consume fresh packages");
  await fails(claim(targets, rival), "ML009");
  assert.deepEqual((await claim()).rows.map((row) => row.package_ref), rows.map((row) => row.package_ref));
  assert.equal((await tabletState()).rows[0].claimed_bootstrap_id, bootstrap);
  await db.exec("set role authenticated");
  await fails(db.query("select * from mls_key_packages"), "42501");
  assert.equal((await claim()).rows.length, 2, "the authenticated RPC grant does not expose the table");
  await db.exec("reset role");
  console.log("MLS initial Welcome SQL: exact atomic multi-device claims, rollback and retry OK");
} finally {
  await db.close();
}
