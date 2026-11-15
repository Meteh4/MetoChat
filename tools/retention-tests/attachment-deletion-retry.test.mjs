// P06-027: bounded retry/backoff and a dead-letter state for failed object deletion.
//
// The defect this pins is the other half of a failure: `record_attachment_deletion_outcome` leaves a failed deletion
// at `deletion_queued` with an honest `physical_state`, and the claim only selects `deletion_eligible` — so the row is
// never examined again. It does not loop; it sits there forever. The acceptance is "failures remain visible and do
// not loop forever", which needs three things to be true at once: a retry, a wait between retries, and an end.
//
//   1. STATIC — the migration adds three columns, replaces no deployed function, invents no lifecycle state, deletes
//      nothing and is dry by default.
//   2. BEHAVIOURAL — the recovery function is executed against a stub registry: a dry run that writes nothing, a real
//      run that requeues, a second call inside the backoff window that must refuse to re-offer, a call at the budget
//      limit that dead-letters, and a requeue that is the only way back.
//
// LOCAL EVIDENCE ONLY. PGlite has no Storage API and no other lifecycle function here; what is proven is the decision
// logic of this file, not that a live deletion succeeds.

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

const FILE = "20270118122600_attachment_deletion_retry.sql";
const sql = await readFile(new URL(`../../supabase/migrations/${FILE}`, import.meta.url), "utf8");
const code = sql.replace(/--[^\r\n]*/g, "");

section("A. additive only: columns, two functions, no replacement of deployed logic");
ok("two create or replace functions", (code.match(/create\s+or\s+replace\s+function/gi) ?? []).length, 2);
ok("does not replace the claim", /claim_queued_attachment_deletions/.test(code), false);
ok("does not replace the outcome recorder", /record_attachment_deletion_outcome/.test(code), false);
ok("does not replace the dispatcher", /dispatch_attachment_deletion_worker/.test(code), false);
ok("three columns added", (code.match(/add\s+column\s+if\s+not\s+exists/gi) ?? []).length, 3);
ok("deletion_attempts", /deletion_attempts\s+integer\s+not\s+null\s+default\s+0/.test(code), true);
ok("next_deletion_attempt_at", code.includes("next_deletion_attempt_at timestamp with time zone"), true);
ok("deletion_dead_lettered_at", code.includes("deletion_dead_lettered_at timestamp with time zone"), true);
ok("no new lifecycle state", /alter\s+table[\s\S]{0,200}?attachment_objects_state_check/i.test(code), false);
ok("uses the existing quarantined state", code.includes("'quarantined'"), true);

section("B. nothing is destroyed and nothing is scheduled");
ok("no delete from anywhere", /delete\s+from/i.test(code), false);
ok("no storage.objects write", /(insert\s+into|update|delete\s+from)\s+storage\.objects/i.test(code), false);
ok("no reference is dropped", /delete\s+from\s+public\.attachment_object_references/i.test(code), false);
ok("no cron", /cron\./i.test(code), false);
ok("no config or gate mutation", /(insert\s+into|update)\s+public\.(retention_config|attachment_lifecycle_config)/i.test(code), false);

section("C. safety posture is in the signature");
ok("dry run defaults to true", /p_dry_run\s+boolean\s+default\s+true/i.test(code), true);
ok("null dry run is read as dry", /coalesce\(p_dry_run,\s*true\)/i.test(code), true);
ok("max attempts is bounded", /greatest\(1,\s*least\(coalesce\(p_max_attempts/i.test(code), true);
ok("backoff is capped at a day", /86400/.test(code), true);
ok("exponential backoff", /2 \^ v_attempts/.test(code), true);
ok("only queued rows are considered", /lifecycle_state = 'deletion_queued'/.test(code), true);
ok("only unsuccessful physical states", /physical_state in \('missing', 'failed'\)/i.test(code), true);
ok("confirmed rows never re-enter", /deletion_confirmed_at is null/.test(code), true);
ok("row is locked before deciding", /for\s+update/i.test(code), true);
ok("empty search_path", (code.match(/set\s+search_path\s*=\s*''/gi) ?? []).length, 2);
ok("two revokes per function", (code.match(/revoke\s+all\s+on\s+function/gi) ?? []).length, 4);
ok("two grants, service_role only", (code.match(/grant\s+execute\s+on\s+function[^;]*service_role/gi) ?? []).length, 2);
ok("no grant to anon or authenticated", /grant\s+execute[^;]*to\s+(anon|authenticated)/i.test(code), false);

section("D. behaviour — executed against a stub registry");
const db = new PGlite();
await db.exec(`
  create table public.attachment_objects (
    id uuid primary key default gen_random_uuid(),
    object_path text not null,
    lifecycle_state text not null default 'reserved',
    physical_state text not null default 'unknown',
    physical_checked_at timestamp with time zone,
    state_changed_at timestamp with time zone not null default now(),
    deletion_confirmed_at timestamp with time zone,
    deletion_attempts integer not null default 0,
    next_deletion_attempt_at timestamp with time zone,
    deletion_dead_lettered_at timestamp with time zone
  );
`);

function extract(name) {
  const start = sql.indexOf(`create or replace function public.${name}`);
  const end = sql.indexOf("$$;", start) + 3;
  return sql.slice(start, end);
}
await db.exec(extract("recover_stuck_attachment_deletions"));
await db.exec(extract("requeue_quarantined_attachment_deletion"));
ok("both functions installed", (await db.query(
  "select count(*)::int as n from pg_proc p join pg_namespace n on n.oid = p.pronamespace where n.nspname='public' and p.proname in ('recover_stuck_attachment_deletions','requeue_quarantined_attachment_deletion')")).rows[0].n, 2);

// A failed deletion, checked two hours ago, never retried.
await db.exec(`
  insert into public.attachment_objects (object_path, lifecycle_state, physical_state, physical_checked_at, state_changed_at)
  values ('06024000-0000-4000-8000-000000000002/stuck.bin', 'deletion_queued', 'missing', now() - interval '2 hours', now() - interval '2 hours')
`);
const id = (await db.query("select id from public.attachment_objects limit 1")).rows[0].id;
async function row() {
  const r = await db.query("select lifecycle_state, physical_state, deletion_attempts, next_deletion_attempt_at, deletion_dead_lettered_at from public.attachment_objects where id = $1", [id]);
  return r.rows[0];
}
async function recover(...args) {
  const r = await db.query("select public.recover_stuck_attachment_deletions($1, $2, $3, $4) as r", args);
  return r.rows[0].r;
}

const dry = await recover(3, 900, 200, true);
ok("dry run reports the requeue", [dry.would_requeue, dry.requeued], [1, 0]);
ok("dry run writes nothing", [await row()].map((r) => [r.lifecycle_state, r.deletion_attempts]), [["deletion_queued", 0]]);

const real = await recover(3, 900, 200, false);
ok("real run requeues", [real.requeued, real.dead_lettered, real.waiting], [1, 0, 0]);
const afterRequeue = await row();
ok("lifecycle back to the claim's input", afterRequeue.lifecycle_state, "deletion_eligible");
ok("attempt counter moved", afterRequeue.deletion_attempts, 1);
ok("a next attempt is scheduled", afterRequeue.next_deletion_attempt_at !== null, true);

// The worker would now claim it, fail again, and leave it queued — simulate that, keeping the scheduled window.
await db.exec(`update public.attachment_objects set lifecycle_state = 'deletion_queued', physical_state = 'missing', physical_checked_at = now() where id = '${id}'`);
const waiting = await recover(3, 900, 200, false);
ok("inside the backoff window: no re-offer", [waiting.requeued, waiting.waiting], [0, 1]);
ok("still queued, attempts unchanged", [(await row()).lifecycle_state, (await row()).deletion_attempts], ["deletion_queued", 1]);
ok("the item says why", waiting.items[0].decision, "waiting");

// Backoff elapsed, and the budget is nearly spent: one more attempt is the last one.
await db.exec(`update public.attachment_objects set next_deletion_attempt_at = now() - interval '1 minute', deletion_attempts = 2 where id = '${id}'`);
const dead = await recover(3, 900, 200, false);
ok("budget exhausted: dead letter", [dead.dead_lettered, dead.requeued], [1, 0]);
const deadRow = await row();
ok("state is the terminal one", deadRow.lifecycle_state, "quarantined");
ok("timestamp recorded", deadRow.deletion_dead_lettered_at !== null, true);
ok("attempts stop at the budget", deadRow.deletion_attempts, 3);
ok("no further scheduling", deadRow.next_deletion_attempt_at, null);

// Terminal means terminal: running recovery again must not touch it.
const again = await recover(3, 900, 200, false);
ok("a dead letter is not re-offered", [again.requeued, again.dead_lettered, again.waiting], [0, 0, 0]);
ok("still quarantined", (await row()).lifecycle_state, "quarantined");

// The only way back, and it refuses everything else.
const wrongId = (await db.query("insert into public.attachment_objects (object_path, lifecycle_state) values ('x/y.bin','uploaded') returning id")).rows[0].id;
const refused = (await db.query("select public.requeue_quarantined_attachment_deletion($1) as r", [wrongId])).rows[0].r;
ok("refuses a non-quarantined row", [refused.requeued, refused.reason], [false, "not_quarantined"]);

const requeued = (await db.query("select public.requeue_quarantined_attachment_deletion($1) as r", [id])).rows[0].r;
ok("requeues a dead letter", requeued.requeued, true);
const back = await row();
ok("budget reset", back.deletion_attempts, 0);
ok("dead-letter timestamp cleared", back.deletion_dead_lettered_at, null);
ok("back in the queue", back.lifecycle_state, "deletion_eligible");

await db.close();

console.log(`\n${checks} checks, ${failures} FAILURES`);
if (failures > 0) process.exit(1);
