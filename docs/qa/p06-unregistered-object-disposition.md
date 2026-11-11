# The unregistered objects: what they actually are

**Measured 2026-11-11 against the live project, read-only.** The inventory
(`attachment_orphan_candidate_inventory()`, generated 09:06:50Z) reported **18** objects with no registry
row, **39,361,044 bytes**, every one of them `quarantined_unknown`. Its own `blind_spots` paragraph said:

> An unregistered object is NOT proven orphaned: the registry may be incomplete, and a missing registry row is
> not evidence that no reference exists.

That caution was not theoretical. This note is what the caution turned out to be about.

## The 13 `chat-media` objects are live user media

**The path is not opaque.** It is `chat-media/{conversation_id}/{sender_id}/{client_id}/0.{ext}`, and the third
segment is `messages.client_id` — not `messages.id`. Checked three ways:

| check | result |
| --- | --- |
| third segment matches `messages.client_id` | **13 / 13** |
| conversation segment exists in `conversations` | 13 / 13 |
| sender segment is a live profile | yes (`e093d25e…`, `3d0398f2…`, `c00236e8…`, `cfe04b49…`) |
| third segment matches `messages.id` | **0 / 13** |

The 13 files belong to **13 live messages** — 5 `image`, 3 `audio`, 3 `sticker`, 2 `video` — all encrypted
(`ciphertext` present), none deleted, in three real conversations holding 336 messages between them. The blobs
themselves are `application/octet-stream` with `cacheControl: no-cache`: the client encrypts before upload, so
nothing plaintext sits at rest.

**38,858,378 bytes of live, encrypted user media that no reference scan in this project can see.** The client
still renders it, because it derives the path from columns it already has. The database never records that the
reference exists.

Two consequences, both bad in different directions:

1. **A sweep would delete them.** The worker claims only registry rows, and these have none, so today they are
   unreachable — not because someone judged them safe, but because no code exists that would touch them. That
   safety is incidental. The moment an orphan path is enabled and taught to reach unregistered objects, these are
   exactly the objects it would call unknown, and they are live.
2. **An erasure would miss them.** Account deletion and export cleanup walk the registry. `chat-media` holds 0
   registry rows, so a deleted account's media would survive its own erasure — INC-002 in the opposite direction:
   bytes that outlive the authorisation for them.

## The 2 `avatars` objects are superseded versions

`avatars/{owner}/{uuid}.jpg`, both uploaded 2026-11-09 14:13 inside one minute, owner profile exists, **0**
references. The registry holds that account's current avatar; these are the files it replaced.

## The 3 `link-previews` objects are dead cache artifacts

From 2026-10-23, **0** live message references, **0** cache references, **0** registry rows. The fourth was erased
on 2026-11-11 as Stage D (AUDIT-122).

## Why the armed guard never saw any of this

`attachment_lifecycle_config.attachment_reference_guard_enabled` is `'true'`, and
`capture_message_attachment_reference` fires on inserts into `message_attachments`. That table holds **0** live
rows, with **56** inserts and **45** deletes in its statistics. A row trigger cannot fire on a row that no longer
exists, so every attachment whose row was removed became ownerless silently — while the object stayed.

The current `send_message` (deployed, verified by `pg_get_functiondef`) does insert `message_attachments` rows, so
this is a historical hole, not a live one. What it leaves behind is live media the registry cannot name.

## Disposition

| class | objects | bytes | verdict |
| --- | --- | --- | --- |
| `chat-media` | 13 | 38,858,378 | **Register, never delete.** Requires P06-067. |
| `avatars` | 2 | 194,794 | Superseded — erase on the owner's word |
| `link-previews` | 3 | 307,872 | Dead cache — erase on the owner's word |

Nothing here is deleted on this note's authority. The 5 non-media objects are the owner's decision; the 13 media
objects are not a cleanup decision at all.

---

## Resolution — 2026-11-11, later the same day (AUDIT-125)

The disposition above was carried out, in the order it was written:

* **The 13 `chat-media` objects were registered, not deleted.** `20270118122500` deployed at ledger 99; the gap report
  read **13** before and **0** after; the backfill returned `registered 13, referenced 13, failed 0`. All 13 are at
  lifecycle `uploaded` with a reference — 12 `message_attachment`, 1 `message_attachment_thumbnail`. Catalog, journal,
  `deletion_eligible`, `deletion_queued` and the candidate predicate did not move.
* **The other 5 remain untouched**, still the owner's decision: 3 dead link-preview thumbnails and 2 superseded
  avatars, 502,666 bytes. The inventory now reports exactly those five and nothing else.

What changed is not the byte count — it is who can name them. An erasure now walks past these 13 and finds them; an
orphan sweep can no longer call them unknown. The five that remain unregistered are unreachable by every deletion
path, which is the correct state for objects nobody has decided about.

---

## Final resolution — 2026-11-11 (AUDIT-126): the owner authorised erasure, and the inventory is empty

The five remaining objects were erased through the same path as everything else — registered, queued, and deleted by
the **worker calling the Storage API**, not by SQL:

| | before | after |
| --- | --- | --- |
| `storage.objects` | 36 | **31** |
| objects in `avatars` + `link-previews` | 7 | **2** (`avatars` only; `link-previews` is empty) |
| registry rows | 39 | **44** (rows kept — ADR 0070 forbids deleting them) |
| `deleted_confirmed` / `physical_state = confirmed` | 2 | **7** |
| `storage_deletion_journal` | 26 | **31** (one row per erasure) |
| `deletion_eligible` / `deletion_queued` | 0 / 1 | 0 / 1 |
| **P06-035 orphan inventory** | 5 objects / 502,666 B | **0 objects / 0 B** |

Worker answer (`net._http_response` id **1189**, HTTP 200): `examined 5, claimed 5, processed 5, confirmed 5, missing 0,
failed 0, outcomes_not_recorded 0`, every object `http_status 200` with `recorded: true`; `storage_objects_written 0`,
`registry_rows_deleted 0`.

**The two surviving `avatars` objects are the accounts' current avatars**, and both have a `profile_avatar`
reference — they were never orphans and were never candidates.

**Every object in this project is now accounted for.** 18 unregistered objects became: 13 known and protected
(live media), 5 erased with a recorded result. No object sits outside the registry, so for the first time the
orphan inventory is empty because the state is clean rather than because the question was not asked.
