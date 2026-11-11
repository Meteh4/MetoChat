# Encrypted attachment manifest, v1 — format, limits, and what each failure must do

- **Roadmap:** P06-012 (versioned manifest with object digest, size, chunk count, finalization tag) and P06-021 (upload/download
  size and chunk-count limits). Acceptance for P06-012: *truncation/reordering/missing chunks are detectable.* Acceptance for
  P06-021: *malformed manifests cannot cause unbounded storage, memory, or decryption work.*
- **Status (2026-11-12, fourth revision): implemented and observed on a device.** Both halves are wired: the manifest is built while
  the sender seals, persisted atomically with the uploaded path, carried on `MediaSource.Remote`, and verified — shape, bounds, size, object,
  tag, then digest — before a chunk is decrypted, in both receive paths. **P06-012 closed on a real download** (2026-11-12); P06-021 keeps
  its refusal half as code plus unrun tests, so it stays open until `PersistentMediaFileRepositoryTest` executes.
  **Two defects the device found first, both recorded in the handoff:** a hex final tag decoded as Base64url (64 hex characters are also
  valid Base64url, so it failed silently with 48 nonsense bytes) and a streaming digest finalised after the block that closed it. Neither
  could be caught here — this environment has no JDK — and both were covered by tests that had never been run.
## 1. What already exists, so the manifest does not duplicate it

| mechanism | where | property it already gives |
| --- | --- | --- |
| per-file key, random, travels inside the sealed message | `CryptoPlatform.newFileKey` | the server never holds a file key |
| AES-256-GCM per chunk | `sealFileChunk` / `openFileChunk` | a tampered chunk fails to open |
| chunk index in **both** the nonce and the AAD | `fileNonce`, `fileChunkAd` | reorder, drop, duplicate, and truncation all fail to open |
| sealed size arithmetic | `sealedFileSize`, `fileChunkCount` | sizes are predictable before upload |

**So why a manifest at all?** Because "each chunk fails to open" is not the same as "the file is the file the sender sent". Three
gaps survive chunk-level authentication:

1. **A whole missing tail.** If chunks 0..4 of a 9-chunk file arrive and chunk 5 is simply absent, every chunk present opens fine. The
   downloader must decide that five good chunks are not a file, and that decision needs an authenticated expected count.
2. **A different but valid file.** Two versions of one photo sealed under the *same* key, or a suite of objects sealed under keys
   the sender reuses, can be confused if nothing binds the object identity.
3. **Cost before authenticity.** A manifest claiming 10^9 chunks must be refusable *before* any decryption work starts (P06-021),
   and chunk-level tags cannot bound a number the client has not yet read.

## 2. Format

The manifest is a small JSON object that travels **inside the sealed message payload**, beside the file key. It never travels in
Storage metadata and is never visible to the server.

```json
{
  "v": 1,
  "object": "<object path as uploaded, e.g. <conversation>/<user>/<uuid>/photo.jpg>",
  "plain_size": 12345678,
  "chunk_size": 4194304,
  "chunk_count": 3,
  "cipher_size": 12345726,
  "cipher_sha256": "<hex, over the concatenated ciphertext as stored>",
  "final_tag": "<hex, 32 bytes>"
}
```

Rules that make it canonical:

- **All six numeric/string fields are required.** A missing field is a malformed manifest, not a defaulted one.
- `cipher_size` MUST equal `cipher_size(plain_size, chunk_size)` = `plain_size + chunk_count * 16`.
- `chunk_count` MUST equal `ceil(plain_size / chunk_size)`, and `1` when `plain_size = 0`.
- `final_tag` = HMAC-SHA256 under the file key over a domain-separated, length-prefixed encoding of
  `("mc-manifest-v1", object, plain_size, chunk_size, chunk_count, cipher_size, cipher_sha256)`. Length prefixes are what stop
  `("ab","c")` and `("a","bc")` from colliding; the domain string is what stops this tag from being reusable as any other tag.
- `object` is included so a manifest lifted from one object to another fails, even inside the same conversation.

### The tag is hex, and that cost a real download

`final_tag` and `cipher_sha256` are lower-case hex. `finalTag` is decoded with `Bytes.unhex`, **not** `Bytes.decodeOrNull` — the
latter is Base64url, and a 64-character hex digest is *also* valid Base64url, so the wrong decoder does not fail: it returns 48 bytes of
nonsense and the failure surfaces as `BadFinalTag` on the first real download. That is exactly what happened, on the first device run
after the wiring landed.

A conformance vector now pins the tag (`theFinalTagMatchesAnIndependentlyComputedVector`): the canonical encoding is re-implemented in
Python and HMAC-SHA256 is taken there, so a field added to or dropped from the encoding, or a change of alphabet, fails a test instead of
a user's download.

## 2b. v2: the conversation is inside the tag (P06-014)

v1 binds a manifest to **one object**: the path is in the authenticated bytes, so a manifest lifted to another object fails. What it does
not bind is *where the object belongs*. Authentic bytes could be offered to a different conversation and the manifest would still verify,
because everything it names travelled with them.

**v2 appends one field to the canonical encoding — the conversation id, length-prefixed — and therefore to the tag.** The order is
`domain, object, plain_size, chunk_size, chunk_count, cipher_size, cipher_sha256, context`. Appended, never inserted: a v1 tag must keep
verifying byte for byte, because those manifests are in flight and in archives.

**What each version promises, stated rather than implied:**

| version | binds | refuses |
| --- | --- | --- |
| v1 | domain, object path, sizes, chunk count, ciphertext digest | a manifest lifted to another object, a forged or edited manifest, any transport change |
| v2 | all of v1 **plus** the conversation | the same object offered to another conversation, **when the reader knows its own conversation** |

**The condition in that last cell is the honest part.** The check is a comparison, so it needs both sides: the manifest's context and the
conversation the message arrived in. The sender writes it; a reader that does not pass `expectedContext` keeps the v1 behaviour.

### 2b.1 The reader's half, and where it sits

The comparison is made in **`SealedContent.open`**, which already knows the conversation a payload is being opened *for* (`Context`).
Every reader goes through it — the chat, the media viewer, the gallery, search, starred messages, the notification preview and the export —
so the gate is one function instead of seven remembered call sites. `MessageContent.manifestsSealedOutside(conversationId)` walks every file a
message names (an album's photos, a video and its poster frame, a voice note, an audio file, a document, an uploaded sticker) and returns the
manifests that claim a different conversation. A non-empty list refuses the whole payload: a message built from another conversation's copy is
not shown with one picture missing, it is not shown.

**A refused message is reported as `DecryptionFailed`**, which is what it is from this device's point of view: the content did not authenticate
for the conversation it arrived in. Refusing is cheap — it happens on the opened plaintext, before any download, and no key material leaves.

**What is still not comparing.** The durable media store (`MediaFileRepository.ensureDownloaded`) and the playback cache
(`SupabaseMediaRepository.downloadToCache`) verify a manifest against the object path and the key, but take a `MediaSource` and no conversation,
so they keep the v1 behaviour. That is deliberate and it is not the guarantee: a manifest that reaches them has already been accepted as part of
a message that belongs where it was read. Threading the conversation into their signatures is defence in depth, recorded as open work rather
than claimed here.

**v1 stays readable.** A manifest with no context makes no claim about a conversation and is never refused; treating "unknown" as "wrong" would
hide every photo sent before this change.

**The version and the field cannot disagree.** `problem()` refuses a v2 manifest without a context and a v1 manifest that carries one —
the first would look bound while claiming nothing, the second would claim a binding its tag never authenticated.

## 3. Verification, in this order, because order is the limit enforcement

| step | check | failure means |
| --- | --- | --- |
| 1 | `v == 1` | unknown version — refuse, do not guess |
| 2 | every field present, correct type, hex well-formed | malformed manifest |
| 3 | `0 < chunk_size`, `chunk_size` in `[MIN_FILE_CHUNK, MAX_FILE_CHUNK]`, `chunk_count >= 1`, `chunk_count <= MAX_CHUNK_COUNT` | **refused before any allocation or decryption** — this is P06-021 |
| 4 | `cipher_size` and `chunk_count` consistent with `plain_size` per §2 | manifest lies about its own shape |
| 5 | `cipher_size <= MAX_SEALED_FILE_BYTES` | too large — refuse before the first byte is fetched |
| 6 | object path matches the reference the message carries | manifest belongs to another object |
| 7 | `final_tag` verifies under the file key | manifest is forged or from another object |
| 8 | downloaded byte count equals `cipher_size`, and `cipher_sha256` matches | truncation or substitution at the transport level |
| 9 | every chunk `0..chunk_count-1` opens, in order | reorder / drop / duplicate at the chunk level |
| 10 | assembled plaintext size equals `plain_size` | final shape mismatch |

| where each step lives (2026-11-11) | |
| --- | --- |
| 1–5 | `AttachmentManifestLimits.problem` — pure arithmetic, no key, no allocation |
| 6 | `CryptoPlatform.verifyAttachmentManifest(expectedObjectPath = …)` |
| 7 | `CryptoPlatform.verifyAttachmentManifest` (HMAC-SHA256, constant-time verify) |
| 8 | `CryptoPlatform.verifyManifestContent` |
| 9–10 | the existing chunk loop, entered only after 1–8 pass, with `plain_size` as the expected length |

**Only step 9 produces plaintext, and only after steps 1–8 have passed.** A downloader that decrypts first and checks afterwards has
already done unbounded work on an unauthenticated number.

## 4. The limits, derived rather than chosen

From `CryptoPlatform` (`FILE_CHUNK_SIZE`, `MIN_FILE_CHUNK`, `MAX_FILE_CHUNK`, `FILE_TAG_SIZE`) and `MessageLimits`
(`MAX_FILE_BYTES`, `MAX_SEALED_FILE_BYTES`):

| quantity | value | how |
| --- | --- | --- |
| default chunk size | 4 194 304 (4 MiB) | `FILE_CHUNK_SIZE` |
| chunk size range | 65 536 … 16 777 216 | `MIN_FILE_CHUNK` … `MAX_FILE_CHUNK` |
| tag per chunk | 16 | `FILE_TAG_SIZE` |
| plaintext ceiling | 52 428 800 (50 MiB) | `MAX_FILE_BYTES` |
| ciphertext ceiling | 52 428 800 | `MAX_SEALED_FILE_BYTES` |
| **`MAX_CHUNK_COUNT`** | **800** | `plaintext ceiling / MIN_FILE_CHUNK` |
| chunks at the default chunk size | 13 | `ceil(52428800 / 4194304)` — and 13 tags = 208 B over the ceiling |

**800 is the number P06-021 was missing.** It is not arbitrary: it is the largest chunk count the smallest legal chunk size can
produce for the largest legal file. Any manifest above it is lying about a shape this product can never have, and it must be refused
at step 3 — before an allocation sized by `chunk_count`.

**One consequence worth stating, because it looks like a bug and is not:** the tags eat into the ceiling, at *every* chunk size, so
the largest file that actually fits is **always** below the plaintext ceiling:

| chunk size | chunks for a full-ceiling file | tags | overflow | largest file that fits |
| --- | --- | --- | --- | --- |
| 4 MiB (default) | 13 | 208 B | **208 B over** | 52 428 592 |
| 64 KiB (smallest) | 800 | 12 800 B | **12 800 B over** | 52 416 000 |
| 16 MiB (largest) | 4 | 64 B | **64 B over** | 52 428 736 |

`MessageLimits` already says this for the default case ("208 bytes too large") and the existing pre-upload check refuses with the
ordinary "file too large". The rule is therefore a **formula**, not one number: admit a file when
`plain_size + ceil(plain_size / chunk_size) * 16 <= MAX_SEALED_FILE_BYTES`. A single ceiling number would let through exactly the
files Storage rejects after they have crossed the network.

## 5. What is still missing

- **A build and a device pass.** The wiring is written and not compiled here; `:core:data:jvmTest` and a real media download are what
  turn the assertions into evidence.
- **A compatibility statement to keep true:** a message with no manifest keeps the pre-manifest behaviour (the plaintext size check
  alone). That is deliberate — refusing every older message would break existing content — and it means the manifest protects new
  messages from the day it ships, not the archive.
- **P06-014's binding**, unchanged: `fileChunkAd` covers a fixed label plus the chunk index, not the object or message identity. The
  manifest's `object` and `final_tag` compensate at the manifest layer; the chunk-level AAD is that separate box's subject.
- **The conformance vectors** in `tools/verify-manifest-limits.py` cover the arithmetic and the limit table, not AES itself.
