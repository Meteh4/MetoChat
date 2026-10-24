# Custom Emoji Reaction Picker — Four-Perspective Engineering & Design Review

**Date:** 2026-10-23  
**Scope:** Custom emoji reaction picker beneath `QUICK_REACTIONS` (`core:domain`, `core:data`, `feature:chat:impl`, ADR 0005 §9)  
**Server status:** Verified directly against both `supabase/migrations/20261011120000_message_actions.sql` and live Supabase schema (`public.message_reactions` / `public.set_message_reaction`) — no schema or RPC changes required.

---

## 0. Server Contract Verification

Live inspection of `pg_constraint` and `pg_get_functiondef` confirmed:

- `message_reactions_emoji_check`: `CHECK ((char_length(emoji) >= 1) AND (char_length(emoji) <= 16) AND (emoji !~ '[[:space:]]'::text))`
- `public.set_message_reaction(p_message_id uuid, p_emoji text DEFAULT NULL)`: validates membership, non-deleted target, and non-system target, then inserts/upserts into `public.message_reactions` (`PRIMARY KEY (message_id, user_id)`).

Any non-whitespace emoji sequence up to **16 Unicode code points** (covering single glyphs, Variation Selector-16 sequences like `❤️`, skin-tone modifiers, regional flags like `🇹🇷`, and multi-person ZWJ sequences like `👨🏽‍👩🏾‍👧🏽‍👦🏾` at 15 code points) is natively stored and synchronized through `messages_changed` and Room `reactions_json` without any backend migration.

---

## 1. Senior UI Designer Review

### Visual Hierarchy & Layout Geometry
- **Cohesive surface language (`R-COMP-1`, `R-COMP-42`):** Hosted inside `MetoGlassModalBottomSheet` rather than launching a second dialog over an open bottom sheet (eliminating double-scrim clutter).
- **Design system primitives reused end-to-end:**
  - `MetoTextField` (`R-PERF-10`) for search input with neon focus glow, leading `MetoIcons.Search`, and trailing `MetoIcons.Cancel` clear button.
  - `MetoFilterChip` (`R-COMP-54`) for horizontal category selection (`Recent` carries `MetoIcons.History`, matching `StickerShelf`).
  - `MetoSectionCaption` (`R-COMP-48`) for category headers and live match-count badge (`Search results`).
  - `MetoEmptyState` (`R-COMP-49`) with `MetoIcons.Mood` and a `FilledTonalButton` recovery action when a query matches nothing.
- **360dp narrow viewport precision (`R-COMP-27`, `R-COMP-30`):**
  - `QuickReactionBar` applies `MetoSpacing.md` (`12dp`) outer horizontal inset, leaving `336dp` on a `360dp` screen across 7 equal-weight cells (`6` quick emojis + `1` expand toggle) = **`48.0dp × 48.0dp` per touch target**, each centering a `40dp` circular pill (`MetoSpacing.avatarEditButtonSize`).
  - On tablets and desktop windows, both `QuickReactionBar` and `ReactionEmojiPicker` cap cleanly at `MetoSpacing.formMaxWidth` (`480dp`).
- **200% font-scale resilience (`R-COMP-31`):**
  - Emoji glyph sizing (`clampedEmojiFontSize`) scales up smoothly up to `1.25×` and clamps beyond that so 200% accessibility text scale never clips glyphs outside their `40dp` circular pill.
- **Expressive Material 3 motion (`R-MOT-1`, `R-MOT-4`):**
  - Staggered entrance (`30ms` per slot), press scale (`0.85f`), selected scale (`1.12f`), and the `0° -> 45°` morph of `+` into `×` execute exclusively inside `graphicsLayer` using `MaterialTheme.motionScheme.fastSpatialSpec()`, generating zero extra layout passes.
- **Preview coverage (`R-COMP-33..35`):**
  - `MessageActionsSheetPreviews.kt` covers 7 standalone Compose previews across Light and Dark themes (collapsed default, custom emoji selected + offline Edit subtitle, expanded picker Light/Dark, active search query, empty search state, and live interactive state).

---

## 2. Senior UX Designer Review

### User Flows, Cognitive Load & Edge Cases
- **Zero friction on the 90% one-tap path:** Long-pressing a message still presents the 6 one-tap reactions immediately at thumb height without opening a keyboard or pushing Reply/Copy/Forward off-screen.
- **Active custom reaction stays visible & 1-tap removable:** When the user already reacted with a custom emoji (e.g., `🔥`), `MessageActionPolicy.quickReactionsFor("🔥")` places `🔥` into slot 6 of the quick strip (`👍 ❤️ 😂 😮 😢 🔥`), highlighted as selected so removing it takes **1 tap instead of hunting inside the full picker**.
- **Personalization via persistent `Recent` section:** Repeat custom reactions (`🔥`, `🎉`, `🚀`) appear right on opening `+` (`ReactionEmojiCatalog.initialCategory`), reducing repeat custom reactions to **2 taps**.
- **No uninvited keyboard auto-focus (`R-FB-7`):** Expanding `+` keeps the grid unobstructed for thumb browsing; the software keyboard appears only when the user taps `Search emoji`, automatically collapses the category chip row to maximize visible emoji rows above the keyboard, and hides cleanly on emoji pick, collapse, or system Back.
- **Global search from any active category:** Typing into the search bar queries every category simultaneously rather than trapping search inside whichever tab was previously selected.
- **100% OS emoji keyboard coverage:** Entering any single valid emoji directly from Android Gboard / iOS Emoji Keyboard / macOS Character Viewer into the search box surfaces that exact emoji as the top selectable cell even if it is newer than the curated list.
- **Predictable Back & live state transitions (`R-NAV-16`, `R-FB-1..6`):**
  - System Back collapses the expanded emoji picker back to the message action rows first; a second Back dismisses the sheet.
  - Tactile haptics (`haptics.toggled`) fire once on emoji selection and picker expansion, and intentionally stay silent when switching category filter chips (`R-FB-2`).
  - If the target message becomes a tombstone in real time while the sheet is open, `MessageActionsUi.reactions` clears and the expanded picker hides automatically.

---

## 3. Senior Compose Multiplatform Developer Review

### Architecture, Recomposition & Multiplatform Discipline
- **Strict keystroke isolation (`R-PERF-10`):** Search text lives inside a remembered `TextFieldState` inside `ReactionEmojiPicker`, never round-tripping through `ChatViewModel` or rebuilding `ChatUiState`.
- **Derived state & virtualized grid keys (`R-PERF-7`):**
  - `derivedStateOf` memoizes `ReactionEmojiCatalog.resolve(...)` against `searchField.text`, `selectedCategory`, and `recentReactions`.
  - Both `LazyRow` (`key = { it.name }`, `contentType = { "category" }`) and `LazyVerticalGrid` (`key = { it }`, `contentType = { "emoji" }`) supply stable keys and content types, verified collision-free by `ReactionEmojiCatalogTest`.
- **Finite height layout safety:** `ReactionEmojiPicker` declares a bounded height (`360.dp`) with `Modifier.weight(1f)` on `LazyVerticalGrid` inside an `imePadding()` sheet column — guaranteeing zero `Constraints.Infinity` crashes in `AnimatedVisibility` / `@Preview` while shrinking gracefully above the software keyboard on compact viewports.
- **Kotlin/Native iOS initialization safety (`PROJECT_RULES.md` §5.2):** `recentReactions: StateFlow<ImmutableList<String>>` is initialized above `screen` and `state` (well before `init`) and collected inside `screen = combine(...)`, preventing both cold `WhileSubscribed` stalls and Kotlin/Native field-order traps.
- **Pure `commonMain` multiplatform compatibility:** Zero Android-only `Emoji2` or JVM-only APIs are referenced; all rendering, clipboard handling, back interception, and catalog logic work identically across Android, iOS, and Desktop.

---

## 4. Senior Kotlin Developer Review

### Domain Modeling, Unicode Precision & Data Hygiene
- **Exact Unicode scalar parity with PostgreSQL (`MessageActionPolicy.codePointCount`):**
  - PostgreSQL `char_length(text)` counts **Unicode scalar code points**, whereas Kotlin `String.length` counts **UTF-16 code units** (where supplementary plane emojis and skin tones count as 2 units each — e.g., `👨🏽‍👩🏾‍👧🏽‍👦🏾` has `length == 23` UTF-16 units yet `15` Unicode code points, valid on Postgres!).
  - A pure multiplatform surrogate-pair code-point counter ensures identical validation across Android, iOS Kotlin/Native, Desktop JVM, and PostgreSQL without JVM-only `String.codePointCount`.
- **RGI sequence consistency:** Every emoji in `ReactionEmojiData.kt` uses canonical RGI variation selectors (`❤️` `U+2764 U+FE0F`, matching `MessageActionPolicy.QUICK_REACTIONS` byte-for-byte), preventing split duplicate reactions (`❤` vs `❤️`) on group messages.
- **Single-source-of-truth local persistence (`R-OFF-1`, `R-OFF-6`, `R-OFF-9`):**
  - `OfflineFirstMessageRepository` stores MRU recent emojis in `MetadataDao` under `recent_reactions:<userId>` serialized with newline delimiters (guaranteed safe because valid emojis contain zero whitespace), guarded by a `Mutex` and observed reactively via `combine(owner.userId, recentReactionsVersion)`.
  - Re-verifying `owner.userId.value` after the network RPC prevents late in-flight writes after sign-out, ensuring zero cross-account residue (`R-OFF-6`).
- **Automated unit tests across all layers:**
  - `MessageActionPolicyTest`: UTF-16 vs scalar code-point counting, whitespace/length limits, custom quick-strip slot replacement, MRU deduplication/cap, `SetMessageReactionUseCase` pre-network validation.
  - `OfflineFirstMessageRepositoryTest`: MRU ordering, removal preservation, offline failure isolation, repository restart persistence, sign-out & account-switch isolation.
  - `ReactionEmojiCatalogTest`: catalog size, key uniqueness, 100% server check-constraint compliance, `QUICK_REACTIONS` verbatim sequence parity, global multi-word & synonym search ranking, OS emoji keyboard pass-through vs ASCII word filtering.
  - `ChatViewModelTest`: custom emoji toggling, recent history propagation into `MessageActionsUi`, custom emoji quick-strip surfacing, and real-time reconciliation.
