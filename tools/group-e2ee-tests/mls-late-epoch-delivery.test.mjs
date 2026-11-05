import assert from "node:assert/strict";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Authorized delivery/ordering test ONLY. These base64 placeholders are not OpenMLS wires;
// a SQL ACK here cannot attest a native join, authenticated Commit or crash-safe cursor.
const db = await createMlsDb({ withCommits: true });
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const carol = "33333333-3333-3333-3333-333333333333";
const aliceSession = "44444444-4444-4444-4444-444444444444";
const bobSession = "55555555-5555-5555-5555-555555555555";
const newSession = "66666666-6666-6666-6666-666666666666";
const carolSession = "77777777-7777-7777-7777-777777777777";
const aliceDevice = "alice-phone-01";
const bobDevice = "bob-phone-01";
const newDevice = "bob-new-phone-02";
const carolDevice = "carol-phone-01";
const chats = [
  { id: "88888888-8888-8888-8888-888888888888", kind: "direct",
    bootstrap: "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
    commit: "cccccccc-cccc-cccc-cccc-cccccccccccc", groupId: 8 },
  { id: "99999999-9999-9999-9999-999999999999", kind: "group",
    bootstrap: "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
    commit: "dddddddd-dddd-dddd-dddd-dddddddddddd", groupId: 9 },
];
const nextCommit = "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee";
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
  "select current_mls_wire_roster($1) as roster", [chat.id],
)).rows[0].roster;
const state = async (chat) => (await db.query(
  "select * from get_mls_conversation_state($1)", [chat.id],
)).rows[0];
const commitInbox = (device, time = null, id = null, limit = 50) => db.query(
  "select * from get_mls_pending_commit_inbox($1,$2::timestamptz,$3::uuid,$4)",
  [device, time, id, limit]);
const welcomeInbox = (device, time = null, id = null, limit = 50) => db.query(
  "select * from get_mls_epoch_welcome_inbox($1,$2::timestamptz,$3::uuid,$4)",
  [device, time, id, limit]);
const welcome = (chat, device) => db.query(
  "select * from get_mls_epoch_welcome($1,$2,$3)", [chat.id, chat.commit, device]);
const ackCommit = (chat, commitId, device) => db.query(
  "select ack_mls_epoch_commit($1,$2,$3)", [chat.id, commitId, device]);
const ackWelcome = (chat, device) => db.query(
  "select ack_mls_epoch_welcome($1,$2,$3)", [chat.id, chat.commit, device]);
const activate = (chat, commitId) => db.query(
  "select activate_mls_epoch_commit($1,$2,$3) as active", [aliceDevice, chat.id, commitId]);
const events = (chat, device, after = null) => db.query(
  "select * from get_mls_epoch_events_after($1,$2,$3::bigint,50)",
  [chat.id, device, after]);
const pendingAgain = (chat) => db.query(
  "update mls_epoch_commit_recipients set acknowledged_at=null where conversation_id=$1 and from_epoch=1 and user_id=$2 and device_id=$3",
  [chat.id, bob, bobDevice]);
const welcomeAgain = (chat) => db.query(
  "update mls_epoch_welcome_recipients set acknowledged_at=null where conversation_id=$1 and from_epoch=1 and user_id=$2 and device_id=$3",
  [chat.id, bob, newDevice]);

try {
  await db.query("insert into profiles(id) values($1),($2),($3)", [alice, bob, carol]);
  await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4),($5,$6)",
    [aliceSession, alice, bobSession, bob, carolSession, carol]);
  await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3),($4,$5,$6),($7,$8,$9)",
    [alice, aliceSession, aliceDevice, bob, bobSession, bobDevice,
      carol, carolSession, carolDevice]);
  await as(alice, aliceSession);
  await db.query("select register_mls_device($1,$2)", [aliceDevice, key(1)]);
  await as(bob, bobSession);
  await db.query("select register_mls_device($1,$2)", [bobDevice, key(2)]);
  await as(carol, carolSession);
  await db.query("select register_mls_device($1,$2)", [carolDevice, key(4)]);

  // Both conversations start on the same prior roster; the new device registers AFTER birth.
  for (const [i, chat] of chats.entries()) {
    await db.query("insert into conversations(id,kind,mls_from_creation,group_sender_key_version) values($1,$2,true,1)",
      [chat.id, chat.kind]);
    await db.query("insert into conversation_participants(conversation_id,user_id) values($1,$2),($1,$3)",
      [chat.id, alice, bob]);
    await as(bob, bobSession);
    await db.query("select publish_mls_key_packages($1,$2::jsonb)", [bobDevice, JSON.stringify([
      { package_ref: key(20 + i), key_package: wire(20 + i), expires_at: expires },
    ])]);
    await as(alice, aliceSession);
    const before = await roster(chat);
    assert.deepEqual(before.map((entry) => entry.device_id), [aliceDevice, bobDevice]);
    const target = before.find((entry) => entry.device_id === bobDevice);
    const claimed = (await db.query(
      "select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
      [aliceDevice, chat.id, chat.bootstrap, bob, bobDevice, target.revision, target.signature_key],
    )).rows[0];
    await db.query("select * from publish_mls_initial_welcome($1,$2,$3,$4,1,$5::jsonb,$6::jsonb,$7,1::smallint)",
      [aliceDevice, chat.id, chat.bootstrap, key(chat.groupId), JSON.stringify(before),
        JSON.stringify([{ user_id: bob, device_id: bobDevice, package_ref: claimed.package_ref }]),
        wire(23 + i)]);
    await as(bob, bobSession);
    await db.query("select ack_mls_initial_welcome($1,$2,$3)", [chat.id, chat.bootstrap, bobDevice]);
    await as(alice, aliceSession);
    await db.query("select activate_mls_initial_conversation($1,$2,$3)",
      [aliceDevice, chat.id, chat.bootstrap]);
    assert.equal((await state(chat)).epoch, 1);
  }

  await db.query("insert into auth.sessions(id,user_id) values($1,$2)", [newSession, bob]);
  await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3)",
    [bob, newSession, newDevice]);
  await as(bob, newSession);
  await db.query("select register_mls_device($1,$2)", [newDevice, key(3)]);
  await db.query("select publish_mls_key_packages($1,$2::jsonb)", [newDevice, JSON.stringify(
    chats.map((_, i) => ({ package_ref: key(30 + i), key_package: wire(30 + i), expires_at: expires })),
  )]);
  for (const [i, chat] of chats.entries()) {
    await as(alice, aliceSession);
    const next = await roster(chat);
    assert.deepEqual(next.map((entry) => entry.device_id), [aliceDevice, newDevice, bobDevice]);
    const target = next.find((entry) => entry.device_id === newDevice);
    const claimed = (await db.query(
      "select * from claim_mls_epoch_key_package($1,$2,$3,1,$4,$5,$6,$7)",
      [aliceDevice, chat.id, chat.commit, bob, newDevice, target.revision, target.signature_key],
    )).rows[0];
    await db.query(
      "select * from publish_mls_epoch_commit($1,$2,$3,1,$4,1,$5::jsonb,$6,$7::jsonb,$8,1::smallint)",
      [aliceDevice, chat.id, chat.commit, key(chat.groupId), JSON.stringify(next), wire(40 + i),
        JSON.stringify([{ user_id: bob, device_id: newDevice, package_ref: claimed.package_ref }]),
        wire(50 + i)],
    );
    await fails(welcomeInbox(newDevice), "ML002"); // Another session cannot read this device.
    await ackCommit(chat, chat.commit, aliceDevice);
    await fails(activate(chat, chat.commit), "ML035", "ACK guard is unchanged");
    await as(bob, newSession);
    assert.equal((await welcomeInbox(newDevice)).rows.some((row) => row.commit_id === chat.commit), true);
    await ackWelcome(chat, newDevice);
    await as(bob, bobSession);
    assert.equal((await commitInbox(bobDevice)).rows.some((row) => row.commit_id === chat.commit), true);
    await ackCommit(chat, chat.commit, bobDevice);
    await as(alice, aliceSession);
    assert.equal((await activate(chat, chat.commit)).rows[0].active, true);
    assert.equal((await state(chat)).epoch, 2);
    // Privileged fixture ONLY: model a future protocol with activation preceding receipt, or
    // recovery after an uncertain ACK. Production still cannot activate before these ACKs.
    await pendingAgain(chat);
    await welcomeAgain(chat);
  }

  await as(carol, carolSession);
  assert.deepEqual((await commitInbox(carolDevice)).rows, []);
  assert.deepEqual((await welcomeInbox(carolDevice)).rows, []);
  await fails(welcome(chats[0], carolDevice), "ML006");
  await as(bob, bobSession);
  assert.deepEqual((await welcome(chats[0], bobDevice)).rows, [],
    "a retained installation never receives the new device's Welcome");
  assert.deepEqual(new Set((await commitInbox(bobDevice)).rows.map((row) => row.commit_id)),
    new Set(chats.map((chat) => chat.commit)));
  const firstCommitPage = (await commitInbox(bobDevice, null, null, 1)).rows;
  const secondCommitPage = (await commitInbox(bobDevice,
    firstCommitPage[0].created_at, firstCommitPage[0].commit_id, 1)).rows;
  assert.deepEqual(new Set([...firstCommitPage, ...secondCommitPage].map((row) => row.commit_id)),
    new Set(chats.map((chat) => chat.commit)), "activated hints retain keyset pagination");
  await as(bob, newSession);
  assert.deepEqual(new Set((await welcomeInbox(newDevice)).rows.map((row) => row.commit_id)),
    new Set(chats.map((chat) => chat.commit)));
  const firstWelcomePage = (await welcomeInbox(newDevice, null, null, 1)).rows;
  const secondWelcomePage = (await welcomeInbox(newDevice,
    firstWelcomePage[0].created_at, firstWelcomePage[0].commit_id, 1)).rows;
  assert.deepEqual(new Set([...firstWelcomePage, ...secondWelcomePage].map((row) => row.commit_id)),
    new Set(chats.map((chat) => chat.commit)), "activated Welcome inbox retains keyset pagination");
  assert.deepEqual((await commitInbox(newDevice)).rows, [],
    "a Welcome target is not also a retained Commit recipient");
  assert.equal((await welcome(chats[0], newDevice)).rows[0].package_ref, key(30));

  // A second epoch can activate while the older fixture-only ACK is absent. Both the older
  // Welcome and retained Commit must remain addressable; native ordered replay is still needed.
  const firstChat = chats[0];
  await as(alice, aliceSession);
  const current = await roster(firstChat);
  await db.query("select * from publish_mls_epoch_commit($1,$2,$3,2,$4,1,$5::jsonb,$6,'[]'::jsonb,null,1::smallint)",
    [aliceDevice, firstChat.id, nextCommit, key(firstChat.groupId), JSON.stringify(current), wire(60)]);
  await ackCommit(firstChat, nextCommit, aliceDevice);
  await as(bob, bobSession);
  await ackCommit(firstChat, nextCommit, bobDevice);
  await as(bob, newSession);
  await ackCommit(firstChat, nextCommit, newDevice);
  await as(alice, aliceSession);
  assert.equal((await activate(firstChat, nextCommit)).rows[0].active, true);
  assert.equal((await state(firstChat)).epoch, 3);
  await as(bob, bobSession);
  assert.equal((await commitInbox(bobDevice)).rows.some((row) => row.commit_id === firstChat.commit), true);
  const historical = (await events(firstChat, bobDevice)).rows;
  assert.deepEqual(historical.filter((event) => event.event_type === "commit")
    .map((event) => event.epoch_commit.commit_id), [firstChat.commit, nextCommit]);
  assert.deepEqual((await events(firstChat, bobDevice, historical[0].delivery_order)).rows
    .filter((event) => event.event_type === "commit").map((event) => event.epoch_commit.commit_id),
  [nextCommit]);
  await ackCommit(firstChat, firstChat.commit, bobDevice);
  assert.deepEqual((await commitInbox(bobDevice)).rows.map((row) => row.commit_id), [chats[1].commit]);
  await as(bob, newSession);
  assert.equal((await welcomeInbox(newDevice)).rows.some((row) => row.commit_id === firstChat.commit), true);
  assert.equal((await welcome(firstChat, newDevice)).rows[0].from_epoch, 1);
  const newDeviceEvents = (await events(firstChat, newDevice)).rows;
  assert.deepEqual(newDeviceEvents.filter((event) => event.event_type === "commit")
    .map((event) => event.epoch_commit.commit_id), [nextCommit],
    "the Welcome is never exposed as a general Commit or plaintext message");
  await ackWelcome(firstChat, newDevice);
  assert.deepEqual((await welcomeInbox(newDevice)).rows.map((row) => row.commit_id), [chats[1].commit]);

  // Replaced SECURITY DEFINER RPCs must remain callable ONLY by authenticated clients.
  for (const signature of [
    "public.get_mls_pending_commit_inbox(text,timestamptz,uuid,integer)",
    "public.ack_mls_epoch_commit(uuid,uuid,text)",
    "public.get_mls_epoch_welcome(uuid,uuid,text)",
    "public.get_mls_epoch_welcome_inbox(text,timestamptz,uuid,integer)",
    "public.ack_mls_epoch_welcome(uuid,uuid,text)",
  ]) {
    const privilege = (await db.query(`select
      has_function_privilege('authenticated',$1::regprocedure,'EXECUTE') as member,
      has_function_privilege('anon',$1::regprocedure,'EXECUTE') as anonymous`,
    [signature])).rows[0];
    assert.equal(privilege.member, true, signature);
    assert.equal(privilege.anonymous, false, signature);
  }
  await db.exec("set role authenticated");
  await as(bob, newSession);
  assert.deepEqual((await welcomeInbox(newDevice)).rows.map((row) => row.commit_id),
    [chats[1].commit], "the live authenticated role can use the late inbox");
  await db.exec("reset role");

  // The other chat remains independent. The original recipient's live signer/GoTrue session
  // is mandatory even for an envelope from an earlier epoch.
  await db.query("delete from auth.sessions where id=$1", [newSession]);
  await fails(welcomeInbox(newDevice), "MC028");
  await fails(welcome(firstChat, newDevice), "MC028");
  await as(carol, carolSession);
  await fails(ackCommit(firstChat, firstChat.commit, carolDevice), "ML006");
  console.log("MLS late Commit/Welcome inbox, membership and signed-session SQL tests passed");
} finally {
  await db.close();
}
