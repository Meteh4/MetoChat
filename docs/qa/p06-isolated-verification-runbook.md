# P06 isolated-environment verification runbook (owner-run)

**Who runs this:** the owner, by hand, in the disposable dev project. **The agent never runs any of it.**
It exists because four P06 artifacts are written and statically parsed but have never executed anywhere,
and because a parse is structurally unable to answer the questions that decide whether they work. Each
question is listed in `docs/qa/sql-static-parse-check.md` §5 and in the headers of
`20270118120700_attachment_reference_capture.sql` (AUDIT-075) and
`20270118120800_attachment_registry_backfill.sql` (AUDIT-076). This procedure turns them into
observations.

**What it is not:** it is not production evidence, not a Storage test, not a concurrency test, and not a
substitute for P00-099 (which is about a trigger on the platform-owned `storage.objects` table — probe A
below uses a table we own, so it cannot answer that question). Nothing here erases, restores or reconciles
a byte.

**Approvals.** The owner's narrow P06 exception of 2026-11-09 covers *writing code only*. Applying these
four migrations to the dev project, and running the backfill there, are owner actions: this runbook is the
procedure, and choosing to run it is the approval. Production (`wflcfgmqwymgqnuuxwqc`) is not a target of
any step, and no step here may be repeated against it without a separate explicit decision.

---

## 0. Preconditions

| # | Precondition | How to check |
| --- | --- | --- |
| 1 | Linked project is **MetoChat-Dev** `jvgmwgzewzoruiesfqdn` | §1 |
| 2 | Stage A already applied: ledger **77**, head `20270118120300` | §1 |
| 3 | Checkout is on `arena/39eca1a8-metochat` at or after `46f32ee` and `git status` is clean | `git log --oneline -1` |
| 4 | The tree holds **82** migration files, five of them unapplied | `ls supabase/migrations/*.sql \| wc -l` |
| 5 | You have 30–45 minutes and can paste output back verbatim | — |

Read `docs/qa/isolated-test-environment-runbook.md` §2 first if you have not: it explains why a naive
`supabase db push` would install five unapproved migrations, and the four P06 files are order-dependent
(P06-003's foreign key targets P06-002's table; P06-009 and P06-004 reference both), so a partial
application fails on unresolved relations.

## 1. Verify the target and the ledger (read-only)

```bash
cat supabase/.temp/project-ref      # must print jvgmwgzewzoruiesfqdn
supabase projects list              # the linked row must be MetoChat-Dev
```

**STOP if the ref is `wflcfgmqwymgqnuuxwqc`.** That is production. Run
`supabase unlink` and link the dev project before continuing.

Then in the dashboard **SQL Editor** (dev project), read-only:

```sql
select count(*) as applied, max(version) as head
from supabase_migrations.schema_migrations;

select version();
select current_setting('server_version') as server_version;
```

Expected: `applied = 77`, `head = 20270118120300`. **Record the two version strings** — production runs
PostgreSQL 17.11, and every conclusion below is only as strong as the version parity you record here. If
the ledger is not 77/head, run Stage A of the isolated-environment runbook first and come back.

## 2. Apply the four P06 files — and not the journal

`supabase db push` would apply **five** pending files, including
`20270118120400_storage_deletion_journal.sql`. The journal is Stage B / P00-099 and is a separate
decision, so hold it out with the same technique Stage A uses:

```bash
HOLD=$(mktemp -d)
mv supabase/migrations/20270118120400_storage_deletion_journal.sql "$HOLD/"

supabase db push --dry-run     # must list exactly four: 120500, 120600, 120700, 120800
supabase db push               # applies exactly those four and records them in the ledger

mv "$HOLD"/20270118120400_storage_deletion_journal.sql supabase/migrations/
rm -rf "$HOLD"
git status --porcelain supabase/migrations/    # must print nothing
```

**If `--dry-run` lists anything other than those four, stop and send the output.** Do not push.

Then re-read the ledger:

```sql
select count(*) as applied, max(version) as head
from supabase_migrations.schema_migrations;   -- expected 81 / 20270118120800
select count(*) from public.attachment_objects;             -- expected 0
select count(*) from public.attachment_object_references;   -- expected 0
select key, value from public.attachment_lifecycle_config;  -- expected 1 row, value 'false'
```

> **Do not paste the four files into the SQL Editor instead.** Manual execution applies the objects but
> writes no ledger rows, so the next `db push` would try to apply them again and fail: neither
> `create constraint trigger` nor `alter table … add constraint` has an `IF NOT EXISTS` form. If you ever
> do paste them, insert the four version rows into `supabase_migrations.schema_migrations` yourself.

Two consequences to note now rather than discover later: the dev project no longer reproduces production
(it is four migrations ahead), so Stage A parity is gone until you build a fresh project; and P06-009's two
triggers are now attached to the live `message_attachments` table with the gate closed, so every attachment
insert registers a deferred event and every delete fires the cleanup trigger.

## 3. Probe A — deferred constraint trigger, definer rollback, revoked EXECUTE

The cheapest and most decisive test, and it needs **no** message data. It builds a throwaway table that
mirrors P06-009's construction exactly — `create constraint trigger … deferrable initially deferred`,
`security definer`, `set search_path = ''`, EXECUTE revoked from every role — and then writes to it as a
client role.

```sql
create table public.p06_probe (id int primary key, note text);

create or replace function public.p06_probe_guard()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    raise exception 'p06_probe fired: current_user=% session_user=%', current_user, session_user;
    return null;
end;
$$;

create constraint trigger p06_probe_trg
    after insert on public.p06_probe
    deferrable initially deferred
    for each row execute function public.p06_probe_guard();

revoke all on function public.p06_probe_guard() from public, anon, authenticated, service_role;

alter table public.p06_probe enable row level security;
grant select, insert on public.p06_probe to authenticated;
create policy p06_probe_all on public.p06_probe
    for all to authenticated using (true) with check (true);
```

Now the observation, as one session:

```sql
begin;
set role authenticated;
insert into public.p06_probe values (1, 'deferred probe');   -- A1: expected to SUCCEED (1 row)
commit;                                                      -- A2: expected to RAISE here
```

```sql
select count(*) from public.p06_probe;                       -- A3: expected 0
```

| # | Expected on PostgreSQL 17 | What a PASS proves |
| --- | --- | --- |
| A1 | the insert itself succeeds and reports 1 row | the check is genuinely deferred, not immediate |
| A2 | `commit` raises `p06_probe fired: current_user=postgres session_user=authenticated` | a deferred constraint trigger fires **at commit**, and it fires for a client role even though EXECUTE was revoked from that role (AUDIT-075 assumptions (a) and (b)) |
| A3 | 0 rows | the commit-time failure rolled back the **whole** transaction, including the row the client role had already inserted |
| A2 detail | `current_user` is the definer (`postgres`), `session_user` is `authenticated` | the trigger body runs in definer context — which is why the rollback question matters for P06-009's primitives |

Two two-minute variants make "deferred" distinguishable from "broken":

```sql
-- A4: same insert, but immediate in this transaction -> the error must move to the INSERT
begin;
set role authenticated;
set constraints p06_probe_trg immediate;
insert into public.p06_probe values (2, 'immediate');   -- expected: RAISES here
rollback;

-- A5: deferred and rolled back -> the trigger must NOT fire at all
begin;
set role authenticated;
insert into public.p06_probe values (3, 'rolled back');
rollback;                                                -- expected: no exception anywhere
select count(*) from public.p06_probe;                   -- expected 0
```

**Record verbatim:** whether the SQL Editor surfaces the commit-time error or reports success and swallows
it. Some consoles do swallow it, which is exactly why A3 exists — and if your console swallows it, say so,
because then "no error shown" is not evidence of anything.

If `set role authenticated` fails with `permission to set role "authenticated"`, record that instead and
stop probe A: it means the dashboard role is not a member of the client roles, and the client-role half of
assumption (b) then needs a real PostgREST call (an insert through the API with a dev JWT) rather than
`set role`.

## 4. Probe B — constraint-name conflict targets resolve, and the FK fails closed

This exercises P06-009's primitives and therefore both named conflict targets, with no message data:

```sql
-- B1: first registration
select public.register_attachment_object(
    'chat-media', 'p06-probe/b/object.bin', 'message_attachment', null,
    'application/octet-stream', 1) as first_id;

-- B2: the same call again -> must return the SAME uuid, not an error and not a second row
select public.register_attachment_object(
    'chat-media', 'p06-probe/b/object.bin', 'message_attachment', null,
    'application/octet-stream', 1) as second_id;

select count(*) from public.attachment_objects
 where bucket_id = 'chat-media' and object_path = 'p06-probe/b/object.bin';   -- B3: expected 1
```

```sql
-- B4: idempotent reference insert (run twice)
select public.attach_object_reference(
    (select id from public.attachment_objects where object_path = 'p06-probe/b/object.bin'),
    'message_attachment', 'p06-probe/b');
select public.attach_object_reference(
    (select id from public.attachment_objects where object_path = 'p06-probe/b/object.bin'),
    'message_attachment', 'p06-probe/b');

select count(*) from public.attachment_object_references
 where reference_id = 'p06-probe/b';                                          -- B5: expected 1
```

```sql
-- B6: a reference to an object that does not exist must RAISE (this is the fail-closed part)
select public.attach_object_reference(gen_random_uuid(), 'message_attachment', 'p06-probe/dangling');

-- B7: a client role must not be able to call any of this
begin;
set role authenticated;
select public.register_attachment_object(
    'chat-media', 'p06-probe/b/denied.bin', 'message_attachment', null, null, null);
rollback;                                                                     -- expected: permission denied
```

A PASS on B1–B5 means `on conflict on constraint attachment_objects_bucket_path_key` and
`on conflict on constraint attachment_object_references_key` **resolve on PostgreSQL 17** (AUDIT-075
assumption (c), and P06-004's first unknown, since its backfill uses both). The failure shape to record if
it does not resolve is `there is no unique or exclusion constraint matching the ON CONFLICT specification`.

**Record B6's exact exception text and `SQLSTATE`.** P06-010 has to turn that into a typed client failure,
so what a client will actually see through PostgREST is an input to that task, and the file header claims
the message carries only a reason token with no path, message id or account id — B6 is where that claim
gets checked.

## 5. Probe C — the backfill selects, progresses and reports honestly

This is the probe that produces P06-004's acceptance evidence ("live synthetic references are preserved").

### 5.1 Two throwaway identities

`public.profiles.id` is a foreign key into `auth.users(id)`, so synthetic identities need real auth users —
a profile row cannot be invented on its own. Either reuse what the dev project already has:

```sql
select count(*) from public.profiles;                 -- if >= 2, skip to 5.2
select id, created_at from public.profiles order by created_at limit 2;
```

or create two users in the dashboard (**Authentication → Users → Add user**, e.g.
`p06-probe-1@metochat.invalid` and `p06-probe-2@metochat.invalid`, no confirmation email). The
`handle_new_user` trigger on `auth.users` creates their `profiles` rows. **Never reuse a production
identifier**, and delete both users in §7.

### 5.2 Synthetic relational rows

Run this as the dashboard's `postgres` role, **not** as a client role: `message_attachments` has RLS
enabled with a SELECT policy for participants and **no INSERT policy**, so an `authenticated` insert would
silently affect 0 rows and the probe would look like a backfill bug.

Three BEFORE INSERT triggers on `public.messages` shape what a legal synthetic row is, and they were read
rather than assumed:

- `messages_qr_ciphertext_guard` (`20270118120000_restore_qr_e2ee.sql`) rejects any row that is not
  `is_encrypted = true` (unless `kind = 'system'` or `deleted_at` is set) — **so a plaintext synthetic
  message is impossible**, which is itself worth knowing;
- `messages_group_encryption_guard` (`20261122120000_group_message_acceptance.sql`) additionally requires
  `signature` and `group_epoch` for a **group** conversation with `group_e2ee_enabled` — and new groups
  default to enabled, so the probe uses a **direct** conversation to stay out of that path;
- `messages_refuse_blocked` (`20261025120000_user_relationships.sql`) refuses a direct message between
  users who block each other — two fresh users pass trivially.

`e2ee_content_exclusivity` then requires `body is null` with non-empty `ciphertext`, `nonce` and
`sender_key_id`, and `messages_body_by_kind` agrees. The values below are **fake ciphertext** — they only
have to be non-empty, and nothing decrypts them.

```sql
do $$
declare
    v_a    uuid;
    v_b    uuid;
    v_conv uuid;
    v_msg  uuid;
begin
    select id into v_a from public.profiles order by created_at limit 1;
    select id into v_b from public.profiles order by created_at offset 1 limit 1;
    if v_a is null or v_b is null then
        raise exception 'probe C needs two profiles (and therefore two auth.users) first';
    end if;

    insert into public.conversations (kind, direct_key, created_by)
    values ('direct', least(v_a, v_b)::text || ':' || greatest(v_a, v_b)::text, v_a)
    returning id into v_conv;

    insert into public.messages (
        conversation_id, sender_id, client_id, kind,
        is_encrypted, ciphertext, nonce, sender_key_id
    ) values (
        v_conv, v_a, gen_random_uuid(), 'image',
        true, 'p06-probe-fake-ciphertext', 'p06-probe-fake-nonce', 'p06-probe-fake-sender-key'
    ) returning id into v_msg;

    insert into public.message_attachments
        (message_id, position, storage_path, mime_type, size_bytes, thumbnail_path)
    values
        (v_msg, 0, 'p06-probe/c/primary.bin', 'application/octet-stream', 1, 'p06-probe/c/poster.bin'),
        (v_msg, 1, 'p06-probe/c/second.bin',  'application/octet-stream', 2, null);

    raise notice 'probe C: conversation=% message=%', v_conv, v_msg;
end $$;
```

**C1 — record that this insert succeeded with the gate closed.** P06-009's deferred guard is attached to
`message_attachments` right now, so a successful insert is an observation: a closed gate does not
interfere with the existing write path. Note the deferred event it registered anyway.

If any statement is rejected, **record the exception verbatim and stop** — a guard you did not expect is a
finding, not an obstacle to paper over.

### 5.3 The backfill, one row at a time

```sql
select public.attachment_backfill_status();                 -- C2: expect rows_incomplete = 2
select public.backfill_message_attachment_objects(1);       -- C3: batch of ONE attachment row
select public.backfill_message_attachment_objects(1);       -- C4: second batch
select public.backfill_message_attachment_objects(500);     -- C5: must now be a no-op
select public.attachment_backfill_status();                 -- C6: expect rows_incomplete = 0
```

| # | Expected | What a PASS proves |
| --- | --- | --- |
| C2 | `attachment_rows_total = 2`, `rows_complete = 0`, `rows_incomplete = 2`, `rows_missing_primary_object = 2`, `rows_missing_primary_reference = 0`, `rows_with_thumbnail = 1`, `rows_missing_thumbnail_object = 1`, `rows_missing_thumbnail_reference = 0`; and `registry_objects_total = 1` / `registry_physical_state_unknown = 1` — that one row is probe B's, since the report counts the whole registry, not just probe C's paths | the four-gap predicate really enumerates the incomplete rows (P06-004's second unknown) |
| C3 | `attachment_rows_processed = 1`, `objects_registered = 1` (the primary), `references_written = 1`, `thumbnail_objects_registered = 1` (the poster), `thumbnail_references_written = 1`, `batch_limit = 1`, `rows_still_incomplete = 1`, `physical_state_written = "unknown"`, `completed = false` | one batch does exactly one row's worth of work, and the poster is counted as a thumbnail rather than folded into the primary counters |
| C4 | `attachment_rows_processed = 1`, `objects_registered = 1`, `references_written = 1`, thumbnail counts 0, `rows_still_incomplete = 0`, `completed = true` | **the cursor makes progress** instead of re-selecting the first row forever (P06-004's third unknown). If C4 reports `attachment_rows_processed = 0` while C6 still shows incomplete rows, the cursor is stuck — that is a FAIL, record both JSON documents |
| C5 | `attachment_rows_processed = 0`, all counters 0, `completed = true` | idempotency: re-running is a no-op, not a duplicate |
| C6 | `attachment_rows_total = 2`, `rows_complete = 2`, `rows_incomplete = 0`, all four `rows_missing_*` counters 0, `registry_objects_total = 4` (probe B's one row plus probe C's three) and `registry_physical_state_unknown = 4` | "is the backfill finished?" is now a query, and every registered object still says the bytes are unverified |

Then check **what** was written, not just how much:

```sql
select object_path, object_class, lifecycle_state, physical_state,
       content_type, size_bytes, owner_uuid is not null as has_owner, uploaded_at
from public.attachment_objects
where object_path like 'p06-probe/c/%'
order by object_path;                                       -- C7: expect exactly 3 rows

select reference_class, reference_id
from public.attachment_object_references
where object_id in (select id from public.attachment_objects where object_path like 'p06-probe/c/%')
order by reference_class, reference_id;                     -- C8: expect exactly 3 rows
```

C7 must show: three rows, all `object_class = 'message_attachment'`, all `lifecycle_state = 'uploaded'`,
all **`physical_state = 'unknown'`**, `has_owner = true` for all three, and for `poster.bin`
`content_type` and `size_bytes` **NULL** while the other two carry the values from `message_attachments`.
C8 must show `message_attachment` for `…/0` and `…/1`, plus `message_attachment_thumbnail` for `…/0` only.

```sql
-- C9: uploaded_at must equal the MESSAGE timestamp, not the backfill time
select m.created_at as message_created_at, o.object_path, o.uploaded_at,
       o.uploaded_at = m.created_at as matches_message
from public.attachment_objects o
join public.message_attachments a on a.storage_path = o.object_path or a.thumbnail_path = o.object_path
join public.messages m on m.id = a.message_id
where o.object_path like 'p06-probe/c/%';                   -- expect matches_message = true everywhere
```

```sql
-- C10: SECURITY DEFINER with an empty search_path, called by the role that will really call it
begin;
set role service_role;
select public.backfill_message_attachment_objects(10);      -- expected: succeeds, all counters 0
select public.attachment_backfill_status();                 -- expected: succeeds
commit;

-- C11: a client role must be refused outright
begin;
set role authenticated;
select public.attachment_backfill_status();                 -- expected: permission denied for function
rollback;
```

A failure in C10 shaped like `relation "public.message_attachments" does not exist` or any `search_path`
error means the schema qualification inside the function is wrong — record it verbatim; that is P06-004's
fourth unknown failing.

### 5.4 Preservation, stated plainly

C3–C9 together are the observation P06-004's acceptance asks for: two live synthetic attachment rows
existed, the backfill ran, and afterwards both rows are still there (`select count(*) from
public.message_attachments where storage_path like 'p06-probe/c/%';` → 2) with their references
represented. Nothing was deleted, and no object that lacks a relational reference was registered — the
bucket was never enumerated, so `p06-probe/b/object.bin` from probe B is the only other registry row and it
got there through an explicit call, not through a guess.

## 6. Probe D — the guard in force (optional, and it does not close P06-009)

Only in the dev project, and revert the gate afterwards. This observes the mechanism P06-009 wrote; it does
**not** satisfy P06-009's acceptance, because that is about `public.send_message` capturing in the same
transaction, which still does not happen.

```sql
update public.attachment_lifecycle_config
   set value = 'true', updated_at = now()
 where key = 'attachment_reference_guard_enabled';
select key, value from public.attachment_lifecycle_config;   -- D0: expected 'true'
```

```sql
-- D1: an UNREGISTERED path must be refused at commit
begin;
insert into public.message_attachments (message_id, position, storage_path, mime_type, size_bytes)
select id, 2, 'p06-probe/d/unregistered.bin', 'application/octet-stream', 3
from public.messages where is_encrypted and ciphertext = 'p06-probe-fake-ciphertext';
commit;                                                      -- expected: RAISES at commit

select count(*) from public.message_attachments
 where storage_path = 'p06-probe/d/unregistered.bin';        -- D2: expected 0
```

```sql
-- D3: a REGISTERED + REFERENCED path must be accepted
begin;
select public.register_attachment_object(
    'chat-media', 'p06-probe/d/registered.bin', 'message_attachment', null,
    'application/octet-stream', 4);
select public.attach_object_reference(
    (select id from public.attachment_objects where object_path = 'p06-probe/d/registered.bin'),
    'message_attachment',
    (select id::text || '/4' from public.messages
      where is_encrypted and ciphertext = 'p06-probe-fake-ciphertext'));
insert into public.message_attachments (message_id, position, storage_path, mime_type, size_bytes)
select id, 4, 'p06-probe/d/registered.bin', 'application/octet-stream', 4
from public.messages where is_encrypted and ciphertext = 'p06-probe-fake-ciphertext';
commit;                                                      -- expected: succeeds

select count(*) from public.message_attachments
 where storage_path = 'p06-probe/d/registered.bin';          -- D4: expected 1
```

**Record D1's exception text and `SQLSTATE` verbatim.** The header claims it contains a reason token
(`missing_registry`, `deletable_state`, `missing_reference`) and never a path, message id or account id,
because a trigger's `raise` reaches the client through PostgREST — D1 is where that privacy claim is
checked, and P06-010 needs the exact string.

Then put the gate back and prove it:

```sql
update public.attachment_lifecycle_config
   set value = 'false', updated_at = now()
 where key = 'attachment_reference_guard_enabled';
select key, value from public.attachment_lifecycle_config;   -- D5: expected 'false'
```

Note also that D1 shows the *deferred* trigger refusing at commit, which is the behaviour probe A
established in isolation — so if A passed and D1 fails, the difference is in P06-009's function body, not
in the deferral mechanism.

## 7. Cleanup (dev project only)

```sql
drop table if exists public.p06_probe;
drop function if exists public.p06_probe_guard();

-- attachment_objects has NO delete grant for any role by design, so this only works as the dashboard's
-- postgres role (the table owner). That asymmetry is intentional and worth recording: no application role
-- can clean the registry.
delete from public.attachment_object_references
 where object_id in (select id from public.attachment_objects where object_path like 'p06-probe/%');
delete from public.attachment_objects where object_path like 'p06-probe/%';
delete from public.message_attachments where storage_path like 'p06-probe/%';
delete from public.messages where ciphertext = 'p06-probe-fake-ciphertext';
delete from public.conversations where direct_key is not null and kind = 'direct'
  and created_by in (select id from public.profiles where id in (
      select id from auth.users where email like 'p06-probe-%@metochat.invalid'));
```

Then delete the two throwaway users in the dashboard (**Authentication → Users**), which cascades to their
`profiles` rows, and confirm:

```sql
select count(*) from public.attachment_objects;             -- expected 0
select count(*) from public.attachment_object_references;   -- expected 0
select count(*) from public.message_attachments;            -- expected whatever it was before §5
select key, value from public.attachment_lifecycle_config;  -- expected 'false'
```

**The four P06 migrations stay applied.** Removing them is not part of this runbook; the dev project is now
four ahead of production, and if you need production parity again, create a fresh project and re-run
Stage A. Do not "fix" the divergence by deleting ledger rows.

## 8. Send this back

Copy the table below into the reply, with the observed column filled in and the JSON documents from C3,
C4, C5, C2 and C6 pasted verbatim underneath it.

| # | Question | Expected | Observed | PASS/FAIL |
| --- | --- | --- | --- | --- |
| 1 | Ledger before §2 | 77 / `20270118120300` | | |
| 2 | `--dry-run` listed exactly four files | 120500, 120600, 120700, 120800 | | |
| 3 | Ledger after §2 | 81 / `20270118120800` | | |
| 4 | Server version | recorded | | |
| A1 | Deferred insert succeeds | 1 row | | |
| A2 | Commit raises, definer context | `current_user=postgres`, `session_user=authenticated` | | |
| A3 | Rolled back | 0 rows | | |
| A4 | Immediate variant raises at insert | exception | | |
| A5 | Rollback variant never fires | no exception, 0 rows | | |
| B1–B3 | Register is idempotent | same uuid twice, 1 row | | |
| B4–B5 | Reference is idempotent | 1 row after two calls | | |
| B6 | Dangling reference fails closed | exception text + SQLSTATE | | |
| B7 | Client role refused | permission denied | | |
| C1 | Synthetic rows inserted with gate closed | 2 attachment rows | | |
| C2 | Status before backfill | `rows_incomplete = 2` | | |
| C3 | Batch of one | JSON pasted | | |
| C4 | Second batch progresses | JSON pasted, `completed = true` | | |
| C5 | Third call is a no-op | all counters 0 | | |
| C6 | Status after backfill | `rows_incomplete = 0` | | |
| C7 | Registry contents | 3 rows, `physical_state = 'unknown'`, poster metadata NULL | | |
| C8 | References written | 3 rows, thumbnail only for position 0 | | |
| C9 | `uploaded_at` provenance | `matches_message = true` | | |
| C10 | `service_role` can call both functions | succeeds | | |
| C11 | `authenticated` cannot | permission denied | | |
| D0/D5 | Gate opened then closed | `true` then `false` | | |
| D1/D2 | Unregistered path refused at commit | exception text + SQLSTATE, 0 rows | | |
| D3/D4 | Registered path accepted | 1 row | | |
| 7 | Cleanup counts | all zero / gate `false` | | |

## 9. What a full PASS does and does not establish

**It would establish**, in a dev project on the recorded PostgreSQL version: that a deferred constraint
trigger fires at commit and rolls the whole transaction back; that revoking EXECUTE does not stop it firing
for a client role; that both named conflict targets resolve; that the backfill's four-gap predicate
enumerates incomplete rows and its cursor makes progress; that `SECURITY DEFINER` with an empty
`search_path` works for `service_role` and is refused for client roles; that the registry rows carry
`physical_state = 'unknown'` and a message-derived `uploaded_at`; and that the guard refuses an
unregistered path and accepts a registered one when the gate is open. On that evidence **P06-004's box can
be checked** in a later commit, citing this output, because its acceptance ("live synthetic references are
preserved and unknown objects are not guessed into deletion") would then have been observed rather than
argued.

**It would not establish:** anything about production, whose ledger would still be 77 with none of these
objects; anything about Storage, since no bytes exist behind these paths and no worker or Storage API call
is involved — `physical_state` stays `unknown` and nothing here can advance it; concurrency, since two
simultaneous backfill runs and the registration race in `register_attachment_object` need a second session;
P00-099, which is about a trigger on the platform-owned `storage.objects`; or P06-009's acceptance, because
`send_message` still does not capture. It does not fix the three INC-002 erasure paths
(P06-036/P06-038/P06-061), does not meet SR-21, and does not move ADR 0070 off **Proposed**.

**A FAIL is also a result.** Record it and stop; do not patch a migration in place to make a probe pass.
Migrations in this repository are immutable, so a defect found here becomes a new reviewed migration and a
new audit entry — and the four files stay unapplied in production either way.
