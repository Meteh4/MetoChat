# Client work bundle — the four changes the backend is waiting on

**Audience:** whoever implements the Kotlin side. **State:** every server guarantee below is deployed and verified live on
2026-11-11; none of the client halves exists yet. This page exists so the work is one queue instead of four boxes with
overlapping preconditions.

**Read this first:** none of these changes is a bug fix for something users hit today except the third. They are the
difference between a backend that *can* enforce a rule and a product that *does*.

---

## 1. Delete the two `media.delete` calls on group photos (P06-069)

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

## 2. Map `MC032` to a typed failure (P06-010)

**Files:** `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/common/RemoteErrorCodes.kt` and the send path.

The commit boundary now raises `MC032` with a reason in the message text (`missing_registry`, `deletable_state`,
`not_uploaded`, `upload_not_confirmed`, `missing_reference`, each for the attachment or its thumbnail). Verified live:
`ERROR: MC032: attach_object_reference: upload_not_confirmed (message_attachment)`.

**Change:** add `ATTACHMENT_NOT_COMMITTABLE = "MC032"` and surface it as a retryable, specific failure — *"attachment not
ready, message not sent"* — instead of the generic path. The message already tells the user nothing was sent; the code is
what lets the UI say it.

**Why one code for five reasons:** the user obligation is identical in all of them. Do not switch on the message text.

---

## 3. Mint one idempotency key per intended upload (P06-011)

**File:** the media upload path (`core/data/.../media/`), wherever `media.upload(...)` is called for a chat attachment.

**Change:** generate a key once per intended upload (`Uuid.random()` is fine — the server requires
`^[A-Za-z0-9_-]{8,128}$`), store it with the pending upload, and pass it to `reserve_upload_path_keyed(...)` instead of
`reserve_upload_path(...)`. Reuse it on every retry of the same upload; mint a new one only when the user picks a new
file.

**Why:** `reserve_upload_path` mints a fresh path segment per call, so a retried upload used to reserve a second object for
one intended file. Verified live: two calls with one key → same object, same path, **one row**; second call reports
`reused: true`. Handle the three answers — `reused: false` (new), `reused: true, complete: false` (upload to that path
again), `reused: true, complete: true` (attach the object that already landed).

---

## 4. Do not assume avatars and stickers behave like group photos (verification task, not a change)

`avatars` and `sticker-library` carry delete policies of the same shape as the one just tightened for `chat-media`. Whether
their clients delete replaced objects directly is **unverified**: a search of `core/data` found no `media.delete` call for
either, which is not proof there is none. Before narrowing those policies, find the code path that replaces an avatar and a
sticker and write down what it does. Narrowing a policy on a guess is how a working flow breaks in a way nobody tested.

---

## Order and aftercare

1. **Item 1 first**, because it unblocks the P06-044 rerun, and that rerun is the only evidence that the erase path is
   right.
2. **Item 2 and 3 next** — they are small and independent.
3. **Item 4 last**, as a reading task.

**After items 1 and 2, run:** `docs/qa/p06-044-group-photo-procedure.md` (expect no journal row on replace) and
`catalog_deletion_trigger_status()` (expect `rows_claiming_absent_bytes = 0`). Both are cheap and both catch the failure
mode this bundle exists to close.
