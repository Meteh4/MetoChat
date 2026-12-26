-- P04-014 (server half): separate the DS-assigned per-group sequence from the committer's claimed MLS epoch.
--
-- This is additive to existing event rows: historic epochs are retained as claimed target epochs, while
-- `commit_seq` is backfilled in their existing order. A group-row lock serializes every new sequence assignment.
-- The Delivery Service still does not parse or verify MLS Commit bytes. P04-064 owns the user-confirmed recovery
-- path; this migration records the supersede reference but does not infer that a client-side confirmation occurred.

alter table public.mls_group_commit_events
    add column if not exists commit_seq bigint,
    add column if not exists claimed_prior_epoch bigint,
    add column if not exists supersedes_seq bigint;

with ranked as (
    select e.id,
           row_number() over (
               partition by e.conversation_id, e.group_id
               order by e.epoch asc, e.accepted_at asc, e.id asc
           )::bigint as assigned_seq
      from public.mls_group_commit_events e
     where e.commit_seq is null
)
update public.mls_group_commit_events e
   set commit_seq = ranked.assigned_seq,
       claimed_prior_epoch = e.epoch - 1
  from ranked
 where ranked.id = e.id;

alter table public.mls_group_commit_events
    alter column commit_seq set not null,
    alter column claimed_prior_epoch set not null;

-- A self-update/Remove Commit has no Welcome. Empty bytes are a real no-Welcome marker;
-- NULL remains reserved for recipient-sensitive server redaction in the page RPC.
alter table public.mls_group_commit_events
    drop constraint if exists mls_group_commit_events_welcome_nonempty, drop constraint if exists mls_group_commit_events_welcome_bounded,
    add constraint mls_group_commit_events_welcome_bounded
        check (char_length(welcome) <= 6000000);

alter table public.mls_group_commit_events
    drop constraint if exists mls_group_commit_events_group_matches_conversation,
    drop constraint if exists mls_group_commit_events_commit_seq_positive,
    drop constraint if exists mls_group_commit_events_claimed_prior_epoch_nonnegative,
    drop constraint if exists mls_group_commit_events_claimed_epoch_matches,
    drop constraint if exists mls_group_commit_events_supersedes_same_group_fk,
    drop constraint if exists mls_group_commit_events_sequence_unique,
    add constraint mls_group_commit_events_commit_seq_positive check (commit_seq > 0),
    add constraint mls_group_commit_events_claimed_prior_epoch_nonnegative check (claimed_prior_epoch >= 0),
    add constraint mls_group_commit_events_claimed_epoch_matches check (epoch = claimed_prior_epoch + 1),
    add constraint mls_group_commit_events_sequence_unique unique (conversation_id, group_id, commit_seq),
    add constraint mls_group_commit_events_supersedes_same_group_fk
        foreign key (conversation_id, group_id, supersedes_seq)
        references public.mls_group_commit_events (conversation_id, group_id, commit_seq)
        on delete cascade;

comment on column public.mls_group_commit_events.commit_seq is
    'Authoritative Delivery Service append order, assigned while the owning mls_conversation_groups row is locked; not an MLS epoch.';
comment on column public.mls_group_commit_events.claimed_prior_epoch is
    'Untrusted prior-epoch claim supplied by the committer, stored separately from commit_seq and never used as DS truth.';
comment on column public.mls_group_commit_events.supersedes_seq is
    'Optional pointer to an earlier candidate at the same claimed prior epoch; records client intent only and does not validate the referenced Commit.';

drop function if exists public.accept_mls_group_commit(uuid, text, bigint, text, text, text, text, text[]);

create or replace function public.accept_mls_group_commit(
    p_conversation_id uuid,
    p_group_id text,
    p_epoch bigint,
    p_commit text,
    p_commit_hash text,
    p_welcome text,
    p_sender_device_id text,
    p_key_packages text[] default '{}',
    p_claimed_prior_epoch bigint default null,
    p_supersedes_seq bigint default null
)
returns table (
    receipt_id uuid,
    group_id text,
    epoch bigint,
    commit_seq bigint,
    claimed_prior_epoch bigint,
    supersedes_seq bigint,
    commit_hash text,
    accepted_at timestamptz
)
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    current_group text;
    current_leaf_count integer;
    next_commit_seq bigint;
    existing public.mls_group_commit_events;
    superseded public.mls_group_commit_events;
    updated integer;
    package text;
    claimed_device_id text;
    recipient_device_ids text[] := '{}';
    decoded_commit bytea;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if p_group_id is null or p_group_id = '' or char_length(p_group_id) > 512
       or p_epoch is null or p_epoch < 1
       or p_commit is null or p_commit = ''
       or p_commit_hash is null or p_commit_hash !~ '^[0-9a-fA-F]{64}$'
       or p_welcome is null
       or p_sender_device_id is null
       or p_sender_device_id !~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
       or coalesce(array_length(p_key_packages, 1), 0) > 64
    then
        raise exception 'invalid_mls_commit' using errcode = 'EM016';
    end if;
    if char_length(p_commit) > 6000000 or char_length(p_welcome) > 6000000 then
        raise exception 'invalid_mls_commit' using errcode = 'EM016';
    end if;
    -- Older clients omit p_claimed_prior_epoch; their target p_epoch is retained as a
    -- compatibility claim. New clients send the prior epoch explicitly. This is shape checking,
    -- not MLS validation: the client remains responsible for proving local epoch adjacency.
    if p_claimed_prior_epoch is null then
        p_claimed_prior_epoch := p_epoch - 1;
    end if;
    if p_claimed_prior_epoch < 0
       or p_claimed_prior_epoch = 9223372036854775807
       or p_epoch <> p_claimed_prior_epoch + 1
    then
        raise exception 'invalid_mls_commit' using errcode = 'EM016';
    end if;

    if not exists (
        select 1
          from public.conversation_participants cp
          join public.conversations c on c.id = cp.conversation_id
         where cp.conversation_id = p_conversation_id
           and cp.user_id = me
           and c.kind = 'group'
           and c.group_e2ee_enabled
    ) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;
    if not exists (
        select 1 from public.mls_devices d
        where d.user_id = me
          and d.device_id = p_sender_device_id
          and d.lifecycle = 'active'
    ) then
        raise exception 'device_not_active' using errcode = 'EE025';
    end if;
    select g.group_id, g.leaf_count into current_group, current_leaf_count
      from public.mls_conversation_groups as g
     where g.conversation_id = p_conversation_id
     for update;
    if current_group is null or current_group <> p_group_id then
        raise exception 'wrong_mls_group' using errcode = 'EM017';
    end if;

    -- The client uses standard base64 for this RPC. The native hash is over the exact decoded
    -- commit bytes, and the DS recomputes it rather than trusting a caller-provided digest.
    begin
        decoded_commit := decode(p_commit, 'base64');
    exception when others then
        raise exception 'invalid_mls_commit' using errcode = 'EM016';
    end;
    if encode(sha256(decoded_commit), 'hex') <> lower(p_commit_hash) then
        raise exception 'mls_commit_hash_mismatch' using errcode = 'EM018';
    end if;

    select * into existing
      from public.mls_group_commit_events e
     where e.conversation_id = p_conversation_id
       and e.group_id = p_group_id
       and e.commit_hash = lower(p_commit_hash)
     for update;
    if existing.id is not null then
        if existing.epoch <> p_epoch
           or existing.claimed_prior_epoch <> p_claimed_prior_epoch
           or existing.supersedes_seq is distinct from p_supersedes_seq
           or existing.commit_hash <> lower(p_commit_hash)
           or existing.commit <> p_commit
           or existing.welcome <> p_welcome
           or existing.sender_user_id <> me
           or existing.sender_device_id <> p_sender_device_id
           or existing.key_packages <> coalesce(p_key_packages, '{}')
        then
            raise exception 'mls_commit_conflict' using errcode = 'EM019';
        end if;
        return query select existing.id, existing.group_id, existing.epoch,
                            existing.commit_seq, existing.claimed_prior_epoch, existing.supersedes_seq,
                            existing.commit_hash, existing.accepted_at;
        return;
    end if;

    -- `p_epoch` and p_claimed_prior_epoch are sender claims. Only commit_seq is server truth.
    -- Allocate it under the already-held group-row lock. A supersede points to a prior candidate
    -- in this same group; the Delivery Service cannot know whether that candidate was valid.
    if p_supersedes_seq is not null then
        select * into superseded
          from public.mls_group_commit_events e
         where e.conversation_id = p_conversation_id
           and e.group_id = p_group_id
           and e.commit_seq = p_supersedes_seq
         for update;
        if superseded.id is null
           or superseded.claimed_prior_epoch <> p_claimed_prior_epoch
        then
            raise exception 'mls_commit_conflict' using errcode = 'EM019';
        end if;
    end if;
    select coalesce(max(e.commit_seq), 0) + 1
      into next_commit_seq
      from public.mls_group_commit_events e
     where e.conversation_id = p_conversation_id
       and e.group_id = p_group_id;
    if coalesce(current_leaf_count, 0) + coalesce(array_length(p_key_packages, 1), 0) > 150 then
        raise exception 'mls_group_leaf_limit' using errcode = 'EM024';
    end if;

    if p_key_packages is not null then
        foreach package in array p_key_packages loop
            if package is null or package = '' or char_length(package) > 400000 then
                raise exception 'invalid_mls_commit' using errcode = 'EM016';
            end if;
            update public.mls_key_packages p
               set claimed_at = now()
             where p.device_id <> p_sender_device_id
               and p.key_package = package
               and p.claimed_at is null
               and exists (
                   select 1 from public.conversation_participants cp
                   where cp.conversation_id = p_conversation_id and cp.user_id = p.user_id
               )
               and exists (
                   select 1 from public.mls_devices d
                   where d.user_id = p.user_id
                     and d.device_id = p.device_id
                     and d.key_version = p.key_version
                     and d.lifecycle = 'active'
               )
            returning p.device_id into claimed_device_id;
            get diagnostics updated = row_count;
            if updated <> 1 then
                raise exception 'key_package_unavailable' using errcode = 'EE024';
            end if;
            recipient_device_ids := array_append(recipient_device_ids, claimed_device_id);
        end loop;
    end if;

    insert into public.mls_group_commit_events (
        conversation_id, group_id, epoch, commit_seq, claimed_prior_epoch, supersedes_seq,
        commit, commit_hash, welcome, sender_user_id, sender_device_id, key_packages, recipient_device_ids
    ) values (
        p_conversation_id, p_group_id, p_epoch, next_commit_seq, p_claimed_prior_epoch, p_supersedes_seq,
        p_commit, lower(p_commit_hash), p_welcome, me, p_sender_device_id,
        coalesce(p_key_packages, '{}'), recipient_device_ids
    )
    returning id, mls_group_commit_events.group_id, mls_group_commit_events.epoch,
              mls_group_commit_events.commit_seq, mls_group_commit_events.claimed_prior_epoch,
              mls_group_commit_events.supersedes_seq, mls_group_commit_events.commit_hash,
              mls_group_commit_events.accepted_at
    into receipt_id, group_id, epoch, commit_seq, claimed_prior_epoch, supersedes_seq, commit_hash, accepted_at;
    update public.mls_conversation_groups
       set leaf_count = leaf_count + coalesce(array_length(p_key_packages, 1), 0)
     where conversation_id = p_conversation_id;
    return next;
end;
$$;

comment on function public.accept_mls_group_commit(uuid, text, bigint, text, text, text, text, text[], bigint, bigint) is
    'Appends one opaque MLS Commit at the next per-group commit_seq and stores the sender-claimed prior epoch separately. A supersede pointer records client intent only; the DS does not validate the Commit.';
revoke all on function public.accept_mls_group_commit(uuid, text, bigint, text, text, text, text, text[], bigint, bigint) from public, anon;
grant execute on function public.accept_mls_group_commit(uuid, text, bigint, text, text, text, text, text[], bigint, bigint) to authenticated;


drop function if exists public.get_mls_group_commit_events(uuid, bigint);
drop function if exists public.get_mls_group_commit_events(uuid, bigint, integer), public.get_mls_group_commit_events(uuid, bigint, integer, bigint);

create or replace function public.get_mls_group_commit_events(
    p_conversation_id uuid,
    p_after_epoch bigint default 0,
    p_limit integer default 32,
    p_after_sequence bigint default 0
) returns table (
    receipt_id uuid,
    group_id text,
    epoch bigint,
    commit_seq bigint,
    claimed_prior_epoch bigint,
    supersedes_seq bigint,
    superseded_by_seq bigint,
    commit text,
    commit_hash text,
    welcome text,
    sender_user_id uuid,
    sender_device_id text,
    recipient_device_ids text[],
    accepted_at timestamptz
)
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    my_devices text[];
    max_page constant integer := 64;
    max_response_bytes constant bigint := 8388608;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;

    if p_limit is null or p_limit < 1 or p_limit > max_page then
        raise exception 'group_commit_page_invalid' using errcode = 'EE029';
    end if;

    if not exists (
        select 1 from public.conversation_participants cp
        join public.conversations c on c.id = cp.conversation_id
        where cp.conversation_id = p_conversation_id
          and cp.user_id = me
          and c.kind = 'group'
          and c.group_e2ee_enabled
    ) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;

    -- Own devices, read once. `coalesce` matters: a member whose devices are all gone has an empty array, and
    -- NULL && text[] is NULL, which would silently turn the third disjunct unknown for every row.
    select coalesce(array_agg(d.device_id), '{}')
      into my_devices
      from public.mls_devices d
     where d.user_id = me;

    return query
    select o.id, o.group_id, o.epoch, o.commit_seq, o.claimed_prior_epoch, o.supersedes_seq,
           o.superseded_by_seq, o.commit, o.commit_hash, case when o.welcome_for_me then o.welcome end,
           o.sender_user_id, o.sender_device_id, o.recipient_device_ids, o.accepted_at
      from (
        select e.id, e.group_id, e.epoch, e.commit_seq, e.claimed_prior_epoch, e.supersedes_seq,
               (select max(e2.commit_seq)
                  from public.mls_group_commit_events e2
                 where e2.conversation_id = e.conversation_id
                   and e2.group_id = e.group_id
                   and e2.supersedes_seq = e.commit_seq) as superseded_by_seq,
               e.commit, e.commit_hash, e.welcome, e.sender_user_id, e.sender_device_id,
               e.recipient_device_ids, e.accepted_at,
               (e.sender_user_id = me
                or cardinality(e.recipient_device_ids) = 0
                or e.recipient_device_ids && my_devices) as welcome_for_me,
               row_number() over (order by e.commit_seq asc) as page_row,
               sum(char_length(e.commit)
                   + (case when (e.sender_user_id = me
                                 or cardinality(e.recipient_device_ids) = 0
                                 or e.recipient_device_ids && my_devices)
                           then char_length(e.welcome) else 0 end))
                   over (order by e.commit_seq asc rows between unbounded preceding and current row) as running_bytes
          from public.mls_group_commit_events e
         where e.conversation_id = p_conversation_id
           and e.claimed_prior_epoch >= greatest(coalesce(p_after_epoch, 0), 0)
           and e.commit_seq > greatest(coalesce(p_after_sequence, 0), 0)
      ) o
     where o.page_row <= p_limit
       and (o.running_bytes <= max_response_bytes or o.page_row = 1)
     order by o.commit_seq asc;
end;
$$;

comment on function public.get_mls_group_commit_events(uuid, bigint, integer, bigint) is
    'Bounded page ordered by DS-assigned commit_seq. p_after_epoch filters on the sender-claimed prior epoch, not server epoch truth; p_after_sequence is an independent DS cursor. superseded_by_seq marks a row named by a later supersede pointer; the client must discard that row before decoding its Welcome. Welcome remains recipient-redacted. An empty page means no more rows match the supplied cursors, not that an unresolved rejected candidate was applied.';
revoke all on function public.get_mls_group_commit_events(uuid, bigint, integer, bigint) from public, anon, authenticated;
grant execute on function public.get_mls_group_commit_events(uuid, bigint, integer, bigint) to authenticated;

create or replace function public.commit_mls_message(
    p_conversation_id uuid,
    p_client_id uuid,
    p_mls_transport text,
    p_mls_group_id text,
    p_mls_epoch bigint,
    p_mls_message_digest text
)
returns public.mls_messages
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    conversation_kind public.conversation_kind;
    encryption_enabled boolean;
    current_group_id text;
    canonical_group_id text;
    saved public.mls_messages;
    transport_bytes bytea;
    transport_offset integer;
    field_length bigint;
    envelope_conversation text;
    envelope_group_id bytea;
    envelope_sender_device text;
    envelope_client_id text;
    envelope_epoch_bytes bytea;
    envelope_message bytea;
    envelope_epoch bigint := 0;
    envelope_group_id_text text;
    envelope_message_digest text;
    canonical_transport text;
    byte_index integer;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EM401';
    end if;
    if p_conversation_id is null
        or p_client_id is null
        or p_mls_transport is null
        or p_mls_transport = ''
        or p_mls_group_id is null
        or p_mls_group_id = ''
        or p_mls_epoch is null
        or p_mls_epoch < 0
        or p_mls_message_digest is null
        or p_mls_message_digest = ''
        or char_length(p_mls_transport) > 1400000
    then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end if;
    if p_mls_transport !~ '^[A-Za-z0-9_-]+$'
        or char_length(p_mls_group_id) not between 2 and 340
        or p_mls_group_id !~ '^[A-Za-z0-9_-]+$'
        or p_mls_message_digest !~ '^[A-Za-z0-9_-]{43}$'
    then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end if;

    -- Membership is checked before parsing the opaque payload. A caller cannot use this RPC to
    -- probe transport/suite details for a conversation it does not participate in.
    select c.kind, c.group_e2ee_enabled
      into conversation_kind, encryption_enabled
      from public.conversations c
      join public.conversation_participants cp on cp.conversation_id = c.id
     where c.id = p_conversation_id
       and cp.user_id = me
     for update of c;
    if not found then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;
    if conversation_kind is distinct from 'group' or not encryption_enabled then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end if;

    -- The opaque GroupId is bound to this conversation's server directory row. The group state
    -- itself remains client-owned; this check only prevents a caller from moving an envelope
    -- between conversations or inventing a second GroupId for the same conversation. The older
    -- group-directory RPC stores standard padded Base64, while the message transport contract uses
    -- canonical unpadded Base64url; normalize only that representation boundary.
    select g.group_id
      into current_group_id
      from public.mls_conversation_groups g
     where g.conversation_id = p_conversation_id
     for update;
    canonical_group_id := rtrim(
        replace(replace(replace(current_group_id, '+', '-'), '/', '_'), E'\n', ''),
        '='
    );
    if current_group_id is null or canonical_group_id <> p_mls_group_id then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end if;

    -- Decode and validate the version-2 MTCM projection. The two-byte suite field is the selected
    -- MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519 suite (0x0001); every other suite/version is
    -- rejected rather than reinterpreted. The application message remains opaque.
    begin
        transport_bytes := decode(
            replace(replace(p_mls_transport, '-', '+'), '_', '/') ||
                repeat('=', (4 - (char_length(p_mls_transport) % 4)) % 4),
            'base64'
        );
        canonical_transport := rtrim(
            replace(
                replace(
                    replace(
                        replace(encode(transport_bytes, 'base64'), '+', '-'),
                        '/',
                        '_'
                    ),
                    E'\n',
                    ''
                ),
                E'\r',
                ''
            ),
            '='
        );
        if canonical_transport <> p_mls_transport then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        if octet_length(transport_bytes) < 7
            or octet_length(transport_bytes) > 1048576
            or substring(transport_bytes from 1 for 4) <> convert_to('MTCM', 'UTF8')
            or get_byte(transport_bytes, 4) <> 2
            or get_byte(transport_bytes, 5) <> 0
            or get_byte(transport_bytes, 6) <> 1
        then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;

        transport_offset := 8;

        if transport_offset + 3 > octet_length(transport_bytes) then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        field_length := (get_byte(transport_bytes, transport_offset - 1)::bigint * 16777216)
            + (get_byte(transport_bytes, transport_offset)::bigint * 65536)
            + (get_byte(transport_bytes, transport_offset + 1)::bigint * 256)
            + get_byte(transport_bytes, transport_offset + 2)::bigint;
        transport_offset := transport_offset + 4;
        if field_length < 1 or field_length > 128
            or transport_offset + field_length - 1 > octet_length(transport_bytes)
        then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        envelope_conversation := convert_from(
            substring(transport_bytes from transport_offset for field_length::integer),
            'UTF8'
        );
        transport_offset := transport_offset + field_length;

        if transport_offset + 3 > octet_length(transport_bytes) then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        field_length := (get_byte(transport_bytes, transport_offset - 1)::bigint * 16777216)
            + (get_byte(transport_bytes, transport_offset)::bigint * 65536)
            + (get_byte(transport_bytes, transport_offset + 1)::bigint * 256)
            + get_byte(transport_bytes, transport_offset + 2)::bigint;
        transport_offset := transport_offset + 4;
        if field_length < 1 or field_length > 255
            or transport_offset + field_length - 1 > octet_length(transport_bytes)
        then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        envelope_group_id := substring(transport_bytes from transport_offset for field_length::integer);
        transport_offset := transport_offset + field_length;

        if transport_offset + 3 > octet_length(transport_bytes) then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        field_length := (get_byte(transport_bytes, transport_offset - 1)::bigint * 16777216)
            + (get_byte(transport_bytes, transport_offset)::bigint * 65536)
            + (get_byte(transport_bytes, transport_offset + 1)::bigint * 256)
            + get_byte(transport_bytes, transport_offset + 2)::bigint;
        transport_offset := transport_offset + 4;
        if field_length < 1 or field_length > 128
            or transport_offset + field_length - 1 > octet_length(transport_bytes)
        then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        envelope_sender_device := convert_from(
            substring(transport_bytes from transport_offset for field_length::integer),
            'UTF8'
        );
        transport_offset := transport_offset + field_length;

        if transport_offset + 3 > octet_length(transport_bytes) then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        field_length := (get_byte(transport_bytes, transport_offset - 1)::bigint * 16777216)
            + (get_byte(transport_bytes, transport_offset)::bigint * 65536)
            + (get_byte(transport_bytes, transport_offset + 1)::bigint * 256)
            + get_byte(transport_bytes, transport_offset + 2)::bigint;
        transport_offset := transport_offset + 4;
        if field_length < 1 or field_length > 128
            or transport_offset + field_length - 1 > octet_length(transport_bytes)
        then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        envelope_client_id := convert_from(
            substring(transport_bytes from transport_offset for field_length::integer),
            'UTF8'
        );
        transport_offset := transport_offset + field_length;

        if transport_offset + 3 > octet_length(transport_bytes) then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        field_length := (get_byte(transport_bytes, transport_offset - 1)::bigint * 16777216)
            + (get_byte(transport_bytes, transport_offset)::bigint * 65536)
            + (get_byte(transport_bytes, transport_offset + 1)::bigint * 256)
            + get_byte(transport_bytes, transport_offset + 2)::bigint;
        transport_offset := transport_offset + 4;
        if field_length <> 8 or transport_offset + field_length - 1 > octet_length(transport_bytes) then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        envelope_epoch_bytes := substring(transport_bytes from transport_offset for 8);
        transport_offset := transport_offset + 8;
        for byte_index in 0..7 loop
            envelope_epoch := envelope_epoch * 256 + get_byte(envelope_epoch_bytes, byte_index);
        end loop;

        if transport_offset + 3 > octet_length(transport_bytes) then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        field_length := (get_byte(transport_bytes, transport_offset - 1)::bigint * 16777216)
            + (get_byte(transport_bytes, transport_offset)::bigint * 65536)
            + (get_byte(transport_bytes, transport_offset + 1)::bigint * 256)
            + get_byte(transport_bytes, transport_offset + 2)::bigint;
        transport_offset := transport_offset + 4;
        if field_length < 1
            or field_length > 1048576
            or transport_offset + field_length - 1 > octet_length(transport_bytes)
        then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        envelope_message := substring(transport_bytes from transport_offset for field_length::integer);
        transport_offset := transport_offset + field_length;

        if transport_offset <> octet_length(transport_bytes) + 1 then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;

        envelope_group_id_text := rtrim(
            replace(
                replace(
                    replace(
                        replace(encode(envelope_group_id, 'base64'), '+', '-'),
                        '/',
                        '_'
                    ),
                    E'\n',
                    ''
                ),
                E'\r',
                ''
            ),
            '='
        );
        envelope_message_digest := rtrim(
            replace(
                replace(
                    replace(
                        replace(encode(extensions.digest(envelope_message, 'sha256'), 'base64'), '+', '-'),
                        '/',
                        '_'
                    ),
                    E'\n',
                    ''
                ),
                E'\r',
                ''
            ),
            '='
        );

        if envelope_conversation <> p_conversation_id::text
            or envelope_client_id <> p_client_id::text
            or envelope_group_id_text <> p_mls_group_id
            or envelope_epoch <> p_mls_epoch
            or envelope_message_digest <> p_mls_message_digest
        then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
    exception when others then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end;

    -- P03-042: check an existing canonical row before the current-epoch gate. An exact retry
    -- remains a confirmation even after a later membership commit advances the group cursor;
    -- a different same-ID payload is an explicit EM027 conflict.
    select *
      into saved
      from public.mls_messages m
     where m.conversation_id = p_conversation_id
       and m.client_id = p_client_id
     for update;
    if found then
        if saved.sender_id is distinct from me
           or saved.group_id is distinct from p_mls_group_id
           or saved.epoch is distinct from p_mls_epoch
           or saved.mls_transport is distinct from p_mls_transport
           or saved.mls_message_digest is distinct from p_mls_message_digest
        then
            raise exception 'mls_message_conflict' using errcode = 'EM027';
        end if;
        return saved;
    end if;

    -- `p_mls_epoch` is an authenticated-envelope claim, not the Delivery Service's epoch truth.
    -- The caller's local OpenMLS state and every recipient's OpenMLS verification remain authoritative.

    insert into public.mls_messages (
        conversation_id,
        sender_id,
        group_id,
        epoch,
        client_id,
        mls_transport,
        mls_message_digest
    ) values (
        p_conversation_id,
        me,
        p_mls_group_id,
        p_mls_epoch,
        p_client_id,
        p_mls_transport,
        p_mls_message_digest
    )
    on conflict on constraint mls_messages_conversation_client_key do nothing
    returning * into saved;

    if not found then
        select *
          into saved
          from public.mls_messages m
         where m.conversation_id = p_conversation_id
           and m.client_id = p_client_id
         for update;
        if not found
           or saved.sender_id is distinct from me
           or saved.group_id is distinct from p_mls_group_id
           or saved.epoch is distinct from p_mls_epoch
           or saved.mls_transport is distinct from p_mls_transport
           or saved.mls_message_digest is distinct from p_mls_message_digest
        then
            -- A concurrent insert can win the canonical client-ID constraint between the initial
            -- lookup and this insert. Re-read it and return the same typed conflict refusal rather
            -- than treating the losing request as accepted.
            raise exception 'mls_message_conflict' using errcode = 'EM027';
        end if;
    end if;

    return saved;
end;
$$;

comment on function public.commit_mls_message(uuid, uuid, text, text, bigint, text) is
    'Validates participant membership and the exact MLS transport envelope; the DS does not advance or gate an epoch from unverified Commit claims. Recipients validate application ciphertext against local OpenMLS state.';

notify pgrst, 'reload schema';
