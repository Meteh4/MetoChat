<!--suppress SpellCheckingInspection -->
# ADR 0012: Offline-first sticker library with private account backup

- **Status:** Accepted
- **Date:** 2026-10-11

## Context

MetoChat has a user-created sticker editor and library. The library must remain useful offline and
must not depend on third-party sticker-pack applications or catalogs. Users also need a recoverable
copy of their own packs when they sign in on another device. Sticker image bytes are separate from
chat-message attachments: sending a sticker creates a message attachment, while the library copy
remains private to its owner.

A cloud-only library would block editing and browsing offline. A local-only library is lost when a
device is replaced. The account backup must not make sticker objects public or allow one account to
read another account's metadata or files.

## Decisions

1. **Room and app-private files remain the working copy.** The picker observes the local database and
   reads local files, so the library remains available offline. The existing single-account owner
   boundary still applies: local data and sticker files are cleared on sign-out or account switch.
2. **Supabase is a private backup, not a public catalog.** `sticker_packs` and
   `sticker_pack_items` store owner-scoped metadata under RLS. The `sticker-library` Storage bucket
   is private, and object paths are fixed to `<user_id>/<pack_id>/<sticker_id>.<ext>`. Policies
   restrict reads, writes, replacement, and deletion to the signed-in owner's folder. No public
   URLs, third-party pack integrations, or GIPHY functionality are introduced.
3. **Sync is asynchronous and account/network scoped.** Local mutations enqueue a background sync;
   startup and connectivity recovery also reconcile the library. Failures retry while that owner is
   online. The synchronizer checks the current owner before applying downloaded data. It uses
   keyset-paginated metadata reads, deterministic Storage paths, and compares update timestamps for
   concurrent active edits. Deletion tombstones always take precedence over active copies, regardless
   of client clock order, so an offline deletion cannot resurrect a pack or sticker. Deleted rows
   remain in both stores to preserve that decision.
4. **Sticker backup assets are PNG or WebP, at most 5 MiB each.** Their Storage paths are separate
   from `chat-media`. A sticker message still follows the normal message upload pipeline and does not
   expose or reference the user's backup object.
5. **An offline backup is not guaranteed until connectivity returns.** The UI describes the library
   as backed up when online. Signing out continues to erase the device copy under the existing
   account-isolation rule; changes made offline and not yet synchronized cannot be recovered from
   Supabase.

## Consequences

- Apply `supabase/migrations/20261015120300_sticker_library_backup.sql` before using this app version
  with Supabase. `supabase/README.md` documents the new tables, bucket, policies, and troubleshooting.
- Room schema version 5 adds update timestamps and soft-delete flags while preserving existing local
  packs and files through the 4→5 migration.
- The background synchronizer is internal to `core:data`; UI and domain layers do not see Supabase
  SDK types or remote paths.
- Cloud backup is eventually consistent, not realtime. Another online device may not see a change
  until its next sync trigger (startup, reconnection, or local library mutation).
- Last-write-wins for active records depends on device clocks. Tombstones are deliberately stronger
  and always win over active data; restoring a deleted item means creating a new item with a new ID.
- Supabase quota and Storage upload limits still apply. The app enforces the 5 MiB per-sticker limit
  on-device and in the bucket.

## Addendum (2026-10-15, [ADR 0022](0022-stickers.md))

- Decision 4 is widened: backup assets are **PNG, WebP or GIF**, still at most 5 MiB each. The
  accepted list lives in `StickerFormats` (`core:model`) and is mirrored by
  `supabase/migrations/20261022120000_gif_stickers.sql` (row constraints, bucket, `send_message`).
  Animations beyond the sticker budget are thinned and re-encoded as GIF *before* they enter the
  library, so what is backed up is what is shown.
- The library gains `renamePack` (the new name follows the pack into its backup through the
  existing update path) and a **device-local** recent-stickers list (`sticker_recent_uses`,
  Room 11). The recent list is not backed up and is cleared with the rest of the device copy.
- Room schema version is 11; `MIGRATION_10_11` adds the recent-uses table only.

## Addendum (2026-10-22, [ADR 0041](0041-sticker-backup-sync-visibility.md))

- **Decision 5 is clarified, not reversed.** Signing out still erases the device copy, and changes
  that never reached Supabase are still unrecoverable. What changes is that the app no longer has
  to guess: every local row carries a durable `backup_pending` flag, and the sign-out confirmation
  says how many changes would be lost (ADR 0041 §2 and §4).
- **The "not realtime" consequence is narrowed to bounded staleness.** The library still has no
  Realtime subscription, and §3 stands. A reconcile is now also requested when the app returns to
  the foreground and by a five-minute pull while it is open, in addition to the original triggers
  (startup, reconnection, local mutation). A second device therefore lags by at most the pull
  interval, not by "until its next local change".
- Room schema version is 17; `MIGRATION_16_17` adds `backup_pending` to `sticker_packs` and
  `sticker_pack_items` with `DEFAULT 1` (assume nothing is backed up), which the first successful
  reconcile clears without re-uploading unchanged content.
