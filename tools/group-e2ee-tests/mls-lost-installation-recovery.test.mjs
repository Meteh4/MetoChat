import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Only a production-shaped SQL authorization/ordering fixture. Base64 placeholders are NOT
// MLS wires: this cannot prove OpenMLS signature verification, native persistence or device UX.
const db = await createMlsDb({ withCommits: true });
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const aliceSession = "33333333-3333-3333-3333-333333333333";
const lostSession = "44444444-4444-4444-4444-444444444444";
const newSession = "55555555-5555-5555-5555-555555555555";
const aliceDevice = "alice-phone-01";
const lostDevice = "bob-lost-phone-01";
const newDevice = "bob-new-phone-02";
const chats = [
  { id: "66666666-6666-6666-6666-666666666666", kind: "direct",
    bootstrap: "77777777-7777-7777-7777-777777777777",
    commit: "88888888-8888-8888-8888-888888888888", groupId: 8 },
  { id: "99999999-9999-9999-9999-999999999999", kind: "group",
    bootstrap: "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
    commit: "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb", groupId: 9 },
];
const key = (n) => Buffer.alloc(32, n).toString("base64");
const wire = (n) => Buffer.alloc(64, n).toString("base64");
const expires = new Date(Date.now() + 86400_000).toISOString();
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
};
const fails = (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});
const roster = async (chat) => (await db.query(
  "select current_mls_wire_roster($1) as roster", [chat],
)).rows[0].roster;
const send = (chat, device, epoch, toRoster, clientId, n) => db.query(
  "select * from send_mls_application_message($1,$2,$3,$4,$5,1,$6::jsonb,$7,1::smallint)",
  [device, chat.id, clientId, key(chat.groupId), epoch, JSON.stringify(toRoster), wire(n)],
);
const ackCommit = (chat, device) => db.query(
  "select ack_mls_epoch_commit($1,$2,$3)", [chat.id, chat.commit, device],
);
const ackWelcome = (chat) => db.query(
  "select ack_mls_epoch_welcome($1,$2,$3)", [chat.id, chat.commit, newDevice],
);

try {
  // The minimal MLS fixture intentionally omits the unrelated profile/session UI schema.
  // Add only the columns/tables used by the production EXACT-session revoke RPC, then load
  // its real SQL body. The fixture's require_auth_session checks the same claimed session.
  await db.exec(`
    alter table public.device_sessions add column id uuid primary key default gen_random_uuid();
    alter table public.device_sessions add column revoked_reason text;
    create table auth.refresh_tokens(session_id uuid, user_id uuid,
      revoked boolean not null default false, updated_at timestamptz default now());
  `);
  const sessionSql = await readFile(new URL(
    "../../supabase/migrations/20261101120000_device_sessions.sql", import.meta.url), "utf8");
  const revokeStart = sessionSql.indexOf("create or replace function public.revoke_device_session(");
  const revokeEnd = sessionSql.indexOf("comment on function public.revoke_device_session(uuid)", revokeStart);
  assert.ok(revokeStart >= 0 && revokeEnd > revokeStart, "real exact-session revocation SQL must be loaded");
  await db.exec(sessionSql.slice(revokeStart, revokeEnd));

  await db.query("insert into profiles(id) values($1),($2)", [alice, bob]);
  await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4)",
    [aliceSession, alice, lostSession, bob]);
  await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3),($4,$5,$6)",
    [alice, aliceSession, aliceDevice, bob, lostSession, lostDevice]);
  await db.query("insert into auth.refresh_tokens(session_id,user_id) values($1,$2)", [lostSession, bob]);
  await as(alice, aliceSession);
  await db.query("select register_mls_device($1,$2)", [aliceDevice, key(1)]);
  await as(bob, lostSession);
  await db.query("select register_mls_device($1,$2)", [lostDevice, key(2)]);

  // Both chats were genuinely activated before the owner's local MLS state disappeared.
  for (const [i, chat] of chats.entries()) {
    await db.query("insert into conversations(id,kind,mls_from_creation,group_sender_key_version) values($1,$2,true,1)",
      [chat.id, chat.kind]);
    await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2),($1,$3)",
      [chat.id, alice, bob]);
    await as(bob, lostSession);
    await db.query("select publish_mls_key_packages($1,$2::jsonb)", [lostDevice, JSON.stringify([
      { package_ref: key(10 + i), key_package: wire(10 + i), expires_at: expires },
    ])]);
    await as(alice, aliceSession);
    const before = await roster(chat.id);
    const target = before.find((item) => item.device_id === lostDevice);
    const claim = (await db.query(
      "select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
      [aliceDevice, chat.id, chat.bootstrap, bob, lostDevice, target.revision, target.signature_key],
    )).rows[0];
    await db.query(
      "select * from publish_mls_initial_welcome($1,$2,$3,$4,1,$5::jsonb,$6::jsonb,$7,1::smallint)",
      [aliceDevice, chat.id, chat.bootstrap, key(chat.groupId), JSON.stringify(before),
        JSON.stringify([{ user_id: bob, device_id: lostDevice, package_ref: claim.package_ref }]),
        wire(20 + i)],
    );
    await db.query("select activate_mls_initial_conversation($1,$2,$3)",
      [aliceDevice, chat.id, chat.bootstrap]);
    assert.deepEqual(before.map((item) => item.device_id), [aliceDevice, lostDevice]);
    assert.equal((await db.query("select * from get_mls_conversation_state($1)",
      [chat.id])).rows[0].epoch, 1);
    await send(chat, aliceDevice, 1, before,
      `00000000-0000-0000-0000-00000000000${i + 1}`, 25 + i);
  }

  const originalRoster = await roster(chats[0].id);
  // Clearing app data created a NEW signer and a NEW GoTrue session. The server cannot know
  // whether the old session belongs to another legitimate Android, so it must NOT infer a
  // revocation from matching account/platform/name. This test revokes it only by exact ID.
  await db.query("insert into auth.sessions(id,user_id) values($1,$2)", [newSession, bob]);
  await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3)",
    [bob, newSession, newDevice]);
  await as(bob, newSession);
  await db.query("select register_mls_device($1,$2)", [newDevice, key(3)]);
  await db.query("select publish_mls_key_packages($1,$2::jsonb)", [newDevice, JSON.stringify(
    chats.map((chat, i) => ({ package_ref: key(30 + i), key_package: wire(30 + i), expires_at: expires })),
  )]);
  for (const chat of chats) {
    const rows = await roster(chat.id);
    assert.equal(rows.length, 3, "new sign-in must not silently revoke an older session");
    await as(alice, aliceSession);
    await fails(send(chat, aliceDevice, 1, originalRoster,
      "cccccccc-cccc-cccc-cccc-cccccccccccc", 34), "ML017");
  }

  const lostId = (await db.query("select id from device_sessions where auth_session_id=$1", [lostSession])).rows[0].id;
  await as(alice, aliceSession);
  await fails(db.query("select revoke_device_session($1)", [lostId]), "MC029");
  await as(bob, newSession);
  await db.query("select revoke_device_session($1)", [lostId]);
  assert.equal((await db.query("select revoked_at is not null as ended from device_sessions where id=$1",
    [lostId])).rows[0].ended, true);
  assert.equal((await db.query("select revoked from auth.refresh_tokens where session_id=$1",
    [lostSession])).rows[0].revoked, true);
  assert.equal((await db.query("select count(*)::int as n from auth.sessions where id=$1",
    [lostSession])).rows[0].n, 0);
  assert.equal((await db.query("select count(*)::int as n from auth.sessions where id in ($1,$2)",
    [aliceSession, newSession])).rows[0].n, 2);
  await as(bob, lostSession);
  await fails(db.query("select * from get_mls_epoch_events_after($1,$2,null,50)",
    [chats[0].id, lostDevice]), "MC028");

  // A still-joined OTHER installation prepares a signed Commit and target-only Welcome for
  // EACH conversation on a future foreground pass. Placeholder wires test SQL only.
  for (const [i, chat] of chats.entries()) {
    await as(alice, aliceSession);
    const next = await roster(chat.id);
    assert.deepEqual(next.map((item) => item.device_id), [aliceDevice, newDevice]);
    const target = next.find((item) => item.device_id === newDevice);
    const claim = (await db.query(
      "select * from claim_mls_epoch_key_package($1,$2,$3,1,$4,$5,$6,$7)",
      [aliceDevice, chat.id, chat.commit, bob, newDevice, target.revision, target.signature_key],
    )).rows[0];
    await db.query(
      "select * from publish_mls_epoch_commit($1,$2,$3,1,$4,1,$5::jsonb,$6,$7::jsonb,$8,1::smallint)",
      [aliceDevice, chat.id, chat.commit, key(chat.groupId), JSON.stringify(next), wire(40 + i),
        JSON.stringify([{ user_id: bob, device_id: newDevice, package_ref: claim.package_ref }]),
        wire(50 + i)],
    );
    // The stale epoch-1 roster fails closed even before pending-Commit delivery checks.
    await fails(send(chat, aliceDevice, 1, originalRoster,
      "dddddddd-dddd-dddd-dddd-dddddddddddd", 43), "ML017");
    await ackCommit(chat, aliceDevice); // The real client ACKs only after native authentication.
    await fails(db.query("select activate_mls_epoch_commit($1,$2,$3)",
      [aliceDevice, chat.id, chat.commit]), "ML035");
    // The new device's original Welcome remains available while the old epoch is pending.
    // A target cannot activate before its own native-success-first ACK. After ACK it may
    // finish the SAME transition even if Alice went offline after publishing and ACKing.
    await as(bob, newSession);
    const inbox = (await db.query(
      "select * from get_mls_epoch_welcome_inbox($1,null::timestamptz,null::uuid,50)",
      [newDevice],
    )).rows;
    assert.ok(inbox.some((row) => row.commit_id === chat.commit), "new device finds its own Welcome");
    await fails(db.query("select activate_mls_epoch_commit($1,$2,$3)",
      [newDevice, chat.id, chat.commit]), "ML034");
    assert.deepEqual((await db.query("select * from get_mls_acknowledged_target_activation_inbox($1)",
      [newDevice])).rows, [], "no ACK is not an activation hint");
    await ackWelcome(chat); // SQL ACK alone is NOT native join proof.
    const pendingTarget = (await db.query(
      "select * from get_mls_acknowledged_target_activation_inbox($1)",
      [newDevice])).rows;
    assert.deepEqual(pendingTarget.map((entry) => entry.commit_id), [chat.commit]);
    assert.deepEqual((await db.query(
      "select * from get_mls_acknowledged_target_activation_inbox($1,$2::timestamptz,$3::uuid,1)",
      [newDevice, pendingTarget[0].created_at, pendingTarget[0].commit_id])).rows, [],
    "an exact keyset cursor never repeats the same pending Commit");
    await fails(db.query(
      "select * from get_mls_acknowledged_target_activation_inbox($1,null::timestamptz,null::uuid,0)",
      [newDevice]), "ML026");
    await fails(db.query(
      "select * from get_mls_acknowledged_target_activation_inbox($1,now(),null::uuid,1)",
      [newDevice]), "ML026");
    assert.deepEqual(Object.keys(pendingTarget[0]).sort(),
      ["commit_id", "conversation_id", "created_at"], "the hint contains no Welcome wire");
    const privilege = (await db.query(`select
      has_function_privilege('authenticated',
        'public.get_mls_acknowledged_target_activation_inbox(text,timestamptz,uuid,integer)',
        'EXECUTE') as signed_in,
      has_function_privilege('anon',
        'public.get_mls_acknowledged_target_activation_inbox(text,timestamptz,uuid,integer)',
        'EXECUTE') as anonymous`)).rows[0];
    assert.deepEqual(privilege, { signed_in: true, anonymous: false });
    await db.exec("set role authenticated");
    assert.deepEqual((await db.query("select * from get_mls_acknowledged_target_activation_inbox($1)",
      [newDevice])).rows.map((entry) => entry.commit_id), [chat.commit]);
    await db.exec("reset role");
    await as(bob, lostSession);
    await fails(db.query("select * from get_mls_acknowledged_target_activation_inbox($1)",
      [newDevice]), "MC028", "the ended old session cannot impersonate the target");
    await as(alice, aliceSession);
    await fails(db.query("select * from get_mls_acknowledged_target_activation_inbox($1)",
      [newDevice]), "ML002", "another member cannot enumerate the target's pending joins");
    await as(bob, newSession);
    assert.equal((await db.query("select activate_mls_epoch_commit($1,$2,$3) as active",
      [newDevice, chat.id, chat.commit])).rows[0].active, true,
    "joined target can finish direct/group without Alice coming back online");
    assert.deepEqual((await db.query("select * from get_mls_acknowledged_target_activation_inbox($1)",
      [newDevice])).rows, [], "completed transitions leave the retry inbox");
    assert.equal((await db.query("select * from get_mls_conversation_state($1)",
      [chat.id])).rows[0].epoch, 2);
    await as(alice, aliceSession);
    const fromAlice = (await send(chat, aliceDevice, 2, next,
      `f0000000-0000-0000-0000-00000000000${i}`, 58 + i)).rows[0];
    await as(bob, newSession);
    const fromNew = (await send(chat, newDevice, 2, next,
      `eeeeeeee-eeee-eeee-eeee-eeeeeeeeeee${i}`, 60 + i)).rows[0];
    const events = (await db.query("select * from get_mls_epoch_events_after($1,$2,null,50)",
      [chat.id, newDevice])).rows;
    assert.deepEqual(events.map((event) => event.application_message?.id).filter(Boolean),
      [fromAlice.id, fromNew.id],
      "both send directions work at SQL transport; pre-join ciphertext stays unavailable");
  }
  console.log("Lost-installation exact revocation and direct/group successor Welcome SQL tests passed");
} finally {
  await db.close();
}
