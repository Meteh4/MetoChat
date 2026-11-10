-- Copyright MetoChat contributors.
-- P06-002: additive attachment-object registry (ADR 0070, proposed).
--
-- PROBLEM
--   Today the only server-side record that a protected object exists is the relational row that
--   happens to reference it (`message_attachments`, `conversations.group_photo_path`,
--   `profiles.avatar_url`, `sticker_pack_items.storage_path`, `dsar_export_jobs`, link-preview
--   cache rows). Those rows are also the rows that account deletion, retention and preview expiry
--   remove. INC-002 showed the consequence: three live functions delete `storage.objects` catalog
--   rows with direct SQL, which orphans the bytes AND destroys the only index of which paths
--   existed. A missing `message_attachments` row is therefore treated as "unreferenced", when it
--   may equally mean "the referencing row was already deleted".
--
-- WHAT THIS DOES
--   Adds one durable, server-side registry row per protected object identity, independent of any
--   referencing table. A row carries: a random immutable object id, the physical identity
--   (bucket, path, generation), the object class, the owner subject, the content-type/size policy
--   and observed values, and an explicit lifecycle state. Uniqueness on (bucket_id, object_path)
--   makes path reuse impossible while a row exists, which is the invariant ADR 0070 §"Proposed
--   inventory and ownership" requires: a stale deletion retry can never remove a later upload at
--   the same path, because a later upload cannot take that path.
--
-- WHAT THIS DOES NOT DO
--   * It deletes, restores, moves and reconciles NOTHING. No physical object is touched.
--   * It does not fix the INC-002 erasure paths. `delete_account`,
--     `reconcile_user_data_export_jobs` and `purge_expired_link_previews` keep their direct-SQL
--     catalog deletions until P06-036/P06-038/P06-061 replace them. SR-21 stays unmet.
--     (Task ids per the ratchet baseline in tools/verify-storage-erasure.py: delete_account ->
--     P06-036, reconcile_user_data_export_jobs -> P06-038, purge_expired_link_previews -> P06-061.
--     This line first said P06-040 for the third; that was wrong and is corrected here.)
--   * It contains no reference table (P06-003), no backfill (P06-004), no reservation flow
--     (P06-007/P06-008), no transactional reference commit (P06-009), no deletion queue, lease,
--     worker or Storage API call. Nothing here can erase a byte.
--   * It stores no expiry, grace, retry or URL-lifetime numbers. Those are owner decisions that
--     ADR 0070 §"Open decisions" still lists as open; this file deliberately implements no policy
--     value so that no number is smuggled in as a default.
--   * It does not make account deletion an erasure and it is not evidence that erasure works.
--
-- WHY NO DELETE GRANT
--   The registry's whole purpose is to outlive the rows that referenced an object, so its own rows
--   must not be casually removable. `delete` is therefore granted to nobody: not public, not anon,
--   not authenticated, not service_role. Erasure is modelled as a state transition ending in
--   `deleted_confirmed`, never as a row removal. A future maintenance path that genuinely needs to
--   purge registry rows must be its own reviewed migration with an explicit owner-approved policy
--   (ADR 0070 notes that scope, access, retention period and eventual purge all need one).
--   This is a grant-level control, not a trigger: a superuser or the table owner can still delete
--   rows, and no claim is made that this table is tamper-proof.
--
-- NULLABILITY CHOICES
--   * `owner_uuid` is nullable. Unknown/quarantined objects have no owner, and ADR 0070 requires
--     that account relational deletion must not destroy the only queue identity, so a registry row
--     may legitimately outlive its owner. `owner_uuid` is a subject identifier, not message content.
--   * `object_generation` is nullable because the exact Storage version representation must be
--     verified against the deployed Storage API before any worker is enabled (ADR 0070). Writing a
--     guessed format here would be worse than leaving it null.
--   * `size_bytes` and `content_type` are nullable: a reservation exists before the bytes do, and
--     an unknown/quarantined object may have no verified metadata.
--
-- PRIVACY
--   No message content, plaintext or content key, access token, signed URL or secret value is
--   stored or logged here. Paths and buckets are metadata; per ADR 0070 they are still not to be
--   exported into client-visible logs by later work.
--
-- VALIDATION STATUS: WRITTEN, NOT EXECUTED ANYWHERE. See the commit message and AUDIT-073 in
-- docs/qa/e2ee-owner-handoff.md for what was and was not checked. Applying this file is a separate
-- owner action requiring its own explicit approval; the agent deploys nothing. Rollout order per
-- ADR 0070 is expand -> compatible clients -> gated writes -> reviewed contract, and this file is
-- only the first, additive step: no existing table, function, trigger or policy is modified, so
-- reverting the code cannot orphan data and applying it cannot change current behaviour.

create table if not exists public.attachment_objects (
    -- Random immutable identifier for the registered object identity. Never derived from the path,
    -- so a path can be quarantined, replaced or confirmed deleted without losing the record.
    id                    uuid primary key default gen_random_uuid(),

    -- Physical identity. Both columns mirror storage.objects naming so a later reconciliation
    -- against the catalog (or an S3-protocol listing) can join without a translation layer.
    bucket_id             text        not null,
    object_path           text        not null,
    -- Immutable Storage version/generation identity, format to be verified before worker enablement.
    object_generation     text,

    -- Classification drives which reference owner and cleanup rule applies (ADR 0070 inventory).
    -- 'unknown' is for objects that cannot be classified; they are quarantined, never candidates.
    object_class          text        not null,
    -- Nullable: a registry row may outlive its owner, and unknown objects have none.
    owner_uuid            uuid,

    -- Content-type / size policy and observed values. A null limit means "no policy recorded for
    -- this object yet", NOT "unlimited"; the checks below are intentionally not enforced here
    -- because no policy values are approved yet.
    content_type          text,
    allowed_content_types text[],
    size_bytes            bigint,
    max_size_bytes        bigint,

    -- Explicit lifecycle state. Absence of a referencing row is never a state; the state column is
    -- the only authority on where an object is in its lifecycle.
    lifecycle_state       text        not null default 'reserved',

    created_at            timestamptz not null default now(),
    uploaded_at           timestamptz,
    state_changed_at      timestamptz not null default now(),
    -- Set only when the Storage API confirmed the physical object is gone (P06 worker, not here).
    deletion_confirmed_at timestamptz,
    -- Role that created the row, for later audit of who registered what. Not a credential.
    created_by_role       text        not null default current_role,

    -- Path reuse is forbidden while a registry row exists: a stale deletion retry must never be
    -- able to remove a later upload that took the same path, so a later upload must take a new one.
    constraint attachment_objects_bucket_path_key unique (bucket_id, object_path),
    constraint attachment_objects_class_check check (object_class in (
        'message_attachment',
        'group_photo',
        'avatar',
        'sticker',
        'dsar_export',
        'link_preview',
        'upload_reservation',
        'unknown'
    )),
    constraint attachment_objects_state_check check (lifecycle_state in (
        'reserved',
        'uploaded',
        'deletion_eligible',
        'deletion_queued',
        'deletion_failed',
        'deleted_confirmed',
        'quarantined'
    )),
    constraint attachment_objects_size_check check (size_bytes is null or size_bytes >= 0),
    constraint attachment_objects_max_size_check check (max_size_bytes is null or max_size_bytes > 0),
    -- A confirmed deletion must carry its confirmation time; an unconfirmed one must not.
    constraint attachment_objects_confirmed_at_check check (
        (lifecycle_state = 'deleted_confirmed') = (deletion_confirmed_at is not null)
    ),
    -- Only a reserved object may lack upload metadata; anything past reservation records it.
    constraint attachment_objects_uploaded_at_check check (
        lifecycle_state = 'reserved' or uploaded_at is not null
    )
);

comment on table public.attachment_objects is
    'P06-002 additive registry of protected object identities (ADR 0070, proposed). Independent of '
    'any referencing table, so a missing message_attachments row never implies an object is '
    'unreferenced. Stores no content, key, token or signed URL. Rows are never deleted by design: '
    'erasure is a state transition ending in deleted_confirmed. This table deletes nothing itself, '
    'does not fix the INC-002 erasure paths, and is not evidence that physical erasure works.';

comment on column public.attachment_objects.object_generation is
    'Immutable Storage version identity. Nullable until the deployed Storage API representation is '
    'verified (ADR 0070); no worker may be enabled on a guessed format.';

comment on column public.attachment_objects.owner_uuid is
    'Owner subject identifier, nullable so a row can outlive account deletion and so unknown objects '
    'can be registered. Not message content and not a credential.';

comment on column public.attachment_objects.lifecycle_state is
    'reserved -> uploaded -> deletion_eligible -> deletion_queued -> deleted_confirmed, with '
    'deletion_failed and quarantined as non-terminal/hold states. Transitions are P06-007..P06-009 '
    'and the worker''s responsibility; this migration only defines the vocabulary.';

comment on column public.attachment_objects.max_size_bytes is
    'Policy limit for this object. Null means no policy recorded, not unlimited. No approved policy '
    'value is implemented by P06-002.';

-- Worker and reconciliation queries filter by state and scan by owner/class; both are expected to
-- be narrow. No index is added on object_path alone because the unique constraint already provides
-- the (bucket_id, object_path) btree.
create index if not exists attachment_objects_state_idx
    on public.attachment_objects (lifecycle_state)
    where lifecycle_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed');

create index if not exists attachment_objects_owner_idx
    on public.attachment_objects (owner_uuid)
    where owner_uuid is not null;

create index if not exists attachment_objects_class_idx
    on public.attachment_objects (object_class);

-- Server-side only. No client role can read or write the registry directly: reservation and
-- reference writes arrive through reviewed SECURITY DEFINER functions in P06-007..P06-009, so that
-- owner binding and audience checks live in one audited place instead of in RLS predicates spread
-- across clients. RLS is enabled anyway, because a table without it would be readable by any role
-- that later receives a grant by accident.
alter table public.attachment_objects enable row level security;

revoke all on public.attachment_objects from public, anon, authenticated;
grant select, insert, update on public.attachment_objects to service_role;
-- Deliberately absent: `grant delete ... to service_role`. See WHY NO DELETE GRANT above.
