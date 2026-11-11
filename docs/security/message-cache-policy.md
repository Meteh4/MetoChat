# P01-017 — The message-cache policy: what is a record and what is a copy

**Source inspection, 2026-11-12, at `f5c2d16`.** This is the policy P01-018 will apply. It answers one question per place a message can appear: is this the
record, or is it a copy the app made for itself?

## The decision, in three lines

1. **The row is the record.** A message exists once, in `messages`.
2. **Everything else is a view with a lifetime of its own**, named below with the trigger that clears it.
3. **No second plaintext copy is created to make a screen faster.** If a surface needs the content, it opens the row.

## What each surface holds, measured

| surface | what it stores | verdict | lifetime |
|---|---|---|---|
| `messages.content_json` | for a sealed conversation, the serialised `MessageContent.Encrypted` — ciphertext and nonce only (`MessageEntityMapper.kt:31-38`, with `ciphertext`/`nonce` columns beside it); for a plaintext conversation, the content itself | **record** | as long as the message |
| `messages.reply_json`, `reactions_json`, `link_preview_json`, `mentions_json` | metadata around the record; the preview is text the **server** already resolved | **record** | with the message |
| `paging_states` | `listKey`, `endReached`, `anchorJson` — paging cursors, no content | **record, contentless** | with the conversation |
| decrypted media cache (`cache/downloads`) | plaintext of sealed objects | **copy** | seven days, sign-out, "free space" (P06-017) |
| widget snapshot | the timeline, sealed under an `AndroidKeyStore` AES-GCM key | **copy, already encrypted** | replaced on every refresh |
| notification snapshot (iOS) | a message copied for the extension | **copy** | must be sealed; **its protection class is unmeasured** (P01-009 row 14) |
| DSAR export (`cache/exports`) | the user's own data as a zip | **copy** | session-scoped, removed by the erase paths |
| search | **nothing** — no FTS table and no plaintext index exists in this database | — | — |

## Pagination specifically

History is read straight out of `messages` in pages keyed by `paging_states`. There is no page cache, no materialised list and no plaintext side table, so
**paging adds no copy to review** — the record is the only place a page's content comes from. That is the acceptance's "covers paginated history", and it is a
property of the design rather than something to be maintained.

## What this policy decides and does not do

- **Decided:** a sealed conversation's row holds ciphertext only, and every decrypted surface is a copy with a trigger. `P01-018` is what applies this to rows
  written **before** the sealing existed — the legacy plaintext fields it names are the ones this table calls "record", written when the record was clear.
- **Not claimed:** that a **plaintext conversation** is protected at rest. It is not, by choice: the vault (ADR 0066) seals secrets, not ordinary message text,
  and a chat the user never turned E2EE on is stored as the user typed it. Sealing it would be a product change, not a cache decision.
- **Not claimed:** anything about the server's copy or the recipient's device. This policy is about the local device's copies, and says nothing about the other
  side of the wire.
- **Out of scope by design:** drafts (P01-015), outbox payloads (P01-016), group key material (P01-014) and the media scratch directories (P01-020…022) are
  separate classes with their own boxes; the inventory in `docs/security/p01-secret-inventory.md` is the list that keeps them from being forgotten.
