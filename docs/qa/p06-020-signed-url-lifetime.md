# Signed-URL lifetime and cache behaviour for protected objects

- **Roadmap:** P06-020 [IMPL]. Acceptance: *documentation states that an issued URL is not individually revocated merely because a
  database row changes.*
- **Date:** 2026-11-11. Every number below was read out of the code that uses it, and each is named with its file.

## 1. An issued URL is a bearer token with a clock, not a reference to a row

A signed Storage URL is a JWT carrying the object path and an expiry, verified with the project's storage signing key. Nothing in that
token is consulted against `storage.objects`, `attachment_objects`, `conversations`, or any policy. Therefore:

**Nothing you do to a database row revokes an issued URL.** Not deleting the message, not removing the registry row, not flipping the
object to `deletion_eligible`, not narrowing a policy, and — the one that matters operationally — **not removing the participant who was
handed the URL**. They keep a working link until it expires.

That is the acceptance criterion, stated plainly. It is a property of the mechanism, not a defect in this product.

## 2. What actually ends access

| action | effect on an already-issued URL |
| --- | --- |
| expiry | dies, on time, no exceptions |
| the physical object is deleted | **404** even with a valid token — the bytes are gone, the token is not |
| the project's signing key is rotated | every outstanding URL dies at once |
| the holder clears their own client cache | the *client* forgets it; the token stays valid for anyone who kept a copy |
| a policy is narrowed, a row is deleted, a member is removed | **no effect** |

The distinction in the second row is the useful one: deleting bytes is stronger than revoking a link, and this is why the storage
lifecycle — not URL expiry — is what protects content that must stop existing.

## 3. The lifetimes this product actually uses

| use | lifetime | source |
| --- | --- | --- |
| media playback (images, video, audio) | **6 h** | `SupabaseMediaRepository.SIGNED_URL_VALIDITY = 6.hours` |
| DSAR export links, incl. the archive download | **24 h** | `supabase/functions/export-user-data/index.ts`, `EXPORT_TTL_SECONDS = 24*60*60` |

Six hours is chosen so a long video can be range-fetched lazily for its whole playtime, and the comment in the source says so. The cost
is that a leaked playback URL is usable for six hours by anyone holding it.

## 4. Client cache behaviour

`SupabaseMediaRepository` keeps one `path → (url, expiresAt)` entry per object:

- an entry is **reused only while at least 30 minutes remain** (`MIN_REMAINING_VALIDITY`), so a URL is never handed to a player that is
  about to die mid-playback;
- expired entries are filtered out on every insert, so the map cannot grow without bound;
- `forceRefresh` **drops the entry first and only then re-signs**, so a failed refresh cannot leave a rejected URL behind for the next
  caller to pick up — the source says this explicitly, and it is the right order;
- signing is single-flight per path (`withSigningLock`), so a screenful of thumbnails does not mint a dozen tokens for one object.

## 5. Rules that follow, and where they belong

1. **Never log or persist a signed URL.** Transport errors can carry URLs and query parameters; the client logs the failure without the
   URL for this reason (comment in `playbackUrl`'s failure branch). Any new diagnostic that prints a request URL is a leak with a 6-hour
   fuse.
2. **URL issuance is not authorization.** Authorization is the policy check at signing time. Retrofitting a check into the token path is
   not possible; if access must end immediately, the bytes must be deleted or the key rotated.
3. **Removing a participant does not cut off their outstanding links.** For content that must stop being readable *now*, deletion is the
   only lever.
4. **A retention grace period shorter than 6 hours can cut off an in-flight playback.** ADR 0070's grace/expiry decision must state its
   value against this number, not in the abstract.
5. **DSAR archives carry links that die before the archive is read.** The export JSON records `signed_url` **and** `storage_path` with the
   same 24-hour `expires_at`; an archive opened on day three has dead links and intact paths. Recorded here rather than fixed: the paths
   are what make it recoverable, and re-signing is an authorization question, not a formatting one.

## 6. What this document does not claim

It does not claim that every screen uses `playbackUrl`. It documents the signing path, its cache, its two lifetimes, and the revocation
semantics of the token — all read from the current code. It also does not claim the 6-hour value was chosen with the retention grace
period in mind: as far as this reading shows, it was chosen for playback, and rule 4 exists because those two numbers have never been
compared.
