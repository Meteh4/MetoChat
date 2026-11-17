/**
 * P03-097: the projection/ledger pairing trigger, executed end-to-end on the shipped migration text.
 *
 * Why this exists when the guard (`tools/verify-mls-write-budget.py` Q7) already parses the migration: parsing
 * cannot show that a `security definer` trigger reads a table RLS has closed, and it cannot show that the admit
 * branch fires. The live development project could witness the *refusal* and the `mls_transport` short-circuit
 * (its `public.messages` accepts no test writes), but `mls_messages` holds **0 rows** there, so "a ledger row
 * exists, therefore project" — the branch that lets every legitimate send through — had no witness at all.
 * This file supplies one, in a real Postgres, from `supabase/migrations/20270118130900…sql` verbatim.
 *
 * The fixture is deliberately the same shape as tools/p03-042-tests: two roles, an `auth.uid()` stub, and only
 * the columns the trigger reads. `public.mls_messages` is created **RLS-enabled with zero policies and no
 * grants for `authenticated`**, exactly as production has it, because that is what makes `security definer`
 * load-bearing rather than stylistic: case A below shows a direct read of that table fails for the client role
 * while the definer trigger still reads it.
 *
 * Run: node tools/p03-097-tests/projection-ledger-pairing.test.mjs   (needs @electric-sql/pglite; `npm install`)
 */
import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import assert from "node:assert/strict";

const root = fileURLToPath(new URL("../..", import.meta.url));
const MIGRATION = "20270118130900_mls_projection_ledger_requirement.sql";

const conversation = "33333333-3333-4333-8333-333333333333";
const alice = "11111111-1111-4111-8111-111111111111";
const bob = "22222222-2222-4222-8222-222222222222";
const clientA = "55555555-5555-4555-8555-555555555555";

const db = new PGlite();
await db.exec(`
create role anon;
create role authenticated;
create schema auth;
create function auth.uid() returns uuid language sql stable as $$
  select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid
$$;
-- Must vary per call: a constant stub makes the fixture's own primary key reject the second row, and the
-- probe would then read a 23505 as if the guard had admitted it.
create function public.gen_random_uuid() returns uuid language sql volatile as $$
  select (substr(md5(random()::text || clock_timestamp()::text),1,8) || '-' ||
          substr(md5(random()::text || clock_timestamp()::text),1,4) || '-4' ||
          substr(md5(random()::text || clock_timestamp()::text),1,3) || '-8' ||
          substr(md5(random()::text || clock_timestamp()::text),1,3) || '-' ||
          substr(md5(random()::text || clock_timestamp()::text),1,12))::uuid
$$;

create table public.messages (
  id uuid primary key default public.gen_random_uuid(),
  conversation_id uuid not null,
  sender_id uuid not null,
  client_id uuid not null,
  kind text not null default 'text',
  is_encrypted boolean not null default true,
  mls_transport text,
  mls_message_digest text
);
create table public.mls_messages (
  id uuid primary key default public.gen_random_uuid(),
  conversation_id uuid not null,
  sender_id uuid not null,
  client_id uuid not null,
  mls_transport text,
  mls_message_digest text
);
create unique index messages_sender_client_key on public.messages (sender_id, client_id);
create unique index mls_messages_conversation_client_key on public.mls_messages (conversation_id, client_id);

alter table public.mls_messages enable row level security;
revoke all on table public.mls_messages from public, anon, authenticated;

-- The caller may write the projection (in production it does so only through the definer RPC), but has no read
-- path to the ledger. That asymmetry is the whole point: the guard has to reach across it, as an owner.
grant usage on schema public to authenticated;
grant select, insert on table public.messages to authenticated;
`);

// The shipped migration, unedited.
await db.exec(await readFile(`${root}/supabase/migrations/${MIGRATION}`, "utf8"));

async function as(userId) {
  await db.query("select set_config('request.jwt.claim.sub', $1, false)", [userId]);
  await db.exec("set role authenticated");
}
async function asOwner() {
  await db.exec("reset role");
}
async function refusal(query, params) {
  try {
    await db.query(query, params);
    return null;
  } catch (error) {
    if (process.env.P03_097_DEBUG) console.log("   refused:", error.code, "|", error.message?.split("\n")[0]);
    return error;
  }
}
const PROJECT = `insert into public.messages (conversation_id, sender_id, client_id, is_encrypted, mls_transport, mls_message_digest)
   values ($1, $2, $3, true, $4, 'ZGln') returning id`;
const project = (sender, clientId, transport) => [sender, clientId, transport];

let checked = 0;
function ok(label) {
  checked += 1;
  console.log(`  ok ${String(checked).padStart(2, "0")}  ${label}`);
}

// --- A: the client role cannot read the ledger, so only a definer trigger can enforce this rule -------------
await as(alice);
const direct = await refusal("select count(*)::integer from public.mls_messages");
assert.match(String(direct?.message), /permission denied|42501/i, `expected 42501, got ${direct?.message}`);
ok("mls_messages is unreadable by authenticated (RLS on, 0 policies, no grants) — an invoker trigger would fail every send");

// The same trigger, however, reads it fine, because it runs as its owner.
await asOwner();
await db.query("insert into public.mls_messages (conversation_id, sender_id, client_id, mls_transport) values ($1, $2, $3, 'YWN0')", [conversation, alice, clientA]);
await as(alice);
const admitted = await refusal(PROJECT, [conversation, alice, clientA, "YnJv"]);
assert.equal(admitted, null, `a projection with its ledger row must be admitted, got: ${admitted?.message}`);
ok("ADMIT branch witnessed: ledger row present for the same (conversation, sender, client) → projection written");

// --- B: no ledger row, and no prior projection → refused, as authenticated ---------------------------------
const ghost = await refusal(
  `insert into public.messages (conversation_id, sender_id, client_id, is_encrypted, mls_transport, mls_message_digest)
   values ($1, $2, $3, true, 'YnJv', 'ZGln')`,
  [conversation, alice, "44444444-4444-4444-8444-444444444444"],
);
assert.match(String(ghost?.message), /mls_projection_without_canonical_row/, `unexpected: ${ghost?.message}`);
assert.equal(ghost.code, "EE031", `expected SQLSTATE EE031, got ${ghost.code}`);
ok("refusal arrives as EE031 with its own message text, raised while the caller is authenticated");

// --- C: the short-circuit keeps non-MLS traffic out of this rule --------------------------------------------
const plain = await db.query(
  `insert into public.messages (conversation_id, sender_id, client_id, is_encrypted, mls_transport)
   values ($1, $2, $3, false, null) returning id`,
  [conversation, bob, "77777777-7777-4777-8777-777777777777"],
);
assert.equal(plain.rows.length, 1, "an unencrypted row must be admitted untouched");
ok("mls_transport is null short-circuits — forward_message / create_poll / legacy ciphertext are unaffected");

// --- D: a different sender cannot borrow an admitted client id ----------------------------------------------
const borrowed = await refusal(
  `insert into public.messages (conversation_id, sender_id, client_id, is_encrypted, mls_transport)
   values ($1, $2, $3, true, 'YnJv')`,
  [conversation, bob, clientA],
);
assert.match(String(borrowed?.message), /mls_projection_without_canonical_row/, `expected refusal, got: ${borrowed?.message}`);
ok("all three keys are enforced: bob reusing alice's client id is refused even though that client id is admitted");

// --- E: grandfathering — ledger row pruned, projection row still there → re-send admitted --------------------
await asOwner();
await db.query("delete from public.mls_messages");
await as(alice);
// Shaped exactly like send_mls_message: the conflict target is the projection's own idempotency key, and a
// BEFORE trigger still fires for a row that ON CONFLICT then discards. Without the exemption this harmless
// retry is what turns into a permanent EE031.
const retry = await db.query(
  `insert into public.messages (conversation_id, sender_id, client_id, is_encrypted, mls_transport)
   values ($1, $2, $3, true, 'YnJv')
   on conflict (sender_id, client_id) do nothing`,
  [conversation, alice, clientA],
).catch((error) => error);
assert.doesNotMatch(String(retry?.message ?? ""), /mls_projection_without_canonical_row/,
  `a re-send whose ledger row was pruned must not be bricked, got: ${retry?.message}`);
assert.equal(retry.rows?.length, 0, "ON CONFLICT DO NOTHING must still discard the row — the exemption admits it, it does not duplicate it");
ok("retry exemption works on production's own shape: ledger pruned, BEFORE trigger fires for a row DO NOTHING discards, admitted and still 0 rows written");

// --- F: the shipped text is the executed text --------------------------------------------------------------
await asOwner();
const shape = await db.query(`
  select p.prosecdef, p.proconfig::text as cfg,
         (select count(*) from pg_trigger t join pg_class c on c.oid = t.tgrelid
           where c.relname = 'messages' and not t.tgisinternal) as triggers_on_messages,
         (select pg_get_triggerdef(t.oid, true) from pg_trigger t join pg_class c on c.oid = t.tgrelid
           where c.relname = 'messages' and t.tgname = 'messages_projection_requires_ledger_row') as wiring,
         has_function_privilege('authenticated', p.oid, 'execute') as auth_exec
    from pg_proc p join pg_namespace n on n.oid = p.pronamespace
   where n.nspname = 'public' and p.proname = 'require_mls_canonical_ledger_row'`);
const row = shape.rows[0];
assert.equal(row.prosecdef, true, "must be security definer");
// Only that a search_path is pinned, structurally: PGlite renders the empty value differently from
// Supabase's catalog, and the shipped text literally says `set search_path = ''`. The empty-value form is the
// live check in the roadmap's P03-097 box (proconfig = ["search_path=\"\""] on the development project).
assert.match(row.cfg, /search_path\s*=/, `must pin the search path, got ${row.cfg}`);
assert.equal(row.auth_exec, false, "the client must not be able to call the guard directly");
assert.equal(row.triggers_on_messages, 1, "exactly one trigger wires the guard");
assert.match(row.wiring, /BEFORE INSERT ON messages FOR EACH ROW/, `unexpected wiring: ${row.wiring}`);
ok("live shape: definer, locked search path, not client-executable, one BEFORE INSERT FOR EACH ROW trigger");

console.log(`\nAll ${checked} cases green for ${MIGRATION}`);

// This file used to have no package.json and no way to run it from a fresh clone: node_modules is
// gitignored, so the `@electric-sql/pglite` import above resolves only inside a sandbox that happened to
// have one. It also never settled its exit status, so a green line printed while the process returned 99.
// Both are fixed by the manifest in this directory and by closing the handle here.
await db.close();
