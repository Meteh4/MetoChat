# Media forward secrecy: the asymmetry, stated once and enforced by a gate

**Status:** documentation and claim discipline in place (P06-065, 2026-11-11); the client path that makes the
tie executable is **not** written yet (P06-012…P06-016 open). Nothing in this document claims that media is
erased today.

## The one sentence

**Deleting past-epoch secrets never erases media access, and must never be described as if it does.** What
erases media access is deleting the local message record that carries the object's wrapped content key,
**together with** the remote object's lifecycle actually deleting the ciphertext.

## Why the asymmetry exists

ADR 0078 §3 decided that attachments use a **random per-object content key, AEAD-wrapped inside the MLS
application message payload**, rather than an exporter-derived key. The reason was the interaction with §2's
retention policy — at most **5 past epochs** and secrets older than **7 days** deleted. Exporter-derived
attachment keys would rot every photo, video and document on that same seven-day clock while the ciphertext
still sat in Storage and the message was still visible, and a device joining later could never derive the
historical keys at all. That is acceptable for a chat message and unacceptable for an attachment library.

The choice buys media usability and costs media forward secrecy. The cost is deliberate and must be disclosed,
not hidden behind the generic label "forward secrecy".

## What does and does not remove media access

| Action | Removes media access? | Why |
| --- | --- | --- |
| Deleting past-epoch MLS secrets (ADR 0078 §2) | **No** | The content key is not epoch-derived; it lives wrapped in the message payload. Epoch deletion protects the *message ratchet*, not the attachment key. |
| Deleting the local message record | **Yes, locally** | The wrapped content key is carried by that record. No record, no key, no decryptable object — this is the layer that actually gives media its forward secrecy. |
| Clearing local caches and derived files | **Yes, for what was derived** | Thumbnails, transcodes and scratch copies are separate artefacts; a protected original does not imply its derivatives are gone (P06-017). Both erasures that empty the device — the storage screen's "free the space" and signing out (or switching accounts) — now also delete the cache of decrypted copies an image loader needed in order to draw a sealed photo or poster frame; before that, they freed everything except the protected objects the device had rendered. The cache now has an age as well: a copy last written more than **seven days** before a later cache write is deleted by that write, so a device that stays signed in and never frees space no longer keeps the plaintext until the OS happens to evict it (P06-017). The bound is a policy decision recorded in the roadmap, not a build flag, and per-conversation eviction — the copy leaving with the conversation's local records — is **not** implemented, because it has no trigger until the client media path deletes those records (P06-011, P06-065). |
| The P06 remote-object lifecycle erasing the ciphertext | **Yes, remotely** | Registry transition → worker → Storage API. With both knobs `false` (state on 2026-11-11) this path is **queued but not active**: nothing is erased today. |
| Deleting a `storage.objects` row in SQL | **No** | It removes the metadata and leaves the bytes — the incident behind the journal, and the reason no SQL-delete shortcut is documented (P06-042). |

So media erasure is a **conjunction**, and the two halves live in different places: the client deletes the
local record and its key; the backend deletes the remote ciphertext through the registry and the worker.
Neither half alone means "the media is gone", and documentation may not present either one as the whole.

## Where this must be said

- **SR-19 and SR-35** — the security claims that carry media and attachment language.
- **P09** — the security-claim review that must disclose the asymmetry rather than a generic FS label.
- **Any retention or cleanup surface** that offers to delete old keys, rotate epochs, or "clean up" storage:
  it must not imply that doing so withdraws media a recipient (or the user's own device) can still read.
- **ADR 0036 §5 Statement 2** already carries the recipient side: a delivered, decrypted copy cannot be
  recalled. This document carries the *local key* side. They are different statements about different copies.

## Enforcement

Two gates, because prose discipline decays:

1. `tools/verify-product-claims.py` rejects product copy that ties key or epoch deletion to media erasure
   (`media-fs`, `media-fs-tr`) and copy that calls media itself forward secret in an unnegated form.
2. The same tool fails if **ADR 0078 §3 stops containing its asymmetry sentence**. The decision may be
   revisited — but only by rewriting the decision, not by deleting the paragraph that discloses its cost.

## What is deliberately not claimed

- Not claimed: media is forward secret. It is not, in the sense a reader would expect; the honest statement is
  the conjunction above.
- Not claimed: deleting the account erases media that was already fetched. It does not (ADR 0036 §5).
- Not claimed: this document implements anything. The client half is open work; the server half is built,
  tested and gated shut by two knobs.
