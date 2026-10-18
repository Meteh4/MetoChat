<!--suppress SpellCheckingInspection -->
# ADR 0023: Conversation notifications — reply, mark as read, pictures, and a panel that follows the app

- **Status:** Accepted
- **Date:** 2026-10-15

## Context

[ADR 0013](0013-notifications.md) put the decision of *when* to notify in the database and the
wording in one Edge Function, and left the Android app in charge of drawing the notification from
a data-only push. What it drew was the minimum: a title, a body, one notification per chat that a
newer message replaced, and a tap that opened the chat. Next to WhatsApp that is a telegram:

- **Nothing could be done from the panel.** Answering a message meant opening the app, as did
  getting rid of the badge of a chat already read on the laptop.
- **A photo arrived as the word "Photo".** The same for stickers, which exist to be seen.
- **The panel did not follow the app.** A chat read on the phone stayed in the tablet's shade; a
  chat opened in the app kept its notification until the user swiped it away; a second message of
  the same person erased the first instead of standing under it.
- **One channel for everything**, so a user who wanted group chatter quiet had to silence friends
  too.

The user's brief: notifications like WhatsApp's — a Reply button, a Mark-as-read button, the media
itself when media was sent — and whatever else a professional messenger does there. This must be done without bending
the architecture of ADR 0013: the server decides, the client sends nothing, Android stays data-only,
iOS stays an alert push, and no secret ever reaches the app.

## Decisions

### 1. The push carries the *parts*, and the app composes them

`send-push` keeps sending `title` and `body` (older builds read nothing else) and adds, for a
message, the parts a client needs to draw a conversation. These include `sender_name`, `sender_avatar_url`,
`conversation_kind`, `conversation_title`, `conversation_photo_path`, `message_kind`, `preview`,
and `sent_at` (epoch milliseconds — the app shell has no `java.time` below API 26). For the picture, it sends
`attachment_path` + `attachment_mime` for the first file of a photo, album, video (its poster) or
uploaded sticker, or `sticker_id` for a sticker shipped with the app. The wording stays in
`content.ts` (`messagePreview`; a bundled sticker now reads "Sticker", not its id). **Previews
off** hides the picture and the sticker as well as the text — the kind label is all that is left.
Everything is still identifiers and text: FCM data is text-only, and the payload stays well under
the 4 KB limit.

Nothing about *who* gets a push changed: participants, mutes, preferences and devices are resolved
exactly as before.

### 2. Android draws a conversation (`androidApp/.../push/`)

The notification of a chat is a `MessagingStyle` conversation: the sender as a `Person` with a
round avatar (a lettered disc until the photo is on disk), the last ten messages of the chat as a
thread, and the group's name as the conversation title. It also carries the picture of a message in place of its
caption (`Message.setData`, served from the app's cache through `NotificationFileProvider`), the
time the message was sent, and two actions:

- **Reply** — a `RemoteInput` field. The text goes through `SendMessageUseCase`, i.e., the same
  outbox as the chat screen: it is on disk before it is on the wire, so a reply typed with the
  radio off leaves when the connection returns, even after a restart. The thread then shows the
  reply as "You" and the chat is marked read (replying is reading).
- **Mark as read** — `MarkConversationReadUseCase`, the same stored-and-flushed receipt the chat
  screen writes; the thread goes at once.

Both run in `NotificationActionReceiver` under `goAsync()`, and both first wait, briefly, for the
signed-in account: a notification button can start a process that is still restoring its session,
and the repositories refuse work until the device database belongs to the user
(`AndroidPushSession`, `core:data` androidMain, the one place that knows `LocalDataOwner`).

That wait only ends well because **the session stays alive in the background**. supabase-kt's
Android lifecycle callbacks stop the token refresh and put the session status back to
`Initializing` the moment the app leaves the screen, loading it again only when an activity comes
back. Because `Initializing` reads as *loading* to the app and as *no database* to `LocalDataOwner`,
a backgrounded app would answer every push, reply and read receipt with "not ready". They are
off (`enableLifecycleCallbacks = false`, `AuthConfig.android.kt`): the session keeps refreshing
itself while the process lives, one request an hour, and a fresh process restores it on start as
before. Two companions: a process that slept past its token's end (Android freezes cached apps)
waits for the refresh already under way before its first request (`awaitUsableToken`). Meanwhile, the
"no session" supabase-kt reports at the end of a start-up whose first refresh failed on the network
is dropped while the retry runs (`SupabaseAuthRepository`), because signing out erases the device
database.

Three things make the thread a *thread*:

- **History is read back from the panel.** The posted notification is the only copy of what the
  user sees, so a new message extracts the existing `MessagingStyle` from the active notification
  and appends — nothing is kept in memory across pushes (the process may not survive between two).
  A line for the same message — by the message id kept in the line's extras, or by sender, time
  and text for lines without one — is replaced, not doubled: that is both the second pass below
  and a push FCM delivered twice.
- **Two passes.** The notification is posted immediately with what is on disk, then once more,
  silently (`setOnlyAlertOnce`), with the avatar, the group photo and the picture, fetched with
  short timeouts inside the time FCM gives the service. The user sees one entry change, never a
  late first entry.
- **Conversation shortcuts.** Each thread names a long-lived shortcut of its chat
  (`ShortcutManagerCompat.pushDynamicShortcut`, `setIsConversation`), so Android 11+ shows it in
  the conversation section of the shade and lets the user mark it as priority.

Several chats stack under one summary ("3 new messages", one line per chat) that carries the
account's unread count for the launcher badge; a single chat stands alone. Three channels replace
the one: `messages`, `groups`, `friend_requests` — the first keeps its id, so existing choices
survive. Friend requests get **Accept** and **Decline** in the panel (`RespondToFriendRequestUseCase`;
a request already answered elsewhere just disappears).

### 3. The panel follows the app

- **Opening a chat drops its notification.** `InAppNotificationCenter.activeConversation`
  (already reported by the chat screen for the in-app banner) is now a `StateFlow` the shells can
  read; `PushHousekeeping` (Android) and `IosNotificationPanel` (iOS) collect it.
- **Reading a chat anywhere drops it everywhere.** A trigger on `conversation_participants.last_read_at`
  (`20261023120000_read_receipt_push.sql`) forwards a `conversation_read` event to `send-push`,
  which sends a **silent** push to the reader's own phones: FCM data without title or body at
  normal priority; APNs `content-available` with the new badge. Android drops the thread unless its
  last line is the user's own reply from this panel (that read was theirs); iOS removes the delivered
  notifications of that thread. Accounts without a phone registered skip the round trip in the
  trigger itself.
- **Signing out clears everything**: notifications, shortcuts and the cached pictures.

### 4. iOS stays a system alert

The system still draws iOS notifications (ADR 0013, decision 4); this ADR adds the silent read
receipt above and the removal on open. Inline reply, mark-as-read and the picture need a
Notification Service Extension and a Notification Content Extension — a second app target with its
own entitlements, signing and App Group. Those are deferred: the Kotlin side is ready for them (the
payload carries the parts), and nothing here closes the door.

### 5. What is *not* done, on purpose

- **Bubbles** (Android 11+ chat heads) are not offered. They need the shortcut and a bubble
  activity that hosts a chat outside the app's navigation; the app's single-activity, Navigation 3
  structure would have to grow a second entry point for a feature few users switch on.
- **Direct-reply media** (replying with a photo from the panel) and **reactions from the panel** are
  not in Android's notification model.
- **The foreground stays silent** on phones, as ADR 0013's amendment decided: a push for the app on
  screen is still not shown. The chat on screen is also skipped in a paused app, briefly, through
  `activeConversation`.

## Alternatives considered

- **Keeping history in the app** (a store of recent messages per chat for the notification) —
  rejected: the process does not survive between pushes, and the panel already holds what
  the user sees. Reading it back costs one `getActiveNotifications`.
- **Downloading the picture before the first post** — rejected: a notification that arrives three
  seconds late because a photo is slow is worse than a caption that turns into the photo.
- **Marking the chat read when the user *dismisses* the notification** (a delete intent) —
  rejected: WhatsApp does not, and a swipe is not a read.
- **An `Intent` to `MainActivity` for Reply** — rejected: the point of the button is not opening the
  app; a receiver under `goAsync` does the work through the same use cases.
- **Letting the Firebase SDK show notifications** — rejected again, for the reasons of ADR 0013:
  nothing of the above is possible with a `notification` block.

## Consequences

- **Deploy in this order:** `supabase db push` (the trigger), `supabase functions deploy send-push`
  (the parts and the silent push), then the app. Each step is backward compatible: an old app reads
  `title`/`body` from a new function and ignores `conversation_read` (unknown type → nothing shown,
  the type is logged); a new app falls back to `title`/`body` from an old function.
- **A reply from the panel is a message like any other**: it appears in the chat as sent by the
  user, with the usual sending state and retry. A failure that the outbox cannot resolve is shown
  in the chat screen, not in the panel (the panel only toasts the immediate refusals).
- **Pictures are fetched with the user's session**, through the app's media repository
  (`LoadImageBytesUseCase`), never with a service key; profile photos are the public URLs the app
  already uses. Cache files live in `cacheDir/notifications/` for two days and are cleared on sign-out.
- **The server sends more to each phone and one more push per read** — a silent, normal-priority,
  five-minute-TTL message; FCM and APNs treat it as the cheapest kind, and it goes only to accounts
  with a registered phone.
- **The Android shell grew, within the dependency rules** (`PROJECT_RULES` §3.2: the app shells see
  `:shared` and `:core:data`). The `push/` package is now a dozen small files, all platform glue
  (`NotificationCompat`, `RemoteInput`, `ShortcutManagerCompat`) with no business rule in them. Every
  decision goes through a use case, and the one piece of session knowledge (`AndroidPushSession`)
  lives in `core:data`, next to `AndroidPushTargets`.
