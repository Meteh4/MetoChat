# P01-017 — The message-cache policy: what is a record and what is a copy

> **Superseded (ADR 0087, 2026-12-27).** This 2026-11-12 source inspection describes the vault/sealed local-cache design. That design was removed with E2EE: at database v25 every row below (messages, drafts, outbox) is stored in plaintext locally, there is no vault or sealed column, and the server holds the same plaintext. Retained as the historical record; see `core/database/README.md` for the current map.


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

# P01-018 — the measurement, before the change

**Measured 2026-11-12, at `766fae4`.** The box says "apply the approved policy to existing plaintext message fields", and the policy's table already names the two
places a message can be clear: a **sealed conversation's legacy row** (`content_json` written before sealing, still plaintext text) and — the one this measurement
found and the table had not separated — the **metadata columns beside a sealed row**.

## What is actually plaintext today

| column | on a sealed row today | why |
|---|---|---|
| `messages.content_json` | ciphertext (`MessageContent.Encrypted`) | correct: the row is the record |
| `messages.reply_json` | **plaintext `ReplyPreview`** — including the quoted message's text | the quote is written locally on send (`OfflineFirstMessageRepository.kt:524`) and again on confirmation (`:1742`), because the send RPC returns no `reply_to` |
| `messages.link_preview_json` | **plaintext `LinkPreview`** — the URL and its resolved title | written on send (`:526`) and merged on confirmation (`:1753`, `:1810`) |
| `messages.reactions_json`, `mentions_json` | user ids and emoji | identifiers, not content; left alone and said so |
| a legacy row in a sealed conversation | **plaintext `content_json`** | written before the conversation was sealed |

The middle two are the finding: a sealed message's ciphertext sits next to the sentence it quotes, in the clear, in the same row.

## The change this measurement decides

1. **Seal the metadata beside a sealed row.** A payload `{reply, linkPreview}` sealed through `SealedRecordText` with label `message-metadata` and **the message id as
   the record key**, stored in `reply_json` as `sealed1:`; `link_preview_json` empty on new sealed rows. Bound to owner + message id, so a row copied to another
   message or another account does not open. Only for `is_encrypted = 1`: a plaintext conversation keeps today's behaviour, which the policy states as a product
   choice rather than a cache decision.
2. **Legacy plaintext rows are sealed locally, not deleted.** A row written before its conversation was sealed is sealed under the local record boundary (label
   `message-legacy-content`) the first time it is read; if the vault refuses, the row is left exactly as it is and read as today. The acceptance — *legacy and new
   messages remain readable through the intended local boundary after migration* — is what forbids deleting them.
3. **Reads are lazy and state-aware**, as in P01-012 and P01-014: a `sealed1:` column opens under the owner and message id, a plaintext column is read as before and
   rewritten sealed, and a locked vault answers "not now" instead of "not there".

## The cost, measured rather than guessed

`Message.toEntity()` is called from **eight** places in `OfflineFirstMessageRepository` (`:216`, `:844`, `:865`, `:935`, `:1120`, `:1151`, `:1757`, `:1810`), all
inside suspend functions, so sealing turns the mapper into a suspend call and touches those eight sites plus the mapper's reader. That is why this box is not one
commit: the write path, the read path and the legacy migration are three changes that each need their own run.

## P01-018 as delivered — and the boundary it cannot cross

**Delivered 2026-11-12.** The two columns beside a sealed row's ciphertext — the quote (`reply_json`) and the resolved link preview (`link_preview_json`) — are sealed
under the owner and the message id, and opened again where stored rows are decoded. A row written before that change is read as it is and is sealed on its next write,
so the migration is the next write and not a pass over the table.

**The boundary, measured and stated rather than assumed:** a message row **cannot tell whether its conversation is sealed**. `messages` carries `is_encrypted` per row;
the conversation row carries only `last_message_is_encrypted`. So "a plaintext `content_json` inside a since-sealed conversation" is not something a read can detect,
and this box does not guess. Consequences, all of them intended:

- A plaintext conversation is stored as the user typed it — the product choice this policy already names.
- A **legacy plaintext row in a conversation that later turned sealed stays plaintext until its next write**, at which point it is stored from the sealed content the
  app now has.
- Closing that gap needs a conversation-level sealed flag — a schema change, and the most honest next step to write down rather than a detection heuristic.
