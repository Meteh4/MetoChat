# Client work bundle — the four changes the backend is waiting on

**Audience:** whoever implements the Kotlin side. **State:** every server guarantee below is deployed and verified live on
2026-11-11; none of the client halves exists yet. This page exists so the work is one queue instead of four boxes with
overlapping preconditions.

**Read this first:** none of these changes is a bug fix for something users hit today except the third. They are the
difference between a backend that *can* enforce a rule and a product that *does*.

---

## 1. Delete the two `media.delete` calls on group photos (P06-069) — **WRITTEN 2026-11-11**

> `OfflineFirstGroupRepository` no longer deletes the replaced or removed photo; only the cleanup of an *uncommitted* upload
> remains, and it must stay (that object has no registry row). Compile and device run still open.

**File:** `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/group/OfflineFirstGroupRepository.kt`

**Remove** both blocks — in `uploadGroupPhoto` after `remote.setGroupPhoto(...)`, and in `removeGroupPhoto` after
`remote.removeGroupPhoto(...)`:

```kotlin
current.groupPhotoPath?.let { oldPath ->
    suspendRunCatching { media.delete(listOf(oldPath)) }
        .onFailure { log.w(it) { "Deleting the previous group photo failed" } }
}
```

**Keep** the `catch` block's cleanup of the *uncommitted* upload: that object has no registry row, and deleting it is the
only thing that stops a failed upload from becoming an orphan.

**Why it is safe now:** the `chat-media` delete policy refuses any object with a registry row, verified live — deleting a
registered photo returned **0 rows** while an unregistered control returned **1**. The existing `suspendRunCatching` means
the refused call is already harmless; this change removes the noise and the pretence.

**Add the UI action** at the same time: `removeGroupPhoto` exists in the repository and is tested, and no surface reaches
it. This is the reason P06-044 could only be completed by an operator.

**Acceptance on a device:** replace a group photo → `storage_deletion_journal` gains **no row**, and the replaced photo's
registry row is still `uploaded` with zero references.

---

## 2. Map `MC032` to a typed failure (P06-010) — **WRITTEN 2026-11-11**

> `RemoteErrorCodes.ATTACHMENT_NOT_COMMITTABLE`, `MessageError.AttachmentNotReady`, the mapper branch, both exhaustive `when`s in
> `MessageErrorText.kt`, the `chat_error_attachment_not_ready` string, and a mapper test. Compile and device run still open.

**Files:** `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/common/RemoteErrorCodes.kt` and the send path.

`MC032` now covers every refusal a client can actually reach. Measured on the live project
(`docs/qa/p06-010-guard-raise-matrix.md`): of the eleven typed raises only **three** are reachable through a normal insert — the rest
are shadowed by the capture trigger, and remain live only for backfills and bypass paths. The three are
`attach_object_reference: upload_not_confirmed`, the deferred guard's `upload_not_confirmed`, and
`register_attachment_object: path is in a deletion or held state` — the last of which arrives typed only after
`20270118123500` is deployed, and is the one a retrying user is most likely to hit.

**Change:** add `ATTACHMENT_NOT_COMMITTABLE = "MC032"` and surface it as a retryable, specific failure — *"attachment not
ready, message not sent"* — instead of the generic path. The message already tells the user nothing was sent; the code is
what lets the UI say it. One nuance worth building in: *"path is in a deletion or held state"* means the object is gone and a
retry must **re-reserve a new path**, not resend the same one.

**Why one code rather than five:** the obligation is the same in every case — do not send, then retry — and the single refinement
(held path ⇒ re-reserve instead of resend) is stated above rather than encoded as a second code. Do not switch on the message text;
it is prose and will change.

---

## 3. ~~Mint one idempotency key per intended upload~~ — **WITHDRAWN 2026-11-11, it was wrong**

**Do not do this.** The measurement behind the withdrawal: the Kotlin client never calls `reserve_upload_path` at all (zero hits
repo-wide). Its upload folder is `${conversationId}/${userId}/${clientId}`, and `clientId` is the persisted client message id, so a
retry re-enters the **same paths** and overwrites the same objects; `register_attachment_object` is idempotent by path. The retry
requirement is met by construction, and adopting a reserve → upload → promote flow would move a working path onto machinery this client
has never used, for no gain. See `docs/qa/p06-011-client-idempotency-measured.md`.

**If a retry-ordering change ever makes a stable path impossible**, `reserve_upload_path_keyed` is deployed and takes a caller-supplied
key: one key returns one object (`reused` false, then true — measured live).

**The one place a stable path is missing, and it is optional:** group photos, avatars and stickers mint `Uuid.random()` per attempt, so
a retried upload leaves an unreferenced object behind. It is collectable garbage, not a conflict, and the small fix is to derive the path
from a stable identity the way message attachments do.

## 4. The same removal, for avatars and stickers (P06-069, second half)

**This is no longer a verification task — it is verified, and the order matters.** Both paths delete objects directly:

| class | call | where |
| --- | --- | --- |
| avatar | `remote.deleteAvatars(...)` → `avatars.delete(paths)` | `OfflineFirstProfileRepository.deletePreviousAvatar`, after a successful photo update |
| sticker | `remote.deleteSticker(...)` → `bucket.delete(path)` | `StickerLibraryBackupSynchronizer.deleteRemoteObject`, during backup reconcile |

**Do not narrow those two delete policies before the client stops calling them.** A refused Storage delete under RLS is a **no-op
returning zero rows**, not an error: the object survives, nothing surfaces to the user, and every replaced avatar and reconciled
sticker becomes an orphan the registry still calls `uploaded`. A silent orphan is worse than a visible failure, which is why the
order is: client stops deleting (registry transition instead) → then the policy narrows, per class.

**Change:** in both flows, replace the delete with the registry transition the group-photo path already uses, and let the worker
erase. For the failed-uncommitted-upload case keep the delete — that object has no registry row, which is exactly the case the
current `chat-media` policy still permits.

## Order and aftercare

1. **Item 1 first**, because it unblocks the P06-044 rerun, and that rerun is the only evidence that the erase path is
   right. Item 4 has the same shape and can follow in the same pass — but the database policies must not be narrowed until it lands.
2. **Item 2 and 3 next** — they are small and independent.
3. **Item 4 last**, as a reading task.

**After items 1 and 2, run:** `docs/qa/p06-044-group-photo-procedure.md` (expect no journal row on replace) and
`catalog_deletion_trigger_status()` (expect `rows_claiming_absent_bytes = 0`). Both are cheap and both catch the failure
mode this bundle exists to close.

## Item 4 status, 2026-11-11

**Avatar: done** — `OfflineFirstProfileRepository` no longer deletes the previous photo on replace or remove; the `profile_avatar` reference
moves with the profile row and the lifecycle owns the bytes. The path parser that existed only to feed that delete went with it.

**Sticker: blocked on one decision** — the server keeps a tombstoned sticker's reference forever, so removing the client delete without
deciding would retain those bytes permanently. `docs/qa/p06-062-sticker-tombstone-decision.md` lays out the two coherent states and
recommends releasing the reference on tombstone. One word decides it.

**Sticker: decided and written** — the owner chose A on 2026-11-11. `20270118123600_sticker_tombstone_release.sql` releases the
`sticker_pack_item` reference on the tombstone transition and repairs the four rows that outlived their bytes; the client no longer deletes
at any of its four call sites. The rehearsal (`sticker-tombstone-release.test.mjs`) passes 24/24 and caught a real defect first — the
"path unchanged" guard was swallowing a row that flipped back to live. Deploy is pending; the predictions are in
`p06-062-sticker-tombstone-decision.md`.

**Item 4 is therefore complete as code.** What remains for the class is a device pass on the next build, and only then the policy
narrowing for `avatars` and `sticker-library` — the order that keeps an RLS-refused delete from orphaning objects silently.

## The avatar measurement, 2026-11-11

One photo replacement on the build that carries the client change. The `avatar` bucket held five objects afterwards:

| object | state | bytes | reference |
| --- | --- | --- | --- |
| `339ec9ce…` (previous photo, 2026-10-14) | `uploaded` | **present** | **none** — released by the replacement |
| `46b6a4af…` (today's photo) | `uploaded` | present | `profile_avatar:3d0398f2…` |
| `8b26e739…` (another account, 2026-11-09) | `uploaded` | present | `profile_avatar:e093d25e…` |
| `8ad6d60c…`, `c552a4a3…` (same other account) | `deleted_confirmed` | gone | none |

The previous photo lost its reference and **kept its bytes** — the same shape the sticker delete produced. The two `deleted_confirmed` rows
belong to a different account and carry the signature of the **old** client: bytes erased, then confirmed. Both behaviours are in the same
table at the same time, which is why the class could be closed on evidence rather than on a code read.
