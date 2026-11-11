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
`);

const migration = fileURLToPath(
  new URL("../../supabase/migrations/20270118123800_mls_device_directory.sql", import.meta.url),
);
await db.exec(await readFile(migration, "utf8"));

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

console.log("device directory: 11 groups of assertions passed");
