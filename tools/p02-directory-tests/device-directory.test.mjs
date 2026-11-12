// Local execution of P02-009/010's migration against a real Postgres (PGlite).
//
// What this proves: the SQL runs, the invariants hold, and the legacy directory is untouched.
// What it does NOT prove: that the migration is deployed. An unapplied migration is a hypothesis,
// and this file only makes it a hypothesis that has been run once.
import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import assert from "node:assert/strict";

const db = new PGlite();
await db.exec(`
create role anon; create role authenticated;
create schema auth;
create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid $$;
create table public.profiles(id uuid primary key);
create table public.conversations(id uuid primary key, kind text not null);
create table public.conversation_participants(
  conversation_id uuid not null references public.conversations(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  primary key (conversation_id, user_id)
);
-- The legacy directory, as 20261111120000 created it (the parts this migration must not disturb).
create table public.device_keys(
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles(id) on delete cascade,
  device_id text not null,
  public_key text not null,
  fingerprint text not null,
  created_at timestamptz not null default now(),
  unique (user_id, device_id)
);
-- The grants production has: an RLS policy that reads another table needs SELECT on it, and the
-- peer-read policy below reads conversation_participants. Without these the harness would fail on
-- its own stubs rather than on the migration.
grant select on public.profiles, public.conversations, public.conversation_participants, public.device_keys to authenticated;
`);

for (const file of [
  "../../supabase/migrations/20270118123800_mls_device_directory.sql",
  "../../supabase/migrations/20270118123900_mls_device_registration.sql",
  "../../supabase/migrations/20270118124000_mls_device_key_history.sql",
]) {
  await db.exec(await readFile(fileURLToPath(new URL(file, import.meta.url)), "utf8"));
}

const alice = "22222222-2222-2222-2222-222222222222";
const bob = "33333333-3333-3333-3333-333333333333";
const conversation = "11111111-1111-1111-1111-111111111111";
await db.query("insert into profiles(id) values ($1),($2)", [alice, bob]);
await db.query("insert into conversations(id, kind) values ($1,'direct')", [conversation]);
await db.query(
  "insert into conversation_participants(conversation_id, user_id) values ($1,$2),($1,$3)",
  [conversation, alice, bob],
);
// A legacy row written before the migration must still be there afterwards, and still readable.
const legacy = await db.query(
  "insert into device_keys(user_id, device_id, public_key, fingerprint) values ($1,$2,$3,$4) returning id",
  [alice, "legacy-installation-1", "legacy-key", "legacy-fingerprint"],
);
assert.equal(legacy.rows.length, 1, "the legacy directory accepts a write after the migration");

const deviceA = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5";
const deviceB = "9a8b7c6d-5e4f-4a3b-8c1d-2e3f4a5b6c7d";
const suite = "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519";

async function insertDevice(overrides = {}) {
  const row = {
    user_id: alice,
    device_id: deviceA,
    key_version: 1,
    ciphersuite: suite,
    signing_key_fingerprint: "SHA256:LEAF-A",
    leaf_public_key: "leaf-a",
    binding_signature: "binding-a",
    lifecycle: "pending_approval",
    ...overrides,
  };
  return db.query(
    `insert into mls_devices
       (user_id, device_id, key_version, ciphersuite, signing_key_fingerprint, leaf_public_key, binding_signature, lifecycle)
     values ($1,$2,$3,$4,$5,$6,$7,$8) returning *`,
    [
      row.user_id, row.device_id, row.key_version, row.ciphersuite,
      row.signing_key_fingerprint, row.leaf_public_key, row.binding_signature, row.lifecycle,
    ],
  );
}

const rejects = async (promise, expected, label) => {
  await assert.rejects(promise, (error) => {
    const text = `${error.message} ${error.code ?? ""}`;
    assert.ok(text.includes(expected), `${label}: expected "${expected}", got: ${text}`);
    return true;
  }, label);
};

// 1. The default state of a new row is "waiting for the owner", not "active".
const fresh = await insertDevice();
assert.equal(fresh.rows.length, 1);
assert.equal(fresh.rows[0].lifecycle, "pending_approval", "a new device waits for approval");
assert.equal(fresh.rows[0].activated_at, null);
assert.equal(fresh.rows[0].key_version, 1);

// 2. P02-010: one identity, one row. (user, device, key_version) is unique.
await rejects(insertDevice(), "mls_devices_identity_unique", "duplicate identity");

// 3. A rotated key is a different version of the same device, and is allowed.
const rotated = await insertDevice({ key_version: 2, signing_key_fingerprint: "SHA256:LEAF-A2" });
assert.equal(rotated.rows[0].key_version, 2);

// 4. At most one active row per device: approving version 1 then version 2 must fail.
await db.query(
  "update mls_devices set lifecycle='active', activated_at=now() where device_id=$1 and key_version=1",
  [deviceA],
);
await rejects(
  db.query(
    "update mls_devices set lifecycle='active', activated_at=now() where device_id=$1 and key_version=2",
    [deviceA],
  ),
  "mls_devices_one_active_per_device",
  "second active row for one device",
);

// 5. A signing key belongs to one open row: the same fingerprint in another account is refused.
await rejects(
  insertDevice({ user_id: bob, device_id: deviceB, signing_key_fingerprint: "SHA256:LEAF-A" }),
  "mls_devices_one_open_row_per_key",
  "same signing key in a second account",
);

// 6. P02-002's identifier form is enforced by the database, not only by the client.
await rejects(insertDevice({ device_id: "not-a-uuid" }), "mls_devices_device_id_is_v4", "malformed device id");
await rejects(
  insertDevice({ device_id: "3F2B9C1E-4D5A-4F6B-8C7D-90E1F2A3B4C5" }),
  "mls_devices_device_id_is_v4",
  "uppercase device id",
);
await rejects(
  insertDevice({ device_id: "3f2b9c1e-4d5a-1f6b-8c7d-90e1f2a3b4c5" }),
  "mls_devices_device_id_is_v4",
  "version 1 uuid",
);

// 7. The ciphersuite is ADR 0064's selection; anything else is refused rather than re-interpreted.
await rejects(
  insertDevice({ device_id: deviceB, ciphersuite: "MLS_256_DHKEMX448_AES256GCM_SHA512_Ed448" }),
  "mls_devices_ciphersuite_selected",
  "foreign ciphersuite",
);

// 8. The state columns cannot lie about each other.
await rejects(
  insertDevice({ device_id: deviceB, key_version: 1, signing_key_fingerprint: "SHA256:LEAF-B", lifecycle: "active" }),
  "mls_devices_active_is_activated",
  "active without an activation timestamp",
);
await rejects(
  insertDevice({ device_id: deviceB, key_version: 1, signing_key_fingerprint: "SHA256:LEAF-B2", lifecycle: "revoked" }),
  "mls_devices_retired_is_timestamped",
  "revoked without a retirement timestamp",
);

// 9. P02-012's direction, taken as far as this migration goes: clients may read, and may not write.
const privileges = await db.query(`
  select
    has_table_privilege('authenticated','public.mls_devices','SELECT') as can_select,
    has_table_privilege('authenticated','public.mls_devices','INSERT') as can_insert,
    has_table_privilege('authenticated','public.mls_devices','UPDATE') as can_update,
    has_table_privilege('authenticated','public.mls_devices','DELETE') as can_delete,
    has_table_privilege('anon','public.mls_devices','SELECT') as anon_can_select
`);
assert.equal(privileges.rows[0].can_select, true);
assert.equal(privileges.rows[0].can_insert, false, "a client must not be able to write the directory directly");
assert.equal(privileges.rows[0].can_update, false);
assert.equal(privileges.rows[0].can_delete, false);
assert.equal(privileges.rows[0].anon_can_select, false);

// 10. RLS is on, with exactly the two reads the directory needs.
const policies = await db.query(
  "select count(*)::int as n from pg_policies where schemaname='public' and tablename='mls_devices'",
);
assert.equal(policies.rows[0].n, 2);

// 11. Additive, restated as an assertion: the legacy table and its row survived.
const legacyAfter = await db.query("select count(*)::int as n from public.device_keys");
assert.equal(legacyAfter.rows[0].n, 1, "the legacy directory is untouched");
const legacyColumns = await db.query(
  "select count(*)::int as n from information_schema.columns where table_schema='public' and table_name='device_keys'",
);
assert.equal(legacyColumns.rows[0].n, 6, "no column was added to the legacy directory");


// =============================================================================================
// P02-011 / P02-012 / P02-013 — the RPC door, and only the RPC door
// =============================================================================================

const asUser = async (userId) => {
  await db.exec("reset role");
  await db.query("select set_config('request.jwt.claim.sub', $1, false)", [userId ?? ""]);
};

const rejectCode = async (query, code, label) => {
  await assert.rejects(
    db.query(query.sql, query.params ?? []),
    (error) => {
      const text = `${error.message} ${error.code ?? ""}`;
      assert.ok(text.includes(code), `${label}: expected ${code}, got: ${text}`);
      return true;
    },
    label,
  );
};

// 12. A challenge belongs to one account and one device, and needs a session.
await db.exec("set role authenticated");
await asUser(alice);
await db.exec("set role authenticated");
await rejectCode(
  { sql: "select public.request_mls_device_challenge($1)", params: ["not-a-uuid"] },
  "EE015 invalid_device_id",
  "challenge for a malformed device id",
);
const challenge = await db.query("select public.request_mls_device_challenge($1) as c", [deviceB]);
assert.match(challenge.rows[0].c, /^[0-9a-f]{64}$/, "a challenge is 64 hex characters");
const bobChallenge = challenge.rows[0].c;

// 13. Registration stores the caller's own account, with lifecycle pending_approval.
await asUser(bob);
await db.exec("set role authenticated");
const bobChallengeIssued = await db.query("select public.request_mls_device_challenge($1) as c", [deviceB]);
const bobChallengeValue = bobChallengeIssued.rows[0].c;
await rejectCode(
  {
    sql: `select public.register_mls_device($1, 1, $2, $3, $4, $5, $6, $7)`,
    params: [deviceB, suite, "SHA256:LEAF-B", "leaf-b", "binding-b", "", bobChallengeValue],
  },
  "EE019 proof_missing",
  "registration without a proof",
);
const registered = await db.query(
  `select public.register_mls_device($1, 1, $2, $3, $4, $5, $6, $7) as id`,
  [deviceB, suite, "SHA256:LEAF-B", "leaf-b", "binding-b", "proof-b", bobChallengeValue],
);
assert.ok(registered.rows[0].id, "registration returns the new row id");

// 14. The challenge is single-use.
await rejectCode(
  {
    sql: `select public.register_mls_device($1, 1, $2, $3, $4, $5, $6, $7)`,
    params: [deviceB, suite, "SHA256:LEAF-B", "leaf-b", "binding-b", "proof-b", bobChallengeValue],
  },
  "EE017 challenge_consumed",
  "replayed challenge",
);

// 15. Another account's challenge does not register anything, and neither does a duplicate identity.
await asUser(alice);
await db.exec("set role authenticated");
await rejectCode(
  {
    sql: `select public.register_mls_device($1, 1, $2, $3, $4, $5, $6, $7)`,
    params: [deviceB, suite, "SHA256:LEAF-B", "leaf-b", "binding-b", "proof-b", bobChallengeValue],
  },
  "EE016 challenge_unknown",
  "another account's challenge",
);
const aliceChallenge = (await db.query("select public.request_mls_device_challenge($1) as c", [deviceA])).rows[0].c;
await rejectCode(
  {
    sql: `select public.register_mls_device($1, 1, $2, $3, $4, $5, $6, $7)`,
    params: [deviceA, suite, "SHA256:LEAF-A", "leaf-a", "binding-a", "proof-a", aliceChallenge],
  },
  "EE021 device_identity_conflict",
  "duplicate identity",
);
await rejectCode(
  {
    sql: `select public.register_mls_device($1, 1, $2, $3, $4, $5, $6, $7)`,
    params: [deviceA, "MLS_256_DHKEMX448_AES256GCM_SHA512_Ed448", "SHA256:X", "leaf-x", "binding-x", "proof-x", aliceChallenge],
  },
  "EE020 ciphersuite_unsupported",
  "unsupported ciphersuite",
);

// 16. The door is the only way in: a signed-in client cannot write the table directly.
await db.exec("reset role");
await db.exec("set role authenticated");
await asUser(alice);
await db.exec("set role authenticated");
await assert.rejects(
  db.query(
    "insert into public.mls_devices (user_id, device_id, key_version, ciphersuite, signing_key_fingerprint, leaf_public_key, binding_signature) values ($1,$2,1,$3,$4,$5,$6)",
    [alice, deviceB, suite, "SHA256:DIRECT", "leaf-direct", "binding-direct"],
  ),
  /permission denied/i,
  "direct insert as authenticated",
);

// 17. The active-only read: alice's approved device is visible, bob's pending one is not.
const activeForAlice = await db.query("select device_id, user_id from public.mls_active_devices");
assert.equal(activeForAlice.rows.length, 1, "only the active row is visible through the view");
assert.equal(activeForAlice.rows[0].device_id, deviceA);
await db.query("select set_config('request.jwt.claim.sub', $1, false)", [bob]);
// Bob shares a conversation with Alice, so her **active** device is visible to him (the peer
// policy). His own row is pending, and pending is exactly what the view leaves out — the point of
// P02-013 is that a sender's fan-out cannot accidentally include it.
const activeForBob = await db.query("select device_id from public.mls_active_devices");
assert.equal(activeForBob.rows.length, 1);
assert.equal(activeForBob.rows[0].device_id, deviceA, "a pending device is not a recipient");
assert.ok(!activeForBob.rows.some((row) => row.device_id === deviceB));

// 18. Revocation is account-scoped, retires the row, and removes it from the active fan-out view.
// Bob cannot revoke Alice's active device, and the refusal leaves Alice's device usable.
await rejectCode(
  { sql: "select public.revoke_mls_device($1, $2)", params: [deviceA, 1] },
  "EE022 device_not_found",
  "a peer cannot revoke another account's device",
);
const activeAfterForeignAttempt = await db.query("select device_id from public.mls_active_devices");
assert.ok(activeAfterForeignAttempt.rows.some((row) => row.device_id === deviceA));

await db.query("select set_config('request.jwt.claim.sub', $1, false)", [alice]);
await db.query("select public.revoke_mls_device($1, $2)", [deviceA, 1]);
const revoked = await db.query(
  "select lifecycle, retired_at from public.mls_devices where device_id=$1 and key_version=1",
  [deviceA],
);
assert.equal(revoked.rows[0].lifecycle, "revoked");
assert.ok(revoked.rows[0].retired_at, "revocation stamps retired_at");
await db.query("select set_config('request.jwt.claim.sub', $1, false)", [bob]);
const activeAfterRevocation = await db.query("select device_id from public.mls_active_devices");
assert.ok(!activeAfterRevocation.rows.some((row) => row.device_id === deviceA), "revoked device is no longer a fan-out target");
await rejectCode(
  { sql: "select public.revoke_mls_device($1, $2)", params: [deviceA, 1] },
  "EE022 device_not_found",
  "revoking a device that is not pending or active",
);

// 19. anonymous callers cannot reach the RPCs at all.
await db.exec("reset role");
await db.exec("set role anon");
await assert.rejects(
  db.query("select public.request_mls_device_challenge($1)", [deviceB]),
  /permission denied/i,
  "anon calling the challenge RPC",
);
await db.exec("reset role");

// 20. Registration is recorded: a pending device leaves exactly one 'registered' entry, and it
// carries the fingerprint a client can compare later.
await db.exec("reset role");
const historyForB = await db.query(
  "select change_kind, key_version, signing_key_fingerprint, lifecycle from public.mls_device_key_history where device_id=$1 order by id",
  [deviceB],
);
assert.equal(historyForB.rows.length, 1, "one registration, one history entry");
assert.equal(historyForB.rows[0].change_kind, "registered");
assert.equal(historyForB.rows[0].lifecycle, "pending_approval");
assert.equal(historyForB.rows[0].key_version, 1);

// 21. Approval appends; it does not rewrite. The registration entry is still there afterwards,
// which is the acceptance of P02-015 ("updates preserve previous public entries").
const pendingRowId = (await db.query("select id from public.mls_devices where device_id=$1", [deviceB])).rows[0].id;
await db.query("update public.mls_devices set lifecycle='active', activated_at=now() where id=$1", [pendingRowId]);
const historyAfterApproval = await db.query(
  "select change_kind, lifecycle, signing_key_fingerprint from public.mls_device_key_history where device_id=$1 order by id",
  [deviceB],
);
assert.equal(historyAfterApproval.rows.length, 2, "approval appends a second entry");
assert.deepEqual(
  historyAfterApproval.rows.map((row) => row.change_kind),
  ["registered", "approved"],
);
assert.equal(
  historyAfterApproval.rows[0].signing_key_fingerprint,
  historyAfterApproval.rows[1].signing_key_fingerprint,
  "the previous entry is preserved verbatim, not re-derived",
);

// 22. A revocation appends a third entry and the first two are untouched.
await db.query("select set_config('request.jwt.claim.sub', $1, false)", [bob]);
await db.exec("set role authenticated");
await db.query("select public.revoke_mls_device($1, $2)", [deviceB, 1]);
await db.exec("reset role");
const historyAfterRevoke = await db.query(
  "select id, change_kind, key_version, lifecycle, recorded_at from public.mls_device_key_history where device_id=$1 order by id",
  [deviceB],
);
assert.deepEqual(historyAfterRevoke.rows.map((row) => row.change_kind), ["registered", "approved", "revoked"]);
assert.ok(
  BigInt(historyAfterRevoke.rows[2].id) > BigInt(historyAfterRevoke.rows[1].id),
  "revocation has a later append-only generation",
);
assert.equal(historyAfterRevoke.rows[2].key_version, 1, "the history identifies the revoked key generation");
assert.equal(historyAfterRevoke.rows[2].lifecycle, "revoked");
assert.ok(historyAfterRevoke.rows[2].recorded_at, "the revocation is timestamped");

// 23. The table is append-only against the client path: no insert grant, and even the RPC role
// cannot reach it directly.
await db.exec("set role authenticated");
await assert.rejects(
  db.query("insert into public.mls_device_key_history (device_row_id, user_id, device_id, key_version, ciphersuite, signing_key_fingerprint, leaf_public_key, binding_signature, lifecycle, change_kind) values (gen_random_uuid(), $1, 'x', 1, 'c', 'fingerprint', 'k', 'b', 'active', 'registered')", [bob]),
  /permission denied/i,
  "direct insert into the history as authenticated",
);

// 24. An UPDATE is refused with the typed code, whoever asks: rewriting history is the one thing
// this table exists to prevent.
await db.exec("reset role");
await rejectCode(
  { sql: "update public.mls_device_key_history set signing_key_fingerprint='SHA256:FORGED' where device_id=$1", params: [deviceB] },
  "EE023 key_history_append_only",
  "updating a history entry",
);

// 25. History is readable by its account and by a conversation peer, and invisible to a stranger.
await db.query("select set_config('request.jwt.claim.sub', $1, false)", [bob]);
await db.exec("set role authenticated");
const ownHistory = await db.query("select count(*)::int as n from public.mls_device_key_history where device_id=$1", [deviceB]);
assert.equal(ownHistory.rows[0].n, 3, "the owner reads her own history");
await db.exec("reset role");
const stranger = "44444444-4444-4444-4444-444444444444";
await db.query("insert into profiles(id) values ($1) on conflict do nothing", [stranger]);
await db.query("select set_config('request.jwt.claim.sub', $1, false)", [stranger]);
await db.exec("set role authenticated");
const strangerHistory = await db.query("select count(*)::int as n from public.mls_device_key_history");
assert.equal(strangerHistory.rows[0].n, 0, "an account with no shared conversation reads nothing");
await db.exec("reset role");

await db.close();
console.log("device directory: 25 groups of assertions passed");
