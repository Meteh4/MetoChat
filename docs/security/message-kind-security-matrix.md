# Message-kind and security coverage matrix

- **Roadmap task:** P00-063
- **Date:** 2026-11-08
- **Status:** Baseline coverage contract for the selected MLS target (OpenMLS 0.9.2, P00-010). It records current verified behavior and target rules; it does not claim implementation or manual acceptance.
- **Related:** `core/model/.../MessageKind.kt`, `SealedContent.kt`, `MessageContent.isSealableEndToEnd`, P05/P06 roadmap tasks.

## 1. Classification rules

| Class | Meaning | Default confidentiality target |
| --- | --- | --- |
| Sealed user content | Content travels inside an authenticated MLS application message | Server sees ciphertext + routing metadata only |
| Sealed media reference | Message payload is sealed and remote object is encrypted with a file key carried inside the sealed payload | Server sees object path/size/MIME, not file key or plaintext |
| Server-authored system event | Membership/service event, not user content | Integrity/authorization required; not a private message body |
| Public/profile metadata | Avatar/display profile fields intentionally visible under product policy | Not E2EE content; must be disclosed as metadata |
| Export/backup package | Account data export or recovery/history package | Access-controlled, encrypted where it contains protected content, lifecycle-managed |
| Auxiliary external fetch | Link preview/map tile/geocode behavior | Outside message E2EE; requires explicit privacy policy/consent |

## 2. Message kinds

| Kind | Current verified behavior | Target encryption rule | Action rules | Lifecycle rules | Roadmap tasks |
| --- | --- | --- | --- | --- | --- |
| Text | Sealable inside `SealedContent`; legacy raw/v1 fallback exists | One MLS application message per conversation message encrypts text and binds group/epoch/sender-leaf/client context through AAD | Edit/delete/reply/forward/search use authenticated events; no server plaintext search | Local cache/draft/outbox protected; expiration removes local previews/index entries | P03, P05-001…P05-027, P09-066 |
| Image / photo | Sealable only when remote source is sealed file; caption inside sealed payload | Per-object content key delivered inside message audience; manifest binds object/message/context | Caption edit is a new revision; delete tombstone does not erase recipient copies | Registry reference before commit; encrypted cache/scratch; Storage API deletion | P06-001…P06-021, P09-067 |
| Multi-image / album | All images must be sealed files; non-empty album required | Each object has its own reference/manifest; album caption inside sealed payload | Album edit/delete applies to canonical message/objects under policy | Partial upload cannot commit as complete album; orphan candidates only after reference expiry | P06-007…P06-011, P09-067 |
| Video | Sealable when video and optional thumbnail are sealed files | Encrypted video + thumbnail derivatives; transcoding scratch protected | Caption edit only where allowed; forward re-encrypts for destination | Scratch cleanup on success/failure/cancel; large-file memory/manual check | P01-020…P01-022, P06-012…P06-021, P09-068 |
| Voice / Audio | Sealable when audio source is sealed file | Encrypted recording; waveform/preview metadata minimized or inside sealed payload | Usually no text edit; delete/forward under action policy | Recording scratch protected and deleted; registry reference required | P01-020…P01-022, P06, P09-069 |
| AudioFile | Sealable when audio file source is sealed file; caption may be editable | Encrypted picked audio file; caption inside sealed payload | Caption edit revision; delete/forward under policy | Same object lifecycle as document/media | P06, P09-069/P09-070 |
| Document | Sealable when document source is sealed file; caption may be editable | Encrypted object; file name/caption inside sealed payload where private | Open-with must not expose key; forward re-encrypts | Registry reference; temporary decrypted open file policy explicit | P06, P09-070 |
| Location | Sealable content; current sealed shape includes location fields | Coordinates/label inside sealed payload; external map tile/geocode requests follow consent/default | Edit usually not offered; reply/forward under policy | Local cache protected; map privacy disclosure required | P05-048…P05-049, P09-071 |
| Sticker | Bundled sticker sealable; uploaded sticker requires sealed image source | Sticker art encrypted or bundled identifier inside sealed payload; sticker-pack backup referenced | Delete/forward under policy; pack restore/delete lifecycle separate | Sticker-library objects registered; retention cannot orphan referenced packs | P06-060/P06-062, P09-073 |
| Poll | Poll content sealable; encrypted ballots travel separately | Question/options inside sealed payload; ballots authenticated and audience-bound | Vote/close authority bound to author/epoch; duplicate ballot rules explicit | Ballot/event dedupe; local tally cache protected | P05-016…P05-017, P09-072 |
| System | Server-authored membership/service event; not sealable user content | Membership changes are MLS commits validated by the client; service events remain authorized server rows with no private body | Admin authority, credential validation, and roster digest verified | Retention must not erase the commit history required for membership authenticity | P04-004/P04-011…P04-020, P02-056…P02-059 |
| Deleted | Tombstone placeholder after delete-for-everyone | Tombstone event authenticated; no promise of recipient-copy erasure | Local hide vs delete-for-everyone distinct | Tombstone TTL cleanup safe; hidden markers live while message exists | P05-009…P05-010, P00-032, P09-063 |
| Encrypted | Server row kind for sealed ciphertext | MLS wire format and ciphersuite explicit; legacy decoder isolated | Actions reduce from authenticated events | Legacy history read-only; no silent downgrade | P03-010/P03-052, P09-001…P09-013 |
| Unsupported | Unknown kind from newer client | Fail closed for MLS writes; no plaintext fallback | Show generic unsupported state | Do not delete unknown history merely because kind is unknown | P03-008/P03-054, P09-006 |

## 3. Non-message media and export classes

| Class | Current verified behavior | Target encryption rule | Action rules | Lifecycle rules | Roadmap tasks |
| --- | --- | --- | --- | --- | --- |
| Group photo | Stored via `conversations.group_photo_path`; not fully covered by legacy orphan predicate | **Classified 2026-11-11 (P06-018): NOT encrypted.** Plain JPEG in the private, participant-scoped `chat-media` bucket — protected by authorization, server-readable. Must never be described as encrypted; gated by `avatar-secret`/`group-photo-secret` rules. See `docs/qa/p06-018-media-metadata-classification.md` | Replace/remove through conversation authority | Registry reference required; old object queued only after conversation no longer references it | P06-005/P06-018/P06-039 |
| Avatar | Profile bucket/path; generally public/profile metadata | **Classified 2026-11-11 (P06-018): public/profile metadata, not E2EE.** The `avatars` bucket is public, so RLS is bypassed and reachability is the URL; disclose it, never call it secret. See `docs/qa/p06-018-media-metadata-classification.md` | Owner profile update only | Account deletion/replace cleanup through Storage API lifecycle | P00-063, P06-006/P06-036, P09-014 |
| Sticker-pack backup | Account-owned sticker library objects | Encrypt/private backup where user content; reference registry required | Restore/delete pack actions owner-scoped | Retention cannot orphan referenced packs; physical delete confirmed | P06-060/P06-062 |
| DSAR export | Export job/package in `dsar-exports` | Access-controlled; protected content remains encrypted or export policy explicitly disclosed | Owner request/download only; rate limit | Temporary package expiry and Storage API cleanup | P06-038/P06-054, P09-041d |
| Identity/key backup | Opaque backup bundle in `key_backups` | Authenticated encryption; version/KDF/account/generation validated; no live MLS group state | Restore pending activation; membership re-established by Add/Welcome or external commit | Backup head monotonic; rollback detected | P08-001…P08-024 |
| History transfer package | Proposed capability, not implemented | Destination-device-bound encrypted package; no live MLS group state; destination joins as a new leaf | Explicit owner approval; idempotent import | Temporary package cleanup after success/failure; transferred history weakens FS for that range | P08-035…P08-044 |
| Link preview object | `link-previews` cache/bucket | Auxiliary external fetch; not message E2EE | Protected-chat default/consent required | Cache expiry/cleanup; no unrelated media deletion | P05-028…P05-031, P06-061/P06-063 |
| Notification/widget preview | Local/platform surfaces may display opened content | MLS remote push generic; local preview only after authorized commit; no group state in the extension | Preview preference and account erase honored | No old-account/disabled-preview stale copy | P07-018…P07-029, P09-039a…P09-039h |

## 4. Universal action/lifecycle invariants

1. A protected message cannot commit without required attachment references.
2. A file key never travels in Storage metadata, push payload, or server-readable message columns.
3. Edit/forward/reply/poll/action events are bound to the original audience and the current MLS epoch/ciphersuite.
4. Local search/index/preview copies are protected and updated after edit/delete/expiration.
5. Account switch/erase removes or blocks old-owner local content, notifications, widgets, and scratch files.
6. Physical Storage deletion is confirmed through the Storage API before registry completion.
7. Unknown/unsupported kinds fail closed for new writes and do not trigger plaintext fallback.
9. A new device receives future epochs only; historical access requires an explicit transfer, never a cloned group state.
10. Attachment keys are random per-object content keys wrapped inside MLS application messages, never in server-readable columns; exporter derivation was rejected (ADR 0078 §3).
11. Deleting past-epoch secrets does not erase media access: the wrapped content key persists in the local message record, so media erasure depends on local-record deletion plus the P06 object lifecycle.
8. Public/profile metadata is disclosed as metadata, not marketed as E2EE content.

## 5. Manual acceptance mapping

Owner procedures P09-066…P09-073 verify the user-facing kinds. P06 manual procedures verify object/reference/lifecycle behavior. P07 manual procedures verify notification/widget/extension boundaries. No row is closed by this matrix alone.
