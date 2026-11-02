import assert from "node:assert/strict";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Two independent, CLOSED chats on one retained installation. These are SQL authorization,
// keyset and ACK tests; placeholder bytes are NOT a cryptographic OpenMLS integration test.
const db = await createMlsDb({ withCommits: true });
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const aliceSession = "33333333-3333-3333-3333-333333333333";
const bobSession = "44444444-4444-4444-4444-444444444444";
const aliceDevice = "alice-phone-01";
const bobDevice = "bob-phone-01";
const chats = ["55555555-5555-5555-5555-555555555555", "66666666-6666-6666-6666-666666666666"];
const bootstraps = ["77777777-7777-7777-7777-777777777777", "88888888-8888-8888-8888-888888888888"];
const commits = ["99999999-9999-9999-9999-999999999999", "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"];
const key = (n) => Buffer.alloc(32, n).toString("base64");
const wire = (n) => Buffer.alloc(64, n).toString("base64");
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
};
const inbox = (device, time = null, id = null, limit = 50) => db.query(
  "select * from get_mls_pending_commit_inbox($1,$2::timestamptz,$3::uuid,$4)",
  [device, time, id, limit]);

try {
  await db.query("insert into profiles(id) values($1),($2)", [alice, bob]);
  await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4)",
    [aliceSession, alice, bobSession, bob]);
  await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3),($4,$5,$6)",
    [alice, aliceSession, aliceDevice, bob, bobSession, bobDevice]);
  await as(alice, aliceSession);
  await db.query("select register_mls_device($1,$2)", [aliceDevice, key(1)]);
  await as(bob, bobSession);
  await db.query("select register_mls_device($1,$2)", [bobDevice, key(2)]);

  for (const [i, chat] of chats.entries()) {
    const bootstrap = bootstraps[i];
    const groupId = key(5 + i);
    await db.query("insert into conversations(id,mls_from_creation,group_sender_key_version) values($1,true,1)", [chat]);
    await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2),($1,$3)",
      [chat, alice, bob]);
    await as(bob, bobSession);
    await db.query("select publish_mls_key_packages($1,$2::jsonb)", [bobDevice,
      JSON.stringify([{ package_ref: key(10 + i), key_package: wire(11 + i),
        expires_at: new Date(Date.now() + 86400_000).toISOString() }])]);
    await as(alice, aliceSession);
    const roster = (await db.query("select current_mls_wire_roster($1) as roster", [chat])).rows[0].roster;
    const claim = (await db.query("select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
      [aliceDevice, chat, bootstrap, bob, bobDevice, 1, key(2)])).rows[0];
    assert.equal(claim.package_ref, key(10 + i));
    await db.query("select * from publish_mls_initial_welcome($1,$2,$3,$4,1,$5::jsonb,$6::jsonb,$7,1::smallint)",
      [aliceDevice, chat, bootstrap, groupId, JSON.stringify(roster),
        JSON.stringify([{ user_id: bob, device_id: bobDevice, package_ref: claim.package_ref }]), wire(15 + i)]);
    await as(bob, bobSession);
    await db.query("select ack_mls_initial_welcome($1,$2,$3)", [chat, bootstrap, bobDevice]);
    await as(alice, aliceSession);
    assert.equal((await db.query("select activate_mls_initial_conversation($1,$2,$3) as active",
      [aliceDevice, chat, bootstrap])).rows[0].active, true);
    await db.query("select * from publish_mls_epoch_commit($1,$2,$3,1,$4,1,$5::jsonb,$6,'[]'::jsonb,null,1::smallint)",
      [aliceDevice, chat, commits[i], groupId, JSON.stringify(roster), wire(20 + i)]);
  }

  // Fixture-only privileged timestamp collision: production clients cannot update Commits.
  // Distinct global commit IDs provide the tie-break across different conversations.
  await db.query("update mls_epoch_commits set created_at=$1::timestamptz where commit_id in ($2,$3)",
    ["2026-12-18T12:00:00Z", ...commits]);
  await as(bob, bobSession);
  const all = (await inbox(bobDevice)).rows;
  assert.deepEqual(all[0].created_at, all[1].created_at);
  assert.deepEqual(new Set(all.map((row) => row.commit_id)), new Set(commits));
  const first = (await inbox(bobDevice, null, null, 1)).rows[0];
  const second = (await inbox(bobDevice, first.created_at, first.commit_id, 1)).rows[0];
  assert.equal(second.commit_id, all[1].commit_id);
  assert.notEqual(first.conversation_id, second.conversation_id);
  assert.deepEqual((await inbox(bobDevice, second.created_at, second.commit_id, 1)).rows, []);
  await db.query("select ack_mls_epoch_commit($1,$2,$3)", [first.conversation_id, first.commit_id, bobDevice]);
  assert.deepEqual((await inbox(bobDevice)).rows.map((row) => row.commit_id), [second.commit_id]);
  await db.query("select ack_mls_epoch_commit($1,$2,$3)", [second.conversation_id, second.commit_id, bobDevice]);
  assert.deepEqual((await inbox(bobDevice)).rows, []);
  await as(alice, aliceSession);
  assert.deepEqual(new Set((await inbox(aliceDevice)).rows.map((row) => row.commit_id)), new Set(commits),
    "one recipient's ACK never completes the sender's independent native/relay receipts");
  console.log("MLS pending Commit inbox cross-chat keyset and per-installation ACK tests passed");
} finally {
  await db.close();
}
