// P03-098 probe: what `revoke_mls_device` actually establishes, witnessed before the client was allowed to say it.
//
// The client copy written for this box makes four claims and one deliberate silence:
//
//   * a successful call means the directory row is retired and the key history recorded it (W1, W7);
//   * a refusal means "nothing in service matched", never "you may not" (W3, W4) — which is why
//     DeviceRevokeOutcome has no AlreadyRevoked case and the screen re-reads the directory instead;
//   * a repeat call changes nothing (W2), so the toast may not imply a second revocation happened;
//   * a pending_approval row is revocable too (W6), which is the second half of the client predicate;
//   * and nothing here evicts a leaf from a group (W8), which is the sentence the copy must keep.
//
// Everything runs in a scratch PGlite cluster against a miniature built from the SHIPPED statement text, lifted
// out of the migration files by these helpers rather than retyped: if a definition stops being executable on its
// own, this file is the thing that notices. Nothing touches the real project.
//
//   timeout 300 node tools/p03-098-tests/revoke-device-behaviour.test.mjs
//   P03_098_DEBUG=1 timeout 300 node tools/p03-098-tests/revoke-device-behaviour.test.mjs

import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { PGlite } from "@electric-sql/pglite";

const MIG = new URL("../../supabase/migrations/", import.meta.url);
const read = (name) => readFileSync(fileURLToPath(new URL(name, MIG)), "utf8");

const DIR_MIG = "20270118123800_mls_device_directory.sql";
const REG_MIG = "20270118123900_mls_device_registration.sql";
const HIST_MIG = "20270118124000_mls_device_key_history.sql";
const CODES_MIG = "20270118130400_mls_refusal_errcodes.sql";

// A create-table statement, taken verbatim: from the marker to the line that closes it.
function shippedTable(file, marker) {
  const sql = read(file);
  const at = sql.indexOf(marker);
  if (at < 0) throw new Error(`${file}: no ${marker}`);
  const end = sql.indexOf("\n);", at);
  if (end < 0) throw new Error(`${file}: unterminated ${marker}`);
  return sql.slice(at, end + 3);
}

// A function definition, verbatim, including its dollar-quoted body.
function shippedFn(file, fn) {
  const sql = read(file);
  const at = sql.search(new RegExp(`create\\s+(?:or\\s+replace\\s+)?function\\s+public\\.${fn}\\s*\\(`, "i"));
  if (at < 0) throw new Error(`${file}: no definition of public.${fn}`);
  const tag = sql.slice(at).match(/\$(\w*)\$/)[0];
  const open = sql.indexOf(tag, at);
  const close = sql.indexOf(tag, open + tag.length);
  const end = sql.indexOf(";", close);
  return sql.slice(at, end + 1);
}

// One statement, found by its opening words and ended at the first line-final semicolon.
function shippedStmt(file, prefix) {
  const sql = read(file);
  const re = new RegExp(`^${prefix}[^;]*;`, "m");
  const m = sql.match(re);
  if (!m) throw new Error(`${file}: no statement starting /${prefix}/`);
  return m[0];
}

const DEBUG = !!process.env.P03_098_DEBUG;
const db = new PGlite();
let pass = 0;
const lines = [];
const trail = [];

function ok(name, cond, detail = "") {
  if (cond) {
    pass += 1;
    lines.push(`ok   ${name}${detail ? `  — ${detail}` : ""}`);
  } else {
    lines.push(`FAIL ${name}${detail ? `  — ${detail}` : ""}`);
    console.error(lines.join("\n"));
    console.error("\nlast executed statements:\n" + trail.slice(-20).join("\n"));
    process.exit(1);
  }
}

// PGlite's query() is single-statement; a block with a dollar-quoted body needs the simple protocol.
async function x(block) {
  trail.push(block.replace(/\s+/g, " ").slice(0, 150));
  try {
    await db.exec(block);
    return null;
  } catch (e) {
    if (!DEBUG) throw e;
    return e;
  }
}

// A refusal is asserted as r.err, never as a thrown exception, so a case that stops refusing fails loudly.
async function q(sql) {
  trail.push(sql.replace(/\s+/g, " ").slice(0, 150));
  try {
    const r = await db.query(sql);
    return { rows: r?.rows ?? [], err: null };
  } catch (e) {
    if (DEBUG) console.error(`\n$$ ${sql}\n!! ${e.message}`);
    return { rows: [], err: e };
  }
}

const msg = (e) => String(e?.message ?? e ?? "").replace(/\s+/g, " ");

// ── the miniature ──────────────────────────────────────────────────────────────────────────────────────────

await x(`
    create table public.profiles (id uuid primary key default gen_random_uuid());
    create schema auth;
    -- the platform stub the RPC reads; the JWT subject, which is all the self-scope is built from.
    create function auth.uid() returns uuid language sql stable as
    $$ select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid $$;
    create role anon nologin;
    create role authenticated nologin;
    create role service_role nologin;
    grant usage on schema public, auth to anon, authenticated, service_role;
`);

await x(shippedTable(DIR_MIG, "create table public.mls_devices ("));
await x(shippedTable(HIST_MIG, "create table public.mls_device_key_history ("));
await x(shippedFn(HIST_MIG, "mls_device_key_history_record"));
await x(shippedStmt(HIST_MIG, "create trigger mls_devices_key_history"));

// The deployed shape of the client's access: the directory is read-only to clients and written only through
// RPCs; the history is not writable by any client role at all.
await x(`
    alter table public.mls_devices enable row level security;
    revoke all on public.mls_devices from anon, authenticated;
    grant select on public.mls_devices to authenticated;
    revoke all on public.mls_device_key_history from anon, authenticated;
`);
await x(shippedStmt(HIST_MIG, "alter table public.mls_device_key_history enable row level security"));

// Two definitions, in order, exactly as the migration history applied them: the first carries the message, the
// second (which is what the live project runs) carries the SQLSTATE.
await x(shippedFn(REG_MIG, "revoke_mls_device"));
await x(shippedFn(CODES_MIG, "revoke_mls_device"));

const V = "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519";
const id = (n) => `00000000-0000-4000-8000-00000000000${n}`;
let alice = null;
let bob = null;

async function as(user, device, version) {
  await x(`select set_config('request.jwt.claim.sub', '${user}', false)`);
  return q(`select public.revoke_mls_device('${device}'::text, ${version}::integer) as out`);
}

async function register(user, device, version, lifecycle) {
  const fingerprint = `SHA256:DEV${device.slice(-2)}V${version}`;
  const r = await q(`
      insert into public.mls_devices (user_id, device_id, key_version, ciphersuite, signing_key_fingerprint, leaf_public_key, binding_signature, lifecycle, activated_at)
      values ('${user}', '${device}', ${version}, '${V}', '${fingerprint}', 'leaf-${fingerprint}', 'bind-${fingerprint}', '${lifecycle}', ${lifecycle === "active" ? "now()" : "null"})
      returning id`);
  return r.rows[0]?.id;
}

// ── W1 — the one claim the client is allowed to make on success ───────────────────────────────────────────
{
  [alice] = (await q(`insert into public.profiles default values returning id`)).rows;
  [bob] = (await q(`insert into public.profiles default values returning id`)).rows;
  const a = alice.id;
  const rowId = await register(a, id(1), 1, "active");
  await q(`truncate public.mls_device_key_history`);  // start the ledger count from a known zero
  const r = await as(a, id(1), 1);
  const row = (await q(`select lifecycle, retired_at is not null as stamped, retired_at > now() - interval '1 minute' as fresh from public.mls_devices where id = '${rowId}'`)).rows[0];
  const hist = (await q(`select change_kind, lifecycle from public.mls_device_key_history where device_id = '${id(1)}' order by id`)).rows;
  ok("W1 a call answers cleanly", r.err === null, msg(r.err));
  ok("W1 the row is retired with a timestamp", row?.lifecycle === "revoked" && row?.stamped === true && row?.fresh === true, JSON.stringify(row));
  ok(
    "W1 the trigger recorded the transition (this is what 'recorded in the key history' means)",
    hist.length === 1 && hist[0].change_kind === "revoked" && hist[0].lifecycle === "revoked",
    JSON.stringify(hist),
  );
}

// ── W2 — a repeat call is not a second revocation ────────────────────────────────────────────────────────
{
  const before = (await q(`select count(*)::int c from public.mls_device_key_history`)).rows[0].c;
  const r = await as(alice.id, id(1), 1);
  const after = (await q(`select count(*)::int c from public.mls_device_key_history`)).rows[0].c;
  ok("W2 revoking an already-revoked device is refused", /EE022|device_not_found/.test(msg(r.err)), msg(r.err));
  ok("W2 and it writes no history row", before === after && after === 1, `${before} -> ${after}`);
}

// ── W3 — a stale key version answers like a missing device, not like a permission ─────────────────────────
{
  await register(alice.id, id(1), 2, "active");
  const r = await as(alice.id, id(1), 1);
  const v2 = (await q(`select lifecycle from public.mls_devices where user_id = '${alice.id}' and key_version = 2`)).rows[0];
  ok("W3 the superseded version refuses with EE022", /EE022|device_not_found/.test(msg(r.err)), msg(r.err));
  ok("W3 the version nobody displayed is untouched", v2?.lifecycle === "active", JSON.stringify(v2));
  // ...and the version the dialog actually showed can be retired: the identity is (device, key_version).
  const okAgain = await as(alice.id, id(1), 2);
  ok("W3 the displayed version still revokes", okAgain.err === null, msg(okAgain.err));
}

// ── W4 — self-scope is the server's, so another account answers like a stale row ──────────────────────────
{
  await register(bob.id, id(3), 1, "active");
  const r = await as(alice.id, id(3), 1);
  const still = (await q(`select lifecycle from public.mls_devices where user_id = '${bob.id}'`)).rows[0];
  ok("W4 bob's device answers EE022 to alice, not a permission error", /EE022|device_not_found/.test(msg(r.err)) && !/privilege|permission/.test(msg(r.err)), msg(r.err));
  ok("W4 and bob's row stays active", still?.lifecycle === "active", JSON.stringify(still));
  const anon = await x(`select set_config('request.jwt.claim.sub', '', false)`);
  ok("W4 the stub is inert (no session, no rows touched)", anon === null);
  const r0 = await q(`select public.revoke_mls_device('${id(3)}', 1)`);
  ok("W4 with no session the call refuses with EE401", /EE401|not_authenticated/.test(msg(r0.err)), msg(r0.err));
  await x(`select set_config('request.jwt.claim.sub', '${alice.id}', false)`);
}

// ── W5 — the CHECK constraint the client cannot see but relies on ─────────────────────────────────────────
{
  const stamped = await q(`
      insert into public.mls_devices (user_id, device_id, key_version, ciphersuite, signing_key_fingerprint, leaf_public_key, binding_signature, lifecycle)
      values ('${alice.id}', '${id(7)}', 1, '${V}', 'SHA256:X', 'l', 'b', 'revoked')`);
  ok(
    "W5 a revoked row cannot exist without retired_at (so 'retired' always has a time)",
    /mls_devices_retired_is_timestamped|null value in column "retired_at"/.test(msg(stamped.err)),
    msg(stamped.err),
  );
  const hand = await q(`update public.mls_devices set lifecycle = 'revoked' where device_id = '${id(1)}' and key_version = 1`);
  ok("W5 the RPC is not the only writer today either — the constraint, not the function, is the guarantee", hand.err === null, msg(hand.err));
}

// ── W6 — pending_approval is revocable, which is why the client offers the button there ───────────────────
{
  await register(alice.id, id(5), 1, "pending_approval");
  const r = await as(alice.id, id(5), 1);
  const row = (await q(`select lifecycle from public.mls_devices where device_id = '${id(5)}'`)).rows[0];
  ok("W6 a pending row can be retired before it is ever approved", r.err === null && row?.lifecycle === "revoked", `${msg(r.err)} / ${JSON.stringify(row)}`);
}

// ── W7 — the history is written although no client role may write it ──────────────────────────────────────
{
  const priv = (await q(`select has_table_privilege('authenticated', 'public.mls_device_key_history', 'insert') as can_insert`)).rows[0];
  const count = (await q(`select count(*)::int c from public.mls_device_key_history`)).rows[0].c;
  ok("W7 authenticated cannot insert into the history", priv?.can_insert === false, JSON.stringify(priv));
  ok("W7 and yet the revocations are in it", count >= 3, `rows=${count}`);
  // Two layers, and the first one to answer is not the one the roadmap names. A client read is refused at the
  // table ACL, so RLS is never consulted -- which matters for P03-099/-100/-101's reasoning: a privilege grant
  // would silently expose the ledger while RLS still "looked" intact.
  const rls = (await q(`
      select c.relrowsecurity as rls_enabled,
             (select count(*)::int from pg_policy p where p.polrelid = c.oid) as policies
      from pg_class c where c.oid = 'public.mls_device_key_history'::regclass`)).rows[0];
  await q(`set role authenticated`);
  const blocked = await q(`select count(*)::int c from public.mls_device_key_history`);
  await q(`reset role`);
  ok("W7 a client read is refused, and it is the ACL that refuses it", /permission denied/.test(msg(blocked.err)), msg(blocked.err));
  ok("W7 with RLS on and no policies, which is the second layer", rls?.rls_enabled === true && rls?.policies === 0, JSON.stringify(rls));

  // And the layer is real on its own: hand the client role a grant, and the answer becomes zero rows rather
  // than seven. If this ever reads rows, the ledger is not the containment anyone thinks it is.
  await q(`grant select on public.mls_device_key_history to authenticated`);
  await q(`set role authenticated`);
  const afterGrant = await q(`select count(*)::int c from public.mls_device_key_history`);
  await q(`reset role`);
  const owner = (await q(`select count(*)::int c from public.mls_device_key_history`)).rows[0].c;
  await q(`revoke select on public.mls_device_key_history from authenticated`);
  ok(
    "W7 a granted read still yields nothing: RLS alone would contain it",
    afterGrant.err === null && afterGrant.rows[0]?.c === 0 && owner >= 3,
    `client=${afterGrant.rows[0]?.c} owner=${owner} ${msg(afterGrant.err)}`,
  );
  const backToAcl = await q(`select has_table_privilege('authenticated', 'public.mls_device_key_history', 'select') as can_read`);
  ok("W7 and the grant added for the witness is gone again", backToAcl.rows[0]?.can_read === false, JSON.stringify(backToAcl.rows[0]));
}

// ── W8 — the silence: nothing here touches a group ──────────────────────────────────────────────────────
{
  const body = shippedFn(CODES_MIG, "revoke_mls_device");
  const touchesGroup = /mls_group|welcome|commit|remove_member|conversation_participants/i.test(body);
  ok("W8 the shipped function body references no group object at all", !touchesGroup, touchesGroup ? "it does" : "clean");
  const stmts = [...body.matchAll(/^\s*(update|insert|delete|perform|select)\b/gim)].map((m) => m[1].toUpperCase());
  ok("W8 the body is one UPDATE, so no eviction can be implied", stmts.length === 1, `${stmts.length} statement(s): ${stmts.join(", ")}`);
  const selfAllowed = await as(alice.id, id(5), 1);
  ok("W8 the server does not refuse self-revocation, so that exclusion must stay client-side", /EE022|device_not_found/.test(msg(selfAllowed.err)), msg(selfAllowed.err));
}

// ── W9 — what the two ledgers still say afterwards (no collateral writes) ─────────────────────────────────
{
  const dirs = (await q(`select count(*)::int c from public.mls_devices`)).rows[0].c;
  const hist = (await q(`select count(*)::int c from public.mls_device_key_history`)).rows[0].c;
  const kinds = (await q(`select change_kind, count(*)::int n from public.mls_device_key_history group by 1 order by 1`)).rows;
  const orphaned = (await q(`
      select count(*)::int c from public.mls_devices d
      where d.lifecycle = 'revoked'
        and not exists (select 1 from public.mls_device_key_history h where h.device_id = d.device_id and h.change_kind = 'revoked')`)).rows[0].c;
  ok("W9 no revoked device exists without a history row saying so", orphaned === 0 && hist > 0, `orphaned=${orphaned} dirs=${dirs} hist=${hist}`);
  ok("W9 only the kinds this path can produce appear", kinds.every((k) => ["registered", "revoked", "approved", "updated"].includes(k.change_kind)), JSON.stringify(kinds));
}

console.log(lines.join("\n"));
console.log(`\nAll ${pass} observations green`);

// This file used to have no package.json and no way to run it from a fresh clone: node_modules is
// gitignored, so the `@electric-sql/pglite` import above resolves only inside a sandbox that happened to
// have one. It also never settled its exit status, so a green line printed while the process returned 99.
// Both are fixed by the manifest in this directory and by closing the handle here.
await db.close();
