import assert from "node:assert/strict";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Isolated PostgreSQL transport tests. No mocked RLS, but these ciphertexts are NOT real MLS
// messages. Client AEAD, Keychain synchronisation and real-device restore need separate tests.
const db = await createMlsDb({ withHistoryBackup: true });
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const chat = "33333333-3333-3333-3333-333333333333";
const otherChat = "44444444-4444-4444-4444-444444444444";
const first = "55555555-5555-5555-5555-555555555555";
const second = "66666666-6666-6666-6666-666666666666";
const third = "77777777-7777-7777-7777-777777777777";
const aliceSession = "88888888-8888-8888-8888-888888888888";
const aliceNextSession = "99999999-9999-9999-9999-999999999999";
const bobSession = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
const aliceDevice = "alice-phone-01";
const aliceNextDevice = "alice-phone-02";
const bobDevice = "bob-phone-01";
const keyId = "a".repeat(64);
const differentKey = "b".repeat(64);
const nonce = Buffer.alloc(12, 9).toString("base64url");
const ciphertext = Buffer.alloc(40, 7).toString("base64url");
const sentAt = "2024-11-01T00:00:00Z";
const olderAt = "2024-10-30T00:00:00Z";
const fail = (promise, code) => assert.rejects(promise, error => {
  assert.equal(error.code, code, error.message);
  return true;
});
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub', $1, false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id', $1, false)", [session]);
};
const key = device => db.query("select get_mls_history_backup_key_id($1) as key_id", [device]);
const put = (messageId, {
  device = aliceDevice, conversation = chat, date = sentAt, id = keyId,
  iv = nonce, sealed = ciphertext,
} = {}) => db.query(
  "select put_mls_history_backup_record($1,$2,$3,$4,$5,$6,$7) as saved",
  [device, conversation, messageId, date, id, iv, sealed],
);
const page = (conversation = chat, date = null, id = null, limit = 100, device = aliceDevice) =>
  db.query("select * from get_mls_history_backup_records($1,$2,$3,$4,$5)",
    [device, conversation, date, id, limit]);
const forIds = (ids, device = aliceDevice) => db.query(
  "select * from get_mls_history_backup_records_for_ids($1,$2,$3)",
  [device, chat, ids],
);
const remove = (ids, device = aliceDevice) => db.query(
  "select delete_mls_history_backup_records($1,$2,$3) as removed",
  [device, chat, ids],
);
const manifest = (conversation = chat, device = aliceDevice) => db.query(
  "select * from get_mls_history_backup_manifest($1,$2)", [device, conversation],
);
const commit = ({ previous = null, id, count, conversation = chat,
  device = aliceDevice, iv = nonce, sealed = ciphertext }) => db.query(
  "select put_mls_history_backup_manifest($1,$2,$3,$4,$5,$6,$7) as saved",
  [device, conversation, previous, id, count, iv, sealed],
);
const firstManifest = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
const nextManifest = "cccccccc-cccc-cccc-cccc-cccccccccccc";

await db.query("insert into profiles(id) values ($1),($2)", [alice, bob]);
await db.query("insert into conversations(id) values ($1),($2)", [chat, otherChat]);
await db.query("insert into conversation_participants(conversation_id,user_id) values ($1,$3),($1,$4),($2,$3)",
  [chat, otherChat, alice, bob]);
await db.query("insert into auth.sessions(id,user_id) values ($1,$4),($2,$4),($3,$5)",
  [aliceSession, aliceNextSession, bobSession, alice, bob]);
await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values ($1,$2,$3),($1,$4,$5),($6,$7,$8)",
  [alice, aliceSession, aliceDevice, aliceNextSession, aliceNextDevice, bob, bobSession, bobDevice]);
const signing = number => Buffer.alloc(32, number).toString("base64");
await db.query("insert into mls_device_directory(user_id,device_id,signature_key) values ($1,$2,$3),($1,$4,$5),($6,$7,$8)",
  [alice, aliceDevice, signing(1), aliceNextDevice, signing(2), bob, bobDevice, signing(3)]);

await as(alice, aliceSession);
await db.exec("set role authenticated");
assert.equal((await key(aliceDevice)).rows[0].key_id, null);
await fail(key("not-my-device"), "MB001");
await fail(put(first, { device: bobDevice }), "MB001");
await fail(put(first, { conversation: otherChat, id: "x" }), "MB002");
await fail(put(first, { iv: "wrong" }), "MB002");
await fail(page(chat, null, null, 0), "MB005");
await fail(page(chat, null, first), "MB005");
await fail(db.query("select * from mls_history_backup_records"), "42501");
await fail(db.query("select * from mls_history_backup_sets"), "42501");
assert.equal((await put(first)).rows[0].saved, true);
assert.equal((await key(aliceDevice)).rows[0].key_id, keyId);
assert.equal((await put(first)).rows[0].saved, true); // Exact nonce/ciphertext retry.
await fail(put(first, { iv: Buffer.alloc(12, 3).toString("base64url") }), "MB004");
await fail(put(second, { id: differentKey }), "MB003");
await put(second);
await put(third, { date: olderAt, conversation: otherChat });
assert.equal((await manifest()).rows.length, 0, "uncommitted rows cannot be restored");
await fail(commit({ id: firstManifest, count: 1 }), "MB010");
await fail(commit({ id: firstManifest, count: 2, iv: "wrong" }), "MB009");
assert.equal((await commit({ id: firstManifest, count: 2 })).rows[0].saved, true);
assert.equal((await commit({ previous: firstManifest, id: firstManifest, count: 2 })).rows[0].saved,
  true); // An exact lost-reply retry is idempotent.
await fail(commit({ previous: firstManifest, id: firstManifest, count: 2,
  sealed: Buffer.alloc(40, 8).toString("base64url") }), "MB011");
await fail(commit({ id: nextManifest, count: 2 }), "MB011");
assert.equal((await manifest()).rows[0].manifest_id, firstManifest);
await fail(db.query("select * from mls_history_backup_manifests"), "42501");
assert.deepEqual((await page()).rows.map(row => row.message_id), [second, first]);
assert.deepEqual((await page(chat, sentAt, second)).rows.map(row => row.message_id), [first]);
assert.deepEqual((await page(otherChat)).rows.map(row => row.message_id), [third]);
assert.deepEqual((await forIds([first, third, second])).rows.map(row => row.message_id).sort(),
  [first, second]);
await fail(forIds([]), "MB008");
await as(alice, aliceNextSession);
assert.equal((await key(aliceNextDevice)).rows[0].key_id, keyId);
assert.deepEqual((await page(chat, null, null, 100, aliceNextDevice)).rows.map(row => row.message_id),
  [second, first]); // New installation needs a separate recovery key to decrypt.
assert.equal((await manifest(chat, aliceNextDevice)).rows[0].record_count, 2);
await fail(manifest(chat, aliceDevice), "MB001");
await fail(page(chat, null, null, 100, aliceDevice), "MB001");
await as(bob, bobSession);
assert.equal((await key(bobDevice)).rows[0].key_id, null);
assert.equal((await page(chat, null, null, 100, bobDevice)).rows.length, 0);
assert.equal((await manifest(chat, bobDevice)).rows.length, 0);
await fail(commit({ previous: firstManifest, id: nextManifest, count: 2,
  device: bobDevice }), "MB003");
await fail(put(first, { device: aliceDevice }), "MB001");
await fail(db.query("select * from mls_history_backup_deleted"), "42501");
await as(alice, aliceSession);
assert.equal((await remove([first])).rows[0].removed, 1);
assert.equal((await remove([first])).rows[0].removed, 0); // Tombstone is idempotent.
await fail(put(first), "MB007");
assert.deepEqual((await page()).rows.map(row => row.message_id), [second]);
assert.equal((await manifest()).rows[0].record_count, 2,
  "a tombstone must invalidate the old client-authenticated inventory");
await fail(commit({ previous: firstManifest, id: nextManifest, count: 2 }), "MB010");
assert.equal((await commit({ previous: firstManifest, id: nextManifest, count: 1 })).rows[0].saved,
  true);
assert.equal((await manifest()).rows[0].manifest_id, nextManifest);
await fail(commit({ previous: firstManifest, id: firstManifest, count: 1 }), "MB011");
await fail(remove([]), "MB006");
await db.exec("reset role");
await db.query("delete from conversation_participants where conversation_id=$1 and user_id=$2", [chat, alice]);
await db.exec("set role authenticated");
await fail(put(third), "MB002"); // No new uploads after leaving the chat.
assert.deepEqual((await page()).rows.map(row => row.message_id), [second]);
await db.exec("set role anon");
await fail(page(), "42501");
await db.exec("reset role");
await db.query("update device_sessions set revoked_at=now() where auth_session_id=$1", [aliceSession]);
await db.exec("set role authenticated");
await fail(key(aliceDevice), "MB001");
await fail(page(), "MB001");
await fail(remove([second]), "MB001");
await db.exec("reset role");
await db.query("delete from auth.sessions where id=$1", [aliceNextSession]);
await as(alice, aliceNextSession);
await db.exec("set role authenticated");
await fail(key(aliceNextDevice), "MC028");
await db.exec("reset role");
await db.close();
console.log("MLS opaque history backup SQL role, owner, session, key, retry, manifest CAS/page and tombstone tests passed");
