# Incoming shares — handoff and release checklist

External content is **never sent** by the share target. The chooser selects an existing chat (including Archive); the chat composer stages files and text, then the user reviews and presses Send. A rejected attachment count is visible and never silently counted as an accepted file. Photos/videos are media, audio files are audio, other files are documents; the user can override all files to documents in the chooser.

## Platform entry points

- **Android:** `ACTION_SEND` and `ACTION_SEND_MULTIPLE`. Sender-granted URI contents are copied off the UI thread to private cache with a *streaming* 50 MiB/file limit, ten files maximum. Unreadable/extra files are counted. An intent ID survives Activity recreation; pending metadata has an atomic private receipt, and handled IDs are retained in private preferences to avoid replay after process death. An unfinished share is restored from this receipt (or the original OS intent when still available). No media/storage permission is requested.
- **Desktop:** OS text/URL or file drag onto the app window. Private temp copies have a streaming 50 MiB/file limit. A pending receipt is saved under the OS temp `metochat-incoming/` directory and replayed at launch. The window highlights a supported drag. The AWT drop itself is acknowledged before asynchronous copy; any copy rejection is reported in the chooser. The receipt is deleted on dismissal or after an explicit send is queued.
- **iOS:** ShareExtension accepts text, URLs, images, video and files. It makes size-limited copies in `group.com.metoly.metochat.Metochat`, atomically writes a unique `pending-<id>.json`, then asks iOS to open `metochat://incoming-share`. iOS may refuse to launch a containing app from a Share Extension. The branded extension therefore explicitly says the share has been saved and provides a **Done** button that closes the sheet; the user opens MetoChat manually, where the chooser appears on activation. The app also checks the group on cold start. The receipt remains across process death until the user cancels or explicitly sends in the chat. A canceled chooser removes its copies; successfully sent copies stay until the normal upload/cache lifecycle no longer needs them.

## Apple signing

**Both** app and extension must have the same App Group provisioned in Apple Developer. The host uses `Configuration/MetoChatShare.entitlements` when Apple Sign-In/APNs capabilities are disabled, and `Configuration/MetoChat.entitlements` when enabled. The extension uses `ShareExtension/ShareExtension.entitlements`. App Groups require suitable paid provisioning: free/personal teams cannot run this iOS target with the share extension. Configure the group for both bundle IDs and build/test on an actual device. The Linux workspace cannot validate Xcode compilation, device handoff or provisioning.

## State rules

- Pending shares are FIFO and identified by UUID; a second OS share does not replace the first.
- The first share stays in the queue while its chat is being opened. Only the chat's staging acknowledgement removes it from the in-memory queue; the native receipt remains until an explicit send. If opening stalls for 30 seconds, the chooser reappears for retry.
- File errors are exposed before continuing. Text can be edited down to the 4,000-character message limit in the chooser; a pre-existing draft is preserved, and the chat reports if the combined text is over the limit.
- Cancel removes the receipt and safe private copies. Sending removes its receipt but keeps file copies for any pending upload; an unfinished share may be offered again after process death. File cache eviction otherwise follows the OS/app cache policy.
- Shares waiting behind authentication remain in the current process and are recovered from iOS/Desktop/Android receipts after process death when their staged files still exist. Missing cached files are counted as rejected on recovery.

## Release QA (do not skip)

1. Build Android, Desktop, iOS app **and** extension; run unit tests. Check signing/App Group on an iOS device, cold and warm app activation. In particular, verify the iOS refusal path: Save → Done closes the extension → manually open MetoChat → glass conversation sheet opens with the correct attachment.
2. Text, URL with title, photo, multiple photos, audio, video, document, mixed files; choose direct/group/archived chats; verify media/document override and review without sending.
3. Over 10 files, unreadable/empty/oversized files, plus mixed good/bad files. Verify accepted/rejected counts and that no rejected file is silently sent.
4. More than 4,000 characters, existing draft near its limit, cancellation, re-share, two rapidly arriving shares, rotation, process kill before selection and while opening chat, signed-out/sign-in transition, account switch.
5. Offline search/cache fallback, remote pagination, search changes during loading, accessibility screen reader, large fonts, compact window and keyboard open. Confirm **no automatic network send** before the user presses Send.
