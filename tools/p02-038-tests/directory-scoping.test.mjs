// Local execution of the question P02-063 has to answer, asked against the read P02-038 shipped (PGlite).
//
// Why this file is here and not in a p02-063 directory: it measures the *existing* surface — `get_mls_conversation_devices`,
// `mls_devices`, `mls_device_key_history` and the ceiling — because P02-063's acceptance ("a credential seen for an
// account in only one conversation raises a warning") presupposes a per-conversation device state that must be proven
// present or absent before anyone designs a detector for it. That is a question about these migrations, and the answer
// below is the answer a -063 implementation gets whether or not it likes it.
//
// What this proves: the directory has no conversation dimension at all (group 1), so two shared conversations answer
// identically about the same peer *for as long as the rows are unchanged* (group 2); membership is the only filter
// (group 3); the only innocent way for two reads to differ is that time passed between them, which is exactly the
// false positive the acceptance names, and it is reproducible on demand (group 4); nothing in the answer marks the
// instant it was taken (group 5); the append-only ledger does, and it records a rotation with its retired fingerprint
// intact (group 6); the ledger is readable by the same audience as the directory, and by nobody else, so the
// explanation is available to exactly the client that needs it (group 7); and the P02-038 ceiling bounds a read, not
// a sweep across conversations (group 8).
// What it does NOT prove: that a warning built on these facts is a good idea, or that P02-063 is implemented; nothing
// here touches OpenMLS, the client, or a deployed database.
//
// Run: cd tools/p02-038-tests && npm install && npm test
import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import assert from "node:assert/strict";

const db = new PGlite();
const suite = "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519";
const pid = (n) => `${String(n).padStart(8, "0")}-0000-4000-8000-000000000000`;
const alice = pid(1); // the reader
const bob = pid(2); // a peer present in both conversations
const carol = pid(3); // a peer present in one conversation only
const dave = pid(4); // has a device and a history row, shares no conversation with alice

await db.exec(`
create role anon; create role authenticated;
create schema auth;
create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid $$;
create table public.profiles(id uuid primary key);
create table public.conversations(id uuid primary key, kind text not null, group_e2ee_enabled boolean not null default false);
create table public.conversation_participants(
  conversation_id uuid not null references public.conversations(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  primary key (conversation_id, user_id)
);
-- 123800's additive-migration guard looks for the legacy directory; nothing below reads it.
create table public.device_keys(
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles(id) on delete cascade,
  device_id text not null,
  public_key text not null,
  fingerprint text not null,
  created_at timestamptz not null default now(),
  unique (user_id, device_id)
);
grant select on public.profiles, public.conversations, public.conversation_participants to authenticated;
`);


// The chain is four files, not three: 123800 builds the table, 124000 adds the recorder the ledger claim needs,
// 124700 is the read as it shipped, 131600 bounds it. The sibling file in this directory deliberately omits 124000
// (it has no ledger claim to make) and says so in README.md; omitting it here would have reproduced the mistake the
// owner's live read-back caught in AUDIT-374, so the trigger census in group 6 is measured on a tree that contains
// the trigger rather than asserted from a tree that does not.
for (const file of [
  "../../supabase/migrations/20270118123800_mls_device_directory.sql",
  "../../supabase/migrations/20270118124000_mls_device_key_history.sql",
  "../../supabase/migrations/20270118124700_mls_conversation_device_checkpoint.sql",
  "../../supabase/migrations/20270118131600_mls_directory_fetch_bound.sql",
]) {
  await db.exec(await readFile(fileURLToPath(new URL(file, import.meta.url)), "utf8"));
}

await db.query(
  `insert into public.profiles(id) values ($1),($2),($3),($4)`,
  [alice, bob, carol, dave],
);
const X = pid(101);
const Y = pid(102);
await db.query(`insert into public.conversations(id, kind, group_e2ee_enabled) values ($1,'group',true),($2,'group',true)`, [X, Y]);
const Z = pid(103); // dave's only conversation, and alice is not in it
await db.query(`insert into public.conversations(id, kind, group_e2ee_enabled) values ($1,'group',true)`, [Z]);
// X: alice + bob · Y: alice + bob + carol · Z: dave alone. Everything below is a consequence of these six rows.
await db.query(
  `insert into public.conversation_participants(conversation_id, user_id) values
     ($1,$4),($1,$5),  ($2,$4),($2,$5),($2,$6),  ($3,$7)`,
  [X, Y, Z, alice, bob, carol, dave],
);

const fp = (who, version) => `sha256:${who.slice(0, 8)}-v${version}`;
async function publish(who, device, version, lifecycle = "active") {
  await db.query(
    `insert into public.mls_devices(user_id, device_id, key_version, ciphersuite, signing_key_fingerprint,
                                    leaf_public_key, binding_signature, lifecycle, activated_at)
     values ($1,$2,$3,$4,$5,$6,$7,$8,case when $8 = 'active' then now() else null end)`,
    [who, device, version, suite, fp(who, version), `pk-${device}-v${version}`, `sig-${device}-v${version}`, lifecycle],
  );
}
await publish(bob, "bbbbbbbb-0000-4000-8000-000000000001", 1);
await publish(carol, "cccccccc-0000-4000-8000-000000000001", 1);
await publish(dave, "dddddddd-0000-4000-8000-000000000001", 1);
await publish(alice, "aaaaaaaa-0000-4000-8000-000000000001", 1);

const as = async (who, sql, params = []) => {
  await db.exec(`reset role`);
  await db.query(`select set_config('request.jwt.claim.sub', $1, false)`, [who]);
  await db.exec(`set role authenticated`);
  try {
    return await db.query(sql, params);
  } finally {
    await db.exec(`reset role`);
  }
};
const directory = async (who, conversation) =>
  (await as(who, `select * from public.get_mls_conversation_devices($1::uuid)`, [conversation])).rows;

const results = [];
const group = async (name, run) => {
  await run();
  results.push(name);
};

// --- 1. is there any per-conversation device state to be inconsistent about? ---------------------
await group("the directory has no conversation dimension", async () => {
  const cols = await db.query(
    `select column_name from information_schema.columns
      where table_schema = 'public' and table_name = 'mls_devices' order by column_name`,
  );
  const names = cols.rows.map((r) => r.column_name);
  assert.equal(names.length, 12, `mls_devices columns changed shape: ${names.join(",")}`);
  for (const n of names) {
    assert.ok(!/conversation|group|channel/.test(n), `a per-conversation device column exists: ${n}`);
  }
  const body = (await db.query(`select prosrc from pg_proc where oid = 'public.get_mls_conversation_devices(uuid)'::regprocedure`)).rows[0].prosrc;
  const stripped = body.replace(/--[^\n]*/g, "");
  assert.equal(
    (stripped.match(/join public\.mls_devices d on d\.user_id = cp\.user_id/g) ?? []).length,
    2,
    "the read joins devices to accounts twice (overflow probe + answer) and never on a conversation",
  );
  assert.equal((stripped.match(/d\.conversation_id/g) ?? []).length, 0, "a device row was scoped to a conversation");
  // Three, not two: the caller-check joins participants too. The number that matters is the split at
  // `return query` — one conversation predicate in the guard, one in the overflow probe, one in the answer.
  const occurrences = (stripped.match(/cp\.conversation_id = p_conversation_id/g) ?? []).length;
  assert.equal(occurrences, 3, "the conversation predicate appears in the membership guard, the probe and the answer");
  const answer = stripped.slice(stripped.indexOf("return query"));
  assert.ok(answer.length > 20, "the body no longer has a `return query` to split at");
  assert.equal((answer.match(/cp\.conversation_id = p_conversation_id/g) ?? []).length, 1,
    "the answer itself must be scoped to one conversation, and to nothing else");
  // The answer reads exactly two relations — membership and the account's devices — and nothing else. A third
  // would be the day a per-conversation device state exists, which is the premise this file is written to catch.
  const relations = [...answer.matchAll(/public\.([a-z_]+)/g)].map((m) => m[1]);
  assert.deepEqual([...new Set(relations)].sort(), ["conversation_participants", "mls_devices"],
    `the answer now reads something else: ${relations.join(",")}`);
});

// --- 2. same peer, two conversations, one instant ------------------------------------------------
await group("two shared conversations answer identically about the same peer", async () => {
  const inX = (await directory(alice, X)).filter((r) => r.user_id === bob);
  const inY = (await directory(alice, Y)).filter((r) => r.user_id === bob);
  assert.ok(inX.length > 0, "the fixture would prove nothing if bob were absent");
  assert.deepEqual(inX, inY, "the same peer's rows differ between conversations at one instant");
});

// --- 3. membership is the filter, and the only one ----------------------------------------------
await group("membership is the only thing that varies the answer", async () => {
  const inX = await directory(alice, X);
  const inY = await directory(alice, Y);
  assert.equal(inY.some((r) => r.user_id === carol), true, "carol shares Y with alice and must appear in Y");
  assert.equal(inX.some((r) => r.user_id === carol), false, "carol is not in X and must not appear there");
  assert.equal(inX.some((r) => r.user_id === dave), false, "a device with no shared conversation leaked into X");
  const peers = (rows) => rows.filter((r) => r.user_id !== alice).map((r) => `${r.user_id}/${r.device_id}/v${r.key_version}`).sort();
  assert.deepEqual(peers(inY), [...peers(inX), `${carol}/cccccccc-0000-4000-8000-000000000001/v1`].sort(),
    "Y's answer is X's answer plus exactly the peer X lacks — nothing else about the conversation changes it");
});

// --- 4. the innocent way for two reads to differ: time ------------------------------------------
await group("a rotation between two reads makes them differ with no per-conversation state involved", async () => {
  const before = await directory(alice, X); // taken first, and *not* refreshed
  // The rotation is a new row at key_version 2 plus the old row retired, which is what `register_mls_device`
  // produces (123900) — written directly here because this fixture has no registration path. Retiring v1 must not
  // rewrite its key material: a ledger entry the reader can still resolve depends on the old row keeping the old
  // fingerprint while its lifecycle moves.
  await db.query(
    `update public.mls_devices set lifecycle = 'replaced', retired_at = now()
      where user_id = $1 and device_id = $2 and key_version = 1`,
    [bob, "bbbbbbbb-0000-4000-8000-000000000001"],
  );
  await publish(bob, "bbbbbbbb-0000-4000-8000-000000000001", 2, "active");
  const nowX = await directory(alice, X);
  const nowY = await directory(alice, Y);
  const bobNow = nowX.filter((r) => r.user_id === bob).map((r) => r.key_version).sort((a, b) => a - b);
  assert.deepEqual(bobNow, [1, 2], "both generations of bob are in the fresh answer, the retired one included");
  assert.deepEqual(nowX.filter((r) => r.user_id === bob), nowY.filter((r) => r.user_id === bob),
    "after the rotation the two conversations still agree: the difference was never between conversations");
  const stale = before.filter((r) => r.user_id === bob).map((r) => r.key_version);
  assert.deepEqual(stale, [1], "the pre-rotation read saw v1 only — that is what a stale snapshot looks like");
});

// --- 5. nothing in the answer says when it was taken ---------------------------------------------
await group("the read carries no consistency token, so a client cannot tell case 4 from an attack", async () => {
  // For `returns table (…)`, proargnames lists the IN argument followed by the OUT columns, so one catalog read
  // settles both the arity and the projection — no row inspection, which would only show what the fixture filled.
  const shape = (await db.query(
    `select p.pronargs::int as args, array_to_string(p.proargnames, ',') as names,
            p.proargmodes::text as modes
       from pg_proc p where p.oid = 'public.get_mls_conversation_devices(uuid)'::regprocedure`,
  )).rows[0];
  assert.equal(shape.args, 1, `the read should take only the conversation id, takes: ${shape.names}`);
  assert.equal(shape.names, "p_conversation_id,user_id,device_id,key_version,ciphersuite,signing_key_fingerprint,lifecycle",
    "the read's shape moved; group 5's claim is about exactly these names");
  assert.ok(!/as_of|epoch|checkpoint|snapshot|token/.test(shape.names),
    "a consistency token exists now — the false-positive argument in this file's header needs re-deriving");
});

// --- 6. the ledger is what distinguishes them ---------------------------------------------------
await group("the recorder turns case 4 into an explainable event", async () => {
  const hist = (await db.query(
    `select change_kind, key_version, signing_key_fingerprint, lifecycle from public.mls_device_key_history
      where user_id = $1 order by id`,
    [bob],
  )).rows;
  const kinds = hist.map((h) => h.change_kind);
  assert.equal(kinds[0], "registered", "history must begin with what the device published first");
  assert.ok(kinds.includes("rotated") || kinds.includes("replaced") || kinds.includes("updated"),
    `the rotation left no trace: ${kinds.join(",")}`);
  assert.ok(hist.some((h) => h.key_version === 1 && h.signing_key_fingerprint === fp(bob, 1)),
    "the retired fingerprint must remain readable after the row moved on");
  const trg = (await db.query(
    `select t.tgname from pg_trigger t join pg_class c on c.oid = t.tgrelid
      where c.relname = 'mls_devices' and not t.tgisinternal order by t.tgname`,
  )).rows.map((r) => r.tgname);
  assert.deepEqual(trg, ["mls_devices_key_history"],
    "measured on the tree that includes 124000 — the value the live read-back confirmed (0 was my earlier error)");
});

// --- 7. the explanation is available to exactly the client that needs it -------------------------
await group("the ledger's audience is the directory's audience", async () => {
  const readable = await as(alice, `select user_id, change_kind from public.mls_device_key_history order by id`);
  const seen = new Set(readable.rows.map((r) => r.user_id));
  assert.ok(seen.has(bob), "alice shares a conversation with bob and must be able to read his history");
  assert.ok(seen.has(carol), "carol shares Y with alice");
  assert.equal(seen.has(dave), false, "dave shares no conversation with alice and must be invisible to her");
  const grants = (await db.query(
    `select grantee, privilege_type from information_schema.role_table_grants
      where table_name = 'mls_device_key_history' order by grantee, privilege_type`,
  )).rows;
  const forRole = (role) => grants.filter((g) => g.grantee === role).map((g) => g.privilege_type);
  assert.deepEqual(forRole("authenticated"), ["SELECT"], `authenticated's grants widened: ${forRole("authenticated")}`);
  assert.deepEqual(forRole("anon"), [], `anon can reach the ledger: ${forRole("anon")}`);
});

// --- 8. what P02-038's ceiling does and does not bound ------------------------------------------
await group("the ceiling bounds a read, not a sweep", async () => {
  const ceiling = (await db.query(
    `select pronargs::int as args, prosrc from pg_proc
      where oid = 'public.mls_directory_row_limit()'::regprocedure`,
  )).rows[0];
  assert.equal(ceiling.args, 0, "the ceiling is per-conversation or per-account; it is supposed to be a constant");
  assert.equal(ceiling.prosrc.replace(/\s+/g, " ").trim(), "select 10000");
  const x = await directory(alice, X);
  const y = await directory(alice, Y);
  assert.ok(x.length > 0 && y.length > 0, "empty fixture proves nothing about fan-out");
  for (const [name, rows] of [["X", x], ["Y", y]]) {
    assert.ok(rows.length <= 10000, `${name} answered over the ceiling`);
  }
  // What the bound does *not* cap is measurable as an absence: no server-side function aggregates directory reads
  // across conversations, so a sweep's total size is the caller's own arithmetic and no refusal can fire on it.
  const sweep = (await db.query(
    `select p.proname from pg_proc p join pg_namespace n on n.oid = p.pronamespace
      where n.nspname = 'public' and p.proname in ('get_mls_account_devices','get_mls_directory_for_peers')`,
  )).rows.map((r) => r.proname);
  assert.deepEqual(sweep, [], `a cross-conversation directory read exists now: ${sweep}`);
  const batched = (await db.query(
    `select p.proname from pg_proc p join pg_namespace n on n.oid = p.pronamespace
      where n.nspname = 'public' and p.proname = 'get_mls_conversation_devices' and p.pronargs > 1`,
  )).rows;
  assert.deepEqual(batched, [], "the read takes more than one argument now — re-derive the fan-out note");
});

await db.exec("reset role");
console.log(`directory scoping: ${results.length} groups of assertions passed`);
const bobHistory = (await db.query(
  `select count(*)::int as rows, min(id)::int as first_id, max(id)::int as last_id
     from public.mls_device_key_history where user_id = $1`, [bob])).rows[0];
console.log(`  measured: bob's ledger holds ${bobHistory.rows} entries between id ${bobHistory.first_id} and ${bobHistory.last_id}`
  + ` — every transition is in the order it happened, which is what a §4.8 warning would have to consult`);

// PGlite's runtime leaves the WASM instance alive after the last query, and a process that exits around it returns a
// non-zero status with no error — the assertions can all pass while `npm test` reports failure. Closing makes the
// exit code mean what the printed summary already claimed.
await db.close();
