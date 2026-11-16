// Local execution of P02-037's per-device key-update quota against real Postgres (PGlite).
//
// What this proves: the migration applies on top of the shipped history and on top of P02-036's file; the ceiling
// binds new key versions of a device the account already has; the two ceilings stay on their own branches (a new
// device is still an EE032 matter, an update is still an EE033 matter); a refusal creates no row, appends nothing
// to the append-only ledger and costs no challenge; the budget is per device, not per account; it is a window, not
// a permanent mark; and the refusals that already existed still fire with their SQLSTATE.
// What it does NOT prove: that the migration is deployed, or that 4/24h is the right number. The value is a
// judgement recorded in the migration header; what is measured here is that the judgement is *enforced*.
//
// Run: cd tools/p02-037-tests && npm test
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

// The full chain that defines register_mls_device, in order, ending with the file under test. 20270118130400
// replaces the function (P03-093) and 20270118131200 replaces it again (P02-036), so a harness that skipped either
// would be testing a body the deployed database no longer has -- and would report P02-036's ceiling as missing
// rather than noticing it is looking at the wrong definition.
for (const file of [
  "../../supabase/migrations/20270118123800_mls_device_directory.sql",
  "../../supabase/migrations/20270118123900_mls_device_registration.sql",
  "../../supabase/migrations/20270118124000_mls_device_key_history.sql",
  "../../supabase/migrations/20270118130400_mls_refusal_errcodes.sql",
  "../../supabase/migrations/20270118131200_mls_device_registration_quota.sql",
  "../../supabase/migrations/20270118131300_mls_device_key_update_quota.sql",
]) {
  await db.exec(await readFile(fileURLToPath(new URL(file, import.meta.url)), "utf8"));
}

const alice = "22222222-2222-2222-2222-222222222222";
const bob = "33333333-3333-3333-3333-333333333333";
await db.query("insert into profiles(id) values ($1),($2)", [alice, bob]);

const suite = "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519";
// The migration enforces the shape of a device id (P02-002), so every id here is a real lowercase UUID v4.
const dev = (hex4) => `${hex4}${hex4}-0000-4000-8000-000000000000`;
const UPDATES = 4;
const DEVICE_CEILING = 8;

const primary = dev("a1a1");
const second = dev("b2b2");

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

const rowsFor = (deviceId, userId = alice) =>
  db.query("select count(*)::int as n from public.mls_devices where user_id=$1 and device_id=$2", [userId, deviceId])
    .then((r) => r.rows[0].n);
const appendsFor = (deviceId) =>
  db.query("select count(*)::int as n from public.mls_device_key_history where device_id=$1", [deviceId])
    .then((r) => r.rows[0].n);

// 1. The registration itself is not charged to the update budget: a first device lands, and the ceiling below
//    counts only rows that follow an earlier row for the same device.
await as(alice, async () => {
  const ok = await register(alice, primary, 1);
  assert.ok(ok.rows[0].id, "key_version 1 registers");
  assert.equal(await rowsFor(primary), 1, "one row");
  assert.equal(await appendsFor(primary), 1, "and one ledger append");
});

// 2. The ceiling binds updates of that device: four of them are accepted, the fifth is refused. Each accepted
//    update is a permanent row plus an immutable append, which is why the count and the append count are both
//    asserted -- a quota that only limited rows would still let the ledger grow.
await as(alice, async () => {
  for (const version of [2, 3, 4, 5]) {
    const rotated = await register(alice, primary, version);
    assert.ok(rotated.rows[0].id, `key_version ${version} is a legitimate rotation`);
  }
  assert.equal(await rowsFor(primary), 5, "the registration plus four updates");
  assert.equal(await appendsFor(primary), 5, "and the ledger recorded every one of them");
});

const refusedAt = new Date().toISOString();
const fifthChallenge = (await db.query("select public.request_mls_device_challenge($1) as c", [primary])).rows[0].c;
await as(alice, async () => {
  await rejects(callRegister(primary, 6, `proof-${primary}-6`, fifthChallenge), "EE033", "the fifth update in the window");
});
assert.equal(await rowsFor(primary), 5, "the refusal created no row -- the acceptance's second half");
const appendedAfterRefusal = await db.query(
  "select count(*)::int as n from public.mls_device_key_history where device_id=$1 and recorded_at >= $2::timestamptz",
  [primary, refusedAt],
);
assert.equal(appendedAfterRefusal.rows[0].n, 0, "and it appended nothing to the ledger");
const stillOpen = await db.query(
  "select consumed_at is null as unconsumed from public.mls_device_challenges where challenge=$1",
  [fifthChallenge],
);
assert.equal(stillOpen.rows[0].unconsumed, true, "and the challenge it never reached is still usable");

// 3. The refusal is bounded and generic: one fixed phrase, no count, no ceiling, no device id, no key material.
await as(alice, async () => {
  await assert.rejects(register(alice, primary, 7), (error) => {
    assert.equal(error.message, "key_update_quota_exceeded", "one fixed phrase, nothing else");
    for (const leak of [/\d/, primary, second, /LEAF/, /leaf-/, /binding-/, /anon/, /service_role/]) {
      assert.ok(
        !(typeof leak === "string" ? error.message.includes(leak) : leak.test(error.message)),
        `the refusal must not carry ${leak}, got: ${error.message}`,
      );
    }
    return true;
  });
});

// 4. The budget is per device. A second device of the same account is untouched by the first one's ceiling -- and
//    its own first update is free, because the registration that opened it is not charged here.
await as(alice, async () => {
  const created = await register(alice, second, 1);
  assert.ok(created.rows[0].id, "a new device still registers while another is at its update ceiling");
  const rotated = await register(alice, second, 2);
  assert.ok(rotated.rows[0].id, "and it gets its own update budget");
  assert.equal(await rowsFor(second), 2, "two rows for the second device");
});

// 5. The two ceilings stay on their own branches. At the account's device ceiling (P02-036's 8) a new device is
//    still refused as EE032, not EE033 -- the codes are not interchangeable, and a client that conflated them
//    would tell someone to wait a day when the real answer is "you have enough devices".
const filler = [];
for (let i = 0; i < DEVICE_CEILING - 2; i++) filler.push(dev(`c${i}c${i}`));
await as(alice, async () => {
  for (const id of filler) {
    const ok = await register(alice, id, 1);
    assert.ok(ok.rows[0].id, "fill the device ceiling");
  }
});
await as(alice, async () => {
  await rejects(register(alice, dev("d9d9"), 1), "EE032", "a ninth new device is still P02-036's business");
  const allowed = await register(alice, second, 3);
  assert.ok(allowed.rows[0].id, "while an update under the device ceiling is still P02-037's, and it passes");
});

// 6. It is a window: the same device is fine once its updates age out, and the freed budget needs no new
//    machinery -- the challenge the refusal left open is what the next attempt uses.
await db.query(
  "update public.mls_devices set created_at = now() - interval '25 hours' where user_id=$1 and device_id=$2",
  [alice, primary],
);
// A delta, not a total: the recorder trigger appends on UPDATE as well as INSERT, so the backdating above wrote
// five ledger rows of its own. Asserting a total here would be asserting how the trigger counts, which is
// P02-025's business; what P02-037 needs is that one accepted update moves the ledger by exactly one and a
// refusal moves it by nothing.
const appendsAfterBackdate = await appendsFor(primary);
await as(alice, async () => {
  const late = await callRegister(primary, 6, `proof-${primary}-6`, fifthChallenge);
  assert.ok(late.rows[0].id, "the refused update lands once the window has moved on, on the same challenge");
});
assert.equal(await rowsFor(primary), 6, "and it is now a row");
assert.equal(await appendsFor(primary) - appendsAfterBackdate, 1, "exactly one append followed the accepted update");

// 7. Descending versions are not an escape hatch. The ceiling counts *updates*, and it decides that from row
//    order, not from key_version arithmetic -- so churning downward spends the budget exactly like churning up.
//    (This pins the semantics; the reason no monotonicity rule is imposed is in the migration header.) One filler
//    row is deleted first, because the account is at P02-036's device ceiling and the test needs a real device to
//    churn with -- which also re-demonstrates that freeing a slot is what opens one.
await db.query("delete from public.mls_devices where device_id=$1", [filler[filler.length - 1]]);
const churn = dev("d4d4");
await as(alice, async () => {
  const first = await register(alice, churn, 1);
  assert.ok(first.rows[0].id, "a new device registers into the freed slot");
  for (const version of [9, 8, 7, 6]) {
    const down = await register(alice, churn, version);
    assert.ok(down.rows[0].id, `key_version ${version} going down is still an update`);
  }
  await rejects(register(alice, churn, 5), "EE033", "and the fifth one is refused all the same");
  assert.equal(await rowsFor(churn), 5, "five rows, four of them updates, no sixth");
});

// 8. The refusals that already existed keep firing, on their own codes, in their own order -- an added gate must
//    not become the answer to a malformed call or a duplicate identity. Note what these calls have in common: every
//    one of them is also *over the device ceiling*, so if the new gates were placed too early they would answer
//    EE032/EE033 here and the test would pass for the wrong reason.
await as(alice, async () => {
  await rejects(callRegister("not-a-uuid", 1, "proof", "challenge"), "EE015", "malformed device id");
  await rejects(
    db.query(
      `select public.register_mls_device($1,$2,$3,$4,$5,$6,$7,$8) as id`,
      [dev("e1e1"), 1, "MLS_128_DHKEMX25519_CHACHA20_POLY1305_SHA256_Ed5519", "fp", "leaf", "binding", "proof", "challenge"],
    ),
    "EE020",
    "an unsupported suite is refused before any quota is consulted",
  );
  await rejects(callRegister(dev("e2e2"), 1, "", "challenge"), "EE019", "absent proof");
  const before = await rowsFor(churn);
  await rejects(register(alice, churn, 9), "EE021", "a version the device already has is a conflict, not a quota");
  assert.equal(await rowsFor(churn), before, "and the conflict created no row");
});

// 9. Another account cannot reach this device's budget either way: it has no row for that device, so its own
//    registration of the same id is a *new* device for it -- the scoping P02-011 established, re-checked here
//    because the gate's `exists` test is the first thing that would break if the account ever leaked.
const aliceRowsBeforeBob = await rowsFor(primary, alice);
await as(bob, async () => {
  // Version 42, not 1: `mls_devices_one_open_row_per_key` is unique on `signing_key_fingerprint` across *all*
  // accounts, and this harness derives the fingerprint from (device, version). Alice's (primary, 1) row is still
  // open, so bob's registration of the same pair would be refused for the fingerprint, not for the scoping being
  // tested -- a red here would be a measurement of the wrong thing. The version is otherwise irrelevant.
  const own = await register(bob, primary, 42);
  assert.ok(own.rows[0].id, "bob may register the same device id under his own account");
  assert.equal(await rowsFor(primary, bob), 1, "as exactly one row of his own");
});
// Counted outside the role block, and that is not a style choice: inside `as(bob)` the SELECT policy for
// `mls_devices` hides alice's rows from bob, so the same query returns 0 there. A "bob cannot touch alice's
// directory" test that read alice's rows *as bob* would have been measuring RLS and reporting it as isolation.
assert.equal(await rowsFor(primary, alice), aliceRowsBeforeBob, "alice's rows for that id are untouched");
const bobBudget = await db.query(
  "select count(*)::int as n from public.mls_devices where user_id=$1 and device_id=$2 and key_version <> 42",
  [bob, primary],
);
assert.equal(bobBudget.rows[0].n, 0, "and bob has no update history on it to be charged for");

// 10. And the direct write path is still closed: the quota exists in a function, not in a grant.
await as(alice, async () => {
  await assert.rejects(
    db.query("insert into public.mls_devices(user_id, device_id, key_version, ciphersuite, signing_key_fingerprint, leaf_public_key, binding_signature) values ($1,$2,1,$3,'fp','leaf','sig')", [alice, dev("f1f1"), suite]),
    (error) => (assert.equal(error.code, "42501", "a signed-in client still cannot insert directly"), true),
  );
});

console.log(
  `key-update quota: 10 groups of assertions passed (ceiling ${UPDATES}/24h per device, over that EE033 + no row + no append)`,
);

// PGlite's runtime leaves the WASM instance alive after the last query, and a process that exits around it returns a
// non-zero status with no error — the assertions can all pass while `npm test` reports failure. Closing makes the
// exit code mean what the printed summary already claimed.
await db.close();
