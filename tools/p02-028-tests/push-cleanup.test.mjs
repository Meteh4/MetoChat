// Local execution of P02-028's push-registration cleanup against real Postgres (PGlite).
//
// What this proves: a registration remembers the session its access token named, so a device signed out *from
// another phone* stops being a push target at the moment its session ends; the two revoke paths are scoped to the
// caller's account, so nobody can unsubscribe somebody else's installation; `unregister_device_token` and
// `revoke_device_session` answer with the number of rows they removed (and 0, not silence, when nothing matched); a
// row whose token carried no session claim is left alone, which is the residual the migration promises rather than
// hides; `revoke_other_device_sessions`' integer still counts *sessions ended*, the meaning the app decodes; and
// none of this widened what a client may do to `device_tokens` with its own policies.
//
// What it does NOT prove: that the count is shown to a user. Both Kotlin callers discard the response body
// (`SupabaseNotificationRemoteDataSource.kt:53`, `SupabaseDeviceSessionRemoteDataSource.kt:53`), which is why the
// return-type change needed no client edit — and why turning the number into UI state is a separate, Kotlin-side
// decision this box does not make.
//
// Harness concessions, all of them visible here rather than smuggled in:
//   - `auth.uid()`, `auth.role()`, `auth.jwt()` are the platform's own definitions (they exist on the live
//     project), because PGlite ships no `auth` schema. Same concession as tools/p02-039-tests.
//   - `auth.sessions` and `auth.refresh_tokens` are **stubs** with only the columns the shipped functions read.
//     GoTrue's real tables are not reproducible here, so group 8 counts ended sessions out of the stub's rows: what
//     is under test is the ordering and scoping of the revoke path, not authentication itself.
//   - `public.reconcile_device_sessions()` is a no-op stub. The shipped one backfills mirror rows from
//     `auth.sessions` — the part of that function this box neither touches nor can reproduce on stubs.
//   - `require_auth_session()`, `current_auth_session_id()`, `create table public.device_sessions` and the whole
//     `device_tokens` section (table, index, RLS, grants, four policies, both RPCs as they were before this box) are
//     sliced **verbatim** out of their shipped migrations, because the behaviours under test are the refusal codes
//     and the policy scoping those exact statements define.
//
// Run: cd tools/p02-028-tests && npm test
import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import assert from "node:assert/strict";

const db = new PGlite();
const MIG = "../../supabase/migrations/";
const files = {
  notifications: "20261016120000_notifications.sql",
  sessions: "20261101120000_device_sessions.sql",
  binding: "20270118131500_push_registration_session_binding.sql",
};
const read = async (name) => readFile(fileURLToPath(new URL(MIG + name, import.meta.url)), "utf8");

function sliceStatement(text, startMarker, label) {
  const start = text.indexOf(startMarker);
  assert.ok(start >= 0, `${label} no longer contains ${JSON.stringify(startMarker.slice(0, 46))}`);
  const end = text.indexOf("\n$$;", start);
  assert.ok(end > start, `${label}: no terminating $$; after the marker`);
  return text.slice(start, end + 4);
}

let groups = 0;
let refusals = 0;
const notes = [];
function beginGroup(title) {
  groups += 1;
  notes.push(`\n# group ${groups}: ${title}`);
}
function note(text) {
  notes.push(`  · ${text}`);
}

// --- platform schema PGlite does not ship, plus the stubs the revoke path writes -----------------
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
create table auth.sessions(id uuid primary key, user_id uuid, not_after timestamptz);
create table auth.refresh_tokens(id serial primary key, session_id uuid, user_id uuid,
                                 revoked boolean not null default false,
                                 updated_at timestamptz not null default now());
grant select, insert, update, delete on auth.sessions, auth.refresh_tokens to authenticated;
`);

// --- the shipped device_tokens section as it stood before this box, verbatim ---------------------
const notify = await read(files.notifications);
const dtStart = notify.indexOf("create table public.device_tokens (");
const dtEnd = notify.indexOf("\n$$;", notify.indexOf("create function public.unregister_device_token"));
assert.ok(dtStart > 0 && dtEnd > dtStart, "the notifications migration no longer carries the device_tokens section as one run");
await db.exec(notify.slice(dtStart, dtEnd + 4));

// --- the session mirror and the two claim readers, verbatim; the reconcile stub, documented -------
const sess = await read(files.sessions);
const dsStart = sess.indexOf("create table public.device_sessions (");
const dsEnd = sess.indexOf("\n);", dsStart);
assert.ok(dsStart > 0 && dsEnd > dsStart, "device_sessions is no longer one statement");
const aclStart = sess.indexOf("revoke all on public.device_sessions");
const aclEnd = sess.indexOf("to authenticated;", aclStart);
assert.ok(aclStart > 0 && aclEnd > aclStart, "the sessions migration no longer carries device_sessions' ACL as one run");
await db.exec(sess.slice(dsStart, dsEnd + 2) + ";\n" + sess.slice(aclStart, aclEnd + "to authenticated;".length) + ";");
await db.exec(sliceStatement(sess, "create or replace function public.current_auth_session_id()", "device_sessions.sql") + ";");
await db.exec(sliceStatement(sess, "create or replace function public.require_auth_session()", "device_sessions.sql") + ";");
await db.exec(`create function public.reconcile_device_sessions() returns void language plpgsql as
  $$ begin return; end; $$;`);

// --- the file under test, whole ------------------------------------------------------------------
await db.exec(await read(files.binding));

// --- fixtures ------------------------------------------------------------------------------------
const alice = "22222222-2222-2222-2222-222222222222";
const bob = "33333333-3333-3333-3333-333333333333";
const sPhone = "aaaaaaa1-0000-4000-8000-000000000001"; // the session in hand
const sOld = "aaaaaaa2-0000-4000-8000-000000000002";   // the device to sign out remotely
const sThird = "aaaaaaa3-0000-4000-8000-000000000003"; // added for the bulk path
const sBob = "bbbbbbb1-0000-4000-8000-000000000001";
const fidPhone = "fid-alice-phone-0001";
const fidOld = "fid-alice-oldphone-02";
const fidThird = "fid-alice-thirdphn-003";
const fidWatch = "fid-alice-watch-00001"; // a second registration of the *same* session, see group 8
const fidNoClaim = "fid-no-session-claim";
const sFourth = "aaaaaaa4-0000-4000-8000-000000000004"; // added later, for the unbound-row group

await db.query("insert into public.profiles(id) values ($1),($2)", [alice, bob]);
async function addSession(id, user) {
  await db.query("insert into auth.sessions(id, user_id) values ($1,$2)", [id, user]);
  await db.query("insert into auth.refresh_tokens(session_id, user_id) values ($1,$2)", [id, user]);
  await db.query(
    "insert into public.device_sessions(user_id, auth_session_id, device_id, platform) values ($1,$2,$3,'android')",
    [user, id, `install-${id.slice(0, 8)}`],
  );
}
await db.exec("reset role");
await addSession(sPhone, alice);
await addSession(sOld, alice);
await addSession(sBob, bob);

const mirrorOf = async (authSessionId) =>
  (await db.query("select id from public.device_sessions where auth_session_id = $1", [authSessionId])).rows[0].id;
const tokenRow = async (token) =>
  (await db.query("select user_id, session_id from public.device_tokens where token = $1", [token])).rows[0] ?? null;
const count = async (sql, ...p) => Number((await db.query(sql, p)).rows[0].n);

/**
 * Run `fn` as `userId` with the given session claim (`session: null` models a token without one).
 *
 * The role and the three GUCs are snapshotted and restored rather than `reset role`d, because these groups nest:
 * the first draft reset at the end of every call, so a statement after a nested `as(...)` ran as the table owner
 * with RLS bypassed — a read that "worked" there proved nothing about what a client may see. Group 4 is the case
 * that caught it.
 */
async function snapshot() {
  const r = (await db.query(`select current_user as role,
      coalesce(current_setting('request.jwt.claim.sub', true), '') as sub,
      coalesce(current_setting('request.jwt.claim.role', true), '') as jrole,
      coalesce(current_setting('request.jwt', true), '') as jwt`)).rows[0];
  return r;
}
async function restore(r) {
  await db.query("select set_config('request.jwt.claim.sub', $1, false)", [r.sub]);
  await db.query("select set_config('request.jwt.claim.role', $1, false)", [r.jrole]);
  await db.query("select set_config('request.jwt', $1, false)", [r.jwt]);
  await db.exec(`set role ${r.role}`);
}
async function as(userId, fn, { role = "authenticated", session = sPhone } = {}) {
  const back = await snapshot();
  await db.query("select set_config('request.jwt.claim.sub', $1, false)", [userId ?? ""]);
  await db.query("select set_config('request.jwt.claim.role', $1, false)", [role]);
  await db.query("select set_config('request.jwt', $1, false)", [
    userId === null || session === null ? "{}" : JSON.stringify({ session_id: session }),
  ]);
  await db.exec(`set role ${role}`);
  try {
    return await fn();
  } finally {
    await restore(back);
  }
}
const sqlScalar = (fn, ...args) =>
  db.query(`select public.${fn}(${args.map((_, i) => `$${i + 1}`).join(",")}) as answer`, args);
const register = (platform, token) => sqlScalar("register_device_token", platform, token);
const unregister = (token) => sqlScalar("unregister_device_token", token);
const revokeOne = (mirrorId) => sqlScalar("revoke_device_session", mirrorId);

// ------------------------------------------------------------------------------------------
beginGroup("a registration binds the row to the session the token named, not to an argument");
await as(alice, async () => {
  await register("android", fidPhone);
  const row = await tokenRow(fidPhone);
  assert.ok(row, "register_device_token wrote no row");
  assert.equal(String(row.user_id), alice);
  assert.equal(String(row.session_id), sPhone, "the binding is not the caller's own session claim");
});
note("the write is derived from the request; there is no argument to lie about");

// ------------------------------------------------------------------------------------------
beginGroup("no session claim is not a reason to deny push, and not a reason to invent a binding");
await as(alice, async () => {
  await register("android", fidNoClaim);
  const row = await tokenRow(fidNoClaim);
  assert.ok(row, "a token without a session_id claim was refused registration");
  assert.equal(row.session_id, null, "the server invented a binding for a row that has none");
}, { session: null });
{
  let code = null;
  await as(null, async () => {
    try {
      await register("android", "fid-nobody-here-1");
    } catch (e) {
      code = e.code ?? e.message;
    }
  });
  assert.match(String(code), /MC401|not_authenticated/, `an anonymous register was not refused (${code})`);
  refusals += 1;
  note("no account still refuses MC401; no session still registers, unbound");
}

// ------------------------------------------------------------------------------------------
beginGroup("unregister answers with a count: 1 removed, 0 gone, 0 malformed — silence is not an answer");
await as(alice, async () => {
  assert.equal((await unregister(fidPhone)).rows[0].answer, 1, "removing a live row did not answer 1");
  assert.equal((await unregister(fidPhone)).rows[0].answer, 0, "removing a gone row did not answer 0");
  assert.equal((await unregister("abc")).rows[0].answer, 0, "a malformed token did not answer 0");
  await register("android", fidPhone); // put the row back for the groups below
});
note("three numbers, and the short-token branch is now a report instead of a bare RETURN");

// ------------------------------------------------------------------------------------------
beginGroup("a token that changed hands rebinds; the previous owner cannot remove the new row");
await as(bob, async () => {
  await register("android", fidPhone);
  const row = await tokenRow(fidPhone);
  assert.equal(String(row.user_id), bob, "the upsert did not move the row");
  assert.equal(String(row.session_id), sBob, "the upsert kept the previous owner's session binding");
}, { session: sBob });
await as(alice, async () => {
  // The row is bob's now, so alice's delete must match nothing — the scoping, not the token, is the boundary.
  assert.equal((await unregister(fidPhone)).rows[0].answer, 0,
    "presenting a token once owned is enough to unregister it from another account");
  // Alice cannot even read it: the SELECT policy is `user_id = auth.uid()`, which is the same fact from the other
  // side, and is why the existence check below runs as bob rather than here.
  assert.equal(await tokenRow(fidPhone), null, "the read policy let alice see another account's registration");
});
await as(bob, async () => {
  assert.ok(await tokenRow(fidPhone), "bob's row vanished on alice's call");
}, { session: sBob });
await as(bob, async () => {
  await unregister(fidPhone);
}, { session: sBob });
note("the account scoping in the delete is what makes a re-used FID safe");

// ------------------------------------------------------------------------------------------
beginGroup("the box: signing a device out from another phone removes *that* device's push target");
let revokedAnswer = null;
await as(alice, async () => {
  await register("android", fidPhone); // alice's phone, bound to sPhone
  await as(alice, async () => {
    await register("android", fidOld); // the old phone, bound to sOld
  }, { session: sOld });
  assert.ok((await tokenRow(fidOld)).session_id, "the old phone's row is not bound to its session");
  revokedAnswer = (await revokeOne(await mirrorOf(sOld))).rows[0].answer;
  assert.equal(await tokenRow(fidOld), null, "the signed-out installation is still a push target");
  assert.ok(await tokenRow(fidPhone), "revoking another session removed the device in hand as well");
});
assert.equal(revokedAnswer, 1, "revoke_device_session did not answer that it removed exactly one registration");
// The mirror and the auth side, read at the top level as the owner. Deliberate: `auth.*` is not a client surface in
// the deployment either, so a role-scoped read here would model a privilege the app does not have — and PGlite's
// stubs are not GoTrue's tables, only the columns the shipped functions read.
{
  const marked = (await db.query(
    "select revoked_at, revoked_reason from public.device_sessions where id = $1", [await mirrorOf(sOld)])).rows[0];
  assert.ok(marked.revoked_at, "the mirror row was not marked revoked — the revoke path itself changed");
  assert.equal(marked.revoked_reason, "user_revoked");
  const tokens = (await db.query("select revoked from auth.refresh_tokens where session_id = $1", [sOld])).rows;
  assert.ok(tokens.length > 0 && tokens.every((t) => t.revoked), "the revoked session kept a live refresh token");
  assert.equal((await db.query("select 1 from auth.sessions where id = $1", [sOld])).rows.length, 0,
    "GoTrue's session row survived the revoke");
}
note("one revoke, one registration removed, and the credential kill the function already performed is untouched");

// ------------------------------------------------------------------------------------------
beginGroup("the residual, measured: an unbound row survives this path, and the count says 0 rather than lying");
await db.exec("reset role");
await addSession(sFourth, alice);   // a session whose own registration carries no binding
await as(alice, async () => {
  const before = await count("select count(*) as n from public.device_tokens");
  const answer = (await revokeOne(await mirrorOf(sFourth))).rows[0].answer;
  assert.equal(answer, 0, "a revoke claimed to have removed a row it cannot reach");
  assert.ok(await tokenRow(fidNoClaim), "the unbound row was deleted anyway — unreachable is not the same as swept");
  assert.ok(await tokenRow(fidPhone), "revoking a session with no rows of its own removed somebody else's");
  assert.equal(await count("select count(*) as n from public.device_tokens"), before,
    "the table moved while every count reported 0");
});
note("sFourth ends, fid-no-session-claim stays, and the answer is 0 — the residual is reported, not hidden");

// ------------------------------------------------------------------------------------------
beginGroup("scoping: another account cannot end my session or unsubscribe me");
{
  let code = null;
  await as(bob, async () => {
    try {
      await revokeOne(await mirrorOf(sPhone));
    } catch (e) {
      code = e.code ?? e.message;
    }
  }, { session: sBob });
  assert.match(String(code), /MC029|device_session_not_found/,
    `bob revoked alice's session without a refusal (${code})`);
  refusals += 1;
  assert.ok(await tokenRow(fidPhone), "alice's push row disappeared on somebody else's call");
  note("MC029 for a row that is not a live session of the caller, and no cleanup either");
}

// ------------------------------------------------------------------------------------------
beginGroup("the bulk path: the decoded integer still counts sessions, and the rows go with them");
{
  await db.exec("reset role");
  await addSession(sThird, alice);
  // Both numbers the assertions below compare against, read as the owner off the stubs before the call runs.
  const ended = Number((await db.query(
    "select count(*) as n from auth.sessions where user_id = $1 and id <> $2", [alice, sThird])).rows[0].n);
  // sOld ended in group 5 and sFourth in group 6, so one live session is left to end — and the fixture gives that
  // one session *two* registrations, so a function that returned a row count instead would not pass the assertion.
  assert.equal(ended, 1, "the fixture moved; re-derive what this group can distinguish before trusting it");
  // The watch has to be registered *under sPhone*, which means in a call whose token names sPhone; registering it
  // in the same block as the bulk call would bind it to sThird and it would correctly survive, telling us nothing.
  await as(alice, async () => {
    await register("android", fidWatch);
    assert.equal(String((await tokenRow(fidWatch)).session_id), sPhone, "the watch row did not bind to sPhone");
  }, { session: sPhone });
  await as(alice, async () => {
    await register("android", fidThird); // bound to sThird, the session this call runs under
    assert.ok((await tokenRow(fidThird)).session_id, "the third device did not bind");
    assert.ok(await tokenRow(fidPhone), "alice's phone row should exist, bound to sPhone");
    assert.ok((await tokenRow(fidWatch)).session_id, "the watch row should exist, bound to sPhone too");
    const answer = (await sqlScalar("revoke_other_device_sessions")).rows[0].answer;
    assert.equal(answer, ended,
      `revoke_other_device_sessions answered ${answer}, not the ${ended} sessions it ended`);
    assert.equal(await tokenRow(fidPhone), null, "the bulk path left another device's push row alive");
    assert.equal(await tokenRow(fidWatch), null, "the bulk path removed one row per session instead of per registration");
    assert.ok(await tokenRow(fidThird), "the bulk path unsubscribed the device in hand");
    assert.ok(await tokenRow(fidNoClaim), "the bulk path swept up a row it cannot attribute");
  }, { session: sThird });
  note("1 session ended is what the integer says, while 2 registrations went away — the decoded meaning is pinned");
}

// ------------------------------------------------------------------------------------------
beginGroup("the column did not widen what a client may do to the table through its own policies");
{
  const readable = await as(alice, async () =>
    db.query("select token, session_id from public.device_tokens where user_id = $1", [alice]));
  assert.ok(readable.rows.length >= 1, "the owner cannot read its own rows, so a policy was dropped");
  let insertCode = null;
  await as(bob, async () => {
    try {
      await db.query("insert into public.device_tokens(user_id, platform, token, session_id) values ($1,'android',$2,$3)",
        [alice, "fid-forged-by-bob!!", sBob]);
    } catch (e) {
      insertCode = e.code ?? e.message;
    }
  }, { session: sBob });
  assert.match(String(insertCode), /42501|row-level security/, `a client inserted a row for another account (${insertCode})`);
  refusals += 1;
  const deleted = await as(bob, async () =>
    (await db.query("delete from public.device_tokens where user_id = $1", [alice])).affectedRows ?? 0,
  );
  assert.equal(Number(deleted), 0, "a cross-account delete removed rows instead of matching nothing");
  let trunc = null;
  await as(bob, async () => {
    try {
      await db.query("truncate public.device_tokens");
    } catch (e) {
      trunc = e.code ?? e.message;
    }
  }, { session: sBob });
  assert.match(String(trunc), /42501|permission denied/, `an authenticated client truncated device_tokens (${trunc})`);
  refusals += 1;
  note("own rows readable, forged insert refused, cross-account delete matches nothing, truncate denied");
}

// ------------------------------------------------------------------------------------------
beginGroup("account deletion still reaches the table");
{
  const before = await count("select count(*) as n from public.device_tokens where user_id = $1", [alice]);
  assert.ok(before >= 1, "nothing left to cascade for alice — an earlier group over-deleted");
  await db.exec("reset role");
  await db.query("delete from public.profiles where id = $1", [alice]);
  assert.equal(await count("select count(*) as n from public.device_tokens where user_id = $1", [alice]), 0,
    "the on-delete-cascade from profiles stopped carrying device_tokens");
  note(`${before} rows of hers went with the account, as they did before this column`);
}

console.log(notes.join("\n"));
console.log(`push cleanup: ${groups} groups of assertions passed (${refusals} refusals observed in the file)`);

// PGlite's runtime leaves the WASM instance alive after the last query, and a process that exits around it returns a
// non-zero status with no error — the assertions can all pass while `npm test` reports failure. Closing makes the
// exit code mean what the printed summary already claimed.
await db.close();
