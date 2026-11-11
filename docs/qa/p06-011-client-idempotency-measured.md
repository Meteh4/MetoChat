# P06-011 — the client's retry is idempotent because of its path, not because of a key

- **Roadmap:** P06-011. Acceptance: *retry does not create conflicting registry entries for the same canonical attachment.*
- **Date:** 2026-11-11. Read from the code and measured against the live registry; no code was written for this box's client half,
  because **the client does not call the reservation RPC at all**.

## 1. What the client actually does

| fact | where |
| --- | --- |
| the upload folder is `${conversationId}/${userId}/${clientId}` | `OfflineFirstMessageRepository.prepare` |
| `clientId` is the **client message id**, minted once per message and persisted in the outbox | `newClientId`, `OutboxEntity` |
| the whole delivery plan, including `uploadedPaths`, is persisted per `clientId` | `store.deliveries`, `persist(...)` |
| no call to `reserve_upload_path`, `reserve_upload_path_keyed`, `promote_reserved_upload` or `release_upload_reservation` exists anywhere in Kotlin | whole-repo search, zero hits |

So a retry of the same message re-enters the same folder with the same file names and **overwrites the same objects**. `prepare()`
does not run again for an existing delivery; the plan is reused, and files already marked in `uploadedPaths` are skipped.

## 2. What that means server-side

The capture trigger's `register_attachment_object` is **idempotent by path** — it returns the existing registration rather than
duplicating it. Combined with a stable path, a retry cannot create a second registry entry for the same attachment. That is the
acceptance criterion, and it is met **by construction**, with no key and no new call.

## 3. Where the client is *not* idempotent, and why that is not a conflict

| class | identity per attempt | consequence of a retry |
| --- | --- | --- |
| message attachment | `${clientId}` — **stable** | same object, same row: nothing new |
| group photo | `Uuid.random()` per attempt | a second object and a second row; the abandoned one is unreferenced and becomes a deletion candidate |
| avatar | `Uuid.random()` per attempt | same shape as group photos |
| sticker import | `Uuid.random()` per import | same shape |

**The distinction the acceptance turns on is "conflicting".** Two rows for two attempts of one intent are not two identities
competing for one object — each attempt is a real object with its own path, and the loser is collectable garbage, not a conflict. The
device run measured exactly that: after add → replace → remove, the two new group-photo rows were `uploaded`, unreferenced, and
**both appeared as deletion candidates**.

**Still a cost, and recorded rather than dismissed:** a user who retries a failed avatar upload leaves an object behind, and it stays
until retention runs (which is knob-gated). The fix, if it is worth one, is to derive the path from something stable — the profile
version or the client action id — exactly the way message attachments already do. It is a small, separate change, not a prerequisite
for this box.

## 4. What was built and still stands

`20270118123300_idempotent_upload_reservation.sql` (deployed, live-verified: one key → one row, `reused` false then true) gives a
**caller-supplied** idempotency key to `reserve_upload_path_keyed`. No current client needs it. It exists because the reservation
function's own behaviour — minting a fresh `gen_random_uuid()` per call — is a trap for any future caller that does not arrive with a
stable path, which is exactly the kind of client the retry work was meant to protect.

**The honest summary:** the server hole is closed, and the client was never exposed to it. Writing item 3 as originally specified
would have made this client adopt a new RPC for zero benefit and moved a working upload path onto a reserve → upload → promote flow
that it has never used.
