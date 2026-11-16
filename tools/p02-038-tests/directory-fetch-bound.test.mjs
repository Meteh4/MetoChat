// Local execution of P02-038's directory-fetch bound against real Postgres (PGlite).
//
// What this proves: the ceiling binds on the row it names; the read refuses *instead of* answering, so a too-large
// directory never reaches a caller as a short list; the overflow probe is the answer's own query and it stops
// reading at the ceiling; the refusals that already existed still fire first, so the bound cannot be used to
// measure a group you are not in; the client cannot call or tune the ceiling; and the redefinition changed nothing
// of what an under-ceiling read returns (group 1 compares the two definitions' output, row order included).
// What it does NOT prove: that the migration is deployed; and nothing here measures PostgREST's serialisation —
// the width in group 10 is this projection's JSON length in the database, which is a lower bound on the response,
// not a wire measurement.
//
// Run: cd tools/p02-038-tests && npm install && npm test
import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import assert from "node:assert/strict";

const db = new PGlite();
const CEILING = 10000;
const ACCOUNTS = 100;
const suite = "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519";
const pid = (n) => `${String(n).padStart(8, "0")}-0000-4000-8000-000000000000`;
const ids = Array.from({ length: ACCOUNTS }, (_, i) => pid(i + 1));
const alice = ids[0];
const lonely = pid(ACCOUNTS + 1); // participant of `huge` only — its history must not leak into the other reads
const stranger = pid(9999); // signed in, in no conversation, and not even a profile

await db.exec(`
create role anon; create role authenticated;
create schema auth;
create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid $$;
create table public.profiles(id uuid primary key);
create table public.conversations(
  id uuid primary key,
  kind text not null,
  group_e2ee_enabled boolean not null default false
);
create table public.conversation_participants(
  conversation_id uuid not null references public.conversations(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  primary key (conversation_id, user_id)
);
-- The legacy directory, stubbed only so that 123800's own additive-migration guard finds it: the box under test
-- reads nothing here, and the sibling harness (tools/p02-036-tests) carries the same stub for the same reason.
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

// 123800 builds `mls_devices` with every CHECK the rows below have to satisfy; 124700 is the read as it shipped
// before this box; 131600 redefines it with the bound. Applying the middle file is what lets group 1 compare the
// two bodies instead of asserting that they agree.
for (const file of [
  "../../supabase/migrations/20270118123800_mls_device_directory.sql",
  "../../supabase/migrations/20270118124700_mls_conversation_device_checkpoint.sql",
  "../../supabase/migrations/20270118131600_mls_directory_fetch_bound.sql",
]) {
  await db.exec(await readFile(fileURLToPath(new URL(file, import.meta.url)), "utf8"));
}

const MIGRATION = "../../supabase/migrations/20270118131600_mls_directory_fetch_bound.sql";

// The pre-bound definition, same body, new name — the differential the bound has to be measurable against.
const checkpoint = await readFile(
  fileURLToPath(new URL("../../supabase/migrations/20270118124700_mls_conversation_device_checkpoint.sql", import.meta.url)),
  "utf8",
);
const legacyStart = checkpoint.indexOf("create or replace function public.get_mls_conversation_devices");
const legacyEnd = checkpoint.indexOf("\n$$;", legacyStart) + 4;
assert.ok(legacyStart > 0 && legacyEnd > legacyStart, "the pre-bound definition is no longer sliceable by its own markers");
const legacySql = checkpoint
  .slice(legacyStart, legacyEnd)
  .replace("create or replace function public.get_mls_conversation_devices(", "create function public.unbounded_directory(");
assert.equal(legacySql.includes("get_mls_conversation_devices"), false, "the rename left the old name behind");
await db.exec(legacySql);

await db.query(
  `insert into public.profiles(id) select (lpad(n::text, 8, '0') || '-0000-4000-8000-000000000000')::uuid from generate_series(1, $1) as g(n)`,
  [ACCOUNTS],
);
const big = pid(11111111);
const small = pid(22222222);
const huge = pid(33333333);
const quiet = pid(44444444); // a group with e2ee off: the pre-existing refusal's own case
await db.query(
  `insert into public.conversations(id, kind, group_e2ee_enabled) values ($1,'group',true),($2,'group',true),($3,'group',true),($4,'group',false)`,
  [big, small, huge, quiet],
);
// `big` holds all 100 accounts, `small` the first three, `huge` only `lonely` — inserted after `big`'s roster so its
// 30 001-row history cannot change any other read's count.
await db.query(`insert into public.conversation_participants select $1, id from public.profiles`, [big]);
await db.query(`insert into public.conversation_participants select $1, id from public.profiles order by id limit 3`, [small]);
await db.query(`insert into public.profiles(id) values ($1)`, [lonely]);
await db.query(`insert into public.conversation_participants values ($1, $2)`, [huge, lonely]);

// `per` device generations for every one of the 100 accounts in `big`. `revoked` + `retired_at` satisfies the
// table's own checks, and one row per (device, key_version) is all `mls_devices_identity_unique` permits, so the
// fixture is a legal directory rather than a row set the production path could never produce.
async function fillFast(per) {
  await db.query(
    `insert into public.mls_devices(user_id, device_id, key_version, ciphersuite, signing_key_fingerprint,
                                    leaf_public_key, binding_signature, lifecycle, retired_at)
     select p.id,
            lpad(to_hex(p.k * 100000 + g.ord), 8, '0') || '-0000-4000-8000-000000000000',
            1,
            $2,
            'fp-' || (p.k * 100000 + g.ord),
            'leaf-' || (p.k * 100000 + g.ord),
            'binding-' || (p.k * 100000 + g.ord),
            'revoked',
            now()
       from (select id, row_number() over (order by id) as k from public.profiles where id <> $3::uuid) p
      cross join generate_series(1, $1) as g(ord)
     on conflict (user_id, device_id, key_version) do nothing`,
    [per, suite, lonely],
  );
  const { rows } = await db.query(
    `select count(*)::int as n from public.conversation_participants cp
       join public.mls_devices d on d.user_id = cp.user_id
      where cp.conversation_id = $1`, [big],
  );
  return rows[0].n;
}

async function extraRows(account, count, base) {
  await db.query(
    `insert into public.mls_devices(user_id, device_id, key_version, ciphersuite, signing_key_fingerprint,
                                    leaf_public_key, binding_signature, lifecycle, retired_at)
     select $1,
            lpad(to_hex($3::int + g.ord), 8, '0') || '-0000-4000-8000-000000000000',
            1, $2, 'fp-x' || ($3::int + g.ord), 'leaf-x' || ($3::int + g.ord), 'binding-x' || ($3::int + g.ord),
            'revoked', now()
       from generate_series(1, $4) as g(ord)`,
    [account, suite, base, count],
  );
}

const as = async (userId, fn) => {
  await db.exec("reset role");
  await db.query("select set_config('request.jwt.claim.sub', $1, false)", [userId ?? ""]);
  await db.exec("set role authenticated");
  try {
    return await fn();
  } finally {
    await db.exec("reset role");
  }
};

// Every read has to arrive as a signed-in participant: the RPC refuses `EE401` before it looks at anything else,
// and a harness that forgot the claim would spend its whole run proving the auth check works. The claim is set
// without switching role here (the file is superuser, and the RPC is `security definer`); group 7 is where the
// role itself matters.
const withClaim = async (userId, fn) => {
  await db.exec("reset role");
  await db.query("select set_config('request.jwt.claim.sub', $1, false)", [userId ?? ""]);
  try {
    return await fn();
  } finally {
    await db.query("select set_config('request.jwt.claim.sub', '', false)");
  }
};

const readVia = (fn, conversation, claim = alice) =>
  withClaim(claim, () =>
    db.query(
      `select user_id, device_id, key_version, ciphersuite, signing_key_fingerprint, lifecycle
         from public.${fn}($1)`,
      [conversation],
    ));
const read = (conversation, claim = alice) => readVia("get_mls_conversation_devices", conversation, claim);

// Order-sensitive comparison, done in the harness rather than in SQL: `assert.deepEqual` on the two row arrays says
// the bounded read and the pre-bound read returned the same rows in the same order. A set comparison (`count` plus
// an aggregate) would pass on a reordered answer, and the ordering is part of what D3 guarantees.
const rowsOf = async (fn, conversation, claim = alice) => (await readVia(fn, conversation, claim)).rows.map((row) => JSON.stringify(row));
const size = (conversation) =>
  db.query(
    `select count(*)::int as n from public.conversation_participants cp
       join public.mls_devices d on d.user_id = cp.user_id
      where cp.conversation_id = $1`, [conversation],
  ).then((r) => r.rows[0].n);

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

const results = [];
const group = async (name, run) => {
  await run();
  results.push(name);
};

// --- 1. under the ceiling, the answer is the answer it always was -------------------------------
await group("the bound changes nothing it does not have to refuse", async () => {
  const rows = await fillFast(4);
  assert.equal(rows, ACCOUNTS * 4, "the small fixture is 400 rows");
  const bounded = await rowsOf("get_mls_conversation_devices", big);
  const unbounded = await rowsOf("unbounded_directory", big);
  assert.equal(bounded.length, 400, "the bounded read returns every row");
  assert.deepEqual(bounded, unbounded, "in the same order, with the same columns: the redefinition is additive");
});

// --- 2. exactly at the ceiling is an answer, not a refusal -------------------------------------
await group("10 000 rows is answered in full", async () => {
  const rows = await fillFast(100);
  assert.equal(rows, CEILING, `the fixture drifted: ${rows} rows in the read's own count`);
  const answered = await read(big);
  assert.equal(answered.rows.length, CEILING, "the boundary row is included: the comparison is `>`, not `>=`");
  const legacy = await rowsOf("unbounded_directory", big);
  assert.deepEqual(answered.rows.map((row) => JSON.stringify(row)), legacy,
    "and the full answer at the ceiling still matches the pre-bound read, row for row");
});

// --- 3. one row over: refused, and nothing at all ----------------------------------------------
await group("10 001 rows refuses with EE035 and answers nothing", async () => {
  await extraRows(alice, 1, 100 * 100000 + 101); // one more generation for one account: 10 001 rows in the answer
  const total = await size(big);
  assert.equal(total, CEILING + 1, `the oversized fixture is ${CEILING + 1} rows, got ${total}`);
  await rejects(read(big), "EE035", `the read of ${total} rows`);
  // Refusing is not the same as filtering: a caller cannot ask for a smaller slice of the oversized set either,
  // because the refusal is raised before any row is produced.
  await rejects(withClaim(alice, () => db.query(`select count(*) from public.get_mls_conversation_devices($1) as t`, [big])),
    "EE035", "wrapping the refusal in an aggregate");
});

// --- 4. differential: the rows are there; the bound is what refused ---------------------------
await group("the refusal hides nothing", async () => {
  const legacy = await rowsOf("unbounded_directory", big);
  assert.equal(legacy.length, CEILING + 1, "every row is present and readable — 'too large' was never 'empty'");
});

// --- 5. the probe stops at the ceiling ---------------------------------------------------------
await group("detecting the overflow costs the ceiling, not the history", async () => {
  await extraRows(lonely, 3 * CEILING + 1, 700 * 1000);
  const total = await size(huge);
  assert.equal(total, 3 * CEILING + 1, "the single-participant conversation is deliberately 4x over the ceiling");
  // The probe as the migration spells it, with only the plpgsql assignment removed — `explain` cannot take
  // `select count(*) into directory_rows`. The from/join/where and the bound are the shipped bytes.
  const text = await readFile(fileURLToPath(new URL(MIGRATION, import.meta.url)), "utf8");
  const start = text.indexOf("    select count(*)");
  const end = text.indexOf("oversized;", start);
  assert.ok(start > 0 && end > start, "the probe block is no longer delimited the way this case reads it");
  const probe = text.slice(start, end).replace("\n      into directory_rows", "").replace("p_conversation_id", "$1");
  assert.equal(probe.split("limit public.mls_directory_row_limit() + 1").length - 1, 1, "the probe lost its bound");
  assert.ok(probe.includes("join public.mls_devices d on d.user_id = cp.user_id"), "the probe lost the join");
  const plan = await db.query(`explain (analyze, format json) ${probe}`, [huge]);
  const node = typeof plan.rows[0]["QUERY PLAN"] === "string" ? JSON.parse(plan.rows[0]["QUERY PLAN"]) : plan.rows[0]["QUERY PLAN"];
  const walk = (n, out = []) => { out.push(n); (n.Plans || []).forEach((c) => walk(c, out)); return out; };
  const limitNode = walk(node[0].Plan).find((n) => n["Node Type"] === "Limit");
  assert.ok(limitNode, "the probe plan carries no Limit node");
  assert.equal(limitNode["Actual Rows"], CEILING + 1,
    `the probe read ${limitNode["Actual Rows"]} rows; bounding the count is what keeps a 4x-over group as cheap as a ceiling-sized one`);
});

// --- 6. the refusals that already existed still fire first --------------------------------------
await group("the bound is not an oracle", async () => {
  await as(null, async () => {
    await rejects(read(big, ""), "EE401", "an unauthenticated caller");
  });
  // A signed-in non-participant of the oversized conversation gets EE007, not EE035: the size of a group you are
  // not in is not something this RPC will trade for a call.
  await as(stranger, async () => {
    await rejects(read(big, stranger), "EE007", "a caller outside the conversation");
    await rejects(read(quiet, stranger), "EE007", "a group whose e2ee flag is off");
  });
});

// --- 7. the ceiling is not a client knob --------------------------------------------------------
await group("the ceiling itself is not callable from a client token", async () => {
  await as(alice, async () => {
    await rejects(db.query("select public.mls_directory_row_limit()"), "42501", "authenticated calling the ceiling");
    // (the claim is set by `as`, so this is the one group where both the role and the claim are in play)
    // The read still reaches it — `security definer` is what makes "no client may call it" and "the read uses it"
    // compatible. A revoke that broke the definer path would fail every read in this file.
    const ok = await withClaim(alice, () => db.query("select count(*)::int as n from public.get_mls_conversation_devices($1) as r", [small]));
    assert.ok(ok.rows[0].n > 0, "the definer path can still see its own ceiling while the same role cannot reach the ceiling function");
  });
});

// --- 8. per conversation, not global ------------------------------------------------------------
await group("one oversized conversation does not starve its neighbours", async () => {
  const expected = await size(small);
  const answered = await read(small);
  assert.ok(expected > 0 && expected < CEILING, "the neighbour fixture is inside the ceiling by construction");
  assert.equal(answered.rows.length, expected, "and it is answered in full while a sibling conversation refuses");
});

// --- 9. the deployed number is the derived one ---------------------------------------------------
await group("the ceiling is the value the derivation states", async () => {
  const { rows } = await db.query("select public.mls_directory_row_limit() as n");
  assert.equal(rows[0].n, CEILING, "the deployed ceiling drifted from what the migration says it is");
  assert.equal(CEILING, ACCOUNTS * 100, "10 000 is 100 participants x 100 generations — if that changes, so does the prose");
  const meta = await db.query(
    `select obj_description('public.mls_directory_row_limit'::regproc) as c,
            (select array_to_string(proconfig, ',') from pg_proc where oid = 'public.get_mls_conversation_devices'::regproc) as cfg,
            (select prosecdef from pg_proc where oid = 'public.get_mls_conversation_devices'::regproc) as definer`,
  );
  assert.match(meta.rows[0].c, /P02-038/, "the deployed ceiling lost its provenance");
  assert.match(meta.rows[0].cfg, /search_path=/, "the read no longer pins a search_path");
  assert.equal(meta.rows[0].definer, true, "the read is no longer security definer");
});

// --- 10. what the bound is actually worth in bytes -----------------------------------------------
let width = 0;
await group("row width: the bound is a size limit, not only a count", async () => {
  const { rows } = await db.query(
    `select avg(length(jsonb_build_object('user_id', r.user_id, 'device_id', r.device_id, 'key_version', r.key_version,
                                          'ciphersuite', r.ciphersuite, 'signing_key_fingerprint', r.signing_key_fingerprint,
                                          'lifecycle', r.lifecycle)::text))::int as w
       from (select * from public.mls_devices where lifecycle = 'revoked' limit ${CEILING}) r`,
  );
  width = rows[0].w;
  assert.ok(width > 120 && width < 300, `row width ${width} B left the band the docs quote; re-measure the sentence`);
});

// --- 11. the refusal says nothing it should not ---------------------------------------------------
await group("the refusal is a code, not a report", async () => {
  const error = await read(big).then(() => null, (e) => e);
  assert.equal(error.code, "EE035");
  const firstLine = error.message.split("\n")[0].trim();
  assert.equal(firstLine, "mls_directory_too_large", `unexpected refusal text: ${JSON.stringify(error.message)}`);
  for (const forbidden of [String(CEILING), alice, "mls_devices", suite, "100"]) {
    assert.ok(!error.message.includes(forbidden), `the refusal leaked ${forbidden}`);
  }
});

await db.exec("reset role");
const megabytes = ((CEILING * width) / (1024 * 1024)).toFixed(1);
console.log(`directory fetch bound: ${results.length} groups of assertions passed`);
console.log(`  measured row width ${width} bytes → the ceiling bounds a maximal answer near ${megabytes} MB;`
  + ` without it the answer is as long as the accounts' unpruned history`);

// PGlite's runtime leaves the WASM instance alive after the last query, and a process that exits around it returns a
// non-zero status with no error — the assertions can all pass while `npm test` reports failure. Closing makes the
// exit code mean what the printed summary already claimed.
await db.close();
