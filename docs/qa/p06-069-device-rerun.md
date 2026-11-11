# P06-069 device rerun — the before/after the build has to produce

- **Why:** the client change is written and unbuilt. The device action is the only thing that can turn it into evidence.
- **Baseline taken 2026-11-11, before any device action**, read-only from the live project.

## Baseline (fill nothing in; these are measured)

| quantity | value |
| --- | --- |
| `storage_deletion_journal` rows | **32** (max id **40**) |
| `group_photo` registry rows | **2**, both `deletion_eligible` — historical photos whose conversations now point at nothing |
| conversations with a group photo | **0** |
| `message_attachments` rows / attachment references | 12 / 13 |

## What to do on the device

1. Open a group you are an admin of.
2. **Add** a photo (A). Wait for it to appear in the group header.
3. **Replace** it with a different photo (B).
4. Tell me "yaptım".

Removing the photo afterwards is optional and useful; say so if you did.

## Predictions — these are the test

| # | prediction | if it fails |
| --- | --- | --- |
| 1 | `storage_deletion_journal` stays at **32** rows, max id still **40** | the client is still deleting objects directly: the build does not contain the change |
| 2 | a registry row for **B** exists, `lifecycle_state = 'uploaded'`, with a `conversation_group_photo` reference | the registration or the reference holder changed underneath us |
| 3 | the row for **A** is **not** `deleted_confirmed`, has **no** reference, and is a deletion candidate | the replacement did not move the reference, which would keep A alive forever |
| 4 | **A's bytes are still in `storage.objects`** | the client deleted them; prediction 1 would fail as well |

Prediction 4 is the one that distinguishes "the app does the right thing" from "the policy silently refused a delete". Both
leave the registry looking similar; only the bucket tells them apart.

## Why the reference holder matters here

A live group photo is protected from retention by a `conversation_group_photo` reference row, written when the photo is set. That
class was absent from every class list taken earlier in the day only because **no conversation currently has a photo** — not because
the holder is missing. If prediction 2 fails, that absence was the real signal and not an artefact.

## Result — device run 2026-11-11, added → replaced → removed, no crash

| # | prediction | measured | verdict |
| --- | --- | --- | --- |
| 1 | journal stays at 32 rows, max id 40 | **32 / 40** | **the client deleted nothing** |
| 2 | the new photo is registered and referenced | two new rows at 11:38, both `uploaded` | registration worked; the reference is gone because the photo was then **removed**, which is the correct end state |
| 3 | the previous photo is not `deleted_confirmed`, has no reference, and is a candidate | both new rows `uploaded`, `refs=0`, and `group_photo` candidates = **2** | **retention owns them now, not the client** |
| 4 | the bytes are still in the bucket | both new rows `bytes=yes` | **no client delete happened** |

Final `group_photo` registry state: four rows — the two historical ones from earlier (`deletion_eligible`), and the two from this
run, both `uploaded`, unreferenced and therefore candidates. No conversation points at a photo, which matches the removal.

**What this proves:** the app no longer erases group-photo bytes. The replacement and the removal both leave the object registered,
unreferenced and queued for the lifecycle — which is the acceptance criterion — and the absence of a new journal row is the
independent confirmation that nothing was deleted behind the registry's back.

**A correction, again.** The earlier claim in this project's notes that `removeGroupPhoto` had no UI surface was **wrong**:
`GroupsViewModel` injects `RemoveGroupPhotoUseCase`. The owner removed the photo from the app in this very run. The mistake came from
searching for repository call sites and stopping there, instead of following the use case to its wiring.
