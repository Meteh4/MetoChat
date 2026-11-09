# Production retention preservation — proposed owner procedure

- **Status:** Prepared only. No invocation, deployment or validation is authorized by this file.
- **Owner sequencing (2026-11-09):** defer the synthetic-account/group fixture and related
  retention/Storage checks for now. The tasks stay open; this is not a waiver or test result.
- **Roadmap:** adapts the environment for P00-034 and informs P00-088/P00-039. Those tasks
  remain open until their respective acceptance criteria and owner evidence are satisfied.
- **Context:** the owner selected production-only validation and requires a separate explicit
  approval for every deletion, reset or hard-to-reverse operation. Earlier isolated-environment
  instructions in `retention-containment-runbook.md` are historical. The journal migration is
  not part of this procedure and must not be deployed as an incidental step.

## 1. Risk boundary

`public.retention_run()` is **not a read-only check**. Even with the Storage sweep removed, the
reviewed function deletes expired message and tombstone rows. A production invocation may therefore
permanently remove real data unrelated to the synthetic fixture. This includes side effects caused
by triggers or concurrent changes. A transaction rollback must not be assumed to undo external
side effects. Do not invoke it without separately identifying the target and affected scope and
obtaining explicit owner approval for that particular invocation. Do not change settings, disable
cron, deploy a migration, or delete objects as part of a precheck.

The last recorded production function and schedule are historical observations, not current state.
An automated cron run and other users can change the database while evidence is being collected.
If the live definition, target, privileges, prerequisites or impact are unclear, stop and report
BLOCKED; never infer safety from the migration ledger alone.

## 2. Read-only preparation

1. Confirm the production project by an owner-supplied environment alias, the query time and the
   deployed migration ledger. Do not publish credentials, raw personal data or object paths.
2. Inspect the live `public.retention_run()` definition and its hash, configuration and schedule.
   Compare the live definition with the reviewed containment migration, including grants and any
   relevant triggers; a stored hash or a string-search result alone is not a runtime test. Record
   unexpected differences and stop. Inspect expiration policy and affected-row counts without
   extracting message contents. Identify the exact consequences before requesting authorization.
3. Prepare owner-controlled synthetic accounts, an encrypted message attachment and a group photo
   through the application. Record their aliases and whether each is readable. Keep sensitive paths
   and private evidence outside Git. If the environment lacks fixtures or a second account/device,
   record BLOCKED rather than using unrelated real data as a synthetic fixture.
4. Before any invocation, obtain the owner's explicit approval for that individual operation, stating
   that it can delete expired production messages and tombstones and may affect other data. The
   previous production-only decision, prior guard deployment and this document are **not** that
   approval. Synthetic fixture creation and installation are not themselves a passed check.

## 3. Observation after separately approved execution

The owner executes only the specifically reviewed invocation, records time, actor, deployed
version/hash, exact operation and redacted result, then independently checks both synthetic objects
remain downloadable/readable. Record the retention run's status and counts and investigate any
unexpected effects. Confirm that the guarded function did not directly delete Storage catalog
rows; a count alone is not proof of physical-object state. The procedure must distinguish
pre-existing or concurrent cron activity from the approved invocation.

P00-088 additionally requires evidence from the next scheduled run, functioning tombstone cleanup,
zero Storage orphan deletions and preservation/downloadability of the specific incident objects.
One synthetic preservation observation is not sufficient to mark it passed. Any separate test that
creates or deletes a tombstone, object, account or message is itself destructive or hard to reverse
and needs its own explicit approval. Failure remains unchecked and gets an atomic fix task.

## 4. Evidence and limits

Use `manual-evidence-workflow.md`: date/time, build, device aliases, production alias, procedure,
expected/actual and a private evidence identifier. Do not include messages, keys, tokens, personal
identifiers or signed URLs in committed records or chat. Report PASS / FAIL / BLOCKED only for the
actual procedure and acceptance criterion observed. Source inspection, a migration commit, owner
approval or this document do not establish a passing test, a safe deletion worker, or M00 approval.
