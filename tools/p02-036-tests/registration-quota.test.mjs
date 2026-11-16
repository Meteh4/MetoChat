// Local execution of P02-036's device-registration quota against real Postgres (PGlite).
//
// What this proves: the migration applies on top of the shipped history, the ceiling binds on the row it names,
// a refusal creates no row and costs no challenge, key rotation is exempt, the window is a window, the refusal
// text is generic, and the refusals that already existed still fire with their SQLSTATE.
// What it does NOT prove: that the migration is deployed. An unapplied migration is a hypothesis, and this file
// only makes it a hypothesis that has been run once -- the same bargain tools/p02-directory-tests/ strikes.
//
// Run: cd tools/p02-036-tests && npm test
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

// The history that defines register_mls_device, in order, ending with the file under test. 20270118130400 is
// included because it *replaces* the registration function (P03-093): a harness that skipped it would be testing
// a body the deployed database no longer has.
for (const file of [
  "../../supabase/migrations/20270118123800_mls_device_directory.sql",
  "../../supabase/migrations/20270118123900_mls_device_registration.sql",
  "../../supabase/migrations/20270118124000_mls_device_key_history.sql",
  "../../supabase/migrations/20270118130400_mls_refusal_errcodes.sql",
  "../../supabase/migrations/20270118131200_mls_device_registration_quota.sql",
]) {
  await db.exec(await readFile(fileURLToPath(new URL(file, import.meta.url)), "utf8"));
}

const alice = "22222222-2222-2222-2222-222222222222";
const bob = "33333333-3333-3333-3333-333333333333";
await db.query("insert into profiles(id) values ($1),($2)", [alice, bob]);

const suite = "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519";
// The migration enforces the shape of a device id (P02-002), so every id here is a real lowercase UUID v4.
const dev = (hex4) => `${hex4}${hex4}-0000-4000-8000-000000000000`;
const QUOTA = 8;

const devices = [];
for (let i = 0; i < QUOTA; i++) devices.push(dev(`b${i}b${i}`));

async function as(userId, fn) {
  await db.exec("reset role");
  await db.query("select set_config('request.jwt.claim.sub', $1, false)", [userId ?? ""]);
  await db.exec("set role authenticated");
  try {
    return await fn();
  } finally {
    await db.exec("reset role");
  }
}

async function callRegister(deviceId, keyVersion, proof, challenge) {
  return db.query(
    `select public.register_mls_device($1,$2,$3,$4,$5,$6,$7,$8) as id`,
    [deviceId, keyVersion, suite, `SHA256:LEAF-${deviceId}-${keyVersion}`, `leaf-${deviceId}`,
     `binding-${deviceId}`, proof, challenge],
  );
}

async function register(userId, deviceId, keyVersion = 1) {
  const { rows } = await db.query("select public.request_mls_device_challenge($1) as c", [deviceId]);
  return callRegister(deviceId, keyVersion, `proof-${deviceId}-${keyVersion}`, rows[0].c);
}

const rejects = async (promise, expected, label) => {
  await assert.rejects(promise, (error) => {
    assert.equal(
      error.code,
      expected,
      `${label}: expected SQLSTATE ${expected}, got code=${error.code} message=${error.message}`,
    );
    return true;
  }, label);
};

const countFor = (userId) =>
  db.query("select count(*)::int as n from public.mls_devices where user_id=$1", [userId]).then((r) => r.rows[0].n);

// 1. The healthy path is untouched: a first device registers and waits for the owner's approval.
await as(alice, async () => {
  const ok = await register(alice, devices[0]);
  assert.ok(ok.rows[0].id, "the first registration returns the new row id");
  const row = (await db.query("select lifecycle from public.mls_devices where user_id=$1", [alice])).rows[0];
  assert.equal(row.lifecycle, "pending_approval", "a registered device still waits for approval (P02-013)");
});

// 2. The ceiling: eight new devices in a window is allowed, the ninth is refused with EE032 and no row.
await as(alice, async () => {
  for (const d of devices.slice(1)) await register(alice, d);
  assert.equal(await countFor(alice), QUOTA, `${QUOTA} new devices land`);
  await rejects(register(alice, dev("c9c9")), "EE032", `device ${QUOTA + 1} in the window`);
  assert.equal(await countFor(alice), QUOTA, "the refusal created no row -- the acceptance's second half");
});

// 3. The refusal is bounded and generic: no count, no ceiling, no identifier, no key material in the text.
await as(alice, async () => {
  await assert.rejects(register(alice, dev("d8d8")), (error) => {
    assert.equal(error.message, "device_registration_quota_exceeded", "one fixed phrase, nothing else");
    for (const leak of [/\d/, ...devices, dev("c9c9"), /LEAF/, /leaf-/, /binding-/, /anon/, /service_role/]) {
      assert.ok(
        !(typeof leak === "string" ? error.message.includes(leak) : leak.test(error.message)),
        `the refusal must not carry ${leak}, got: ${error.message}`,
      );
    }
    return true;
  });
});

// 4. Rotation is exempt, because a rotated key is the same device: at the ceiling, key_version 2 still registers.
await as(alice, async () => {
  const rotated = await register(alice, devices[0], 2);
  assert.ok(rotated.rows[0].id, "a second key version for a known device is not a new device");
  assert.equal(await countFor(alice), QUOTA + 1, "the row exists, so the count stays honest about it");
  await rejects(register(alice, dev("e7e7")), "EE032", "and the account is still over the device ceiling");
});

// 5. A refused attempt costs nothing: the challenge it never reached is still open.
const spareDevice = dev("f6f6");
const spareChallenge = (await db.query("select public.request_mls_device_challenge($1) as c", [spareDevice])).rows[0].c;
// Timestamped before the refused call, so the history delta measured below is a real window and not a default.
const refusedAt = new Date().toISOString();
await as(alice, async () => {
  await rejects(callRegister(spareDevice, 1, "proof-f6", spareChallenge), "EE032", "registration while over quota");
});
const open = await db.query(
  "select consumed_at is null as unconsumed from public.mls_device_challenges where challenge=$1",
  [spareChallenge],
);
assert.equal(open.rows[0].unconsumed, true, "a refusal leaves the pairing usable");

// Why this is phrased as a property of the refusal and not of the gate's position. Moving the whole clause to
// just after the challenge claim leaves this assertion GREEN: the raise aborts the statement, and the
// `consumed_at = now()` write is part of that statement, so the challenge survives either order. The rollback --
// not the placement -- is what protects the pairing, and the placement is only what keeps a refusal cheap.
// A test that went red on that move would be measuring the rollback and crediting the comment.
const noRow = await db.query(
  "select count(*)::int as n from public.mls_devices where device_id=$1",
  [spareDevice],
);
assert.equal(noRow.rows[0].n, 0, "and the refusal left no directory row behind");

// The ledger is why the second half of the acceptance deserves its own assertion: every accepted registration
// appends an immovable row, so an unchecked enrollment path would grow the one table that cannot be trimmed. The
// window starts at `refusedAt`, so a zero delta is a measurement rather than a table that was empty anyway.
const appended = await db.query(
  "select count(*)::int as n from public.mls_device_key_history where device_id=$1 and recorded_at >= $2::timestamptz",
  [spareDevice, refusedAt],
);
assert.equal(appended.rows[0].n, 0, "the refusal appended nothing to the key history either");
const control = await db.query(
  "select count(*)::int as n from public.mls_device_key_history where device_id=$1",
  [devices[0]],
);
assert.ok(control.rows[0].n > 0, "the ledger is being read: an accepted registration did append there");

// 6. The ceiling is read from rows, so freeing one reopens the slot without waiting -- using the same, still
// unconsumed challenge.
await db.query("delete from public.mls_devices where device_id=$1 and user_id=$2", [devices[3], alice]);
await as(alice, async () => {
  const freed = await callRegister(spareDevice, 1, "proof-f6", spareChallenge);
  assert.ok(freed.rows[0].id, "the freed slot is usable with the challenge the refusal left open");
});

// 7. It is a window: the same number of rows is fine once the registrations are older than the interval.
await db.query("update public.mls_devices set created_at = now() - interval '25 hours' where user_id=$1", [alice]);
await as(alice, async () => {
  const after = await register(alice, dev("e5e5"));
  assert.ok(after.rows[0].id, "a day-old registration does not spend today's quota forever");
});

// 8. One account's ceiling is not another's.
await as(bob, async () => {
  const ok = await register(bob, dev("a0a0"));
  assert.ok(ok.rows[0].id, "bob registers freely while alice is at the ceiling");
});

// 9. No regression in the refusals P03-093 put on the wire, and no reordering: shape first, then quota, then
// challenge. An over-quota account still gets EE015/EE020/EE019 for a bad call, and EE016 for an unknown
// challenge -- the gate added a refusal, it did not swallow one.
await as(alice, async () => {
  await rejects(callRegister("not-a-uuid", 1, "proof", "challenge"), "EE015", "malformed device id");
  await rejects(
    db.query(
      `select public.register_mls_device($1,$2,$3,$4,$5,$6,$7,$8) as id`,
      [dev("d1d1"), 1, "MLS_256_DHKEMX448_AES256GCM_SHA512_Ed448", "fp", "leaf", "binding", "proof", "challenge"],
    ),
    "EE020",
    "foreign ciphersuite",
  );
  await rejects(callRegister(dev("d2d2"), 1, "", "challenge"), "EE019", "absent proof");
});
// The challenge lookup is *after* the new gate by design, so this one is exercised on an account that is under
// its own ceiling: otherwise a passing test could not tell EE032 from EE016.
await as(bob, async () => {
  await rejects(callRegister(dev("d3d3"), 1, "proof", "never-issued"), "EE016", "unknown challenge");
});

// 10. The quota is not an object a client can negotiate with: it is a read of mls_devices, and an authenticated
// client cannot write that table at all. That is what makes the ceiling enforced rather than advisory.
await db.query("select set_config('request.jwt.claim.sub', $1, false)", [alice]);
await db.exec("set role authenticated");
await rejects(
  db.query(
    `insert into public.mls_devices(user_id, device_id, key_version, ciphersuite, signing_key_fingerprint,
       leaf_public_key, binding_signature)
     values ($1,$2,1,$3,'fp','leaf','binding')`,
    [alice, dev("cccc"), suite],
  ),
  "42501",
  "a client cannot write the directory directly",
);
await db.exec("reset role");

await db.close();
console.log(`registration quota: 10 groups of assertions passed (ceiling ${QUOTA}/24h, over that EE032 + no row)`);
