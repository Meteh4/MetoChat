<!--suppress SpellCheckingInspection -->
# ADR 0067: A saved state is restored as far as it goes, never at the cost of a crash

- **Status:** Accepted; device validation pending
- **Date:** 2026-11-06
- **Scope:** Every `rememberSaveable` state that reads back through a custom `Saver` — the Home tab
  stack, the poll sheet's draft and the map's camera. No UI, data or navigation change; only what a
  restore does with a value it did not expect.

## Context

A `Saver` is a two-way door with a version number nobody writes down. `save` produces a value the
platform holds — on Android a `Bundle` entry, alive across process death, a configuration change and
an app update that reuses the task — and `restore` reads it back **with a different build's code**:
the one now running. Compose does not tag that value, does not check it against the new code, and
does not soften the failure: a `restore` that throws takes down whatever was restoring, which for
these three is the screen the value belongs to — the Home tabs, the chat's poll sheet, the map.

Three savers read their list by position and by type, and all three trusted the writer:

- `HomeTabsState.Saver` restored `HomeTab.valueOf(name)` for every saved name. Renaming or removing
  one tab makes every stack that mentions it throw `IllegalArgumentException` on restore — the app
  opens into the Home screen and can never come back to it.
- `PollDraft.Saver` read `saved[0] as String`, `saved[1] as Boolean` and the answers from index 2.
  A list from a build that saved fewer entries — or one the platform handed back trimmed — indexes
  out of bounds or fails the cast.
- `OsmMapState.Saver` read `values[0…2] as Double` by position, the same way.

None of this is a hypothetical: the media viewer had just been fixed for the same family of bug
(ADR 0066 §10 — a saver whose *output* the platform refused). The output is validated by the
platform; the **input** is not validated by anyone.

## Decisions

### 1. A restore reads what it can and invents nothing

Each restore now treats its value as untrusted:

- `HomeTabsState` keeps the tabs whose names this build still has, drops the rest, and falls back to
  `HomeTab.Start` if nothing survives.
- `PollDraft` reads the question and the choice mode with `getOrNull(…) as? …` and their types'
  defaults, keeps the answers of the right type, and falls back to `MessageLimits.MIN_POLL_OPTIONS`
  empty answers — the same draft a fresh sheet opens with.
- `OsmMapState` returns `null` for anything that is not the three numbers it wrote, which hands the
  camera back to the screen's own initial centre and zoom.

`null` from a restore is not an error: it is `rememberSaveable`'s signal to run the `init` block, and
every screen already has one that produces a usable state.

### 2. A restore never throws

This is the rule (R-STATE-* below): whatever a `restore` is handed — a shorter list, a renamed enum
entry, a type the platform rewrote, an empty list — the result is a state the screen can draw. The
saved value is the one place in a screen where "unexpected input" is normal, because it comes from a
different build of the same app.

### 3. The cost of being wrong is bounded, and the fix is not a guess

Dropping an unknown tab, restoring a shorter draft or forgetting a camera position is a small,
visible degradation; throwing is a broken screen. Where the two compete, degrade.

## Alternatives considered

- **A version number in the saved list.** Compose has no place for one: the value is a bare `List`,
  and a leading magic number would have to be stripped and understood by restores that predate it —
  the same problem one layer further in, with a new failure mode (an old `restore` reading the
  version as a tab name). Not worth it for state whose acceptable fallback is already cheap.
- **`@Serializable` / `SavedState` models instead of positional lists.** A typed model makes the
  reads prettier but not safe: an unknown enum name still throws unless the decode is told to be
  tolerant, and it would change three working savers' formats for no user-visible gain.
- **Catching `Exception` around `restore`.** The registry calls `restore` from a place with no
  sensible recovery (the tab stack would still have to be produced), and a catch would hide the
  next real bug behind a default. Tolerant reads say precisely what each field falls back to.

## Tests

`feature/home/impl/src/commonTest/.../HomeTabsStateSaverTest`,
`feature/chat/impl/src/commonTest/.../PollDraftSaverTest`,
`core/ui/src/commonTest/.../OsmMapStateSaverTest`:

- `unknown tabs are dropped, and the rest of the stack is kept` — `["Chats", "Suggestions",
  "Profile"]` restores as `[Chats, Profile]`.
- `a stack with nothing recognisable lands on the start tab` / `an empty saved stack still lands on
  the start tab`.
- `a draft that is saved and restored keeps its question, answers and mode` — a round trip through
  `Saver.save` and `Saver.restore`.
- `a shortened list restores defaults instead of throwing` — an empty list gives the empty draft
  with `MIN_POLL_OPTIONS` answers.
- `answers of the wrong type are dropped, and the rest still lands` — `["Question", true, "Monday",
  7]`.
- `a saved place comes back where it was left`; `a short or mistyped list restores nothing`.

## Device checklist

1. Open a conversation, open the poll sheet, type a question and two answers, put the app in the
   background and let it be killed, reopen: the draft is there.
2. Switch to Profile, background the app, kill it, reopen: the Profile tab is selected and Back
   returns to Chats.
3. Pan and zoom the map, background, kill, reopen: the map is where it was left; with the state
   cleared it opens at the default place instead of crashing.
