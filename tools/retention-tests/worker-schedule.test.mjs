// P06-024 schedule: one cron job, gated on the knob, carrying no secret.
//
// This is the last artifact between "the queue fills correctly" and "bytes actually leave Storage", so the test
// does two distinct jobs:
//
//   1. STATIC — what the schedule is allowed to be. Exactly one job, one command, gated on the knob, guarded by the
//      extension's presence, and containing no secret and no mutation of any config row.
//   2. BEHAVIOURAL — the guard is executed, not read. The command string is extracted from the migration and run
//      against a stub dispatch function, closed knob and open knob. A guard that is merely present in the text would
//      still let a closed knob invoke the worker; this proves it does not.
//
// LOCAL EVIDENCE ONLY. PGlite has no pg_cron, so the `do` block's scheduling branch cannot run here; what is proven
// is the command it schedules, which is the part that decides whether the worker is invoked.

import { PGlite } from "@electric-sql/pglite";
import { readFile } from "node:fs/promises";

let checks = 0;
let failures = 0;
function ok(label, actual, expected) {
  checks++;
  const pass = JSON.stringify(actual) === JSON.stringify(expected);
  if (!pass) failures++;
  console.log(`  ${pass ? "ok  " : "FAIL"} ${label} = ${JSON.stringify(actual)}${pass ? "" : `  (expected ${JSON.stringify(expected)})`}`);
}
function section(t) { console.log(`\n== ${t} ==`); }

const FILE = "20270118122400_attachment_deletion_worker_schedule.sql";
const sql = await readFile(new URL(`../../supabase/migrations/${FILE}`, import.meta.url), "utf8");
const code = sql.replace(/--[^\r\n]*/g, "");

section("A. exactly one job, named, interval-bounded");
// A `perform cron.schedule(...)` is a call; the bare mention inside the extension-missing notice is advice text.
ok("one cron.schedule call", (code.match(/perform\s+cron\.schedule\s*\(/g) ?? []).length, 1);
ok("job name", code.includes("'attachment-deletion-worker'"), true);
ok("interval", code.includes("'*/15 * * * *'"), true);
ok("no cron.unschedule", /cron\.unschedule/i.test(code), false);
ok("no direct write to cron.job", /(insert\s+into|update|delete\s+from)\s+cron\.job/i.test(code), false);
ok("guarded by the extension's presence", /pg_extension/.test(code) && /pg_cron/.test(code), true);

section("B. the command is gated on the knob and carries nothing else");
const m = sql.match(/\$job\$([\s\S]*?)\$job\$/);
ok("the command string exists", Boolean(m), true);
const command = m ? m[1].trim() : "";
ok("the command calls the dispatch function", command.includes("public.dispatch_attachment_deletion_worker()"), true);
ok("the command reads the knob", command.includes("retention_attachment_worker_enabled"), true);
ok("the command is a single statement", (command.match(/;/g) ?? []).length, 1);
ok("the command mentions no secret", /secret|vault|apikey|authorization/i.test(command), false);
ok("the command names no endpoint or URL", /http/i.test(command), false);

section("C. the migration mutates no configuration");
ok("no insert/update/delete of retention_config", /(insert\s+into|update)\s+public\.retention_config/i.test(code), false);
ok("does not open the knob", /retention_attachment_worker_enabled'\s*,\s*'true'/i.test(code), false);
ok("does not touch marking", /retention_attachment_marking_enabled/i.test(code), false);

section("D. the guard actually holds, executed rather than read");
const db = new PGlite();
await db.exec(`
  create table public.retention_config (key text primary key, value text);
  insert into public.retention_config (key, value) values ('retention_attachment_worker_enabled', 'false');

  create table public.dispatch_calls (id bigserial primary key, at timestamptz not null default now());
  create function public.dispatch_attachment_deletion_worker() returns jsonb
  language plpgsql as $fn$
  begin
    insert into public.dispatch_calls default values;
    return jsonb_build_object('dispatched', true);
  end;
  $fn$;
`);

const closed = (await db.query(command)).rows[0];
ok("closed knob: the command returns null", closed.case, null);
ok("closed knob: the worker is NOT invoked",
   (await db.query("select count(*)::int as n from public.dispatch_calls")).rows[0].n, 0);

await db.query("update public.retention_config set value = 'true' where key = 'retention_attachment_worker_enabled'");
const open = (await db.query(command)).rows[0];
ok("open knob: the command returns the dispatch result", open.case, { dispatched: true });
ok("open knob: the worker is invoked exactly once",
   (await db.query("select count(*)::int as n from public.dispatch_calls")).rows[0].n, 1);

// A value that is not exactly 'true' must stay closed — the same fail-closed rule the claim RPC applies, so the
// schedule cannot be talked into invoking the worker by a typo in the knob.
for (const value of ["TRUE", " true", "1", "yes", ""]) {
  await db.query("update public.retention_config set value = $1 where key = 'retention_attachment_worker_enabled'", [value]);
  const result = (await db.query(command)).rows[0];
  ok(`knob value ${JSON.stringify(value)} stays closed`, result.case, null);
}

ok("only the exact 'true' ever dispatched",
   (await db.query("select count(*)::int as n from public.dispatch_calls")).rows[0].n, 1);

section("E. applying it twice cannot duplicate the job");
// The property rests on cron.schedule's own upsert-by-name semantics, which PGlite cannot exercise. What is asserted
// here is the precondition: one named call and no second mechanism that could add a job.
// The name also appears inside the extension-missing notice, which is text a human reads, not a second job.
ok("exactly one cron.schedule names the job", (code.match(/cron\.schedule\s*\(\s*'attachment-deletion-worker'/g) ?? []).length, 1);
ok("no second scheduling mechanism", /create\s+trigger|pg_cron\.schedule|alter\s+job/i.test(code), false);

console.log(`\nP06-024 worker schedule: ${checks} checks, ${failures} FAILURES (local, NOT production evidence).`);
process.exit(failures === 0 ? 0 : 1);
