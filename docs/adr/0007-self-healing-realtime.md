<!--suppress SpellCheckingInspection -->
# ADR 0007: Self-healing Realtime channels

- **Status:** Accepted
- **Date:** 2026-10-09

## Context

Live updates of an open chat sometimes stopped: new messages appeared only after leaving the
chat and opening it again. It happened after sending a message (the system photo picker pauses
the screen, so its flows stopped and resumed) and also without any action of the user.

Reading supabase-kt 3.8 (`RealtimeImpl`, `RealtimeChannelImpl`, `event/*`) showed several ways a
channel is lost for good while our code still believed it was joined:

1. **`phx_close` drops the channel.** `RCloseEvent` unregisters it (`removeChannel`) and marks
   it unsubscribed. An unregistered channel receives no broadcasts and is not rejoined after a
   reconnection. The server closes channels on its own (expired tokens, restarts, errors).
2. **A late `phx_close` hits the wrong channel.** Messages are routed by topic only, without the
   join reference. Leaving a topic and joining it again right away (reopening a chat, a screen
   resuming its flows) creates a new channel object for the same topic; the server's close of the
   old one then arrives and closes the *new* one.
3. **Errors stall the socket.** `RErrorEvent` rejoins inside the socket's message loop: it waits
   for the leave reply that only that same loop could process, so every channel stops receiving
   until a heartbeat timeout reconnects (up to ~40 s). After `maxAttempts` errors it gives up for
   good.
4. **A dead socket goes unnoticed** for up to two heartbeat intervals (30 s) plus the 7 s
   reconnect delay, typically after the app was in the background or the network changed.

Our `SharedRealtimeChannels` pool subscribed once and never checked again, so any of these left
the chat without live updates until its flows were restarted.

## Decisions

### 1. Every channel is held through `RealtimeChannelSupervisor`
`hold(channelId, configure, attach, onJoined)` runs until cancelled:
- It creates a fresh channel, runs `attach` (collectors, Postgres Changes filters) and joins.
- A watchdog declares the channel lost when it is no longer registered, stays unsubscribed on a
  connected socket for 3 s, or is not joined for 30 s while joining/reconnecting.
- A lost channel is left and replaced, with backoff (1 s doubling to 30 s; reset after a minute
  joined). Users never handle channels: `attach` runs again for the new one and `onJoined` signals
  every join, where lists refetch what they may have missed.
- **One holder per topic** (`TopicLocks`). Leaving waits for the server's reply and its
  `phx_close` (supabase-kt processes it while the old channel is still registered), plus a short
  settle delay, before the next channel of the topic may join. This removes problem 2.

### 2. supabase-kt does not rejoin on errors
`install(Realtime) { maxAttempts = 1 }`: an error only marks the channel unsubscribed, which the
supervisor replaces outside the message loop (problem 3).

### 3. The shared pool relays events and lingers
`SharedRealtimeChannels` holds each `BroadcastTopic` through the supervisor while used and for
15 s after its last user, so reopening a chat or a screen resuming its flows reuses the joined
channel. It listens to all events of the topic from the moment a channel exists and relays them,
so a replacement is invisible to users. Presence (`online-users`) and Postgres Changes
(`tableChangeSignals`) are held through the supervisor as well.

### 4. The socket is renewed when it is probably dead
`App` reports the foreground state through `SetAppInForegroundUseCase` →
`LiveUpdatesRepository`. Returning after 10 s in the background, or the network coming back,
calls `RealtimeConnection.reconnect()`: the socket is dropped and every held channel joins again
on a new one at once (problem 4). Every join triggers a refetch, so nothing is lost meanwhile.

### 5. Signal flows never end silently
Repositories consume change signals with `keepListening` (retry with backoff) instead of a
terminal `catch`, which used to end live updates of a screen without any visible sign.

## Consequences

- Live updates recover by themselves within seconds from every failure mode above; the worst
  case is a refetch, never a stale chat.
- A few more joins than before (replacements, foreground reconnects); each costs one round trip.
- The supervisor relies on supabase-kt internals that are observable through its public API
  (`subscriptions`, channel and socket `status`). When upgrading supabase-kt, re-check
  `RCloseEvent`, `RErrorEvent` and `rejoinChannels` against these assumptions.
