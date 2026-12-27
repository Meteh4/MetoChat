# Architecture Decision Records — index

The decision records that still describe the living system. `PROJECT_RULES.md` (repository
root) remains the binding rulebook; an ADR is added when a rule is deviated from or a
significant decision is taken. This index is the map — `DOCUMENTATION.md` at the repository
root is the documentation hub. When adding an ADR, add its row here in the same PR:
`tools/verify-documentation.py` fails when the index and `docs/adr/` disagree.

## Living records

| ADR | Title | Status |
|---|---|---|
| [0001](0001-supabase-auth-architecture.md) | Supabase authentication architecture | Accepted |
| [0002](0002-messaging-architecture.md) | Messaging architecture | Accepted |
| [0003](0003-media-messages.md) | Media messages (photos, videos, voice, documents, locations) | Accepted |
| [0004](0004-offline-first-pagination.md) | Pagination of every growing list, offline first | Accepted |
| [0005](0005-message-actions.md) | Message actions (reply, edit, delete, react) and deleting a chat | Accepted |
| [0006](0006-recent-media-grid.md) | Recent photos in the attachment panel | Superseded by [ADR 0025](0025-remove-recent-media-grid.md) — the grid, the |
| [0007](0007-self-healing-realtime.md) | Self-healing Realtime channels | Accepted |
| [0008](0008-media-viewer.md) | A conversation-wide media viewer | Accepted |
| [0009](0009-audio-file-messages.md) | Audio file messages and sound in the media viewer | Accepted |
| [0010](0010-liquid-glass.md) | Material 3 liquid glass | Accepted |
| [0011](0011-draggable-liquid-glass-tab-bar.md) | Draggable liquid-glass tab bar | Accepted |
| [0012](0012-sticker-library-backup.md) | Offline-first sticker library with private account backup | Accepted |
| [0013](0013-notifications.md) | Notifications (push and in-app) | Accepted |
| [0014](0014-downloaded-media-store.md) | Downloaded media — an offline store for message files | Accepted |
| [0015](0015-light-under-glass.md) | A component's own light under its glass | Accepted |
| [0016](0016-press-lens.md) | The tab bar's lens as press feedback for selection controls | Accepted |
| [0017](0017-profile-editing.md) | Profile editing — photo, names, username and bio | Accepted |
| [0018](0018-group-settings.md) | Group settings — one overview sheet, pages for each change | Accepted |
| [0019](0019-people-sheets.md) | People sheets — create group, new chat and add friend in the tile language | Accepted |
| [0020](0020-polls.md) | Polls — voting that answers at once, and a poll composer in the sheet language | Accepted |
| [0021](0021-location-sharing.md) | Location sharing — the map as a backdrop, a pin that drops, and a quiet attribution | Accepted |
| [0022](0022-stickers.md) | Stickers — GIFs, a full-screen editor, and a picker in the house style | Accepted |
| [0023](0023-conversation-notifications.md) | Conversation notifications — reply, mark as read, pictures, and a panel that follows the app | Accepted |
| [0024](0024-media-editor.md) | The media editor — previewing, ordering, editing and captioning photos before they are sent | Accepted (the recent-strip entry point described below — the numbered multi-select |
| [0025](0025-remove-recent-media-grid.md) | Removing the recent photos grid — the attachment menu alone, no photo-library permission | Accepted (supersedes [ADR 0006](0006-recent-media-grid.md)) |
| [0026](0026-meto-slider.md) | The slider — a lit glass track with a thumb that turns into the lens | Accepted |
| [0027](0027-live-video-scrubbing.md) | Live video scrubbing — the seek bar is the app's, and the video follows the finger | Accepted |
| [0028](0028-video-tools.md) | Video tools — trimming, muting and compressing videos before they are sent | Accepted |
| [0029](0029-contact-info.md) | Contact info — a user's profile screen, blocking, reporting and unfriending | Accepted |
| [0030](0030-meto-alert-dialog.md) | `MetoAlertDialog` — the app's dialog | Accepted |
| [0031](0031-video-zoom-and-ios-media-playback.md) | Video zoom, and the iOS media-player workarounds | Accepted |
| [0032](0032-conversation-pinning.md) | Pinned conversations — a per-participant pin that leads the chat list | Accepted |
| [0033](0033-conversation-archive.md) | Archived conversations — a place of their own, next to the pin | Accepted |
| [0034](0034-composer-drafts.md) | Composer drafts — the half-written message waits where it was written | Accepted |
| [0035](0035-theme-preference.md) | Theme preference — System, Light, and Dark per device | Accepted |
| [0036](0036-account-deletion.md) | Account deletion (right to be forgotten) — `delete_account` RPC orchestrator, PII-free sync tombstones, and email/OTP verification | Accepted — **partially invalidated by INC-002 (2026-11-09); see the correction notice below** |
| [0037](0037-dsar-data-export.md) | DSAR data export (right of access & data portability) — asynchronous job pipeline, ZIP/JSON archive, signed media manifest, and 24-hour rate limit | Accepted |
| [0038](0038-device-sessions.md) | Signed-in devices and remote sign-out — GoTrue session inventory, mirror table, RPC-only revocation, and Profile › Devices | Accepted |
| [0039](0039-last-seen-and-presence-privacy.md) | Last-Seen Presence, Multi-Device Leases, and Symmetric Reciprocal Privacy | Accepted |
| [0040](0040-group-mentions.md) | Group mentions — calling one member by name | Accepted |
| [0041](0041-sticker-backup-sync-visibility.md) | Sticker backup visibility — bounded staleness without a realtime channel | Accepted |
| [0042](0042-desktop-os-notifications.md) | Desktop OS notifications — the system's notification area as the surface behind the window | Accepted |
| [0043](0043-desktop-video-transcoding.md) | # ADR 0043 (superseded): Desktop video — a local `ffmpeg` where there is one, and an honest "sent as picked" where there is not | Superseded by [ADR 0044](0044-desktop-videos-as-picked.md) |
| [0044](0044-desktop-videos-as-picked.md) | Desktop videos are sent as picked — one limit, said out loud | Accepted (2026-10-22) · **Supersedes:** [ADR 0043](0043-desktop-video-transcoding.md) |
| [0045](0045-link-previews.md) | Server-side link previews with SSRF protection, Storage rehosting, and adaptive bubble cards | Accepted |
| [0046](0046-group-member-read-receipts.md) | Group read receipts per member — who has seen a message | Accepted |
| [0047](0047-qr-user-invites.md) | QR codes and deep links for user invites | Accepted |
| [0049](0049-home-screen-widgets.md) | Home-screen widgets (Android Glance + iOS WidgetKit) | Accepted — partially superseded by ADR 0087 |
| [0053](0053-filter-chip-selection-lens.md) | The bottom bar's selection lens on filter chips | Accepted |
| [0054](0054-encrypted-chat-device-search.md) | Restore chat search with an on-device path for encrypted chats | Accepted — partially superseded by ADR 0087 |
| [0055](0055-conversation-search-destination.md) | Conversation search owns a destination | Accepted — partially superseded by ADR 0087 |
| [0061](0061-ios-keyboard-dismissal.md) | One keyboard dismissal, offered the way each screen can carry it | Accepted for the interaction contract; device validation on iOS and Android pending |
| [0062](0062-ios-video-frame-presentation.md) | iOS video frame presentation | Proposed — implementation requires an iOS build and device verification |
| [0063](0063-media-viewer-reliability.md) | Media viewer recovery and page ownership | Proposed — common tests, iOS framework build and physical-device validation required |
| [0070](0070-attachment-registry-and-storage-lifecycle.md) | # ADR 0070 — Attachment registry and Storage lifecycle | Accepted — partially superseded by ADR 0087 |
| [0074](0074-owner-only-manual-delivery.md) | Owner-only manual delivery and no CI/CD | Accepted — partially superseded by ADR 0087 |
| [0080](0080-generic-push-and-preview-boundary.md) | Generic push and the notification preview boundary | Accepted — partially superseded by ADR 0087 |
| [0081](0081-interim-storage-erasure-containment.md) | # ADR 0081 — Interim containment for the Storage erasure gap | Accepted — partially superseded by ADR 0087 |
| [0087](0087-remove-e2ee-plaintext-messaging.md) | End-to-end encryption removed — plaintext messaging | Accepted (owner decision, 2026-12-27). E2EE is **not** in the app and is not |

## Removed in the 2026-12-27 cleanup

These records were fully superseded when end-to-end encryption was removed (ADR 0087). Their
full texts remain available in git history; the numbers below are kept so that older comments
and commit messages referencing them stay resolvable.

| ADR | Title | Status |
|---|---|---|
| 0048 | End-to-End Encrypted Messaging | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0050 | Locally decrypted rich push notifications (Android and iOS) | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0051 | Per-device E2EE fan-out proposal (superseded) | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0052 | Shared-key QR device linking for E2EE history | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0056 | Encrypted polls in direct conversations | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0057 | Group end-to-end encryption rollout | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0059 | Recovering an unopened first-contact ciphertext | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0060 | Default encrypted chat with optional identity comparison | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0064 | E2EE protocol and library selection | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0065 | Identity, trust and recovery separation | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0066 | Local vault, encrypted persistence, and Room safety | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0067 | MLS conversation adapter and legacy boundary | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0068 | MLS group lifecycle, commit semantics, and where authority actually sits | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0075 | MLS key history and the transparency level this app does not claim | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0076 | Rust MLS core and mobile FFI boundary | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0077 | MLS Authentication/Delivery Service split and commit ordering | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0078 | MLS operational policy | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0079 | Recovery default and the history-backup product boundary | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0082 | # 0082 — What a vault erase removes, and how it can be exhaustive | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0083 | Where the membership policy is authenticated | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0084 | # ADR 0084 — Editing a message whose ciphertext is already durable | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0085 | # ADR 0085 — One recovery sentence for two different reasons a message cannot be opened | Superseded by ADR 0087; removed 2026-12-27 (git history) |
| 0086 | # ADR 0086 — Which identities the server enforces for a commit | Superseded by ADR 0087; removed 2026-12-27 (git history) |
