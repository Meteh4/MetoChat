-- Copyright MetoChat contributors.
-- P06-003: reference table linking registry objects to the rows that legitimately use them.
--
-- PROBLEM
--   P06-002's `attachment_objects` makes object identity independent of any referencing table, but on
--   its own it cannot answer the only question that matters before a deletion: "does anything still
--   legitimately use this object?" Today that question is answered by scanning whichever table happens
--   to hold a path, and the answers are not comparable, because the references are not homogeneous:
--
--     * `message_attachments`  — composite PK (message_id, position), and TWO object references per row
--                                (`storage_path` NOT NULL and unique, plus nullable `thumbnail_path`).
--     * `conversations`        — `group_photo_path`, a path column on the conversation row.
--     * `profiles`             — `avatar_url`, a URL rather than a path.
--     * `sticker_pack_items`   — `storage_path` with a derived-path CHECK, and an `is_deleted` flag, so a
--                                soft-deleted row still holds its reference until it is hard-deleted.
--     * `dsar_export_jobs`     — nullable `storage_path`.
--     * `link_preview_cache`   — PK `url_hash` (64 hex chars, NOT a uuid), and no path column at all: the
--                                object name is derived by stripping the public URL prefix from
--                                `preview->>'image_url'`.
--     * `messages.link_preview`— a JSONB field, so message rows reference `link-previews` objects by URL
--                                substring with no relational path column anywhere.
--
--   Because the identities are not the same type, no single uuid column can hold them, and no foreign key
--   can enforce them. `purge_expired_link_previews` currently reconstructs these references with
--   `regexp_replace` and `like` matching at purge time — which is exactly the fragile, per-caller
--   re-derivation that INC-002 showed cannot be trusted.
--
-- WHAT THIS DOES
--   Adds one additive table in which every legitimate reference is a row with a polymorphic, textual
--   identity, pointing at a registry object by `object_id`. Physical ownership stays in
--   `attachment_objects` and is NOT duplicated here: this table stores no bucket, no path, no content
--   type, no size and no lifecycle state. Many reference rows may point at one object, which is how a
--   shared or forwarded object is represented without inventing a second owner.
--
-- WHAT THIS DOES NOT DO
--   * No trigger, function, view, policy on an existing table, or client code. No existing column is
--     changed; `conversations.group_photo_path` stays exactly as it is (that is P06-005).
--   * No backfill. The table is created EMPTY. An empty reference table must never be read as "nothing is
--     referenced" — until P06-004 backfills it, absence of a row carries no meaning at all.
--   * No deletion-eligibility transition, no lease, no queue, no worker, no Storage API call, and no
--     reconciliation. Nothing here can make an object deletable or delete one.
--   * No expiry, grace, retry or URL-lifetime value. ADR 0070's open decisions stay open.
--   * It does not fix the three INC-002 erasure paths (P06-036/P06-038/P06-061) and does not make
--     account deletion an erasure. SR-21 stays unmet.
--
-- WHY `delete` IS GRANTED HERE BUT NOT ON THE REGISTRY
--   References legitimately end: a message is deleted, a group photo is replaced, an export expires. So
--   reference rows must be removable, and `service_role` gets `delete`. That is the whole difference
--   between this table and `attachment_objects`. It is also the dangerous direction: removing the last
--   reference is what makes an object a deletion candidate, so P06-009 requires that a reference commit or
--   removal happens in the SAME server transaction as the relational change that caused it, and the
--   eligibility transition itself is a later task. No client role receives any privilege on this table.
--
-- INTEGRITY LIMITS, STATED RATHER THAN HIDDEN
--   * `reference_id` is text because the referenced identities are not one type (composite keys, a hex
--     url_hash, uuids). Consequently NO foreign key can tie a reference row to the row it describes; a
--     reference can outlive its subject or be written with a malformed key. Enforcement has to live in the
--     reviewed functions that write these rows (P06-009), not in this schema.
--   * `object_id` IS enforced: `on delete restrict` means a registry object cannot be removed while a
--     reference to it exists. Combined with `attachment_objects` granting no `delete` at all, a referenced
--     object is unreachable by deletion from two directions.
--   * All key columns are NOT NULL, so the unique constraint behaves normally. This deliberately avoids
--     `UNIQUE NULLS NOT DISTINCT`, which would depend on PostgreSQL 15+ semantics that cannot be verified
--     here; a nullable key column would instead let duplicate references slip in, because NULLs are
--     distinct in a unique index.
--   * A soft-deleted `sticker_pack_items` row (`is_deleted = true`) is STILL a reference and must keep its
--     row here until the referencing row is hard-deleted. Visibility in the product is not the same
--     question as "may this object be erased".
--
-- PRIVACY
--   No message content, plaintext, key, token or signed URL is stored. `reference_id` values are row
--   identifiers (uuids, a url_hash, a composite key), not user content, and `link-previews` object names
--   are not reconstructed here at all — the registry row holds the path.
--
-- VALIDATION STATUS: WRITTEN, NOT EXECUTED ANYWHERE. Static checks and their limits are recorded in the
-- commit message and in AUDIT-074 (docs/qa/e2ee-owner-handoff.md). Applying this file is a separate owner
-- action requiring its own explicit approval; the agent deploys nothing. Like P06-002 this is the
-- additive "expand" step of ADR 0070's rollout order: no existing object is modified, so reverting client
-- code cannot orphan data and applying this cannot change current behaviour.
--
-- NOTE FOR THE STAGE A SCRIPTS: this is a THIRD unapplied migration in the tree. Per the rule recorded in
-- docs/qa/isolated-test-environment-runbook.md §0b, it is added to UNAPPLIED / UNAPPLIED_VERSIONS and
-- EXPECTED_TOTAL in the same commit, so Stage A still reproduces production's 77 exactly.

create table if not exists public.attachment_object_references (
    id              uuid primary key default gen_random_uuid(),

    -- Physical ownership is NOT duplicated: this is the only link to bucket/path/content type/size,
    -- and it points at the P06-002 registry row that holds them.
    object_id       uuid        not null
        references public.attachment_objects (id) on delete restrict,

    -- Which relational holder references the object. Finer than attachment_objects.object_class,
    -- because one holder can carry two distinct references (an attachment and its thumbnail) and two
    -- holders can reference the same class (the link-preview cache and a message's JSONB preview).
    reference_class text        not null,

    -- Polymorphic subject identity, as text, because the real identities are not one type:
    --   message_attachment / message_attachment_thumbnail : '<message_id>/<position>'
    --   conversation_group_photo                          : '<conversation_id>'
    --   profile_avatar                                    : '<user_id>'
    --   sticker_pack_item                                 : '<sticker_pack_items.id>'
    --   dsar_export_job                                   : '<dsar_export_jobs.id>'
    --   link_preview_cache                                : '<url_hash>' (64 hex chars)
    --   link_preview_message                              : '<message_id>'
    --   manual / unknown                                  : an operator-chosen stable key
    -- No foreign key can enforce this; see INTEGRITY LIMITS above.
    reference_id    text        not null,

    created_at      timestamptz not null default now(),
    -- Role that wrote the reference, for audit of who claimed a reference. Not a credential.
    created_by_role text        not null default current_role,

    -- One row per (object, holder, subject). A second legitimate reference from the same holder is a
    -- different reference_class, so no role column is needed and no duplicate can be inserted.
    constraint attachment_object_references_key
        unique (object_id, reference_class, reference_id),
    -- A key must be usable as an identity: non-empty and bounded, so a malformed write is rejected here
    -- rather than silently producing an unmatchable reference during reconciliation.
    constraint attachment_object_references_id_check check (
        char_length(reference_id) between 1 and 512
    ),
    constraint attachment_object_references_class_check check (reference_class in (
        'message_attachment',
        'message_attachment_thumbnail',
        'conversation_group_photo',
        'profile_avatar',
        'sticker_pack_item',
        'dsar_export_job',
        'link_preview_cache',
        'link_preview_message',
        'manual',
        'unknown'
    ))
);

comment on table public.attachment_object_references is
    'P06-003 additive reference table (ADR 0070, proposed). Rows say "this holder legitimately uses that
    registered object"; physical identity stays in attachment_objects and is not duplicated here. Many
    references may point at one object. Created EMPTY: until the P06-004 backfill runs, the absence of a
    row means nothing at all and must never be read as "unreferenced". Deleting the last reference is what
    makes an object a deletion candidate, so reference writes and removals must be committed in the same
    server transaction as the relational change that caused them (P06-009). This table deletes no object,
    fixes none of the INC-002 erasure paths, and is not evidence that erasure works.';

comment on column public.attachment_object_references.object_id is
    'on delete restrict: a registered object cannot be removed while anything references it. With
    attachment_objects granting no delete to any role, a referenced object is protected from two
    directions. Neither is a claim of tamper-proofing against a superuser or the table owner.';

comment on column public.attachment_object_references.reference_id is
    'Polymorphic subject identity as text, because the referenced rows do not share a key type:
    message_attachments has a composite PK, link_preview_cache uses a 64-char hex url_hash, and
    messages.link_preview is JSONB with no path column. No foreign key can enforce it, so the reviewed
    functions that write these rows are the only enforcement point.';

comment on column public.attachment_object_references.reference_class is
    'Holder identity, deliberately finer than attachment_objects.object_class: a message attachment and
    its thumbnail are two classes so one row can hold two references, and link previews have both a cache
    holder and a per-message JSONB holder.';

-- Both access patterns are expected to be narrow and frequent:
--   * "how many references remain?" -> by object_id, feeding the eligibility decision later.
--   * "what does this row reference?" -> by (reference_class, reference_id), used when a message,
--     conversation, export or cache row is deleted and its references must go in the same transaction.
create index if not exists attachment_object_references_object_idx
    on public.attachment_object_references (object_id);

create index if not exists attachment_object_references_subject_idx
    on public.attachment_object_references (reference_class, reference_id);

-- Server-side only, like the registry. No client role can read or write references directly: they arrive
-- through reviewed SECURITY DEFINER functions (P06-009) so that owner binding, audience checks and the
-- same-transaction requirement live in one audited place instead of in RLS predicates spread across
-- clients. RLS is enabled anyway, so a future accidental grant does not silently expose the table.
alter table public.attachment_object_references enable row level security;

revoke all on public.attachment_object_references from public, anon, authenticated;
grant select, insert, update, delete on public.attachment_object_references to service_role;
