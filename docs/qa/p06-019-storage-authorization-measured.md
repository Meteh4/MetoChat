# Storage authorization, measured — P06-019 closed, and the boundary it does not cover

- **Roadmap:** P06-019 [IMPL] *Use private-bucket authorization for protected content downloads.* Acceptance: *an unauthorized
  account cannot fetch the ciphertext through a broad Storage policy.*
- **Date:** 2026-11-11, live project `wflcfgmqwymgqnuuxwqc`.
- **Verdict:** **acceptance met, no change required.** Everything below was read from the running database, not from migration text.

## 1. Which buckets are private

| bucket | `public` | objects | what it holds |
| --- | --- | --- | --- |
| `avatars` | **true** | 2 | profile photos — public by product policy |
| `chat-media` | **false** | 14 | **protected message media and group photos** |
| `dsar-exports` | false | 0 | user data exports |
| `link-previews` | **true** | 0 | cached unfurl thumbnails — public by design |
| `sticker-library` | false | 16 | user sticker files |

A public bucket bypasses RLS entirely, so the question "is protected content reachable" reduces to: **is any protected object in a
public bucket?** It is not. The two public buckets are public because their contents are meant to be, and `chat-media` — the bucket that
carries protected media — is private.

## 2. The one SELECT policy that governs protected media

```
bucket_id = 'chat-media'
AND is_conversation_participant(chat_media_conversation_id(name))
roles: {authenticated}
```

Property-checked, because a predicate that looks narrow can still be wide:

| function | secdef | volatility | `proconfig` | behaviour on a bad path |
| --- | --- | --- | --- | --- |
| `chat_media_conversation_id(text)` | false | `immutable` | `search_path=""` | requires `^[0-9a-f]{8}-…/[0-9a-f]{12}/` prefix, else **`null`** |
| `is_conversation_participant(uuid)` | **true** | `stable` | `search_path=""` | `exists(...)` over `conversation_participants`; `null` ⇒ **`false`** |

So a path that does not parse yields `null`, and `null` closes the door rather than opening it. The definer function carries an empty
`search_path`, so the policy predicate cannot be redirected by a caller-controlled schema.

## 3. The probe

One real conversation with six registered `chat-media` objects, three roles, counted inside a transaction that ended in an exception:

| viewer | rows visible |
| --- | --- |
| physical rows in the conversation folder | **6** |
| participant of that conversation | **6** |
| authenticated account that is **not** a participant | **0** |
| `anon`, across the whole `chat-media` bucket | **0** |

## 4. What this does *not* cover, stated so it is not mistaken for covered

- **Signed URLs bypass RLS by design.** A URL minted for an authorized user keeps working until it expires, whatever the policies
  say. That is P06-020, and it is a lifetime question, not an authorization one.
- **Two unwritten obligations follow from the public-bucket finding** and belong to P06-018 rather than here: no protected media may
  ever be written into `avatars` or `link-previews`, and the product must not describe those buckets' contents as secret.
- **`avatars` has no SELECT policy at all.** Reads succeed because the bucket is public. Anyone who later flips that bucket private
  will break every avatar in the product, and the tempting fix — "add a broad SELECT policy" — would be exactly the failure mode this
  box exists to prevent.
- **The `sticker-library` SELECT policy is owner-folder-scoped** (`storage.foldername(name)[1] = auth.uid()`). A sticker another user
  uploaded into their own folder is therefore not readable by its recipient. Whether that matters depends on whether shared stickers
  are re-read from the bucket or rendered from a bundled asset — **not verified**, and it is P06-062's territory, not this box's.
