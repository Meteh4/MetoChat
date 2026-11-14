# P06-069 — the client must stop erasing media bytes (implementation spec)

**Status:** server-side defence written and not deployed (`20270118123000`); the client change below is **not** applied.
**Why this exists:** a real user action on 2026-11-11 produced a registry-versus-bytes drift in nine seconds, and the
cause was in this repository rather than in the database.

## 1. The defect, with the evidence that found it

The owner set a group photo, then replaced it. The database did everything right: two `group_photo` objects were
registered, one reference existed, and after the replacement the old object was unreferenced while still registered.

Then the client deleted the old object's bytes itself. Journal row **40**: bucket `chat-media`, the replaced photo's
path, `deleted_by_role = supabase_storage_admin`, `physical_state = unknown`, `deleted_at = 10:35:04` — nine seconds
after the object was created at `10:34:55`. Its registry row still said `uploaded`, and `storage.objects` no longer
had it. Both marking paths require *zero references*, so nothing would ever have queued it; the row would have sat
there claiming bytes that were gone until somebody noticed.

## 2. The two call sites

`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/group/OfflineFirstGroupRepository.kt`

**Replacement — `uploadGroupPhoto`, after `remote.setGroupPhoto(...)` succeeds:**

```kotlin
current.groupPhotoPath?.let { oldPath ->
    suspendRunCatching { media.delete(listOf(oldPath)) }
        .onFailure { log.w(it) { "Deleting the previous group photo failed" } }
}
```

**Removal — `removeGroupPhoto`, after `remote.removeGroupPhoto(...)` succeeds:**

```kotlin
current.groupPhotoPath?.let { oldPath ->
    suspendRunCatching { media.delete(listOf(oldPath)) }
        .onFailure { log.w(it) { "Deleting the removed group photo failed" } }
}
```

The comment above the second one calls it "housekeeping". It is not: it is a direct Storage API erasure of a
`chat-media` object, which ADR 0070 reserves to the worker, and it is what defeated P06-044's acceptance.

## 3. Required behaviour

1. **Delete neither block.** After a successful `setGroupPhoto`/`removeGroupPhoto`, the conversation's reference
   transition is already complete on the server: the previous subject's references are dropped by the capture trigger,
   and the registry row stays with zero references. That row is the input the marking path consumes. Removing the
   client delete is the whole client fix.
2. **Do not add a replacement RPC.** The object is already unreferenced; queueing it is
   `mark_attachment_deletion_candidates`'s job and erasing it is the worker's. A client-side "please delete this"
   endpoint would recreate the same bypass with extra steps.
3. **Keep the uncommitted-upload cleanup.** The `catch` block's `media.delete(listOf(photoPath))` removes an object
   whose `setGroupPhoto` never ran. It has no registry row and no reference; deleting it is the only way to avoid an
   orphan on a failed upload. Leave it, and note in the comment that it is a client-side delete of an **unregistered**
   object — the one case where the client may still touch Storage. If that delete fails, the object becomes P06-035
   inventory, which is visible and counted.
4. **Add the missing UI action.** `removeGroupPhoto` exists in the repository and is exercised by tests; no surface
   reaches it. A removal affordance for group admins, with the existing confirmation pattern, is part of this box
   because a removal users cannot perform is a removal they will ask an operator to perform — which is how this box
   was discovered.
5. **Say what changed, in the UI.** After P06-069 the old photo's bytes remain in Storage until the owner opens the
   marking and worker knobs. That is correct (retention with a record) but it means "remove photo" removes it from the
   conversation immediately and from Storage later. The label must not promise otherwise; ADR 0036 §5 is the wording
   precedent.

## 4. Server-side defence, written and pending deploy

`20270118123000_catalog_removal_physical_state.sql` adds an `AFTER DELETE` trigger on `storage.objects` that sets the
matching registry row's `physical_state = 'missing'` and stamps `physical_checked_at`. It changes no lifecycle state,
edits no reference, writes no journal row, and raises nothing (a registry repair must never make a legitimate delete
fail). It also adds `catalog_deletion_trigger_status()`, the P00-101 self-check: are both `storage.objects` triggers
still installed after a platform upgrade, and is any row currently claiming absent bytes.

This does **not** make the client's behaviour acceptable; it makes the registry truthful while the client is fixed.
Local evidence: `tools/retention-tests/catalog-removal-physical-state.test.mjs`, **18 checks**.

## 5. The policy question — decided 2026-11-11: the registry decides

`storage.objects` carried a client `DELETE` policy for `chat-media`. Its predicate protected *sent attachments* — it refused a
delete when a `message_attachments` row pointed at the path — but a **group photo has a registry row and no
`message_attachments` row**, so the predicate was satisfied and the client could erase it. That is the mechanism behind journal
row 40.

**The decision: a signed-in client may delete an object only when it has no registry row at all.**

| option | verdict |
| --- | --- |
| Reservation-scoped time window | Rejected. Precise, but it couples the Storage policy to `reservation_expires_at`, and an object registered between the check and the delete would still be erasable. |
| Service-role cleanup endpoint | Rejected. It adds a remote call on every cancelled upload and a new way for a client to ask the server to erase bytes — the shape ADR 0070 exists to remove. |
| **The registry decides** | **Chosen.** An unregistered object is one no lifecycle path has claimed: a cancelled or failed upload. A registered object belongs to the lifecycle, and only the worker erases those. |

**Implemented in** `20270118123100_registered_objects_undeletable_by_client.sql`: a `catalog_object_is_registered(bucket, name)`
definer function (the policy predicate runs as the caller, which holds no privilege on the registry), and the `chat-media` delete
policy rebuilt with the registry guard **added to** — not replacing — the older `message_attachments` guard. Keeping both matters:
historical objects can carry a `message_attachments` row without a registry row, and swapping one guard for the other would reopen
the hole the first was written for. Local evidence: **16 checks**, including that an abandoned unregistered upload is still
deletable and a sent attachment is still refused.

**Scope, deliberately narrow:** only `chat-media`. `avatars` and `sticker-library` carry delete policies of the same shape, and
**as of 2026-11-11 we know their clients do delete objects directly** — this replaces an earlier "unverified" note that was itself a
correction of an earlier guess, so both the guess and the hedge are now discharged by reading the code:

| class | the call | where | in which flow |
| --- | --- | --- | --- |
| avatar | `remote.deleteAvatars(listOf(path))` → `avatars.delete(paths)` | `OfflineFirstProfileRepository.deletePreviousAvatar` | after a **successful** profile-photo update, and for the uncommitted upload on failure |
| sticker | `remote.deleteSticker(owned)` → `bucket.delete(path)` | `StickerLibraryBackupSynchronizer.deleteRemoteObject` | during backup reconcile, for tombstoned or relocated rows |

Both are Storage API deletes of registry-covered objects. So narrowing those two policies **now** would not merely "risk breaking" a
flow — it would fail **silently**: an RLS-refused Storage delete is a no-op that returns zero rows, so the object survives, no error
reaches the user, and every replaced avatar and every reconciled sticker quietly becomes an orphan the registry still calls
`uploaded`. That is worse than a crash, and it is the reason these two stay follow-ups: the client change comes first, then the
policy, in that order, per class.

**The one flow this constrains later:** when the client adopts the reservation path (P06-011), an abandoned upload will have a
`reserved` row and its delete will be refused. The correct exit is `release_upload_reservation`, not a wider policy — the
reservation exists so cleanup is decided by the registry rather than by whoever holds the path.

**What this does not do:** it does not make the client stop calling `media.delete`. It makes the call fail, which the client
already handles (`suspendRunCatching`), so the user sees nothing and the object survives with zero references — the input the
marking path wants. The Kotlin change in §3 remains the clean fix; this is the server refusing, so a client that forgets still
cannot erase.

## 6. How to verify the fix

Run the P06-044 procedure again (`docs/qa/p06-044-group-photo-procedure.md`), with the knobs still closed:

| after | expected with P06-069 applied | what it was before |
| --- | --- | --- |
| set | 1 group with photo, 2 `group_photo` rows, 1 reference | same |
| replace | old row `uploaded`, **0 references**, catalog object **still present** | catalog object gone, journal row added |
| remove | 0 references, 0 groups with photo, both rows still `uploaded` | same, but one object already destroyed |
| `catalog_deletion_trigger_status()` | `rows_claiming_absent_bytes = 0` | drift until reconciled by hand |

The decisive check is not the count of objects but the journal: **a client replacement must add no `storage_deletion_journal`
row.** If it does, the client is still erasing.
