# Storage orphan reconciliation — read-only inventory

**Tasks:** P00-092 (inventory), feeds P00-089 (recoverability verdict) and P00-093 (restore decision).
**Context:** `docs/security/incident-retention-storage-loss.md` (INC-001),
`docs/security/incident-storage-erasure-failure.md` (INC-002).
**Scope:** this runbook **reads and compares**. It deletes nothing, restores nothing, and checks no box.

---

## STOP — physical reconciliation method not established (2026-11-09)

**Do not use the commands or conclusions in the historical sections below to execute P00-092.**
The Supabase project S3-compatible endpoint is not demonstrated to be an independent listing of
underlying blob storage. In the upstream Storage source at commit
[`dd568db94935a66d343189658074814c05b30a54`](https://github.com/supabase/storage/tree/dd568db94935a66d343189658074814c05b30a54),
[S3 `listObjectsV2`](https://github.com/supabase/storage/blob/dd568db94935a66d343189658074814c05b30a54/src/storage/protocols/s3/s3-handler.ts)
delegates to the bucket listing, which [calls `this.db.listObjectsV2`](https://github.com/supabase/storage/blob/dd568db94935a66d343189658074814c05b30a54/src/storage/object.ts).
This is upstream source inspection, **not** a determination of the deployed service version. It is
sufficient to invalidate this runbook's assumption that the project's S3 endpoint necessarily lists
blobs independently of the catalog. Its listings cannot establish that catalog-less blobs are absent,
nor does listing an object establish that its bytes are downloadable.

Additionally, the historical shell pipelines below can mask listing failures, parse object names
incorrectly, and compare changing snapshots. The previous empty-diff and broken-reference verdicts
are therefore **not valid**. No project S3 listing was performed by this investigation.

**Next step:** ask Supabase Support for a documented, independent physical-backend inventory or
reconciliation method for this managed project, its scope/limitations, and whether they can supply
per-bucket counts and correlate affected objects. Do not send credentials or object paths in chat.
Preserve outputs privately outside Git. An unavailable method or denied access is **Unknown**, not
zero or evidence of erasure. P00-092 remains open; P00-089/090/093/094 cannot be resolved from the
historical diff. Any recovery, deletion, deployment or support-directed destructive action still
requires separate explicit owner approval.

---

## Historical procedure — invalidated, do not execute

The sections below are retained only to explain the prior proposal; claims that it is authoritative,
that an empty diff proves bytes are gone, and that catalog-vs-S3 listings prove physical state are
superseded by the STOP notice above.

## 0. Safety and scope

Every command here is a listing or an export to a local file. There is no `DELETE`, no `INSERT`, no
`aws s3 sync --delete`, and no migration. Do **not** add `--delete` to any command in this document.

Run the orphan inventory **after** the INC-001 brake is applied, so the numbers do not move while you
measure. Keep the output files outside Git per `docs/qa/manual-evidence-workflow.md`.

You need:

- **S3 credentials** — Supabase Dashboard → Storage → Settings → *S3 Connection* → new access key.
  Create them in the dashboard; never paste secret keys into chat.
- **The endpoint and region** — shown on that same Settings page. This project is `ap-northeast-2`,
  ref `wflcfgmqwymgqnuuxwqc`, but confirm against the page.
- **AWS CLI v2** installed locally.

## 1. Configure a profile

```bash
aws configure --profile metochat-s3
```

Enter the access key ID and secret from the dashboard. Region: the value shown on the Storage
Settings page. Output format: `json`.

Set the endpoint once for readability:

```bash
export SB_ENDPOINT="https://wflcfgmqwymgqnuuxwqc.supabase.co/storage/v1/s3"
export SB_REGION="ap-northeast-2"
```

## 2. List what actually exists in the backend

This is the authoritative answer to "did the bytes survive?".

```bash
aws s3 ls "s3://chat-media/" \
  --recursive --profile metochat-s3 \
  --endpoint-url "$SB_ENDPOINT" --region "$SB_REGION" \
  | awk '{print $4}' | sort > s3_chat_media.txt

wc -l s3_chat_media.txt
```

Repeat for the other buckets implicated in INC-002 (`delete_account` sweeps the first three):

```bash
for b in avatars sticker-library dsar-exports link-previews; do
  aws s3 ls "s3://$b/" --recursive --profile metochat-s3 \
    --endpoint-url "$SB_ENDPOINT" --region "$SB_REGION" \
    | awk '{print $4}' | sort > "s3_$b.txt"
  echo "$b: $(wc -l < "s3_$b.txt")"
done
```

If a listing fails with an authorization error, report the exact error rather than guessing — S3
protocol access may need to be enabled for the project.

## 3. Export what the catalog claims

In the Supabase **SQL Editor** (read-only), one bucket at a time:

```sql
select name
from storage.objects
where bucket_id = 'chat-media'
order by name;
```

Save the `name` column, one path per line, sorted, as `db_chat_media.txt`. From a terminal with
`psql` you can avoid manual copying — take the connection string from Dashboard → Connect, and do
not commit it:

```bash
psql "$SUPABASE_DB_URL" -Atc \
  "select name from storage.objects where bucket_id='chat-media' order by name" \
  | sort > db_chat_media.txt
```

## 4. Diff the two layers

The two `comm` invocations produce the only two categories that matter: `orphaned_bytes.txt` holds bytes
present in the backend with **no** catalog row — the INC-001 recovery candidates and the INC-002 erasure
failures — while `broken_refs.txt` holds catalog rows with **no** bytes, i.e. broken URLs such as the group
photo in INC-001 §2.6.

The block contains **no comments on purpose**: interactive zsh treats a pasted `#` as an argument, not a
comment, so the command aborts (see AUDIT-080).

```bash
comm -13 db_chat_media.txt s3_chat_media.txt > orphaned_bytes.txt
comm -23 db_chat_media.txt s3_chat_media.txt > broken_refs.txt
echo "orphaned bytes: $(wc -l < orphaned_bytes.txt)"
echo "broken refs:    $(wc -l < broken_refs.txt)"
```

Interpretation:

| Result | Meaning |
| --- | --- |
| `orphaned_bytes.txt` non-empty | Bytes survived SQL deletion. Recovery may be possible (P00-093); erasure did **not** happen (INC-002). |
| `orphaned_bytes.txt` empty | Bytes are gone — either the scanner removed them or the premise does not hold here. Record as such. |
| `broken_refs.txt` non-empty | Live rows point at missing bytes. INC-001 §2.6 predicted at least one. |

## 5. Cross-check the live media objects

**Do not expect a fixed object count.** This project is in active use: `chat-media` held 3 objects at
the INC-001 observation and **10** when re-read on 2026-11-09 15:20 UTC. A hardcoded "expect three
rows" assertion would report a false failure on every subsequent upload. Assert the *predicate*
instead — every catalogued `chat-media` object still maps to a live, undeleted message:

```sql
select o.name, o.created_at,
       (select count(*) from public.messages m
        where m.client_id::text = split_part(o.name, '/', 3)
          and m.deleted_at is null) as live_message_refs
from storage.objects o
where o.bucket_id = 'chat-media'
order by o.created_at;
```

Expected while the brake holds: **every** row has `live_message_refs >= 1`, and **every** name is also
present in `s3_chat_media.txt`. A row with `live_message_refs = 0` is a catalog orphan candidate; a
name absent from the S3 listing is a broken reference. Either is a finding; a rising row count is not.

To confirm the specific objects INC-001 §2.7 flagged survived, partition on the containment timestamp
rather than on a total. This is the query that was actually run and verified:

```sql
select count(*) filter (where created_at < '2026-11-09 11:40:00+00') as pre_brake_objects,
       count(*) filter (where created_at >= '2026-11-09 11:40:00+00') as post_brake_objects,
       coalesce(sum((metadata->>'size')::bigint)
         filter (where created_at < '2026-11-09 11:40:00+00'
                   and metadata->>'size' ~ '^[0-9]+$'), 0) as pre_brake_bytes
from storage.objects where bucket_id = 'chat-media';
```

Verified 2026-11-09 15:20 UTC: `pre_brake_objects = 3`, `pre_brake_bytes = 895720` — byte-identical to
the INC-001 baseline, so the three flagged objects are intact — and `post_brake_objects = 7`, which are
ordinary new uploads. The `~ '^[0-9]+$'` guard is required: an unguarded `::bigint` cast on malformed
metadata raises and aborts the whole query.

## 6. Measure the erasure gap

There is no SQL view of physical usage on this project (`storage.buckets_analytics` is empty). Use:

- Dashboard → Reports → Storage, for total physical usage, and
- the per-bucket line counts from §2 versus §3, for the orphan delta.

To size the INC-002 exposure, also record how many accounts were deleted while the affected
`delete_account` definition was live. If no deletion audit exists, record **Unknown** — do not
estimate.

## 7. What to report back

For P00-092, per bucket: catalog count, backend count, orphan count, broken-ref count, and the
command output that establishes them. Attach an evidence ID per
`docs/qa/manual-evidence-workflow.md`. Where a listing could not be obtained, report **Unknown**
with the exact error.

This inventory answers P00-089. It does **not** authorise a restore (P00-093) or any deletion.

## 8. Boundary

Read-only. No box is checked by running this. Restoring catalog rows, deleting orphaned bytes, and
contacting Supabase Support are separate owner decisions. In particular, **do not** run
`aws s3 sync --delete` or empty a bucket to "clean up" — that would destroy the very bytes that make
INC-001 recoverable.
