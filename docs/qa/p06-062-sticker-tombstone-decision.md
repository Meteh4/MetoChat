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

## The question

**A or B?** One word is enough. On A, the next work is one migration (additive, with a PGlite test), the client edit, and a marking run
under a temporary knob — each with its own approval as usual.
