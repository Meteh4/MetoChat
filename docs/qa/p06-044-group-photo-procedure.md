# P06-044 — the owner run that gives P06-039 its live half

**Why this needs you.** P06-039's acceptance is *"the old object is queued only after the conversation no longer
references it."* The writer chain is deployed and its ordering is rehearsed locally (28 checks, `tools/retention-tests/
group-photo-reference-transition.test.mjs`), but a local rehearsal cannot prove that a real photo, in a real bucket,
in a real group, goes through it. And this audit cannot create that photo: it has no upload path, and pointing a group
photo at an existing live media object would disturb real user data.

**The live starting position, measured 2026-11-11:** zero conversations carry a group photo, and the registry holds
**no `group_photo` row at all**. Whatever happens here is the first of its kind in this project.

## What to do — three actions, in order

1. **Create a synthetic group and set a photo on it.** Use the app (or any client) with a throwaway conversation.
   Upload one small image. This is the only step that must happen outside SQL.
2. **Replace that photo with a second image.** Upload a different image and set it as the group photo.
3. **Remove the group photo** (the "remove photo" action), leaving the group with none.

Do not delete the group conversation afterwards, and do not delete the two files from the bucket: the interesting
state is what the registry looks like *after* removal.

## What will be checked, and what it must read

After each action, one read-only query tells the whole story:

```sql
select c.id as conversation_id,
       c.group_photo_path,
       o.object_path,
       o.lifecycle_state,
       o.physical_state,
       o.owner_uuid,
       count(r.id) filter (where r.reference_class = 'conversation_group_photo') as group_photo_refs
from public.conversations c
left join public.attachment_objects o
       on o.bucket_id = 'chat-media'
      and o.object_path in (c.group_photo_path)
left join public.attachment_object_references r on r.object_id = o.id
where c.kind = 'group'
group by 1, 2, 3, 4, 5, 6
order by c.id;
```

| after | expected |
| --- | --- |
| action 1 (set) | one `group_photo` registry row, `lifecycle_state = 'uploaded'`, `physical_state = 'unknown'`, `owner_uuid` = **the uploader's id** (the second path segment), and exactly **1** `conversation_group_photo` reference |
| action 2 (replace) | the **new** object: 1 reference. The **old** object: registry row still present, `uploaded`, and **0** references — i.e. it is now a deletion candidate and was not one before |
| action 3 (remove) | the registry keeps **both** rows, neither has a `conversation_group_photo` reference, and `storage.objects` is untouched — no object is deleted by removing a photo |

Two additional checks the agent will run afterwards:

* `select count(*) from public.attachment_deletion_candidates()` — the unreferenced former photos **appear here** and
  nothing that is still referenced does.
* `select public.attachment_registry_catalog_report();` — every new object must show `catalog_present`, i.e. it must
  **not** appear in the registry-vs-catalog gap report.

## What would falsify the claim

* The old object losing its registry row (it must not — a photo is not an object deletion).
* The new object ending with zero references, which is what a drop-after-attach ordering bug looks like.
* Any object appearing in `attachment_deletion_candidates()` **while** it is the current photo.
* `storage.objects` shrinking during any of the three actions.

## Note that belongs with the result

The former photos stay `uploaded` and unreferenced, which makes them candidates but **not** deleted: marking is still
disabled (`retention_attachment_marking_enabled`), and the worker only ever claims rows that marking produced. That is
why this procedure is safe to run on live — it produces evidence, not erasure.
