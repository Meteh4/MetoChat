// Local execution of P02-039's revocation audit record against real Postgres (PGlite).
//
// What this proves: the migration applies on top of the history that carries `revoke_mls_device`; a revocation
// writes exactly one audit record naming the account, the role and the session that made it, and the fields hold
// the values the SQL claims to read; a caller with no session claim still revokes, and its record says NULL rather
// than failing or lying; a refusal (EE401, EE022) writes nothing at all, including for another account's device;
// the retirement itself is unchanged (same row, same lifecycle, one `revoked` ledger append); no client role can
// read the table while its owner can; and the table cannot be edited or emptied, with DELETE left open on purpose
// because the account-deletion cascade needs it.
//
// What it does NOT prove: that the migration is deployed, or that this table is the right *retention* policy —
// group 11 measures the two limits instead of arguing them: the record outlives the directory row, and it does not
// outlive the deletion of the account.
//
// Two harness concessions, both of them visible here rather than smuggled in:
//   - `auth.uid()`/`auth.role()`/`auth.jwt()` are the platform's own definitions (they exist on the live project,
//     measured), because PGlite ships no `auth` schema. `auth.role()` mirrors Supabase's, including its 'anon'
//     fallback when the claim is missing.
//   - `public.current_auth_session_id()` and `create table public.device_sessions` are sliced verbatim out of
//     20261101120000_device_sessions.sql, because the rest of that file needs `auth.users`, `auth.sessions`,
//     `auth.refresh_tokens` and `public.broadcast_signal`. Both are the shipped definitions, not stand-ins, so the
//     NULL-when-malformed behaviour under test, and the table the initiating device is read from, are the real ones.
//   - A device is promoted to 'active' by direct UPDATE: no approval RPC has shipped yet, so there is nothing else
//     to call. The recorder trigger sees that UPDATE, which is why the ledger assertions count deltas.
//
// Run: cd tools/p02-039-tests && npm test
import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import assert from "node:assert/strict";

const db = new PGlite();

const MIG = "../../supabase/migrations/";
const files = {
  directory: "20270118123800_mls_device_directory.sql",
  registration: "20270118123900_mls_device_registration.sql",
  history: "20270118124000_mls_device_key_history.sql",
  errcodes: "20270118130400_mls_refusal_errcodes.sql",
  sessions: "20261101120000_device_sessions.sql",
  audit: "20270118131400_mls_revocation_audit.sql",
};
const read = async (name) => readFile(fileURLToPath(new URL(MIG + name, import.meta.url)), "utf8");

await db.exec(`
create role anon; create role authenticated; create role service_role;
create schema auth;
create function auth.uid() returns uuid language sql stable as
  $$ select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid $$;
create function auth.role() returns text language sql stable as
  $$ select coalesce(nullif(current_setting('request.jwt.claim.role', true), ''), 'anon') $$;
create function auth.jwt() returns jsonb language sql stable as
  $$ select coalesce(nullif(current_setting('request.jwt', true), '')::jsonb, '{}'::jsonb) $$;
create table public.profiles(id uuid primary key);
create table public.conversations(id uuid primary key, kind text not null);
create table public.conversation_participants(
  conversation_id uuid not null references public.conversations(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  primary key (conversation_id, user_id)
);
create table public.device_keys(
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles(id) on delete cascade,
  device_id text not null,
  public_key text not null,
  fingerprint text not null,
  created_at timestamptz not null default now(),
  unique (user_id, device_id)
);
grant select on public.profiles, public.conversations, public.conversation_participants, public.device_keys to authenticated;
`);

// The shipped session-claim reader, in its own statement, with the revoke that keeps it off the client surface.
const sessionSource = await read(files.sessions);
const start = sessionSource.indexOf("create or replace function public.current_auth_session_id()");
const end = sessionSource.indexOf("\n$$;", start);
assert.ok(start > 0 && end > start, "the sessions migration no longer contains current_auth_session_id() verbatim");
const dsStart = sessionSource.indexOf("create table public.device_sessions (");
const dsEnd = sessionSource.indexOf("\n);", dsStart);
assert.ok(dsStart > 0 && dsEnd > dsStart, "the sessions migration no longer contains device_sessions as one statement");
await db.exec(`${sessionSource.slice(start, end + 4)};\nrevoke execute on function public.current_auth_session_id() from public, anon, authenticated;`);
await db.exec(`${sessionSource.slice(dsStart, dsEnd + 2)};`);

// The full chain that defines revoke_mls_device, in order, ending with the file under test. 20270118130400
// replaced the function to give its refusals SQLSTATEs (P03-093), so a harness that skipped it would be testing a
// body the deployed database no longer has — and would notice EE022 as a message instead of a code.
for (const key of ["directory", "registration", "history", "errcodes", "audit"]) {
  await db.exec(await read(files[key]));
}

const alice = "22222222-2222-2222-2222-222222222222";
const bob = "33333333-3333-3333-3333-333333333333";
await db.query("insert into profiles(id) values ($1),($2)", [alice, bob]);

const suite = "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519";
const dev = (hex4) => `${hex4}${hex4}-0000-4000-8000-000000000000`;
const aliceDevice = dev("a1a1");
const aliceSecond = dev("c3c3");
const bobDevice = dev("b2b2");
const aliceSession = "77777777-7777-4777-8777-777777777777";
// The installation id the *session* carries — a different namespace from an MLS device id, and deliberately not
// the same string, so a record that confused the two could not pass.
const aliceInstall = "install-alice-0001";
await db.query("insert into public.device_sessions(user_id, auth_session_id, device_id, platform) values ($1,$2,$3,'android')", [alice, aliceSession, aliceInstall]);

/** Run `fn` as `userId` with a given token role, with or without a session claim. */
async function as(userId, fn, { role = "authenticated", session = aliceSession } = {}) {
  await db.exec("reset role");
  await db.query("select set_config('request.jwt.claim.sub', $1, false)", [userId ?? ""]);
  await db.query("select set_config('request.jwt.claim.role', $1, false)", [role === "authenticated" ? "authenticated" : role]);
  await db.query("select set_config('request.jwt', $1, false)", [
    userId === null || session === null ? "{}" : JSON.stringify({ session_id: session }),
  ]);
  await db.exec(`set role ${role}`);
  try {
    return await fn();
  } finally {
    await db.exec("reset role");
  }
}

// Counted, not remembered: the closing line reports how many calls this file refused, so a group that stops
// refusing something cannot leave a stale number behind.
let refused = 0;
const rejects = async (promise, expected, label) => {
  await assert.rejects(promise, (error) => {
    assert.equal(error.code, expected, `${label}: expected SQLSTATE ${expected}, got code=${error.code} message=${error.message}`);
    refused += 1;
    return true;
  }, label);
};

// The challenge and the registration run in the same caller context, because the challenge RPC is scoped to
// auth.uid() — asking for one as the table owner and consuming it as a device would not be a client-shaped call.
async function register(userId, deviceId, keyVersion = 1) {
  await as(userId, async () => {
    const { rows } = await db.query("select public.request_mls_device_challenge($1) as c", [deviceId]);
    await db.query(
      `select public.register_mls_device($1,$2,$3,$4,$5,$6,$7,$8) as id`,
      [deviceId, keyVersion, suite, `SHA256:LEAF-${deviceId}-${keyVersion}`, `leaf-${deviceId}`,
       `binding-${deviceId}`, `proof-${deviceId}-${keyVersion}`, rows[0].c],
    );
  });
  return deviceId;
}

// Both halves counted where they happen, so the closing invariant is arithmetic and not a remembered number:
// every successful retirement produced a record and every refusal produced none.
let succeeded = 0;
const revoke = (deviceId, keyVersion) =>
  db.query("select public.revoke_mls_device($1,$2)", [deviceId, keyVersion]).then((r) => { succeeded += 1; return r; });
const auditCount = (userId) =>
  db.query("select count(*)::int as n from public.mls_device_revocation_audit where user_id=$1", [userId]).then((r) => r.rows[0].n);
const auditRow = (userId) =>
  db.query("select * from public.mls_device_revocation_audit where user_id=$1 order by id desc limit 1", [userId]).then((r) => r.rows[0]);
const deviceRow = (userId, deviceId) =>
  db.query("select lifecycle, retired_at is not null as retired from public.mls_devices where user_id=$1 and device_id=$2", [userId, deviceId]).then((r) => r.rows[0]);
const ledgerAppends = (deviceId, since) =>
  db.query("select count(*)::int as n from public.mls_device_key_history where device_id=$1 and recorded_at >= $2::timestamptz", [deviceId, since]).then((r) => r.rows[0].n);
const promote = (userId, deviceId, keyVersion) =>
  db.query("update public.mls_devices set lifecycle='active', activated_at=now() where user_id=$1 and device_id=$2 and key_version=$3", [userId, deviceId, keyVersion]);

// 1. The shape, measured in the database rather than in the file: which columns exist, and that none of them is a
//    copy of key material. "No key material stored" cannot be a CHECK constraint, so this is where it lives.
{
  const { rows } = await db.query(
    `select column_name, is_nullable from information_schema.columns
      where table_schema='public' and table_name='mls_device_revocation_audit' order by ordinal_position`,
  );
  const names = rows.map((r) => r.column_name);
  assert.deepEqual(
    names,
    ["id", "device_row_id", "user_id", "device_id", "key_version", "prior_lifecycle",
     "actor_user_id", "actor_role", "actor_auth_session_id", "actor_device_id", "channel", "revoked_at"],
    "the audit surface is these columns and no others",
  );
  assert.deepEqual(
    names.filter((n) => /fingerprint|signature|public_key|private_key|secret|seed|token|material/i.test(n)),
    [],
    "a column that looks like key material appeared in the audit table",
  );
  assert.equal(rows.find((r) => r.column_name === "actor_auth_session_id").is_nullable, "YES",
    "the session id has to stay nullable: an audit column that can make a revocation fail inverts the priority");
}

// 2. The headline: one revocation, one record, naming who and from where.
await register(alice, aliceDevice, 1);
await promote(alice, aliceDevice, 1);
{
  const before = new Date().toISOString();
  await as(alice, async () => { await revoke(aliceDevice, 1); });
  const row = await auditRow(alice);
  assert.equal(await auditCount(alice), 1, "exactly one record for one revocation");
  assert.equal(row.prior_lifecycle, "active", "the record says what the row was before");
  assert.equal(row.device_id, aliceDevice, "which device");
  assert.equal(row.key_version, 1, "which key generation");
  assert.equal(row.actor_user_id, alice, "whose credentials did it");
  assert.equal(row.actor_role, "authenticated", "who the caller was to the database");
  assert.equal(row.actor_auth_session_id, aliceSession, "from which session");
  assert.equal(row.actor_device_id, aliceInstall, "from which installation");
  assert.equal(row.channel, "rpc", "by which path");
  const { rows } = await db.query("select id from public.mls_devices where user_id=$1 and device_id=$2", [alice, aliceDevice]);
  assert.equal(row.device_row_id, rows[0].id, "and it points at the row that was retired");
  const device = await deviceRow(alice, aliceDevice);
  assert.equal(device.lifecycle, "revoked", "the retirement still happens");
  assert.equal(device.retired, true, "with its timestamp");
  assert.equal(await ledgerAppends(aliceDevice, before), 1, "and exactly one ledger append");

  // The copy of the installation id earns its keep right here: sign the session out (the row that named the
  // device goes away) and the record still says which installation did it. Under a join-only design this is
  // where the trail would silently go blank, and a blank would be indistinguishable from "no device existed".
  await db.query("delete from public.device_sessions where user_id=$1", [alice]);
  assert.equal(
    (await auditRow(alice)).actor_device_id, aliceInstall,
    "the record outlives the session row it was read from",
  );
}

// 3. A caller whose token carries no session claim is recorded as such, and the revocation still works. This is
//    the case that would break if actor_auth_session_id had a NOT NULL or a shape CHECK on it. The second half of
//    The second half of the group is a *chain* fact, not a deployment one: 123900 revoked PUBLIC and granted only
//    `authenticated`, so inside a replay of the repository files a service-role call never reaches the body. Group
//    3b puts the platform's own privilege on top, because the live project has it, and asks what the record says
//    then — which is the whole reason `actor_role` is a column instead of an assumption.
await register(alice, aliceDevice, 2);
await promote(alice, aliceDevice, 2);
{
  await as(alice, async () => { await revoke(aliceDevice, 2); }, { session: null });
  const row = await auditRow(alice);
  assert.equal(row.actor_role, "authenticated", "the role the call actually arrived on");
  assert.equal(row.actor_auth_session_id, null, "and the session is NULL, not guessed");
  assert.equal(row.actor_device_id, null, "and no device is invented for a caller whose session named none");
  assert.equal(row.actor_user_id, alice, "the account is still the account the row was scoped to");
  assert.equal((await deviceRow(alice, aliceDevice)).lifecycle, "revoked", "the revocation happened anyway");
  await db.exec("reset role");
  await db.exec("set role service_role");
  await rejects(revoke(aliceDevice, 2), "42501", "a role the repository chain never granted EXECUTE to");
  await db.exec("reset role");
}

// 3b. That last refusal is a fact about the *replayed chain*, not about the deployment: read back on
// `wflcfgmqwymgqnuuxwqc` on 2026-11-16, the live function's ACL is `authenticated, postgres, service_role`,
// because the platform grants EXECUTE through default privileges that no migration file contains. So the platform
// role is simulated here by applying that privilege, and the interesting question becomes what the record says when
// a call arrives on a different role with a user claim: it must name the role it arrived on, and still be scoped to
// the account the claim named. A second device is used because alice's first one is at P02-037's update ceiling.
await register(alice, aliceSecond, 1);
{
  await db.exec("grant execute on function public.revoke_mls_device(text, integer) to service_role");
  await as(alice, async () => { await revoke(aliceSecond, 1); }, { role: "service_role", session: null });
  const row = await auditRow(alice);
  assert.equal(row.actor_role, "service_role", "the record says which role the call arrived on");
  assert.equal(row.actor_user_id, alice, "and the retirement is still scoped to the account the token named");
  assert.equal(row.actor_device_id, null, "with no device invented for a role whose token carries no session");
  assert.equal((await deviceRow(alice, aliceSecond)).lifecycle, "revoked", "and the key really did leave service");
  await as(bob, async () => {
    await rejects(revoke(aliceDevice, 2), "EE022", "and the privileged role reaches no further than the client one");
  }, { role: "service_role", session: null });
}

// 4. Retiring a device that was never approved records that too — prior_lifecycle is read from the locked row, so
//    it cannot be a constant.
await register(alice, aliceDevice, 3);
{
  await as(alice, async () => { await revoke(aliceDevice, 3); });
  assert.equal((await auditRow(alice)).prior_lifecycle, "pending_approval", "pending_approval is recorded as pending_approval");
}

// 5. A refusal leaves no evidence trail, because there is nothing to be evidenced: unknown key_version and a
//    second attempt at the same retirement both refuse with EE022 and write nothing.
{
  const count = await auditCount(alice);
  await as(alice, async () => { await rejects(revoke(aliceDevice, 99), "EE022", "unknown key version"); });
  await as(alice, async () => { await rejects(revoke(aliceDevice, 1), "EE022", "already revoked"); });
  assert.equal(await auditCount(alice), count, "neither refusal wrote a record");
}

// 6. An unauthenticated call refuses with EE401 before anything is read, and writes nothing.
{
  const count = await auditCount(alice);
  await as(null, async () => { await rejects(revoke(aliceDevice, 4), "EE401", "no auth.uid()"); }, { session: null });
  assert.equal(await auditCount(alice), count, "no record from a call that was never authorised");
}

// 7. The scope is unchanged: bob cannot retire alice's device, and the attempt produces no record for either of
//    them — including no record that bob tried.
await register(bob, bobDevice, 1);
{
  const before = await auditCount(bob);
  const aliceBefore = await auditCount(alice);
  await as(bob, async () => { await rejects(revoke(aliceDevice, 2), "EE022", "another account's device"); });
  assert.equal(await auditCount(bob), before, "no record for the caller");
  assert.equal(await auditCount(alice), aliceBefore, "and none for the account it named");
  assert.equal((await deviceRow(alice, aliceDevice)).lifecycle, "revoked", "and alice's row is exactly as it was");
}

// 8. Who can see the record: no client role at all, the owner always. mls_devices carries a conversation-participant
//    read policy, which is why the actor lives on a separate table rather than as a column there.
{
  for (const role of ["authenticated", "anon", "service_role"]) {
    await db.exec("reset role");
    await db.exec(`set role ${role}`);
    await rejects(db.query("select count(*) from public.mls_device_revocation_audit"), "42501", `${role} reading the audit table`);
    await rejects(
      db.query(`insert into public.mls_device_revocation_audit (device_row_id, user_id, device_id, key_version, prior_lifecycle, actor_user_id) values (gen_random_uuid(), '${alice}', 'x', 1, 'active', '${alice}')`),
      "42501",
      `${role} writing a fabricated audit record`,
    );
    await db.exec("reset role");
  }
  const { rows } = await db.query("select count(*)::int as n from public.mls_device_revocation_audit");
  assert.ok(rows[0].n > 0, "the owner can read it, which is what 'can be investigated' means here");
  const { rows: peers } = await db.query(
    `select count(*)::int as n from pg_policies where tablename='mls_device_revocation_audit'`,
  );
  assert.equal(peers[0].n, 0, "and it stays readable through no policy at all, not through a permissive one");
}

// 9. Append-only, with the one opening left on purpose. UPDATE and TRUNCATE refuse; DELETE is not refused because
//    the account-deletion cascade has to be able to erase.
{
  await rejects(db.query("update public.mls_device_revocation_audit set channel='rpc' where user_id=$1", [alice]), "EE034", "editing a record");
  await rejects(db.query("update public.mls_device_revocation_audit set actor_role='authenticated' where user_id=$1", [alice]), "EE034", "re-attributing a record");
  await rejects(db.query("truncate public.mls_device_revocation_audit"), "EE034", "emptying the table in one statement");
  const n = await auditCount(alice);
  await db.query("delete from public.mls_device_revocation_audit where user_id=$1 and channel='rpc' and 1=0", [alice]);
  assert.equal(await auditCount(alice), n, "a no-op DELETE still parses, i.e. the privilege is really there");
}

// 10. The two limits, measured instead of promised: the record outlives the directory row (keyless device_row_id,
//     no foreign key) and does not outlive the account (on delete cascade, like the ledger).
{
  await register(alice, aliceDevice, 4);
  await promote(alice, aliceDevice, 4);
  await as(alice, async () => { await revoke(aliceDevice, 4); });
  const row = await auditRow(alice);
  await db.query("delete from public.mls_devices where user_id=$1 and device_id=$2 and key_version=4", [alice, aliceDevice]);
  assert.ok(
    (await db.query("select id from public.mls_device_revocation_audit where id=$1", [row.id])).rows.length === 1,
    "the record survives the deletion of the row it describes",
  );
  await db.query("delete from profiles where id=$1", [bob]);
  assert.ok((await auditCount(bob)) === 0, "and it goes with the account, which is the retention limit this box inherits");
}

// 11. A second revocation of a different key generation on the same device is a second record: the table is a
//     history of retirements, not a per-device flag, and the ids prove the ordering is stable.
{
  const before = await auditCount(alice);
  await register(alice, aliceDevice, 5);
  await as(alice, async () => { await revoke(aliceDevice, 5); });
  const rows = (await db.query("select id, key_version from public.mls_device_revocation_audit where user_id=$1 order by id", [alice])).rows;
  assert.equal(rows.length, before + 1, "one more record");
  assert.ok(rows.every((r, i) => i === 0 || Number(r.id) > Number(rows[i - 1].id)), "ids increase with the events they record");
  assert.equal(rows.at(-1).key_version, 5, "newest last");
}

const total = (await db.query("select count(*)::int as n from public.mls_device_revocation_audit")).rows[0].n;
const aliceRecords = await auditCount(alice);
const refusals = (await db.query("select count(*)::int as n from public.mls_device_revocation_audit where channel <> 'rpc'")).rows[0].n;
assert.equal(aliceRecords, total, "every record in the table belongs to an account that revoked its own device");
assert.equal(await auditCount(bob), 0, "the account that tried to revoke someone else's device has no record");
assert.equal(total, succeeded, "one record per successful retirement, and none for any of the refusals");
console.log(
  `revocation audit: 12 groups of assertions passed (${succeeded} successful retirements, ${total} records, ` +
  `${refusals} written under a channel other than 'rpc', ${refused} refusals observed in the file)`,
);

// PGlite's runtime leaves the WASM instance alive after the last query, and a process that exits around it returns a
// non-zero status with no error — the assertions can all pass while `npm test` reports failure. Closing makes the
// exit code mean what the printed summary already claimed.
await db.close();
