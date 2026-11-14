# The sticker tombstone decision — one question, two costs

- **Where it came from:** P06-069's client half. Group photos and avatars are done: the client no longer deletes their objects, and the
  registry lifecycle owns the bytes. Stickers are the same client-side delete, but they cannot be changed the same way without deciding
  something the server currently contradicts itself about.
- **Owner box it belongs to:** P06-062 (sticker-pack backup restore/delete lifecycle). This page exists so the decision is made with
  the numbers, not inferred from the other two classes.

## What happens today

| actor | behaviour |
| --- | --- |
| client | `StickerLibraryBackupSynchronizer.deleteRemoteObject` → `bucket.delete(path)` at four call sites: pack deleted elsewhere, tombstone written, relocation, and path-scheme repair |
| server | a `sticker_pack_item` reference is **kept** when `is_deleted` flips true — measured under P06-060: 4 tombstoned items, **all 4 still referenced** |
| therefore | the reference says "keep this object" while the client deletes it. The registry row stays `uploaded`, the bytes are gone, and the row is a permanent "claims absent bytes" entry — the four rows the sweep shows are exactly these |

So the two halves disagree, and either half could be called the wrong one.

## The two coherent states

| | **A. Release the reference on tombstone** (recommended) | **B. Keep the reference, stop the client delete** |
| --- | --- | --- |
| what changes | one additive server migration: on `is_deleted` true, drop the `sticker_pack_item` reference; the client delete is then removed too | client delete removed; nothing server-side |
| bytes | collectable once the worker runs — a deleted sticker's bytes stop existing | retained **forever**, because the reference is permanent by design |
| registry | honest: a deleted sticker becomes `deletion_eligible` → `deleted_confirmed` with a journal row | permanently says `uploaded` for bytes that stay; the "absent bytes" metric keeps counting them as fine |
| restore | unchanged — a tombstoned item is not restorable today either | unchanged |
| privacy cost | none beyond today | deleted stickers keep their bytes indefinitely, with no path to erasure |
| cost to do | migration + deploy + client edit + one run | client edit only |
| risk | a sticker the user "deleted" but still has referenced elsewhere would lose its bytes — nothing does that today (a tombstone is final, P06-060) | none immediate; a permanent deletion path that never happens |

**Recommendation: A.** The product's promise is that deleting a sticker deletes it; B keeps the bytes and records them as present, which is
the shape of claim this whole remediation exists to remove. A also makes the four "missing" rows collectable instead of permanent.

**What A does not do:** it does not restore anything, does not touch live packs (only `is_deleted` items), and does not change the reference
model for message attachments, group photos or avatars.

## The decision — **A**, 2026-11-11

The owner chose A. What that turned into, and the one thing the code had hidden:

| step | state |
| --- | --- |
| `20270118123600_sticker_tombstone_release.sql` | **written, not deployed** |
| PGlite rehearsal `tools/retention-tests/sticker-tombstone-release.test.mjs` | **24/24 pass**, real DDL executed |
| client delete removed at all four call sites | **written** |
| deploy | needs the owner's word |
| marking run under the knob | after deploy, separately approved |

### The trigger never fired for a tombstone

The deployed trigger is `after insert or update of storage_path or delete`. A write that only flips `is_deleted` never reached the
function at all — so the old comment ("a soft delete deliberately does NOT drop the reference") described an outcome no code produced.
The reference was not *kept on purpose*; it was never re-examined. The fix had to recreate the trigger with `is_deleted` in its column
list, and the rehearsal loads the migration's own DDL so the column list is tested rather than assumed. A function-only change would have
been dead code that looked correct in review.

### The rehearsal caught a second defect before deploy

The first version narrowed the "path unchanged → return" guard incompletely, which silently swallowed a row flipping **back** from
tombstoned to live: the row would say live while its object stayed unreferenced, i.e. a sweep candidate holding live bytes. The rehearsal
failed on that case (4 checks), the guard was narrowed, and it now re-registers — or is **refused** if the object is already on a deletion
path, because you cannot revive a sticker whose bytes the worker erased.

### Measured before deploy (live, 2026-11-11)

| quantity | value |
| --- | --- |
| `sticker_pack_items` | 20 |
| tombstoned items | 4 |
| references held by tombstoned items | **4** |
| `sticker_pack_item` references, total | 20 |
| `sticker-library` registry objects | 20 |
| unreferenced `sticker-library` objects | **0** |
| the 4 tombstoned objects | all `lifecycle_state=uploaded`, `physical_state=missing`, **bytes absent** |

Those four rows are the defect in one line: the registry says `uploaded` for bytes the client already deleted. They are the "claims absent
bytes" population the sweep counts.

### Predictions for the deploy (written before it runs)

- **P1** references held by tombstoned items: 4 → **0**
- **P2** `sticker_pack_item` references total: 20 → **16**
- **P3** unreferenced `sticker-library` objects: 0 → **4**, exactly the four paths measured above
- **P4** `sticker-library` registry objects stay **20**, no journal row is added, nothing is deleted — the migration drops references and
  nothing else

If P1 moves and P3 does not, the reference drop happened but the candidate predicate does not see it: a different failure, and one worth
knowing. If P4 moves, something erased bytes and the migration is not the innocent change it claims to be.

### The deploy — measured 2026-11-11, all four predictions correct

Migration **110** on the ledger (`20270118123600_sticker_tombstone_release`).

| prediction | expected | measured | |
| --- | --- | --- | --- |
| P1 references held by tombstoned items | 4 → 0 | **0** | ✔ |
| P2 `sticker_pack_item` references, total | 20 → 16 | **16** | ✔ |
| P3 unreferenced `sticker-library` objects | 0 → 4 | **4** | ✔ |
| P4 registry objects / journal | 20 / 32 rows, max id 40, nothing deleted | **20** / **32**, max **40** | ✔ |

And the four freed objects are **exactly** the four measured before deploy — same paths, all still `lifecycle_state=uploaded`,
`physical_state=missing`, bytes still absent. That is the honest end state for them: the registry no longer claims they are in use, and
the worker will confirm their deletion rather than the client having done it behind the registry's back.

### The device half — the prediction that tells us the build took

The four objects above have **no bytes** because the old client deleted them. A sticker deleted **now** must therefore look like the exact
opposite, which makes the run self-checking: if the outcome matches the old shape, the build did not include the client change.

| quantity | before | predicted after one sticker delete |
| --- | --- | --- |
| `sticker_pack_items` | 20 | **20** (the tombstone flips a row, it does not remove it) |
| `sticker_pack_item` references | 16 | **15** |
| unreferenced `sticker-library` objects | 4 | **5** |
| bytes of the newly freed object | — | **present** (`physical_state` still `unknown` until reconciliation) |
| journal | 32 rows, max 40 | **unchanged** — nothing is deleted |
| the app | — | no crash |

#### The device delete — measured 2026-11-11, every row matched

Owner action: "remove from pack" on one sticker. Build taken after the client change.

| quantity | before | predicted | measured | |
| --- | --- | --- | --- | --- |
| `sticker_pack_items` | 20 | 20 | **20** | ✔ |
| tombstoned items | 4 | 5 | **5** | ✔ |
| `sticker_pack_item` references | 16 | 15 | **15** | ✔ |
| unreferenced `sticker-library` objects | 4 | 5 | **5** | ✔ |
| journal | 32 rows, max 40 | unchanged | **32**, max **40** | ✔ |
| **bytes of the newly freed object** | — | **present** | `physical_state=unknown`, **bytes_present = true** | ✔ |

The new object is the only one of the five with its bytes intact: the four older ones are `missing` because the **previous** client deleted
them. That contrast is the whole proof — same class, same table, same registry, two client behaviours, and the difference is visible in one
column.

It also disambiguates the run: had the newly freed object come back `missing`, the build would not have carried the client change. It came
back present, so the shipped app no longer erases sticker objects.
