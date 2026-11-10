# P06 isolated-environment verification runbook (owner-run)

**Who runs this:** the owner, by hand, in the disposable dev project. **The agent never runs any of it.**
It exists because six P06 artifacts are written and statically parsed but have never executed anywhere,
and because a parse is structurally unable to answer the questions that decide whether they work. Each
question is listed in `docs/qa/sql-static-parse-check.md` §5 and in the headers of
`20270118120700_attachment_reference_capture.sql` (AUDIT-075),
`20270118120800_attachment_registry_backfill.sql` (AUDIT-076),
`20270118120900_group_photo_registration.sql` (AUDIT-077) and
`20270118121000_remaining_media_class_registration.sql` (AUDIT-078). This procedure turns them into
observations.

**What it is not:** it is not production evidence, not a Storage test, not a concurrency test, and not a
substitute for P00-099 (which is about a trigger on the platform-owned `storage.objects` table — probe A
below uses a table we own, so it cannot answer that question). Nothing here erases, restores or reconciles
a byte.

**Approvals.** The owner's narrow P06 exception of 2026-11-09 covers *writing code only*. Applying these
six migrations to the dev project, and running any of the three backfills there, are owner actions: this
runbook is the procedure, and choosing to run it is the approval. Production (`wflcfgmqwymgqnuuxwqc`) is not a target of
any step, and no step here may be repeated against it without a separate explicit decision.

---

## 0. Preconditions

| # | Precondition | How to check |
| --- | --- | --- |
| 1 | Linked project is **MetoChat-Dev** `jvgmwgzewzoruiesfqdn` | §1 |
| 2 | Stage A already applied: ledger **77**, head `20270118120300` | §1 |
| 3 | Checkout is on `arena/39eca1a8-metochat` at or after the P06-006 commit and `git status` is clean | `git log --oneline -1` |
| 4 | The tree holds **84** migration files, seven of them unapplied | `ls supabase/migrations/*.sql \| wc -l` |
| 5 | You have 45–60 minutes and can paste output back verbatim | — |

Read `docs/qa/isolated-test-environment-runbook.md` §2 first if you have not: it explains why a naive
`supabase db push` would install seven unapproved migrations, and the six P06 files are order-dependent
(P06-003's foreign key targets P06-002's table; P06-009 and P06-004 reference both; P06-005 and P06-006 each
need all four), so a partial application fails on unresolved relations, functions or columns.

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

## 2. Apply the six P06 files — and not the journal

`supabase db push` would apply **seven** pending files, including
`20270118120400_storage_deletion_journal.sql`. The journal is Stage B / P00-099 and is a separate
decision, so hold it out with the same technique Stage A uses:

```bash
HOLD=$(mktemp -d)
mv supabase/migrations/20270118120400_storage_deletion_journal.sql "$HOLD/"

supabase db push --dry-run     # must list exactly six: 120500, 120600, 120700, 120800, 120900, 121000
supabase db push               # applies exactly those six and records them in the ledger

mv "$HOLD"/20270118120400_storage_deletion_journal.sql supabase/migrations/
rm -rf "$HOLD"
git status --porcelain supabase/migrations/    # must print nothing
```

**If `--dry-run` lists anything other than those six, stop and send the output.** Do not push.

Then re-read the ledger:

```sql
select count(*) as applied, max(version) as head
from supabase_migrations.schema_migrations;   -- expected 83 / 20270118121000
select count(*) from public.attachment_objects;             -- expected 0
select count(*) from public.attachment_object_references;   -- expected 0
select key, value from public.attachment_lifecycle_config;  -- expected 1 row, value 'false'
```

> **Do not paste the six files into the SQL Editor instead.** Manual execution applies the objects but
> writes no ledger rows, so the next `db push` would try to apply them again and fail: neither
> `create constraint trigger` nor `alter table … add constraint` has an `IF NOT EXISTS` form. If you ever
> do paste them, insert the six version rows into `supabase_migrations.schema_migrations` yourself.

Four consequences to note now rather than discover later: the dev project no longer reproduces production
(it is six migrations ahead), so Stage A parity is gone until you build a fresh project; P06-009's two
triggers are now attached to the live `message_attachments` table with the gate closed, so every attachment
insert registers a deferred event and every delete fires the cleanup trigger; P06-005's trigger is
attached to the live `conversations` table, reading the same closed gate on every conversation INSERT —
including direct chats — and on every `group_photo_path` UPDATE; and P06-006 attaches **five** more triggers
to the two hottest tables in the schema, so from this point on every `messages` INSERT/UPDATE/DELETE and
every `profiles` INSERT/UPDATE performs one extra indexed lookup of the closed gate. §6b.3 is the step that
proves the gate really silences all five.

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

## 6a. Probe E — group-photo capture and backfill (P06-005)

This is the probe that produces P06-005's acceptance evidence ("group photos no longer depend on an
unrelated message-attachment row for lifetime"). It observes four things a parser cannot: that a
`SECURITY DEFINER` **trigger** with an empty `search_path` may read `storage.objects` and call
`storage.foldername`; that P06-009's two primitives are callable from inside it although EXECUTE was
revoked from every client role; that an `AFTER` trigger on `conversations` fires at all for a row updated
by the dashboard role; and that the drop-then-attach ordering really leaves one reference per
conversation.

Run it **after** §6, so the gate is closed again when you start. Everything here runs as the dashboard
`postgres` role unless a step says otherwise, because `conversations` has RLS and an `authenticated`
update from a session that is not a participant would silently affect 0 rows.

### 6a.1 Baseline, before any fixture

```sql
select key, value from public.attachment_lifecycle_config;  -- expected 'false' (§6 D5 closed it)
select public.group_photo_backfill_status();                -- E0: RECORD THIS JSON as BASE
```

The dev project may already contain real group conversations with photos, so **every expectation below is
a delta against BASE**, not an absolute. Paste E0's JSON verbatim.

### 6a.2 Fixtures, created with the gate CLOSED

Three group conversations, two participants each (the two profiles from §5.1), and four catalog rows in
`chat-media`. The paths follow the real format `set_group_photo` enforces —
`<conversation_id>/<user_id>/<photo_id>/group-photo.jpg`, three folder segments — so segment 2 is the
uploader, which is where the trigger derives `owner_uuid` from.

```sql
do $$
declare
    v_a uuid; v_b uuid;
    v_g uuid; v_g1 uuid; v_g2 uuid; v_g3 uuid;
    v_i int;
    v_paths text[] := array[null,null,null,null];
begin
    select id into v_a from public.profiles order by created_at limit 1;
    select id into v_b from public.profiles order by created_at offset 1 limit 1;
    if v_a is null or v_b is null then
        raise exception 'probe E needs the two profiles from section 5.1';
    end if;

    for v_i in 1..3 loop
        insert into public.conversations (kind, title, created_by)
        values ('group', 'p06-probe-e' || v_i, v_a)
        returning id into v_g;
        -- There is no admins table: `role` is a column on conversation_participants with
        -- check (role in ('admin','member')), default 'member'
        -- (20261015120400_group_conversations.sql:12-14), and set_group_photo requires 'admin'
        -- (20261015120800_group_photos_and_membership_events.sql:31-37).
        insert into public.conversation_participants (conversation_id, user_id, role)
        values (v_g, v_a, 'admin'), (v_g, v_b, 'member');
        if v_i = 1 then v_g1 := v_g; elsif v_i = 2 then v_g2 := v_g; else v_g3 := v_g; end if;
    end loop;

    -- Four catalog rows, owned by v_a, image metadata, sizes set_group_photo would accept.
    v_paths[1] := v_g1::text || '/' || v_a::text || '/p06-probe-e1/group-photo.jpg';
    v_paths[2] := v_g2::text || '/' || v_a::text || '/p06-probe-e2/group-photo.jpg';
    v_paths[3] := v_g3::text || '/' || v_a::text || '/p06-probe-e3/group-photo.jpg';
    v_paths[4] := v_g3::text || '/' || v_a::text || '/p06-probe-e4/group-photo.jpg';

    for v_i in 1..4 loop
        insert into storage.objects (bucket_id, name, owner_id, metadata)
        values ('chat-media', v_paths[v_i], v_a::text,
                jsonb_build_object('mimetype', 'image/png', 'size', 1000 + v_i));
    end loop;

    -- Two photos set WITH THE GATE CLOSED: these are the backfill's targets.
    update public.conversations set group_photo_path = v_paths[1] where id = v_g1;
    update public.conversations set group_photo_path = v_paths[2] where id = v_g2;

    raise notice 'probe E: g1=% g2=% g3=% owner=%', v_g1, v_g2, v_g3, v_a;
end $$;
```

**E1 — if any of those inserts is refused, record the message verbatim.** `storage.objects` is a
platform-owned table with its own policies; the SQL Editor role normally writes it, but if a policy or
trigger refuses, the fallback is to run the rest of probe E with **no** catalog rows at all. Then E4
legitimately expects `content_type` and `size_bytes` NULL and `uploaded_at = now()` — the trigger's
metadata read is written to tolerate absence. That fallback still proves capture, ordering, owner
derivation and the gate; it does not prove the metadata copy, and you should say which of the two you ran.

### 6a.3 The closed gate is a closed gate

```sql
select count(*) from public.attachment_objects
 where object_path like '%p06-probe-e%';                       -- E2: expected 0
select count(*) from public.attachment_object_references
 where reference_class = 'conversation_group_photo'
   and object_id in (select id from public.attachment_objects
                      where object_path like '%p06-probe-e%'); -- E3: expected 0
```

**E2/E3 are the most important numbers in this probe.** The two `UPDATE`s above are exactly what
`set_group_photo` does to the column, and nothing was registered — that is the claim in the file header
that applying it changes no behaviour until the gate is opened. If either count is non-zero, the gate is
not closed or the trigger is not gated, and that is a finding: stop and report it.

### 6a.4 Live capture, gate open

```sql
update public.attachment_lifecycle_config
   set value = 'true', updated_at = now()
 where key = 'attachment_reference_guard_enabled';
select key, value from public.attachment_lifecycle_config;      -- E4: expected 'true'
```

```sql
-- E5: first photo on G3, captured live
update public.conversations
   set group_photo_path = (select name from storage.objects
                            where bucket_id = 'chat-media' and name like '%p06-probe-e3%')
 where title = 'p06-probe-e3';

select o.object_path, o.object_class, o.lifecycle_state, o.physical_state,
       o.content_type, o.size_bytes, o.owner_uuid,
       o.uploaded_at = so.created_at as uploaded_matches_catalog
from public.attachment_objects o
join storage.objects so on so.bucket_id = o.bucket_id and so.name = o.object_path
where o.object_path like '%p06-probe-e3%';
```

| # | Expected | What a PASS proves |
| --- | --- | --- |
| E5 row | `object_class = 'group_photo'`, `lifecycle_state = 'uploaded'`, `physical_state = 'unknown'`, `content_type = 'image/png'`, `size_bytes = 1003`, `uploaded_matches_catalog = true` | the definer trigger may read `storage.objects` metadata and `created_at` with `search_path = ''`, and a catalog row is still **not** treated as proof of bytes |
| E5 owner | `owner_uuid` equals the §5.1 first profile's id | segment 2 of the path is the uploader, derived without a catalog lookup and without the session |

```sql
-- E6: replacement. The old reference must be dropped, the old OBJECT must survive.
update public.conversations
   set group_photo_path = (select name from storage.objects
                            where bucket_id = 'chat-media' and name like '%p06-probe-e4%')
 where title = 'p06-probe-e3';

select o.object_path, o.lifecycle_state,
       (select count(*) from public.attachment_object_references r
         where r.object_id = o.id) as reference_count
from public.attachment_objects o
where o.object_path like '%p06-probe-e%'
order by o.object_path;
```

| # | Expected | What a PASS proves |
| --- | --- | --- |
| E6 rows | two rows: `…e3` with `reference_count = 0` and `lifecycle_state = 'uploaded'`; `…e4` with `reference_count = 1` | dropping a reference is **not** deletion permission: the replaced object keeps its registry row and its state, and only this class+subject was touched |
| E6 ordering | exactly one reference for G3, pointing at `…e4` | the drop runs before the attach — both share the subject `<conversation_id>`, so the reverse order would have deleted the reference just written |

### 6a.5 Optional: the real writer path

E5/E6 update the column directly, which is what `set_group_photo` ends up doing; the trigger sees the same
row transition either way. Driving the RPC as a client role additionally proves the capture happens inside
the same transaction as a real group-photo change:

```sql
begin;
set role authenticated;
-- `SET x = <expression>` is not valid SQL (SET takes a literal), so this uses set_config with
-- is_local = true: the claim lives only inside this transaction.
select set_config('request.jwt.claims', json_build_object(
    'sub', (select id::text from public.profiles order by created_at limit 1),
    'role', 'authenticated')::text, true);
select public.set_group_photo(
    (select id from public.conversations where title = 'p06-probe-e3'),
    (select name from storage.objects where name like '%p06-probe-e4%'));
commit;
select count(*) from public.attachment_object_references
 where reference_class = 'conversation_group_photo'
   and reference_id = (select id::text from public.conversations
                        where title = 'p06-probe-e3');   -- E7: expected 1 (unchanged, idempotent)
```

Setting the **same** path again is the point: the trigger's `is distinct from` test means no churn, and the
reference count stays 1. If `set role authenticated` is refused (as §3 warns it may be), record that and
skip E7 — E5/E6 already cover the mechanism.

### 6a.6 The backfill, one conversation at a time

```sql
select public.group_photo_backfill_status();          -- E8: rows_incomplete = BASE + 2, rows_missing_object = BASE + 2
select public.backfill_group_photo_objects(1);        -- E9: batch of ONE conversation
select public.backfill_group_photo_objects(1);        -- E10: second batch
select public.backfill_group_photo_objects(500);      -- E11: must now be a no-op
select public.group_photo_backfill_status();          -- E12: rows_incomplete = BASE
```

| # | Expected | What a PASS proves |
| --- | --- | --- |
| E8 | `group_conversations_with_photo = BASE + 3`, `rows_complete = BASE_complete + 1`, `rows_incomplete = BASE + 2`, `rows_missing_object = BASE + 2`, `rows_missing_reference = 0` | the two-gap predicate really enumerates the conversations whose photo was never captured |
| E9 | `conversations_processed = 1`, `objects_registered = 1`, `references_written = 1`, `rows_still_incomplete = BASE + 1`, `physical_state_written = 'unknown'`, `catalog_read = false`, `completed = false` | the cursor takes exactly one row and reports honestly |
| E10 | `rows_still_incomplete = BASE`, and `completed = true` **only if BASE was 0** — otherwise `false`, which is correct and not a defect | progress, not re-selection of the same row |
| E11 | `conversations_processed = 0`, `objects_registered = 0`, `references_written = 0`, `rows_still_incomplete = BASE` | idempotency: a completed backfill does nothing |
| E12 | `rows_incomplete = BASE`, `registry_group_photo_objects = BASE_objects + 4`, `registry_group_photo_references = BASE_refs + 3`, `registry_group_photo_physical_unknown` up by 4 | the report counts the whole class, and every registered photo is `unknown` — no Storage call was made anywhere in this probe |

### 6a.7 Provenance: the two paths must differ

```sql
select o.object_path,
       o.content_type, o.size_bytes, o.owner_uuid,
       o.uploaded_at = c.created_at          as uploaded_equals_conversation_created,
       o.uploaded_at = so.created_at         as uploaded_equals_catalog_created
from public.attachment_objects o
join public.conversations c on c.group_photo_path = o.object_path
left join storage.objects so on so.bucket_id = o.bucket_id and so.name = o.object_path
where o.object_path like '%p06-probe-e%'
order by o.object_path;
```

**E13:** the two backfilled rows (`…e1`, `…e2`) must show `content_type`/`size_bytes` NULL and
`uploaded_equals_conversation_created = true`; the live-captured row (`…e4`) must show `image/png`, a size,
and `uploaded_equals_catalog_created = true`. That single query separates the two design decisions the
header argues for: the capture path copies what `set_group_photo` already validated, the backfill admits it
knows nothing about metadata and uses `conversations.created_at` as a **lower bound** rather than `now()`,
which would fabricate a date.

### 6a.8 Close the gate

```sql
update public.attachment_lifecycle_config
   set value = 'false', updated_at = now()
 where key = 'attachment_reference_guard_enabled';
select key, value from public.attachment_lifecycle_config;      -- E14: expected 'false'
```

### 6a.9 The gap this probe will NOT show, and you should still record

Nothing here registers a photo that was **replaced before the gate was ever opened**: once the conversation
row points elsewhere, no relational row mentions the old path, so the backfill cannot see it. In the dev
project that is harmless; in production it is precisely INC-001 §2.7's category — catalog objects nobody
claims. Say so in the reply rather than letting a full PASS imply otherwise.

## 6b. Probe F — the four remaining media classes (P06-006)

This is the probe that produces P06-006's acceptance evidence ("each class has a reference owner and a
cleanup rule"). It is deliberately **not** a repeat of probe E: P06-005 answered whether a gated definer
trigger can register an object on a live table. Probe F answers four questions that only execution can
answer, because P06-006's five triggers sit on the two hottest tables in the schema and because two of its
classes hold the object identity **inside a URL** rather than in a path column:

1. Does the URL discriminator recognise *this* project's public URL shape, and does it correctly refuse to
   invent an object identity for a URL that is not ours (F9)? This is the most important observation here:
   if the marker string is wrong, nothing is ever registered and P06-006 is silently useless; if it is too
   loose, a third-party image gets a registry row nobody can ever delete.
2. Do the five AFTER triggers fire at all for the columns production actually writes — `messages.link_preview`
   is written by the `unfurl-link` worker through a **service-role UPDATE**
   (`supabase/functions/unfurl-link/index.ts:1958,1971`), and `dsar_export_jobs.storage_path` by the
   `export-user-data` function (`supabase/functions/export-user-data/index.ts:814`), never by a DB function?
3. Does the drop-then-attach ordering hold on **five** holders at once, including the case where one object
   has two holders (`link_preview_cache` and `link_preview_message`) — the situation
   `purge_expired_link_previews` handles today with two hand-written `not exists` guards
   (`20261106120100_link_preview_hardening.sql:79-93`)?
4. Does the deliberately **asymmetric** failure behaviour hold: a hard error for avatar / sticker / DSAR when
   the object is already in a deletable state, and a silent skip for both link-preview holders, so a
   decorative thumbnail can never fail a message send (F10)?

Run it **after** §6a, so the gate is closed again when you start. Everything runs as the dashboard `postgres`
role: `profiles`, `messages`, `sticker_pack_items` and `link_preview_cache` all have RLS, and an
`authenticated` write from a session that is not a participant would silently affect 0 rows.

> **Fixtures are shaped by constraints that were read, not guessed**, and two of them are worth knowing
> before you run anything: a synthetic message must be **encrypted** (`messages_qr_ciphertext_guard` rejects
> any row that is not `is_encrypted = true`, and `e2ee_content_exclusivity` then requires `body is null` with
> non-empty `ciphertext`, `nonce` and `sender_key_id` — §5.2 already records this); and a `link_preview`
> additionally requires `kind = 'text'`, `deleted_at is null`, `link_preview_suppressed = false` and both a
> `url` and a `domain` key (`messages_link_preview_shape`). `sticker_pack_items.storage_path` is CHECKed to
> be exactly `<user_id>/<pack_id>/<item_id>.png|.webp`
> (`20261015120300_sticker_library_backup.sql:53-56`), and a DSAR `storage_path` is
> `<user_id>/<job_id>/<file_name>` (`supabase/functions/export-user-data/index.ts:814`), so neither fixture
> can carry a `p06-probe-f` marker in its path — cleanup in §7 therefore matches those two by their holder
> rows instead.

### 6b.1 Baseline, before any fixture

```sql
select key, value from public.attachment_lifecycle_config
 where key = 'attachment_reference_guard_enabled';   -- expected 'false' (§6a.8 closed it)
select public.remaining_media_class_backfill_status();   -- F0: RECORD THIS JSON as BASE-F
```

The dev project already contains real profiles, sticker items and possibly real previews, so **every
expectation below is a delta against BASE-F**, not an absolute. Paste F0's JSON verbatim. The two keys that
matter most as a baseline are `avatar.holder_rows_with_external_url` and
`link_preview_message.holder_rows_with_external_url`: they count rows whose URL is **not** ours, and they
must never turn into registry rows.

### 6b.2 Fixtures, created with the gate CLOSED

Two throwaway identities from §5.1, two catalog rows so the avatar/preview captures have metadata to copy,
six holder rows written while the gate is closed (these are the backfill's targets), and two external-URL
controls.

```sql
create table if not exists public.p06_probe_f (k text primary key, v text);

do $$
declare
    v_a uuid; v_b uuid; v_conv uuid; v_msg uuid; v_msg2 uuid;
    v_pack uuid; v_item uuid; v_job uuid;
    v_old_avatar text; v_now_millis bigint;
    v_base text;      -- the project's public storage base URL, e.g. https://<ref>.supabase.co
    v_av1 text; v_av2 text; v_thumb text; v_zip text;
    v_preview jsonb;
begin
    select id into v_a from public.profiles order by created_at limit 1;
    select id into v_b from public.profiles order by created_at offset 1 limit 1;
    if v_a is null or v_b is null then
        raise exception 'probe F needs the two profiles from section 5.1';
    end if;

    -- EDIT THIS to your dev project: select current_setting('request.headers', true) is not reliable in the
    -- SQL Editor, so read it from any existing avatar_url, or paste it from the dashboard (Project Settings
    -- -> API -> Project URL). Everything below derives from it.
    v_base := coalesce(
        (select left(avatar_url, position('/storage/v1/object/public/' in avatar_url) - 1)
           from public.profiles where avatar_url like '%/storage/v1/object/public/%' limit 1),
        'https://REPLACE-ME.supabase.co');
    if v_base like '%REPLACE-ME%' then
        raise exception 'probe F: set v_base to your dev project URL (no avatar_url in this project to copy)';
    end if;
    insert into public.p06_probe_f (k, v) values ('base', v_base)
    on conflict (k) do update set v = excluded.v;

    -- Keep the real avatar so §7 can restore it: this probe overwrites v_a's and v_b's avatar_url.
    select avatar_url into v_old_avatar from public.profiles where id = v_a;
    insert into public.p06_probe_f (k, v) values ('avatar_old_a', coalesce(v_old_avatar, ''))
    on conflict (k) do update set v = excluded.v;
    select avatar_url into v_old_avatar from public.profiles where id = v_b;
    insert into public.p06_probe_f (k, v) values ('avatar_old_b', coalesce(v_old_avatar, ''))
    on conflict (k) do update set v = excluded.v;
    -- the probe conversation gets no marker of its own, so §7 needs its id

    -- Client avatar format is '<user id>/<photo id>.jpg' (core/data/.../user/AvatarPathTest.kt:12-21),
    -- so the marker goes in the file name, which keeps both realism and cleanup possible.
    v_av1   := v_a::text || '/p06-probe-f-avatar-1.jpg';
    v_av2   := v_a::text || '/p06-probe-f-avatar-2.jpg';
    v_thumb := 'p06-probe-f-thumb-1.png';

    -- Two catalog rows: avatars metadata is read from here (the trigger copies mimetype/size/created_at),
    -- the preview thumbnail likewise. If these inserts are refused, see the note after this block.
    insert into storage.objects (bucket_id, name, owner_id, metadata)
    values ('avatars', v_av1, v_a::text, jsonb_build_object('mimetype', 'image/jpeg', 'size', 1100)),
           ('avatars', v_av2, v_a::text, jsonb_build_object('mimetype', 'image/jpeg', 'size', 1200)),
           ('link-previews', v_thumb, null, jsonb_build_object('mimetype', 'image/png', 'size', 900));

    -- (1) avatar holder row, gate closed -> backfill target
    update public.profiles
       set avatar_url = v_base || '/storage/v1/object/public/avatars/' || v_av1
     where id = v_a;

    -- (2) sticker pack + item, gate closed. storage_path is CHECKed to <user>/<pack>/<item>.png
    v_now_millis := (extract(epoch from now()) * 1000)::bigint;
    insert into public.sticker_packs (id, user_id, name, created_at_millis, updated_at_millis)
    values (gen_random_uuid(), v_a, 'p06-probe-f-pack', v_now_millis, v_now_millis)
    returning id into v_pack;
    v_item := gen_random_uuid();
    insert into public.sticker_pack_items
        (id, user_id, pack_id, name, storage_path, mime_type, size_bytes, position, updated_at_millis)
    values (v_item, v_a, v_pack, 'p06-probe-f sticker',
            v_a::text || '/' || v_pack::text || '/' || v_item::text || '.png',
            'image/png', 4096, 0, v_now_millis);
    insert into storage.objects (bucket_id, name, owner_id, metadata)
    values ('sticker-library', v_a::text || '/' || v_pack::text || '/' || v_item::text || '.png',
            v_a::text, jsonb_build_object('mimetype', 'image/png', 'size', 4096));

    -- (3) DSAR job, gate closed. status must be one of pending/processing/ready/expired/failed —
    --     there is no 'completed' in this schema (20261031120000_dsar_data_export.sql:37).
    v_job := gen_random_uuid();
    insert into public.dsar_export_jobs
        (id, user_id, delivery_method, status, storage_path, file_name, size_bytes, completed_at, expires_at)
    values (v_job, v_a, 'in_app', 'ready',
            v_a::text || '/' || v_job::text || '/p06-probe-f-export.zip',
            'p06-probe-f-export.zip', 2048,
            now() - interval '1 hour', now() + interval '6 days');

    -- (4) an encrypted text message carrying our thumbnail, and (5) the cache row for the same URL:
    --     one object, two holders. link_preview requires kind='text' and both 'url' and 'domain'.
    insert into public.conversations (kind, direct_key, created_by)
    values ('direct', least(v_a, v_b)::text || ':' || greatest(v_a, v_b)::text, v_a)
    returning id into v_conv;
    insert into public.p06_probe_f (k, v) values ('conv', v_conv::text)
    on conflict (k) do update set v = excluded.v;

    v_preview := jsonb_build_object(
        'url', 'https://example.com/p06-probe-f',
        'domain', 'example.com',
        'title', 'p06 probe f',
        'image_url', v_base || '/storage/v1/object/public/link-previews/' || v_thumb);

    insert into public.messages
        (id, conversation_id, sender_id, client_id, kind, is_encrypted,
         ciphertext, nonce, sender_key_id, link_preview)
    values (gen_random_uuid(), v_conv, v_a, gen_random_uuid(), 'text', true,
            'p06-probe-f-fake-ciphertext', 'p06-probe-f-fake-nonce', 'p06-probe-f-fake-sender-key',
            v_preview)
    returning id into v_msg;

    insert into public.link_preview_cache (url_hash, normalized_url, status, preview, expires_at)
    values (encode(extensions.digest(convert_to('https://example.com/p06-probe-f', 'UTF8'), 'sha256'), 'hex'),
            'https://example.com/p06-probe-f', 'ready', v_preview, now() + interval '7 days');

    -- (6) external-URL controls: an OAuth avatar and a third-party preview image. Both pass their own
    --     column CHECKs, so only the discriminator keeps them out of the registry.
    update public.profiles set avatar_url = 'https://lh3.googleusercontent.com/a/p06-probe-f-external'
     where id = v_b;

    insert into public.messages
        (id, conversation_id, sender_id, client_id, kind, is_encrypted,
         ciphertext, nonce, sender_key_id, link_preview)
    values (gen_random_uuid(), v_conv, v_a, gen_random_uuid(), 'text', true,
            'p06-probe-f-external-ciphertext', 'p06-probe-f-external-nonce', 'p06-probe-f-external-key',
            jsonb_build_object('url', 'https://example.org/p06-probe-f-external',
                               'domain', 'example.org',
                               'image_url', 'https://example.org/p06-probe-f-external.png'))
    returning id into v_msg2;

    raise notice 'probe F: base=% a=% b=% conv=% msg=% msg2=% pack=% item=% job=%',
        v_base, v_a, v_b, v_conv, v_msg, v_msg2, v_pack, v_item, v_job;
end $$;
```

**F1 — if any of those inserts is refused, record the message verbatim.** The `storage.objects` inserts are
the same risk probe E documented (§6a.2): a platform-owned table with its own policies. If they are refused,
the fallback is to continue **without** catalog rows — the avatar and preview captures are written to
tolerate absence, so F5 then legitimately expects `content_type`/`size_bytes` NULL and `uploaded_at = now()`
instead of the catalog values. That still proves the discriminator, the ordering, the owner derivation and
the gate; it does not prove the metadata copy, and you should say which of the two you ran. If instead a
**holder** insert is refused (the sticker path CHECK, the `link_preview` shape, the encrypted-message
guards), stop and send the message: that means a constraint was read wrongly here, and the rest of the probe
would be measuring the wrong thing.

### 6b.3 The closed gate is a closed gate

```sql
select count(*) from public.attachment_objects
 where object_class in ('avatar', 'sticker', 'dsar_export', 'link_preview')
   and (object_path like '%p06-probe-f%' or object_path like '%/p06-probe-f-export.zip');
                                                              -- F2: expected 0
select count(*) from public.attachment_object_references
 where reference_class in ('profile_avatar', 'sticker_pack_item', 'dsar_export_job',
                           'link_preview_cache', 'link_preview_message')
   and object_id in (select id from public.attachment_objects
                      where object_class in ('avatar', 'sticker', 'dsar_export', 'link_preview')
                        and object_path like '%p06-probe-f%');   -- F3: expected 0
```

**F2/F3 are the most important numbers in this probe before the gate opens.** Six holder rows were written
across five triggers on five live tables — including an INSERT into `messages` and an UPDATE of
`profiles.avatar_url`, the two hottest paths in the product — and nothing was registered. That is the claim
in the file header: applying P06-006 changes no behaviour until the gate is opened. If either count is
non-zero, the gate is not closed or a trigger is not gated: stop and report it.

### 6b.4 Open the gate, and capture an avatar

```sql
update public.attachment_lifecycle_config
   set value = 'true', updated_at = now()
 where key = 'attachment_reference_guard_enabled';
select key, value from public.attachment_lifecycle_config;      -- F4: expected 'true'
```

The second avatar, written with the `?v=2` cache-busting suffix the client really uses
(`core/data/.../user/AvatarPathTest.kt:19`), so the same query proves capture **and** query stripping:

```sql
do $$
declare v_base text; v_a uuid; v_av2 text;
begin
    select v into v_base from public.p06_probe_f where k = 'base';
    select id into v_a from public.profiles order by created_at limit 1;
    v_av2 := v_a::text || '/p06-probe-f-avatar-2.jpg';
    update public.profiles
       set avatar_url = v_base || '/storage/v1/object/public/avatars/' || v_av2 || '?v=2'
     where id = v_a;
end $$;

select o.object_class, o.bucket_id, o.object_path, o.content_type, o.size_bytes,
       o.lifecycle_state, o.physical_state,
       (o.uploaded_at is not null) as has_uploaded_at,
       o.owner_uuid is not null as object_has_owner,
       r.reference_class, r.reference_id, r.owner_uuid is not null as ref_has_owner
from public.attachment_objects o
left join public.attachment_object_references r on r.object_id = o.id
where o.object_class = 'avatar' and o.object_path like '%p06-probe-f-avatar-2.jpg';
                                                                -- F5: expected ONE row
```

| Column | Expected |
| --- | --- |
| `bucket_id` / `object_path` | `avatars` / `<user id>/p06-probe-f-avatar-2.jpg` — **no `?v=2`**, no leading `/`, folder prefix kept |
| `content_type` / `size_bytes` | `image/jpeg` / `1200` if the catalog row exists, else NULL/NULL (see F1's fallback) |
| `lifecycle_state` / `physical_state` | `uploaded` / `unknown` — **never** `present`; P06-008, which would set that, is unapplied |
| `object_has_owner` / `ref_has_owner` | `t` / `t`, both the same user id (`profiles.id` **is** the `auth.users` id — a relational fact, not a guess) |
| `reference_class` / `reference_id` | `profile_avatar` / `<user id>` |

Then the cleanup rule for this class, observed: the **previous** avatar's reference must be gone while its
object row survives.

```sql
select (select count(*) from public.attachment_object_references r
         join public.attachment_objects o on o.id = r.object_id
        where o.object_class = 'avatar' and o.object_path like '%p06-probe-f-avatar-1.jpg')
                                                                 as references_to_avatar_1,
       (select count(*) from public.attachment_objects
         where object_class = 'avatar' and object_path like '%p06-probe-f-avatar-1.jpg')
                                                                 as objects_for_avatar_1,
       (select lifecycle_state from public.attachment_objects
         where object_class = 'avatar' and object_path like '%p06-probe-f-avatar-1.jpg')
                                                                 as state_of_avatar_1;
                                                                 -- F6: expected 0 / 1 / 'uploaded'
```

**F6 reads as: dropping a reference is not deleting an object.** P06-006 never marks anything eligible and
never deletes; the client already deletes the previous avatar object itself
(`20261019120000_profile_details.sql:52-55`), which is exactly why `physical_state` stays `unknown` — a
registry row may legitimately outlive its bytes.

### 6b.5 Sticker and DSAR capture: metadata from the row, and `expired` is not the end

```sql
do $$
declare v_a uuid; v_pack uuid; v_item uuid; v_now bigint;
begin
    select id into v_a from public.profiles order by created_at limit 1;
    select id into v_pack from public.sticker_packs where name = 'p06-probe-f-pack';
    v_item := gen_random_uuid();
    v_now  := (extract(epoch from now()) * 1000)::bigint;
    insert into public.sticker_pack_items
        (id, user_id, pack_id, name, storage_path, mime_type, size_bytes, position, updated_at_millis)
    values (v_item, v_a, v_pack, 'p06-probe-f sticker 2',
            v_a::text || '/' || v_pack::text || '/' || v_item::text || '.webp',
            'image/webp', 8192, 1, v_now);
end $$;

select o.object_path, o.content_type, o.size_bytes, o.lifecycle_state, o.physical_state,
       o.owner_uuid is not null as has_owner, r.reference_class, r.reference_id
from public.attachment_objects o
join public.attachment_object_references r on r.object_id = o.id
where o.object_class = 'sticker' and r.reference_class = 'sticker_pack_item'
  and o.object_path like '%.webp'
order by o.uploaded_at desc limit 1;                             -- F7: expected ONE row
```

| Column | Expected |
| --- | --- |
| `content_type` / `size_bytes` | `image/webp` / `8192` — taken from the **holder row**, whose columns are `not null` and CHECKed (`image/png`/`image/webp`, 1..5242880), so it is stronger evidence than a catalog read |
| `has_owner` | `t` (the uploader, from the row) |
| `reference_class` | `sticker_pack_item`, `reference_id` = the item's uuid as text |

Now the DSAR rule that is easiest to get wrong: `reconcile_user_data_export_jobs` moves a job to `expired`
and deletes the archive bytes but **leaves `storage_path` set**
(`20261031120000_dsar_data_export.sql:212-229`). So expiring a job must **not** drop its reference — the row
still points at an object that may already be gone, and registering that is the point: it makes the loss
visible instead of silent.

```sql
do $$
declare v_a uuid; v_job uuid;
begin
    select id into v_a from public.profiles order by created_at limit 1;
    select id into v_job from public.dsar_export_jobs where file_name = 'p06-probe-f-export.zip';
    insert into public.dsar_export_jobs
        (id, user_id, delivery_method, status, storage_path, file_name, size_bytes, completed_at, expires_at)
    values (gen_random_uuid(), v_a, 'in_app', 'ready',
            v_a::text || '/' || v_job::text || '/p06-probe-f-export-2.zip',
            'p06-probe-f-export-2.zip', 3072, now(), now() + interval '7 days');
end $$;

update public.dsar_export_jobs
   set status = 'expired', expires_at = now() - interval '1 second'
 where file_name like 'p06-probe-f-export%';

select o.object_path, o.lifecycle_state, o.physical_state, r.reference_class, r.reference_id
from public.attachment_objects o
join public.attachment_object_references r on r.object_id = o.id
where o.object_class = 'dsar_export'
order by o.uploaded_at;                                          -- F8: expected TWO rows
```

**F8 expected: two rows, both `uploaded` / `unknown`, both `dsar_export_job`.** Expiring them removed
nothing. `uploaded_at` is derived from `coalesce(completed_at, requested_at)`, so a job completed before
registration still gets a real floor rather than "now" — worth recording, because a false `now()` would make
every backfilled object look freshly uploaded.

### 6b.6 Two holders, one thumbnail, and the order in which they let go

The cache row for the same URL was already inserted in 6b.2 with the gate closed, so register it live by
re-fetching — the same write the unfurl worker makes:

```sql
do $$
declare v_base text; v_thumb text; v_preview jsonb;
begin
    select v into v_base from public.p06_probe_f where k = 'base';
    v_thumb := 'p06-probe-f-thumb-1.png';
    v_preview := jsonb_build_object(
        'url', 'https://example.com/p06-probe-f-2',
        'domain', 'example.com',
        'title', 'p06 probe f 2',
        'image_url', v_base || '/storage/v1/object/public/link-previews/' || v_thumb);
    insert into public.link_preview_cache (url_hash, normalized_url, status, preview, expires_at)
    values (encode(extensions.digest(convert_to('https://example.com/p06-probe-f-2', 'UTF8'), 'sha256'), 'hex'),
            'https://example.com/p06-probe-f-2', 'ready', v_preview, now() + interval '7 days');
end $$;

select r.reference_class, count(*) as reference_count,
       bool_and(r.owner_uuid is null) as owner_is_null
from public.attachment_object_references r
join public.attachment_objects o on o.id = r.object_id
where o.object_class = 'link_preview' and o.object_path = 'p06-probe-f-thumb-1.png'
group by r.reference_class
order by r.reference_class;
-- F9: expected link_preview_cache 1 / link_preview_message 1, owner_is_null = t for BOTH
```

**F9 has two claims in it.** One object, two holders, both references live at once — which is exactly the
situation `purge_expired_link_previews` guards with two `not exists` subqueries today. And `owner_uuid` is
**NULL on both sides**: a cached thumbnail belongs to no user, `link_preview_cache` has no user column, and
the message-side thumbnail is not the sender's property either. If you see an owner id here, the trigger is
attributing someone else's bytes to a user, and that is a finding.

Then the two ways the reference ends, in order — edit-away first, then the cache row:

```sql
update public.messages
   set link_preview = null, link_preview_suppressed = true
 where ciphertext = 'p06-probe-f-fake-ciphertext';

select (select count(*) from public.attachment_object_references r
         join public.attachment_objects o on o.id = r.object_id
        where o.object_class = 'link_preview' and o.object_path = 'p06-probe-f-thumb-1.png')
       as references_left,
       (select lifecycle_state from public.attachment_objects
         where object_class = 'link_preview' and object_path = 'p06-probe-f-thumb-1.png')
       as object_state;                        -- F10: expected 1 / 'uploaded'

delete from public.link_preview_cache
 where normalized_url in ('https://example.com/p06-probe-f', 'https://example.com/p06-probe-f-2');

select (select count(*) from public.attachment_object_references r
         join public.attachment_objects o on o.id = r.object_id
        where o.object_class = 'link_preview' and o.object_path = 'p06-probe-f-thumb-1.png')
       as references_left,
       (select count(*) from public.attachment_objects
         where object_class = 'link_preview' and object_path = 'p06-probe-f-thumb-1.png')
       as objects_left,
       (select count(*) from public.storage_deletion_journal
         where object_path = 'p06-probe-f-thumb-1.png')
       as journal_rows;                        -- F11: expected 0 / 1 / 0
```

**F11 reads as: losing every reference is not a deletion decision.** The object row survives with no
references and nothing is queued in the journal — that transition belongs to P06-007 (eligibility) and
P06-008 (physical state), both unapplied. The DELETE on `link_preview_cache` is also the observation that
the cache-side trigger can drop a reference at all, which is the definer-privilege question P00-099 left
open: `attachment_object_references` has no client grants, so only the definer's own rights make that work.

### 6b.7 The discriminator's negative control

F9's two external-URL controls were written in 6b.2 — an OAuth avatar on `v_b` and a third-party preview
image on a second message. Both rows exist, both pass their own column CHECKs, and **neither may have
produced a registry row**:

```sql
select (select count(*) from public.attachment_objects
         where object_class in ('avatar', 'link_preview')
           and object_path like '%p06-probe-f-external%')          as external_paths_registered,
       (select count(*) from public.profiles
         where avatar_url like 'https://lh3.googleusercontent.com/%') as external_avatar_rows,
       (select count(*) from public.messages
         where link_preview ->> 'image_url' like 'https://example.org/%')
                                                                   as external_preview_rows;
                                          -- F12: expected 0 / >=1 / >=1
```

**F12 expected: `external_paths_registered` = 0 while the other two are non-zero.** The rows are there; the
registry is not. That asymmetry is the whole point of the helper: `avatar_url` may legitimately hold an
OAuth `picture` URL (`core/data/.../auth/UserInfoMapper.kt:18`) and `image_url` may legitimately hold the
origin site's own image, and neither is an object this project can delete. A registry row for either would
be an undeletable lie.

Also record that the external preview **did not block the send**: the 6b.2 message with
`ciphertext = 'p06-probe-f-external-ciphertext'` exists, which it only can if the trigger returned without
raising.

### 6b.8 The asymmetry, observed on both sides

Three classes fail hard, two fail soft, and the difference is deliberate: an avatar, sticker or export path
is written fresh on every change, so a path the registry refuses would never be revisited and the loss would
be invisible — while a preview thumbnail is decorative, and no message send may ever fail because of one.
Prove both halves by putting one object of each into a state the triggers treat as deletable. Only the table
owner can do this (`attachment_objects` has no UPDATE or DELETE grant for any application role), which is
itself worth recording.

```sql
update public.attachment_objects
   set lifecycle_state = 'deletion_eligible'
 where object_class = 'avatar' and object_path like '%p06-probe-f-avatar-1.jpg';

-- (a) hard: the avatar capture must REFUSE the row
do $$
declare v_base text; v_a uuid;
begin
    select v into v_base from public.p06_probe_f where k = 'base';
    select id into v_a from public.profiles order by created_at limit 1;
    begin
        update public.profiles
           set avatar_url = v_base || '/storage/v1/object/public/avatars/'
                            || v_a::text || '/p06-probe-f-avatar-1.jpg'
         where id = v_a;
        raise notice 'F13 UNEXPECTED: avatar capture did not raise';
    exception when others then
        raise notice 'F13 expected exception: %', sqlerrm;
    end;
end $$;
```

**F13 expected: `avatar capture: deletable_state (profile_avatar)`**, and — because the statement ran inside
a subtransaction — the profile row still points at avatar 2. Verify that, because "the trigger raised" and
"the trigger raised without corrupting the row" are different claims:

```sql
select right(avatar_url, 24) as avatar_tail from public.profiles
 where id = (select id from public.profiles order by created_at limit 1);
                                    -- F14: expected to end with 'p06-probe-f-avatar-2.jpg'
```

```sql
-- (b) soft: the preview capture must SKIP, not raise
update public.attachment_objects
   set lifecycle_state = 'deletion_eligible'
 where object_class = 'link_preview' and object_path = 'p06-probe-f-thumb-1.png';

do $$
declare v_base text; v_conv uuid; v_msg uuid;
begin
    select v into v_base from public.p06_probe_f where k = 'base';
    select conversation_id into v_conv from public.messages
     where ciphertext = 'p06-probe-f-external-ciphertext' limit 1;
    insert into public.messages
        (id, conversation_id, sender_id, client_id, kind, is_encrypted,
         ciphertext, nonce, sender_key_id, link_preview)
    values (gen_random_uuid(), v_conv,
            (select id from public.profiles order by created_at limit 1),
            gen_random_uuid(), 'text', true,
            'p06-probe-f-soft-ciphertext', 'p06-probe-f-soft-nonce', 'p06-probe-f-soft-key',
            jsonb_build_object('url', 'https://example.com/p06-probe-f-soft',
                               'domain', 'example.com',
                               'image_url', v_base ||
                                   '/storage/v1/object/public/link-previews/p06-probe-f-thumb-1.png'))
    returning id into v_msg;
    raise notice 'F15: message inserted, no exception, id=%', v_msg;
end $$;

select (select count(*) from public.messages
         where ciphertext = 'p06-probe-f-soft-ciphertext')          as message_inserted,
       (select count(*) from public.attachment_object_references r
         join public.attachment_objects o on o.id = r.object_id
        where o.object_path = 'p06-probe-f-thumb-1.png'
          and r.reference_class = 'link_preview_message')           as references_attached;
                                          -- F16: expected 1 / 0
```

**F16 expected: the send succeeded (`1`) and no reference was attached (`0`).** That is the soft skip. Restore
both objects before continuing, so the backfill in 6b.9 sees the honest state:

```sql
update public.attachment_objects set lifecycle_state = 'uploaded'
 where object_path like '%p06-probe-f%' and lifecycle_state = 'deletion_eligible';
select count(*) from public.attachment_objects
 where object_path like '%p06-probe-f%' and lifecycle_state <> 'uploaded';
                                          -- F17: expected 0
```

### 6b.9 Close the gate, then let the backfill cover what it missed

```sql
update public.attachment_lifecycle_config
   set value = 'false', updated_at = now()
 where key = 'attachment_reference_guard_enabled';
select key, value from public.attachment_lifecycle_config;      -- F18: expected 'false'

select public.remaining_media_class_backfill_status();          -- F19: RECORD THIS JSON
select public.backfill_remaining_media_class_objects(2);        -- F20: RECORD THIS JSON
select public.backfill_remaining_media_class_objects();         -- F21: RECORD THIS JSON
select public.remaining_media_class_backfill_status();          -- F22: RECORD THIS JSON
```

| Step | Expected |
| --- | --- |
| F19 vs BASE-F | the classes touched live in 6b.4–6b.6 show `rows_complete` up; the rows written with the gate closed in 6b.2 (sticker item 1, DSAR job 1, the deleted cache row) are still **incomplete** |
| F20 (`p_batch_limit = 2`) | `batch_limit_per_class` = **2**, and **per class** at most 2 rows `processed` — one call touches at most 5 × 2 rows, which is the point of a per-class limit |
| F21 (default 200) | everything left is now covered; `rows_still_incomplete` = **0**, `completed` = **true**, `physical_state_written` = **`unknown`**, `catalog_read_for_content_metadata` = **false**, `catalog_read_for_uploaded_at` = **true** |
| F22 vs BASE-F | `avatar.holder_rows_with_external_url` and `link_preview_message.holder_rows_with_external_url` **unchanged from BASE-F**, and still no registry rows for them — the backfill must exclude external URLs forever, not just on the first pass |

Two honest caveats to write into the reply rather than let a PASS imply:

- F20's `avatar.processed` counts **rows**, and one row can produce both an object and a reference, so a
  first pass over an untouched class shows `processed = objects_registered = references_written`. On a second
  pass over the same class all three drop to 0 with `still_incomplete` 0 — that is idempotency, and it is
  what F21 demonstrates.
- The backfill's message-side loop reads `messages.link_preview` with **no index to use**: a partial index on
  that jsonb expression would need `CREATE INDEX CONCURRENTLY`, which cannot run inside a migration
  transaction, so none was added. In the dev project the table is tiny. In production it is not, which is why
  the file recommends running it off-peak with a small `p_batch_limit` and why F20 exists at all.

### 6b.10 The gap this probe will NOT show, and you should still record

- **Nothing here deletes a byte or proves one exists.** Every object row this probe creates says
  `physical_state = 'unknown'`, including for paths that have no catalog row at all. P06-006 registers; it
  never erases.
- **Soft-deleted stickers stay referenced, deliberately.** `sticker_pack_items.is_deleted = true` does not end
  the reference, because the item row is a permanent tombstone and `authenticated` has no DELETE grant on the
  table (`20261015120300_sticker_library_backup.sql:65`). This probe never flips that flag; if you want the
  observation, set `is_deleted = true` on one item and confirm the reference count does not change — and say
  in the reply that you did.
- **A path replaced before the gate was ever opened is invisible**, exactly as in probe E (§6a.9): once the
  holder row points elsewhere, no relational row mentions the old path. In production that is INC-001 §2.7's
  category — catalog objects nobody claims — and P06-006 does not address it.
- **`retention_run` still does not see any of these classes.** Its comment counts `profiles.avatar_url` as
  protected (`20261108120000_retention_job.sql:9-11`) but its predicate only covers `message_attachments` and
  `sticker_pack_items`, and its delete is limited to `bucket_id = 'chat-media'`
  (`20261108120000_retention_job.sql:165-177`), so `avatars`, `sticker-library`, `dsar-exports` and
  `link-previews` are outside the sweep entirely. That mismatch is recorded in the migration header and is
  P06-036/038/061's work; this probe does not test it and does not fix it.

## 7. Cleanup (dev project only)

```sql
drop table if exists public.p06_probe;
drop function if exists public.p06_probe_guard();

-- attachment_objects has NO delete grant for any role by design, so this only works as the dashboard's
-- postgres role (the table owner). That asymmetry is intentional and worth recording: no application role
-- can clean the registry.
-- Probe E's paths are '<conversation>/<user>/p06-probe-e<n>/group-photo.jpg', so the second pattern is
-- needed alongside the probe C/D prefix. References go first: the foreign key into attachment_objects is
-- `on delete restrict` (20270118120600).
delete from public.attachment_object_references
 where object_id in (select id from public.attachment_objects
                      where object_path like 'p06-probe/%' or object_path like '%p06-probe-e%');
delete from public.attachment_objects
 where object_path like 'p06-probe/%' or object_path like '%p06-probe-e%';
delete from public.message_attachments where storage_path like 'p06-probe/%';
delete from public.messages where ciphertext = 'p06-probe-fake-ciphertext';
delete from public.conversations where direct_key is not null and kind = 'direct'
  and created_by in (select id from public.profiles where id in (
      select id from auth.users where email like 'p06-probe-%@metochat.invalid'));
delete from public.conversations where kind = 'group' and title like 'p06-probe-e%';
```

### 7a. Probe F cleanup

Probe F overwrote two real `profiles.avatar_url` values, so **restore those first, while the gate is still
closed** (F18 closed it — restoring with the gate open would register the old paths again). Then remove the
registry rows: the sticker paths carry **no** probe marker, because
`sticker_pack_items.storage_path` is CHECKed to be exactly `<user>/<pack>/<item>.png|.webp`
(`20261015120300_sticker_library_backup.sql:53-56`), so those must be matched through their holder rows
**before** the holder rows go.

```sql
-- 1. restore the two avatars (gate closed, so nothing is re-registered)
update public.profiles
   set avatar_url = nullif((select v from public.p06_probe_f where k = 'avatar_old_a'), '')
 where id = (select id from public.profiles order by created_at limit 1);
update public.profiles
   set avatar_url = nullif((select v from public.p06_probe_f where k = 'avatar_old_b'), '')
 where id = (select id from public.profiles order by created_at offset 1 limit 1);

-- 2. registry rows for the marker-less sticker paths, via their holder rows
delete from public.attachment_object_references
 where object_id in (select o.id from public.attachment_objects o
                      where o.object_class = 'sticker'
                        and o.object_path in (select s.storage_path from public.sticker_pack_items s
                                               where s.pack_id in (select p.id from public.sticker_packs p
                                                                    where p.name = 'p06-probe-f-pack')));
delete from public.attachment_objects
 where object_class = 'sticker'
   and object_path in (select s.storage_path from public.sticker_pack_items s
                        where s.pack_id in (select p.id from public.sticker_packs p
                                             where p.name = 'p06-probe-f-pack'));

-- 3. the sticker catalog rows must go in the storage.objects transaction further down, BEFORE step 5

-- 4. everything else carries the marker: references first, then objects
delete from public.attachment_object_references
 where object_id in (select id from public.attachment_objects
                      where object_path like '%p06-probe-f%');
delete from public.attachment_objects where object_path like '%p06-probe-f%';

-- 5. holder rows. Deleting the conversation cascades to all four probe F messages.
delete from public.link_preview_cache
 where normalized_url like 'https://example.com/p06-probe-f%';
delete from public.conversations
 where id::text = (select v from public.p06_probe_f where k = 'conv');
delete from public.dsar_export_jobs where file_name like 'p06-probe-f-export%';
delete from public.sticker_pack_items
 where pack_id in (select id from public.sticker_packs where name = 'p06-probe-f-pack');
delete from public.sticker_packs where name = 'p06-probe-f-pack';

-- 6. the probe's own scratch table
drop table if exists public.p06_probe_f;
```

Probe F also created four rows in `storage.objects` across three buckets — two in `avatars`, one in
`sticker-library`, one in `link-previews`. Step 3 above has to run **inside** this transaction and **before**
step 5, so the ordering that works is: run steps 1–4, then this block, then steps 5–6.

```sql
begin;
select set_config('storage.allow_delete_query', 'true', true);   -- transaction-local
delete from storage.objects
 where (bucket_id = 'sticker-library'
        and name in (select s.storage_path from public.sticker_pack_items s
                      where s.pack_id in (select p.id from public.sticker_packs p
                                           where p.name = 'p06-probe-f-pack')))
    or (bucket_id = 'avatars'       and name like '%p06-probe-f%')
    or (bucket_id = 'link-previews' and name like 'p06-probe-f%');
commit;
select count(*) from storage.objects
 where name like '%p06-probe-f%'
   and bucket_id in ('avatars', 'sticker-library', 'link-previews');   -- expected 0
```

**If step 5 ran first**, the sticker subquery finds nothing and that one catalog row survives — delete it
from the dashboard's **Storage** UI (bucket `sticker-library`, name `<user>/<pack>/<item>.png`, printed by
the fixture's `raise notice`), because leaving it behind changes the next run's baseline.

Probe E also created four rows in the platform-owned `storage.objects` catalog. That table has a
protect-delete trigger, which is exactly why `retention_run` sets this GUC inside its transaction
(`20261108120000_retention_job.sql:163`), so the same is needed here — and note that this delete is a
**manual, one-off cleanup of throwaway rows in a dev project**, not the pattern ADR 0070 requires for
production erasure:

```sql
begin;
select set_config('storage.allow_delete_query', 'true', true);   -- transaction-local
delete from storage.objects
 where bucket_id = 'chat-media' and name like '%p06-probe-e%';
commit;
select count(*) from storage.objects
 where bucket_id = 'chat-media' and name like '%p06-probe-e%';   -- expected 0
```

If that delete is refused by a storage policy, record the message and delete the rows from the dashboard's
**Storage** UI instead — leaving them behind would make the next run of this probe report a different
baseline.

Then delete the two throwaway users in the dashboard (**Authentication → Users**), which cascades to their
`profiles` rows, and confirm:

```sql
select count(*) from public.attachment_objects;             -- expected 0
select count(*) from public.attachment_object_references;   -- expected 0
select count(*) from public.message_attachments;            -- expected whatever it was before §5
select count(*) from public.conversations where title like 'p06-probe-e%';  -- expected 0
select count(*) from public.profiles where avatar_url like '%p06-probe-f%';  -- expected 0
select count(*) from public.dsar_export_jobs where file_name like 'p06-probe-f%';  -- expected 0
select count(*) from public.sticker_packs where name = 'p06-probe-f-pack';  -- expected 0
select count(*) from public.link_preview_cache
 where normalized_url like '%p06-probe-f%';  -- expected 0
select key, value from public.attachment_lifecycle_config;  -- expected 'false'
```

**The six P06 migrations stay applied.** Removing them is not part of this runbook; the dev project is now
six ahead of production, and if you need production parity again, create a fresh project and re-run
Stage A. Do not "fix" the divergence by deleting ledger rows.

## 8. Send this back

Copy the table below into the reply, with the observed column filled in and the JSON documents from C2,
C3, C4, C5, C6, E0, E8, E9, E10, E11, E12 and F0, F19, F20, F21, F22 pasted verbatim underneath it.

| # | Question | Expected | Observed | PASS/FAIL |
| --- | --- | --- | --- | --- |
| 1 | Ledger before §2 | 77 / `20270118120300` | | |
| 2 | `--dry-run` listed exactly six files | 120500, 120600, 120700, 120800, 120900, 121000 | | |
| 3 | Ledger after §2 | 83 / `20270118121000` | | |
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
| E0 | Baseline status | JSON pasted | | |
| E2/E3 | Gate closed: nothing registered | 0 and 0 | | |
| E5 | Live capture row | `group_photo`, `uploaded`, `unknown`, `image/png`, size, `uploaded_matches_catalog = true` | | |
| E5 owner | `owner_uuid` from path segment 2 | equals profile 1's id | | |
| E6 | Replacement | old object survives with 0 references, new has 1 | | |
| E7 (optional) | `set_group_photo` from a client role | reference count still 1 | | |
| E8 | Status before backfill | `rows_incomplete = BASE + 2` | | |
| E9 | Batch of one | JSON pasted, `catalog_read = false` | | |
| E10 | Second batch progresses | JSON pasted | | |
| E11 | Third call is a no-op | all counters 0 | | |
| E12 | Status after backfill | `rows_incomplete = BASE` | | |
| E13 | Provenance differs by path | backfilled NULL/`conversation.created_at`; live `image/png`/`catalog.created_at` | | |
| E14 | Gate closed again | `false` | | |
| F0 | Baseline status for the four classes | JSON pasted (BASE-F) | | |
| F2/F3 | Gate closed: nothing registered on five triggers | 0 and 0 | | |
| F5 | Avatar capture row | `avatars` / path **without** `?v=2`, `uploaded`, `unknown`, owner = profile id | | |
| F6 | Previous avatar | 0 references, 1 object, `uploaded` | | |
| F7 | Sticker capture row | metadata from the **row** (`image/webp`, 8192), owner set | | |
| F8 | DSAR capture after `status = 'expired'` | **2** rows, both still referenced | | |
| F9 | One thumbnail, two holders | `link_preview_cache` 1 / `link_preview_message` 1, owner NULL on both | | |
| F10/F11 | Preview cleared, then cache row deleted | 1 ref then 0 refs, object survives, journal 0 | | |
| F12 | External URLs register nothing | `external_paths_registered = 0`, holder rows still present | | |
| F13/F14 | Deletable state on an avatar | exception `avatar capture: deletable_state (profile_avatar)`, row unchanged | | |
| F15/F16 | Deletable state on a preview | **no** exception, message inserted, 0 references attached | | |
| F17 | States restored | 0 rows not `uploaded` | | |
| F18 | Gate closed again | `false` | | |
| F19–F22 | Per-class backfill | F20 `batch_limit_per_class = 2`; F21 `rows_still_incomplete = 0`, `completed = true`, `catalog_read_for_content_metadata = false`, `catalog_read_for_uploaded_at = true`; F22 external counts unchanged from BASE-F | | |
| 7 | Cleanup counts | all zero / gate `false` / both avatars restored | | |

## 9. What a full PASS does and does not establish

**It would establish**, in a dev project on the recorded PostgreSQL version: that a deferred constraint
trigger fires at commit and rolls the whole transaction back; that revoking EXECUTE does not stop it firing
for a client role; that both named conflict targets resolve; that the backfill's four-gap predicate
enumerates incomplete rows and its cursor makes progress; that `SECURITY DEFINER` with an empty
`search_path` works for `service_role` and is refused for client roles; that the registry rows carry
`physical_state = 'unknown'` and a message-derived `uploaded_at`; that the guard refuses an unregistered
path and accepts a registered one when the gate is open; and, from probe E, that a gated definer trigger on
`conversations` registers a group photo and its `conversation_group_photo` reference in the same
transaction, that it may read `storage.objects` metadata and call `storage.foldername`, that P06-009's
primitives are callable from inside it, that replacing a photo drops exactly one reference and leaves the
old object registered but unreferenced, that nothing at all is captured while the gate is closed, and that
the group-photo backfill's two-gap predicate progresses and reports honestly; and, from probe F, that the
URL discriminator recognises this project's public URL shape and strips a `?v=2` suffix, that it registers
**nothing** for an OAuth avatar or a third-party preview image, that all five holders capture on the writes
production actually performs (including a service-role UPDATE of `messages.link_preview` and an Edge-Function
write of `dsar_export_jobs.storage_path`), that one thumbnail can carry two references and lose them one at a
time without the object being touched, that `status = 'expired'` does **not** end a DSAR reference, that the
hard/soft asymmetry behaves as designed on both sides, and that the per-class backfill covers what the closed
gate missed while leaving external URLs out forever. On that evidence
**P06-004's, P06-005's and P06-006's boxes can be checked** in a later commit, citing this output, because
their acceptance ("live synthetic references are preserved and unknown objects are not guessed into
deletion"; "group photos no longer depend on an unrelated message-attachment row for lifetime"; "each class
has a reference owner and cleanup rule") would then have been observed rather than argued.

**It would not establish:** anything about production, whose ledger would still be 77 with none of these
objects; anything about Storage, since no bytes exist behind these paths and no worker or Storage API call
is involved — `physical_state` stays `unknown` and nothing here can advance it; concurrency, since two
simultaneous backfill runs and the registration race in `register_attachment_object` need a second session;
P00-099, which is about a trigger on the platform-owned `storage.objects` — probe E's and probe F's triggers
are on tables we own and only *read* the catalog, so neither can answer that question; or P06-009's acceptance,
because `send_message` still does not capture. **A full probe E does not make group photos safe**: it makes
them *registered*, and `retention_run()`'s sweep still consults only `message_attachments` and
`sticker_pack_items` (`20261108120000_retention_job.sql:165-177`), so until P06-036/P06-038/P06-061 replace
those direct-SQL erasure paths with registry transitions and a Storage API worker, a registry row protects
nothing on its own. Nor does it register photos that were replaced before the gate was ever opened
(§6a.9). It does not fix the three INC-002 erasure paths, does not meet SR-21, and does not move ADR 0070
off **Proposed**.

**A FAIL is also a result.** Record it and stop; do not patch a migration in place to make a probe pass.
Migrations in this repository are immutable, so a defect found here becomes a new reviewed migration and a
new audit entry — and the six files stay unapplied in production either way.
