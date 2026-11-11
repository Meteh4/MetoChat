# P06-018 — group photo and avatar metadata, classified by measurement

- **Roadmap:** P06-018 [IMPL] *Encrypt or explicitly classify group-photo/avatar metadata under the approved policy.*
  Acceptance: *the product does not accidentally call public profile metadata secret.*
- **Date:** 2026-11-11. The bucket facts are live; the sealing facts are read from the upload paths.

## 1. The decision

**Encrypting neither.** Both classes are classified explicitly, and the product's copy is now gated against claiming otherwise.
The reason is not laziness: an avatar is meant to be seen by people who are not in any conversation with you, and a group photo is
shown to members who must render it without a per-object key exchange — encrypting either would require a key distribution story
that the current epoch model does not have for non-message objects. Choosing "classify" over "encrypt" is the honest option; choosing
it *silently* is what this box existed to stop.

## 2. What each class actually is

| | avatar | group photo | message media (contrast) |
| --- | --- | --- | --- |
| bucket | `avatars` | `chat-media` | `chat-media` |
| bucket `public` | **true** | false | false |
| the bytes | **plain JPEG** | **plain JPEG** | sealed ciphertext, `SEALED_CONTENT_TYPE` |
| who can read | anyone with the URL — RLS is bypassed by a public bucket | conversation participants (RLS) | conversation participants (RLS) |
| server can read plaintext | yes | **yes** | no, when sealed |
| where it is proven | `storage.buckets`, live | `OfflineFirstGroupRepository.uploadGroupPhoto` compresses to JPEG and uploads with `JPEG_CONTENT_TYPE` — no `sealFile`, no key | `OfflineFirstMessageRepository.upload`: `sealFile(...)` per file key, size recomputed with `sealedFileSize` |

**The sentence that has to be true:** a group photo is protected by *authorization*, not by *encryption*. The server can render it.
Saying otherwise is the exact overclaim this box targets, and it is a plausible mistake — the object sits in the same bucket as
sealed message media, next to rows the server genuinely cannot read.

## 3. What the product says today

- No user-facing string pairs an avatar or a group photo with an encryption word. Checked across all **12** locale string files and
  the README by the claims gate, not by eye.
- The security matrix already carried the right instruction — "classify explicitly and disclose" for avatars, "encrypt or explicitly
  classify as group metadata" for group photos — and is now updated to the decided state, so a future reader is not left to infer it.
- `widget_kind_encrypted` renders as **"New message"**; the widget does not leak a claim it cannot keep.

## 4. The gate now enforces it

Four rules added to `tools/verify-product-claims.py` (17 → **21**), English and Turkish, in both word orders:

| rule | fires on | example that now fails |
| --- | --- | --- |
| `avatar-secret` | avatar / profile photo + encryption word | "Your profile photo is end-to-end encrypted." |
| `avatar-secret-tr` | aynı, Türkçe | "Profil fotoğrafınız uçtan uca şifreli." |
| `group-photo-secret` | group photo + encryption word | "The group photo is end-to-end encrypted." |
| `group-photo-secret-tr` | aynı, Türkçe | "Grup fotoğrafı uçtan uca şifreli." |

These rules are **negatable**, because the negated form is the required disclosure: *"your profile photo is not end-to-end encrypted"*
must not be flagged, and a test asserts that. Each rule was probe-tested in both directions — a rule that cannot fire is decoration,
and a rule that fires on the correct disclosure is worse.

## 5. What this does not decide

- Whether group photos *should* be encrypted later. That is a design question with a key-distribution cost, and if it is taken up it
  will be taken up under the epoch/commit rules in the security matrix, not by switching a flag.
- Whether avatars must stay in a **public** bucket. The lifecycle consequences of that choice (reachability surviving account
  deletion) belong to ADR 0070 and P06-036, and are recorded there, not here.
