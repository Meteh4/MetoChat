// P03-100 probe: does a row trigger fire for a cascade, and what exactly blocks TRUNCATE?
//
// Two design decisions for `20270118131000_ledger_truncate_guard.sql` hinge on PostgreSQL behaviour that this
// repository nowhere states, and that reading cannot settle:
//
//   * `public.mls_device_key_history` is guarded on UPDATE only. The obvious "fix" is to widen it to
//     `before update or delete`, matching `storage_deletion_journal`. That is only safe if a cascade DELETE from
//     `profiles` does NOT fire the guard — and account deletion (P06-038) runs through exactly that cascade. If
//     row triggers do fire for cascades, widening the guard bricks `delete_account()`, and the lever has to be
//     the privilege grant instead.
//   * A TRUNCATE refusal must be statement-level, and a revoke alone leaves the table owner able to wipe the
//     ledger. Whether the trigger closes that last path is observable, not inferable.
//
// Everything runs in a scratch PGlite cluster against a miniature mirroring the deployed shape (owner `postgres`,
// FK `on delete cascade`, bigint-identity ledger). Nothing touches the real project.
//
//   timeout 300 node tools/p03-100-tests/ledger-truncate-guard.test.mjs
//   P03_100_DEBUG=1 timeout 300 node tools/p03-100-tests/ledger-truncate-guard.test.mjs

import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { PGlite } from "@electric-sql/pglite";

const MIG = new URL("../../supabase/migrations/", import.meta.url);
const read = (name) => readFileSync(fileURLToPath(new URL(name, MIG)), "utf8");

// Lift a function definition out of a migration verbatim. The guard bodies are copied by hand nowhere in this
// probe: if a shipped definition stops being executable on its own, this file is the thing that notices.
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

const DEBUG = !!process.env.P03_100_DEBUG;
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

// PGlite's query() is single-statement; a block with a $$ body needs the simple protocol.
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

// Every statement returns {rows, err}. A refusal is asserted as `r.err` — never as a thrown exception — so a case
// that stops refusing fails loudly instead of crashing the run and looking like an infrastructure problem.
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

await x(`
    create table public.profiles (id uuid primary key default gen_random_uuid());
    create table public.ledger (
        id bigint generated always as identity primary key,
        user_id uuid not null references public.profiles (id) on delete cascade,
        note text
    );
    create role anon nologin;
    create role authenticated nologin;
    create role service_role nologin;
    grant usage on schema public to anon, authenticated, service_role;
    -- the platform default that started this whole line of work: client roles handed everything on public tables
    grant all on all tables in schema public to anon, authenticated, service_role;
`);

// ── P1 — what a cascade is, with no guard in the way ───────────────────────────────────────────────────────
{
  const p = (await q(`insert into public.profiles default values returning id`)).rows[0].id;
  await q(`insert into public.ledger (user_id, note) values ('${p}', 'registered'), ('${p}', 'approved')`);
  const before = (await q(`select count(*)::int c from public.ledger`)).rows[0].c;
  const del = await q(`delete from public.profiles where id = '${p}'`);
  const after = (await q(`select count(*)::int c from public.ledger`)).rows[0].c;
  ok("P1 cascade erases the ledger rows", before === 2 && after === 0 && del.err === null, `${before} -> ${after}`);
}

// ── P2 — THE decision: does a BEFORE DELETE row trigger fire for a cascaded delete? ────────────────────────
{
  await x(`
        create function public.ledger_no_delete() returns trigger language plpgsql as $$
        begin
            raise exception 'EE023 key_history_append_only' using errcode = 'EE023';
        end;
        $$;
        create trigger ledger_no_delete_trg before delete on public.ledger
            for each row execute function public.ledger_no_delete();
    `);
  const p = (await q(`insert into public.profiles default values returning id`)).rows[0].id;
  await q(`insert into public.ledger (user_id, note) values ('${p}', 'registered')`);
  const attempt = await q(`delete from public.profiles where id = '${p}'`);
  const left = (await q(`select count(*)::int c from public.ledger where user_id = '${p}'`)).rows[0].c;
  ok(
      "P2 a BEFORE DELETE guard DOES fire for a cascade, so widening the ledger guard to DELETE would break account deletion",
      !!attempt.err && msg(attempt.err).includes("key_history_append_only") && left === 1,
      `refused=${attempt.err ? "yes" : "NO"}, ledger rows left=${left}`,
  );
  await q(`drop trigger ledger_no_delete_trg on public.ledger`);
  await q(`drop function public.ledger_no_delete()`);
  const restored = await q(`delete from public.profiles where id = '${p}'`);
  const cleaned = (await q(`select count(*)::int c from public.ledger where user_id = '${p}'`)).rows[0].c;
  ok("P2b dropping the guard restores the cascade — so the fix must be privileges, not a DELETE trigger",
      restored.err === null && cleaned === 0, `rows left=${cleaned}`);
}

// ── P3 — what a revoke stops, and what it cannot ────────────────────────────────────────────────────────────
{
  await q(`revoke all on public.ledger from anon, authenticated, service_role`);
  await q(`grant select, insert on public.ledger to service_role`);
  const p = (await q(`insert into public.profiles default values returning id`)).rows[0].id;
  await q(`insert into public.ledger (user_id, note) values ('${p}', 'registered')`);

  await q(`set role service_role`);
  const d = await q(`delete from public.ledger where user_id = '${p}'`);
  const t = await q(`truncate public.ledger`);
  const i = await q(`insert into public.ledger (user_id, note) values ('${p}', 'via worker')`);
  await q(`reset role`);
  ok("P3 a revoked DELETE is refused for service_role", !!d.err && msg(d.err).includes("permission denied"), msg(d.err).slice(0, 60));
  ok("P3b a revoked TRUNCATE is refused too", !!t.err && msg(t.err).includes("permission denied"), msg(t.err).slice(0, 60));
  ok("P3c the granted INSERT path still works, so the worker can still append", i.err === null);

  const ownDel = await q(`delete from public.ledger where note = 'registered'`);
  const left = (await q(`select count(*)::int c from public.ledger where note = 'via worker'`)).rows[0].c;
  ok("P3d the table owner is unaffected by a revoke — which is exactly why the trigger is needed",
      ownDel.err === null && left === 1, `owner delete ok, rows left=${left}`);
}

// ── P4 — the statement-level guard, and what it must not disturb ────────────────────────────────────────────
{
  await x(`
        create function public.ledger_no_truncate() returns trigger language plpgsql as $$
        begin
            raise exception 'ledger is append-only: % is not permitted', tg_op using errcode = 'MC027';
        end;
        $$;
        create trigger ledger_no_truncate_trg before truncate on public.ledger
            for each statement execute function public.ledger_no_truncate();
    `);
  const t = await q(`truncate public.ledger`);
  ok("P4 a BEFORE TRUNCATE statement trigger refuses the owner too",
      !!t.err && msg(t.err).includes("TRUNCATE is not permitted"), msg(t.err).slice(0, 70));

  const p = (await q(`insert into public.profiles default values returning id`)).rows[0].id;
  await q(`insert into public.ledger (user_id, note) values ('${p}', 'registered'), ('${p}', 'approved')`);
  const cas = await q(`delete from public.profiles where id = '${p}'`);
  // scoped to this profile: P3 deliberately left one unrelated row behind, and counting the whole table here
  // once read as "the cascade skipped a row" when the harness was the thing that was wrong.
  const left = (await q(`select count(*)::int c from public.ledger where user_id = '${p}'`)).rows[0].c;
  const strays = (await q(`select count(*)::int c from public.ledger`)).rows[0].c;
  ok("P4b a truncate guard does NOT interfere with the erasure cascade",
      cas.err === null && left === 0, `err=${cas.err ? msg(cas.err).slice(0, 45) : "none"}, rows for this user=${left}, table total=${strays} (P3's leftover)`);

  const dropped = await q(`drop table public.ledger`);
  ok("P4c DROP TABLE is not a TRUNCATE, so a schema replay or `db reset` still works",
      dropped.err === null, msg(dropped.err).slice(0, 60));
}

// ── P5 — revoking EXECUTE on a guard function does not disarm the guard ─────────────────────────────────────
{
  await x(`
        create table public.ledger2 (
            id bigint generated always as identity primary key,
            user_id uuid not null references public.profiles (id) on delete cascade
        );
        create function public.ledger2_guard() returns trigger language plpgsql as $$
        begin
            raise exception 'EE023 key_history_append_only' using errcode = 'EE023';
        end;
        $$;
        revoke all on function public.ledger2_guard() from public, anon, authenticated, service_role;
        create trigger ledger2_upd before update on public.ledger2 for each row execute function public.ledger2_guard();
        create trigger ledger2_trg before truncate on public.ledger2 for each statement execute function public.ledger2_guard();
    `);
  const prow = (await q(`insert into public.profiles default values returning id`)).rows[0].id;
  await q(`insert into public.ledger2 (user_id) values ('${prow}')`);
  const u = await q(`update public.ledger2 set user_id = user_id`);
  ok("P5 a revoked guard function still fires as a trigger (revoking EXECUTE does not disarm it)",
      !!u.err && msg(u.err).includes("key_history_append_only"), msg(u.err).slice(0, 60));
  const t2 = await q(`truncate public.ledger2`);
  ok("P5b TRUNCATE reaches the guard even with no EXECUTE grant anywhere",
      !!t2.err && msg(t2.err).includes("key_history_append_only"), msg(t2.err).slice(0, 60));
  const direct = await q(`select public.ledger2_guard()`);
  ok("P5c a direct call is refused at compile time, so EXECUTE grants on a guard are inert",
      !!direct.err && msg(direct.err).includes("only be called as trigger"), msg(direct.err).slice(0, 70));
}

// ── P6 — the boundary of a child-side DELETE revoke: does a NON-owner cascade still work? ─────────────────
{
  await x(`
        create table public.ledger3 (
            id bigint generated always as identity primary key,
            user_id uuid not null references public.profiles (id) on delete cascade
        );
        create role eraser nologin;
        grant usage on schema public to eraser;
        grant select, delete on public.profiles to eraser;
        grant all on public.ledger3 to eraser;
        revoke delete on public.ledger3 from eraser;
    `);
  const p = (await q(`insert into public.profiles default values returning id`)).rows[0].id;
  await q(`insert into public.ledger3 (user_id) values ('${p}')`);
  await q(`set role eraser`);
  const asNonOwner = await q(`delete from public.profiles where id = '${p}'`);
  await q(`reset role`);
  const leftAfter = (await q(`select count(*)::int c from public.ledger3`)).rows[0].c;
  // This is the observation that rewrote the migration. The expectation carried over from the privilege model in
  // P03-099 was "revoke DELETE on the child and the worker can no longer wipe the ledger". It is false: an RI
  // cascade runs with the referencing table owner's privileges, so the child's ACL does not gate it at all.
  // Adding that revoke would have made the grants look stricter while leaving the path wide open.
  ok(
      "P6 a cascade IGNORES the child's privileges, so `revoke delete` on a ledger would be theatre, not a control",
      asNonOwner.err === null && leftAfter === 0,
      `parent delete as a child-privileged-none role: ${asNonOwner.err ? "refused(!)" : "allowed"}, child rows left=${leftAfter}`,
  );

  // and the shape the app actually uses: a security definer owned by the table owner, called by that same
  // non-owner role. This is the case `delete_account()` is, and it must keep working.
  await x(`
        create function public.erase_as_owner(p_id uuid) returns void
        language plpgsql security definer set search_path = public, pg_temp
        as $$ begin delete from public.profiles where id = p_id; end; $$;
        grant execute on function public.erase_as_owner(uuid) to eraser;
        grant delete on public.profiles to eraser;
    `);
  const p2 = (await q(`insert into public.profiles default values returning id`)).rows[0].id;
  await q(`insert into public.ledger3 (user_id) values ('${p2}')`);
  await q(`set role eraser`);
  const viaDefiner = await q(`select public.erase_as_owner('${p2}')`);
  await q(`reset role`);
  const leftNow = (await q(`select count(*)::int c from public.ledger3 where user_id = '${p2}'`)).rows[0].c;
  ok("P6b and through the app's real path (a definer owned by the table owner) the cascade erases as well",
      viaDefiner.err === null && leftNow === 0, `err=${viaDefiner.err ? msg(viaDefiner.err).slice(0, 60) : "none"}, rows left=${leftNow}`);
}

// ── P7 — the shipped migration, executed verbatim, on a miniature of both ledgers ────────────────────────
{
  await x(`
        create table public.mls_device_key_history (
            id bigint generated always as identity primary key,
            user_id uuid not null references public.profiles (id) on delete cascade
        );
        create table public.storage_deletion_journal (
            id bigint generated always as identity primary key,
            note text
        );
        -- named grantees only, because that is what the deployed ACL looks like: Supabase hands table
        -- privileges to anon/authenticated/service_role directly and leaves no PUBLIC entry, which is why
        -- 'revoke … from service_role' works there (live: no bare '=' line in mls_device_key_history.relacl).
        -- Granting 'to public' as well would model a different database and quietly defeat every revoke below.
        grant all on public.mls_device_key_history to anon, authenticated, service_role;
        grant all on public.storage_deletion_journal to anon, authenticated, service_role;
        grant all on public.profiles to service_role;
    `);
  // the two guard functions, lifted verbatim from the files that ship them
  await x(shippedFn("20270118130400_mls_refusal_errcodes.sql", "mls_device_key_history_is_append_only"));
  await x(shippedFn("20270118122900_journal_append_only.sql", "storage_deletion_journal_immutable"));

  // the triggers already deployed by 20270118124000:88 and 20270118122900:38, so P7f/P7g measure the shipped
  // file *added to a live shape* rather than added to an empty one — otherwise "did not disturb the UPDATE
  // guard" would be vacuously true because no UPDATE guard existed to disturb.
  await x(`
        create trigger mls_device_key_history_append_only
            before update on public.mls_device_key_history
            for each row execute function public.mls_device_key_history_is_append_only();
        create trigger storage_deletion_journal_append_only
            before update or delete on public.storage_deletion_journal
            for each row execute function public.storage_deletion_journal_immutable();
    `);

  const shipped = read("20270118131000_ledger_truncate_guard.sql");
  await x(shipped);

  const rows = (t) => `(select count(*)::int from ${t})`;
  await q(`insert into public.profiles default values returning id`);
  const p = (await q(`select id from public.profiles order by id desc limit 1`)).rows[0].id;
  await q(`insert into public.mls_device_key_history (user_id) values ('${p}')`);
  await q(`insert into public.storage_deletion_journal (note) values ('append')`);

  await q(`set role service_role`);
  const workerTrunc = await q(`truncate public.mls_device_key_history`);
  const workerJournalTrunc = await q(`truncate public.storage_deletion_journal`);
  const workerInsert = await q(`insert into public.mls_device_key_history (user_id) values ('${p}')`);
  await q(`reset role`);
  ok("P7 the shipped revoke refuses service_role on both ledgers",
      !!workerTrunc.err && msg(workerTrunc.err).includes("permission denied") &&
      !!workerJournalTrunc.err && msg(workerJournalTrunc.err).includes("permission denied"),
      `${msg(workerTrunc.err).slice(0, 40)} | ${msg(workerJournalTrunc.err).slice(0, 40)}`);
  ok("P7b the worker can still APPEND to the ledger — an idempotency/retention path is not broken",
      workerInsert.err === null, msg(workerInsert.err).slice(0, 60));

  const ownerTrunc = await q(`truncate public.mls_device_key_history`);
  ok("P7c the trigger refuses the table owner as well, which no revoke can do (EE023)",
      !!ownerTrunc.err && msg(ownerTrunc.err).includes("key_history_append_only"), msg(ownerTrunc.err).slice(0, 70));
  const ownerJournalTrunc = await q(`truncate public.storage_deletion_journal`);
  ok("P7d and on the journal, reusing the existing MC026 rather than minting a code",
      !!ownerJournalTrunc.err && msg(ownerJournalTrunc.err).includes("TRUNCATE is not permitted"),
      msg(ownerJournalTrunc.err).slice(0, 70));

  const stillThere = (await q(`select count(*)::int c from public.mls_device_key_history`)).rows[0].c;
  ok("P7e both refusals left the rows on disk — the guard refuses instead of half-applying", stillThere === 2, `rows=${stillThere}`);

  const upd = await q(`update public.mls_device_key_history set user_id = user_id`);
  ok("P7f adding the TRUNCATE trigger did not disturb the original UPDATE guard",
      !!upd.err && msg(upd.err).includes("key_history_append_only"), msg(upd.err).slice(0, 60));

  const cas = await q(`delete from public.profiles where id = '${p}'`);
  const histLeft = (await q(`select count(*)::int c from public.mls_device_key_history where user_id = '${p}'`)).rows[0].c;
  ok("P7g account deletion still cascades with BOTH triggers installed — the non-regression this whole shape turns on",
      cas.err === null && histLeft === 0, `err=${cas.err ? msg(cas.err).slice(0, 50) : "none"}, rows left=${histLeft}`);

  const acl = await q(`select relacl::text a from pg_class where relname = 'mls_device_key_history'`);
  lines.push(`     acl after the shipped file: ${String(acl.rows[0]?.a ?? "").slice(1, 150)}`);
}

// ── P8 — the follow-up revoke, applied verbatim: closes the direct DELETE, leaves the cascade alone ────────
{
  // state left by P7: the ledger exists, service_role holds everything not yet revoked, and no DELETE guard
  // exists on it by design (T3 refuses adding one).
  const before = (await q(`select count(*)::int c from public.mls_device_key_history`)).rows[0].c;
  await x(read("20270118131100_key_history_no_worker_delete.sql"));

  const p = (await q(`insert into public.profiles default values returning id`)).rows[0].id;
  await q(`insert into public.mls_device_key_history (user_id) values ('${p}')`);

  await q(`set role service_role`);
  const directDelete = await q(`delete from public.mls_device_key_history`);
  const directTrunc = await q(`truncate public.mls_device_key_history`);
  const append = await q(`insert into public.mls_device_key_history (user_id) values ('${p}')`);
  await q(`reset role`);
  ok("P8 the shipped revoke refuses a worker-role mass DELETE",
      !!directDelete.err && msg(directDelete.err).includes("permission denied"),
      msg(directDelete.err).slice(0, 60));
  ok("P8b TRUNCATE stays refused on the same table (the -100 revoke and trigger are undisturbed)",
      !!directTrunc.err && msg(directTrunc.err).includes("permission denied"), msg(directTrunc.err).slice(0, 50));
  ok("P8c the append path is untouched — the ledger still records", append.err === null);

  const cas = await q(`delete from public.profiles where id = '${p}'`);
  const left = (await q(`select count(*)::int c from public.mls_device_key_history where user_id = '${p}'`)).rows[0].c;
  ok("P8d and with DELETE revoked on the child, the account-deletion cascade still erases the ledger rows",
      cas.err === null && left === 0, `err=${cas.err ? msg(cas.err).slice(0, 55) : "none"}, rows left=${left}`);

  const acl = await q(`select relacl::text a from pg_class where relname = 'mls_device_key_history'`);
  const entry = String(acl.rows[0]?.a ?? "").split(",").find((s) => s.startsWith("service_role")) ?? "(absent)";
  ok("P8e the resulting ACL entry shows neither d nor D for service_role — the exact read that opened P03-101",
      /service_role=arwxt/.test(entry) && !/[dD]/.test(entry.replace("service_role=", "").split("/")[0]),
      entry);
  lines.push(`     ledger rows across P8: ${before} -> ${(await q(`select count(*)::int c from public.mls_device_key_history`)).rows[0].c}`);
}

// ── P9 — why the grantee list matters: a PUBLIC entry defeats a role-scoped revoke ───────────────────────
{
  await q(`grant select on public.storage_deletion_journal to public`);
  await q(`revoke select on public.storage_deletion_journal from anon`);
  await q(`set role anon`);
  const viaPublic = await q(`select count(*)::int c from public.storage_deletion_journal`);
  await q(`reset role`);
  ok(
      "P9 a role that was revoked still reads through a PUBLIC entry, so 'revoke from public' is a different act than 'revoke from the role'",
      viaPublic.err === null,
      msg(viaPublic.err).slice(0, 60) || "read allowed via PUBLIC after the role revoke",
  );
  await q(`revoke select on public.storage_deletion_journal from public`);
  await q(`set role anon`);
  const after = await q(`select count(*)::int c from public.storage_deletion_journal`);
  await q(`reset role`);
  ok("P9b clearing the PUBLIC layer is what actually closes it", !!after.err && msg(after.err).includes("permission denied"), msg(after.err).slice(0, 50));
}

console.log(lines.join("\n"));
console.log(`\nAll ${pass} observations green for tools/p03-100-tests/ledger-truncate-guard.test.mjs`);
if (DEBUG) console.log("\nexecuted:\n" + trail.join("\n"));

// This file used to have no package.json and no way to run it from a fresh clone: node_modules is
// gitignored, so the `@electric-sql/pglite` import above resolves only inside a sandbox that happened to
// have one. It also never settled its exit status, so a green line printed while the process returned 99.
// Both are fixed by the manifest in this directory and by closing the handle here.
await db.close();
