<!--suppress SpellCheckingInspection -->
# MetoChat — Project Rules & Engineering Standards

> This document defines the **binding** engineering rules of MetoChat.
> Everyone contributing to the project (humans and AI assistants alike) must follow these rules.
> Any deviation must be justified in an **ADR** (Architecture Decision Record) under `docs/adr/` and approved in the PR.

**Keywords:** The words **MUST**, **MUST NOT**, and **SHOULD** in this document are to be interpreted as described in RFC 2119.

---

## Table of Contents

- [0. Language Policy: English Only](#0-language-policy-english-only)
- [1. Product Definition & Target Platforms](#1-product-definition--target-platforms)
- [2. Technology Stack](#2-technology-stack)
- [3. Multi-Module Architecture](#3-multi-module-architecture)
- [4. File & Package Structure](#4-file--package-structure)
- [5. Layered Architecture & UDF/MVI](#5-layered-architecture--udfmvi)
- [6. Data Class Rules: Serializable + SOLID](#6-data-class-rules-serializable--solid)
- [7. Navigation 3 Rules](#7-navigation-3-rules)
- [8. Supabase Rules](#8-supabase-rules)
- [9. Koin (Dependency Injection) Rules](#9-koin-dependency-injection-rules)
- [10. Coil (Image Loading) Rules](#10-coil-image-loading-rules)
- [11. Compose Multiplatform & Material 3 Rules](#11-compose-multiplatform--material-3-rules)
- [12. Performance & Recomposition Rules](#12-performance--recomposition-rules)
- [13. Coroutines, Flow & Error Handling](#13-coroutines-flow--error-handling)
- [14. Testing Strategy](#14-testing-strategy)
- [15. Code Quality & Static Analysis](#15-code-quality--static-analysis)
- [16. Professional Development Process](#16-professional-development-process)
- [17. Security](#17-security)
- [18. PR Checklist (Definition of Done)](#18-pr-checklist-definition-of-done)

---

## 0. Language Policy: English Only

> **Everything written for this application MUST be in English.** There are no exceptions.

| Rule | Scope |
| --- | --- |
| **R-LANG-1** | **Source code:** all identifiers (packages, modules, classes, functions, variables, parameters, constants, enum entries, resource keys) MUST be English. |
| **R-LANG-2** | **Comments & KDoc:** all code comments, KDoc, and `TODO`/`FIXME` notes MUST be English. |
| **R-LANG-3** | **User-facing text:** all UI strings (labels, buttons, errors, notifications, empty states, accessibility `contentDescription`s) MUST be English and live in `composeResources/values/strings.xml`. English is the only supported UI language; adding another locale requires an approved ADR. **Native-only surfaces** (Jetpack Glance widgets, `WidgetConfigActivity`, notification channels, WidgetKit extension) cannot read Compose Resources from their process: they use `androidApp/src/main/res/values/strings.xml` or English Swift literals in `iosApp/WidgetExtension` instead. No user-facing literal is allowed anywhere else. |
| **R-LANG-4** | **Logs & errors:** log messages, exception messages, and error codes MUST be English. |
| **R-LANG-5** | **Git:** branch names, commit messages, PR titles, PR descriptions, and code review comments MUST be English. |
| **R-LANG-6** | **Issues & docs:** GitHub issues, ADRs, READMEs, CHANGELOG entries, and all Markdown files MUST be English. |
| **R-LANG-7** | **Backend:** Supabase table/column/function/bucket names, SQL migrations, RLS policy names, SQL comments, and Edge Function code MUST be English. |
| **R-LANG-8** | **Tests:** test names, test data, and assertion messages MUST be English. |
| **R-LANG-9** | **CI/build:** Gradle task names, workflow names, and script output MUST be English. |

Non-English text found in any of the above is treated as a defect and MUST be fixed before merge.

---

## 1. Product Definition & Target Platforms

MetoChat is a real-time chat application built with **Kotlin Multiplatform + Compose Multiplatform**, with **all** backend capabilities provided by **Supabase**.

| Platform | Entry point | Note |
| --- | --- | --- |
| Android | `:androidApp` | `MainActivity` only calls `App()` |
| iOS | `iosApp/` (Xcode) | Compose UI is embedded via `MainViewController()` |
| Desktop (JVM) | `:desktopApp` | `main.kt` only calls `App()` |

**Core features (MVP):**
- Authentication with email/password and OAuth (Google, Apple)
- Profile creation/editing (including avatar upload)
- One-to-one and group conversations
- Real-time messaging, "typing…" indicator, online presence
- Read receipts
- Image/file attachments
- Push notifications (via Supabase Edge Functions)

---

## 2. Technology Stack

> **`gradle/libs.versions.toml` is the single source of truth.** Hard-coding version numbers in any `build.gradle.kts` is **forbidden** (MUST NOT).
> All libraries are kept on their **latest stable** version; for Material 3, the **latest version** published for Compose Multiplatform is used.

| Area | Library | Maven coordinate (group) |
| --- | --- | --- |
| Language | Kotlin (K2) | `org.jetbrains.kotlin` |
| UI | Compose Multiplatform | `org.jetbrains.compose.*` |
| Design system | Material 3 (CMP, latest version) | `org.jetbrains.compose.material3:material3` |
| Adaptive UI | Material 3 Adaptive + Navigation3 Adaptive | `org.jetbrains.compose.material3.adaptive:*` |
| Navigation | **AndroidX Navigation 3 (CMP)** | `org.jetbrains.androidx.navigation3:navigation3-ui` |
| ViewModel | Lifecycle ViewModel (CMP) | `org.jetbrains.androidx.lifecycle:*` |
| ViewModel ↔ Nav3 | lifecycle-viewmodel-navigation3 | `org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-navigation3` |
| Backend | **supabase-kt** (BOM) | `io.github.jan-tennert.supabase:*` |
| Native social sign-in | **Credential Manager** + Sign in with Google (Android), **GoogleSignIn-iOS** (SPM) + **AuthenticationServices** (iOS) | `androidx.credentials:*`, `com.google.android.libraries.identity.googleid:googleid` |
| HTTP engine | Ktor Client (per-platform engine) | `io.ktor:*` |
| DI | **Koin** (BOM) | `io.insert-koin:*` |
| Images | **Coil 3** | `io.coil-kt.coil3:*` |
| Files & pickers | **FileKit** (pickers, camera, file I/O, image compression, open with default app, save to gallery, share sheet) | `io.github.vinceglb:filekit-*` |
| QR user invites | Pure common QR encoder; Google Play services Code Scanner on Android (no app camera permission), AVFoundation bridge on iOS, pasted-link fallback on every target ([ADR 0047](docs/adr/0047-qr-user-invites.md)) | `com.google.android.gms:play-services-code-scanner` (Android only) |
| Video & audio playback | **ComposeMediaPlayer** — with the app-side workarounds of [ADR 0031](docs/adr/0031-video-zoom-and-ios-media-playback.md) (`VideoCanvas` on iOS, `AudioProgressClock` for the shown position) | `io.github.kdroidfilter:composemediaplayer*` |
| Video transcoding (Android: Media3 Transformer; iOS: AVFoundation; Desktop: none, videos sent as picked within the file limit — [ADR 0044](docs/adr/0044-desktop-videos-as-picked.md)) | **Media3 Transformer** at the Media3 version ComposeMediaPlayer's Android player pulls in ([ADR 0028](docs/adr/0028-video-tools.md)) | `androidx.media3:media3-transformer`, `media3-effect`, `media3-common` |
| Zoomable photos and videos | **Telephoto** `zoomable` (KMP) — the media viewer's `ZoomablePhoto` and `VideoPage` (through `rememberMediaZoom`), which the media editor's previews reuse ([ADR 0008](docs/adr/0008-media-viewer.md), [ADR 0024](docs/adr/0024-media-editor.md), [ADR 0031](docs/adr/0031-video-zoom-and-ios-media-playback.md)) | `me.saket.telephoto:zoomable` |
| Maps & geocoding | **OpenStreetMap** tiles + Nominatim (free, no SDK — see §8.7) | — |
| Local database (offline first) | **Room 3** (KMP) on the bundled SQLite driver — `core:database` only (§8.8) | `androidx.room3:*`, `androidx.sqlite:sqlite-bundled` |
| Home-screen widgets (ADR 0049) | **Jetpack Glance AppWidget** — Android only, `:androidApp`/`core:data/androidMain`; **WidgetKit + AppIntents** — SwiftUI app extension in `iosApp/WidgetExtension`. Both render a JSON `WidgetSnapshot` published by `core:data` into shared app-private storage; never in `commonMain` UI. Each widget instance has native configuration (scope, previews, unread filter, theme). | `androidx.glance:glance-appwidget` |
| Glass / blur effects | Haze (`haze`, `haze-glass`, `haze-glass-material3`, `haze-blur`, `haze-blur-materials`) — `core:designsystem` only ([ADR 0010](docs/adr/0010-liquid-glass.md)) | `dev.chrisbanes.haze:*` |
| Serialization | kotlinx.serialization | `org.jetbrains.kotlinx:kotlinx-serialization-json` |
| Concurrency | kotlinx.coroutines | `org.jetbrains.kotlinx:kotlinx-coroutines-*` |
| Date/time | `kotlin.time` + kotlinx-datetime | `org.jetbrains.kotlinx:kotlinx-datetime` |
| Immutable collections | kotlinx.collections.immutable | `org.jetbrains.kotlinx:kotlinx-collections-immutable` |
| Secrets | BuildKonfig | `com.codingfeline.buildkonfig` |
| Logging | Kermit | `co.touchlab:kermit` |
| Testing | kotlin-test, coroutines-test, Turbine, Koin Test, Compose UI Test | — |
| Static analysis | Detekt + Compose Rules, ktlint (via Spotless) | — |
| Coverage | Kover | `org.jetbrains.kotlinx.kover` |

**Library selection rule:** every library added to `commonMain` MUST be **Kotlin Multiplatform compatible**. Android-only libraries (`androidx.navigation:navigation-compose`, Hilt, Glide, Retrofit, Android-only Room, etc.) are **forbidden**.

**Navigation 2 (`navigation-compose`) MUST NOT be used in any module.**

---

## 3. Multi-Module Architecture

### 3.1 Module map

```
MetoChat/
├── build-logic/                    # Convention plugins (included build)
│   └── convention/
├── androidApp/                     # Android entry point (thin shell)
├── desktopApp/                     # Desktop entry point (thin shell)
├── iosApp/                         # iOS Xcode project (thin shell)
├── shared/                         # App shell: App(), NavDisplay, Koin startup, theme
│
├── core/
│   ├── common/                     # Result types, DispatcherProvider, serializers, extensions
│   ├── model/                      # Domain models (pure Kotlin, @Serializable)
│   ├── domain/                     # Repository interfaces + use cases
│   ├── data/                       # Repository implementations, mappers
│   ├── network/                    # SupabaseClient, DTOs, remote data sources
│   ├── database/                   # Room 3 database: entities, DAOs, transactions (offline cache + outbox)
│   ├── designsystem/               # MetoChatTheme, colors, typography, base components
│   ├── ui/                         # Shared feature-level composables (MetoAvatar, UserListItem, ObserveAsEvents…)
│   ├── navigation/                 # Navigator, NavigationState, EntryProviderInstaller contract
│   └── testing/                    # Fake repositories, test rules, test data
│
└── feature/
    ├── auth/
    │   ├── api/                    # NavKeys (route definitions) only
    │   └── impl/                   # Screens, ViewModels, Koin module, entry registration
    ├── home/                       # Tab container: Chats / Groups / Profile + glass bottom bar
    │   ├── api/
    │   └── impl/
    ├── conversations/              # Chats tab: conversation list
    │   ├── api/
    │   └── impl/
    ├── groups/                     # Groups tab
    │   ├── api/
    │   └── impl/
    ├── chat/                       # Messaging screen
    │   ├── api/
    │   └── impl/
    ├── contacts/                   # Bottom sheets: add friend (search, requests) / create chat
    │   ├── api/
    │   └── impl/
    ├── profile/
    │   ├── api/
    │   └── impl/
    └── settings/
        ├── api/
        └── impl/
```

> The existing template's `:shared` module remains the **app shell**; it contains no business logic.
> The iOS framework (`Shared`) is produced from this module and wires all features together.

### 3.2 Dependency rules (MUST)

```
androidApp / desktopApp / iosApp
            │
            ▼
         :shared ─────────────► feature:*:impl ──► feature:*:api ──► core:navigation
            │                         │
            │                         ├──► core:domain ──► core:model ──► core:common
            │                         ├──► core:ui ──► core:designsystem
            │                         └──► core:navigation
            │
            └──► core:data ──► core:network ──► core:model
                     ├──────► core:database
                     └──────► core:domain
```

| Rule | Description |
| --- | --- |
| **R-MOD-1** | `feature:*:impl` modules **MUST NOT depend on each other**. To navigate to another feature, depend only on that feature's `:api` module. |
| **R-MOD-2** | `feature:*:api` modules may depend only on `core:navigation` and `kotlinx-serialization`. They MUST NOT contain UI, ViewModels, or DI. |
| **R-MOD-3** | `feature:*` modules MUST NOT depend directly on `core:data` or `core:network`; they only see `core:domain` interfaces (DIP). |
| **R-MOD-4** | `core:model` and `core:domain` MUST NOT contain any UI, Compose, Supabase, or Ktor dependency. |
| **R-MOD-5** | The Supabase SDK is visible **only** inside `core:network` (and `:shared` for initialization). Room is visible **only** inside `core:database` and `core:data`. |
| **R-MOD-6** | `api(...)` is used only for types that actually appear in a module's public API; the default is `implementation(...)`. |
| **R-MOD-7** | Circular dependencies are **forbidden**. |

### 3.3 Convention plugins

All modules are configured through plugins in `build-logic/convention`; module `build.gradle.kts` files stay short.

| Plugin ID | Purpose |
| --- | --- |
| `metochat.kmp.library` | KMP targets (android, iosArm64, iosSimulatorArm64, jvm), JVM toolchain, shared compiler options |
| `metochat.kmp.compose` | `kmp.library` + Compose Multiplatform + Compose Compiler + stability configuration |
| `metochat.kmp.feature.api` | `kmp.library` + serialization + `core:navigation` |
| `metochat.kmp.feature.impl` | `kmp.compose` + Koin + Lifecycle + Nav3 + `core:ui`, `core:designsystem`, `core:domain`, `core:navigation` |
| `metochat.android.application` | `:androidApp` |
| `metochat.detekt` / `metochat.spotless` / `metochat.kover` | Quality tooling (applied to all modules) |

Example feature module:

```
// feature/chat/impl/build.gradle.kts
plugins {
    id("metochat.kmp.feature.impl")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(projects.feature.chat.api)
            implementation(projects.feature.profile.api)
        }
    }
}
```

> `enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")` MUST be enabled in `settings.gradle.kts`; use `projects.*` instead of string-based `project(":...")` access.

---

## 4. File & Package Structure

### 4.1 Root package

Root package: `com.metoly.metochat`. Each module has its own sub-package:

| Module | Package |
| --- | --- |
| `core:model` | `com.metoly.metochat.core.model` |
| `core:network` | `com.metoly.metochat.core.network` |
| `feature:chat:api` | `com.metoly.metochat.feature.chat.api` |
| `feature:chat:impl` | `com.metoly.metochat.feature.chat.impl` |

### 4.2 Feature `impl` module layout

```
feature/chat/impl/src/
├── commonMain/
│   ├── kotlin/com/metoly/metochat/feature/chat/impl/
│   │   ├── di/
│   │   │   └── ChatModule.kt               # Koin module
│   │   ├── navigation/
│   │   │   └── ChatEntryInstaller.kt       # NavDisplay entry registrations
│   │   ├── model/
│   │   │   └── MessageUi.kt                # UI models (@Immutable @Serializable)
│   │   ├── mapper/
│   │   │   └── MessageUiMapper.kt          # Domain → UI mapping
│   │   ├── ChatScreen.kt                   # Route composable (stateful, bound to the VM)
│   │   ├── ChatContent.kt                  # Stateless content (previewable)
│   │   ├── ChatViewModel.kt
│   │   ├── ChatUiState.kt
│   │   ├── ChatAction.kt                   # User intents
│   │   ├── ChatEffect.kt                   # One-off events
│   │   └── component/                      # Sub-components used only by this screen
│   │       ├── MessageList.kt
│   │       ├── MessageInput.kt
│   │       └── TypingIndicator.kt
│   └── composeResources/
│       └── values/strings.xml              # English strings (only supported locale)
├── commonTest/kotlin/.../ChatViewModelTest.kt
├── androidMain/   (only if needed)
├── iosMain/       (only if needed)
└── jvmMain/       (only if needed)
```

### 4.3 Naming conventions

| Kind | Rule | Example |
| --- | --- | --- |
| Network DTO | `…Dto` | `MessageDto` |
| Domain model | No suffix | `Message` |
| UI model | `…Ui` | `MessageUi` |
| Screen state | `…UiState` | `ChatUiState` |
| User intent | `…Action` (sealed interface) | `ChatAction.SendMessage` |
| One-off event | `…Effect` (sealed interface) | `ChatEffect.ShowError` |
| Repository interface | `…Repository` | `MessageRepository` |
| Repository impl | `OfflineFirst…Repository` (database + Supabase, §8.8) / `Supabase…Repository` (remote only) / `Default…Repository` | `OfflineFirstMessageRepository` |
| Remote data source | `…RemoteDataSource` | `MessageRemoteDataSource` |
| Use case | Verb + `UseCase`, single `operator fun invoke` | `SendMessageUseCase` |
| Route (NavKey) | `…Route` or a feature sealed interface | `ChatRoute(conversationId)` |
| Koin module | `…Module` (val) | `chatModule` |
| Stateful composable | `…Screen` | `ChatScreen` |
| Stateless composable | `…Content` | `ChatContent` |

**File rules:**
- One file = one primary public type. The file name matches the type name.
- SHOULD-level upper limit per file: 300 lines; per composable function: 60 lines.
- `expect/actual` files are named `Xxx.kt` + `Xxx.android.kt` / `Xxx.ios.kt` / `Xxx.jvm.kt`.
- Platform-specific code goes into the narrowest possible source set; `commonMain` is always the first target.

---

## 5. Layered Architecture & UDF/MVI

### 5.1 Layers

| Layer | Module | Responsibility | May depend on |
| --- | --- | --- | --- |
| **Presentation** | `feature:*:impl` | Composables, ViewModel, UiState | Domain |
| **Domain** | `core:domain`, `core:model` | Business rules, repository interfaces, use cases | Nothing (pure Kotlin) |
| **Data** | `core:data` | Repository implementations, DTO ↔ domain mapping, caching | Domain, Network |
| **Remote** | `core:network` | Supabase client, DTOs, Realtime channels | — |

### 5.2 Unidirectional data flow (MUST)

```
 UI ──(Action)──► ViewModel ──(UseCase)──► Repository ──► Supabase
 ▲                    │
 └──(StateFlow<UiState>)─┘   +   Flow<Effect> (one-off)
```

- A ViewModel exposes **exactly one** `StateFlow<XxxUiState>`. Multiple independent public state streams are **forbidden**.
- UI → ViewModel communication goes through **a single** `fun onAction(action: XxxAction)` function.
- One-off events (snackbar, navigation request) are exposed via `Channel<XxxEffect>(Channel.BUFFERED).receiveAsFlow()`.
- **A ViewModel's `init` block is the last thing in the class** when it touches another field. Properties and `init` blocks are initialized where they are written, and `viewModelScope.launch` runs on the main dispatcher, which on iOS starts the body at once — a watcher written above the field it reads dereferences `null` and takes the app down on launch **without a Kotlin exception** (a segfault in the field's getter). Watch that ordering in review: the fields a side effect reads must be declared above it.
- State is produced with `stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)`.
- Composables obtain the ViewModel **only at the `…Screen` level**; passing a ViewModel to child composables is **forbidden**.

```
class ChatViewModel(
    private val conversationId: String,
    private val observeMessages: ObserveMessagesUseCase,
    private val sendMessage: SendMessageUseCase,
) : ViewModel() {

    private val _effects = Channel<ChatEffect>(Channel.BUFFERED)
    val effects: Flow<ChatEffect> = _effects.receiveAsFlow()

    val uiState: StateFlow<ChatUiState> = observeMessages(conversationId)
        .map { messages -> ChatUiState(messages = messages.toUi().toImmutableList()) }
        .catch { emit(ChatUiState(error = ChatError.LoadFailed)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatUiState(isLoading = true))

    fun onAction(action: ChatAction) {
        when (action) {
            is ChatAction.SendMessage -> send(action.text)
            ChatAction.Retry -> Unit
        }
    }

    private fun send(text: String) = viewModelScope.launch {
        sendMessage(conversationId, text)
            .onFailure { _effects.send(ChatEffect.ShowError(ChatError.SendFailed)) }
    }
}
```

---

## 6. Data Class Rules: Serializable + SOLID

### 6.1 General rules (MUST, for every data class)

| Rule | Description |
| --- | --- |
| **R-DC-1** | **Every `data class` and `data object` MUST be `@Serializable`.** No exceptions (DTOs, domain models, UI models, UiState, NavKeys, Actions, Effects included). This is a **runtime** requirement for anything decoded/encoded through Supabase: `decodeList<T>()` / `decodeAs<T>()` / `upsert(value)` resolve `serializer(typeOf<T>())`, and Kotlin/Native has no reflection fallback — a missing annotation throws `platformSpecificSerializerNotRegistered` and crashes iOS. Every new network DTO ships with a `commonTest` that decodes a realistic PostgREST payload using `SupabaseJson`. |
| **R-DC-2** | All properties are `val`. `var` is **forbidden**. |
| **R-DC-3** | Collections: read-only `List`/`Map`/`Set` in the domain/DTO layers; `ImmutableList`/`ImmutableMap`/`ImmutableSet` in the **UI layer** (`…Ui`, `…UiState`). |
| **R-DC-4** | UI-layer data classes are annotated with `@Immutable`. |
| **R-DC-5** | DTO fields map to Supabase column names via `@SerialName("snake_case")`; Kotlin properties use `camelCase`. |
| **R-DC-6** | Nullable and optional fields get sensible default values; JSON is configured with `ignoreUnknownKeys = true`, `explicitNulls = false` and `coerceInputValues = true`. A column that can be `null` on the wire — anything an outer join (`left join lateral`) produces, counts included — is declared **nullable** in the DTO even when the domain model has a default: a non-null `Int = 0` only covers an *absent* key, and one `null` in one row would fail the decode of the whole response; `coerceInputValues` is the safety net, not the design. Every list RPC `coalesce`s such columns on the server as well. |
| **R-DC-7** | Data classes contain **no behavior (business logic)**; only trivial derived properties (`val isEmpty get() = …`) are allowed. Transformations live in mapper extension functions. |
| **R-DC-8** | Data classes MUST NOT hold references to services, repositories, `Context`, `Painter`, lambdas, `Flow`, etc. |
| **R-DC-9** | IDs use `String`/`Uuid`; SHOULD use `@JvmInline @Serializable value class ConversationId(val value: String)` for type safety. |
| **R-DC-10** | Date/time fields are of type `kotlin.time.Instant`; they MUST NOT be carried as `String`. |
| **R-DC-11** | Variants/states are modeled with `sealed interface` + `@Serializable` subtypes; bloated data classes with a "type" field are **forbidden**. |

Shared serializers for `ImmutableList` are provided in `core:common`:

```
// core/common/.../serialization/ImmutableListSerializer.kt
class ImmutableListSerializer<T>(elementSerializer: KSerializer<T>) : KSerializer<ImmutableList<T>> {
    private val delegate = ListSerializer(elementSerializer)
    override val descriptor: SerialDescriptor = delegate.descriptor
    override fun serialize(encoder: Encoder, value: ImmutableList<T>) = delegate.serialize(encoder, value)
    override fun deserialize(decoder: Decoder): ImmutableList<T> = delegate.deserialize(decoder).toImmutableList()
}
```

In UI model files: `@file:UseSerializers(ImmutableListSerializer::class)`.

### 6.2 Applying SOLID to data classes

Every new data class is reviewed in the PR against the following five questions:

| Principle | Application to data classes | Review question |
| --- | --- | --- |
| **S — Single Responsibility** | Each layer has **its own model**: `MessageDto` (network contract), `Message` (business concept), `MessageUi` (presentation). No model tries to serve the needs of multiple layers. | "Does this class have more than one reason to change?" (if a DB schema change forces a UI model change → violation) |
| **O — Open/Closed** | New behavior is added through **extension functions** and by adding **new subtypes** to a `sealed` hierarchy, not by modifying the class. | "Does adding a new message type require modifying existing classes?" |
| **L — Liskov Substitution** | Subtypes of `sealed interface MessageContent` (`Text`, `Image`, `File`) can safely be used wherever the supertype is expected; subtypes don't narrow the supertype's contract or throw. | "Does substituting a subtype for its supertype cause unexpected behavior?" |
| **I — Interface Segregation** | Shared traits are expressed via small interfaces (`HasId`, `Timestamped`); no giant "BaseModel" is forced on every model. | "Is this class forced to carry a field/interface it doesn't use?" |
| **D — Dependency Inversion** | Data classes don't depend on concrete infrastructure (Supabase, Ktor, non-runtime Compose types). Domain models are **pure Kotlin** in `core:model`; infrastructure depends on them, never the other way around. | "Does using this model require importing Supabase/Ktor?" |

### 6.3 Example: the message model across three layers

```
// core/network — DTO (Supabase contract only)
@Serializable
data class MessageDto(
    @SerialName("id") val id: String,
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("content") val content: String? = null,
    @SerialName("attachment_path") val attachmentPath: String? = null,
    @SerialName("created_at") val createdAt: Instant,
)

// core/model — Domain (pure Kotlin, business concept)
@Serializable
data class Message(
    val id: MessageId,
    val conversationId: ConversationId,
    val senderId: UserId,
    val content: MessageContent,
    val sentAt: Instant,
)

@Serializable
sealed interface MessageContent {
    @Serializable data class Text(val body: String) : MessageContent
    @Serializable data class Image(val storagePath: String, val caption: String? = null) : MessageContent
    @Serializable data object Deleted : MessageContent
}

// feature/chat/impl — UI model (presentation needs only)
@Immutable
@Serializable
data class MessageUi(
    val id: String,
    val text: String,
    val imageUrl: String?,
    val timeLabel: String,
    val isMine: Boolean,
)

// core/data — Mapper (OCP: behavior lives outside the class)
internal fun MessageDto.toDomain(): Message = Message(id = MessageId(id), /* … */)
```

---

## 7. Navigation 3 Rules

Navigation is done **exclusively** with `androidx.navigation3` (for Compose Multiplatform: `org.jetbrains.androidx.navigation3:navigation3-ui`).

### 7.1 Core principles

| Rule | Description |
| --- | --- |
| **R-NAV-1** | **The back stack is state owned by the app.** The single source of truth is `NavigationState` in `core:navigation`. |
| **R-NAV-2** | Every route is a `NavKey` and is **`@Serializable`**. Routes without arguments are `data object`s; routes with arguments are `data class`es. |
| **R-NAV-3** | Routes carry **only IDs/primitive arguments** (`conversationId: String`). Domain objects, lists, or large payloads MUST NOT be put into routes. Screens load data from repositories by ID. |
| **R-NAV-4** | Routes are defined in the corresponding feature's `:api` module. |
| **R-NAV-5** | Screen composables **never see** the `Navigator` or the back stack. Navigation is signaled outward via lambdas (`onConversationClick: (String) -> Unit`). Lambdas are wired to the `Navigator` at entry registration. |
| **R-NAV-6** | ViewModels MUST NOT hold or mutate the back stack. If needed, they emit an `Effect` which the UI translates into a lambda call. |
| **R-NAV-7** | `NavDisplay` is set up with these entry decorators: `rememberSaveableStateHolderNavEntryDecorator()` **and** `rememberViewModelStoreNavEntryDecorator()`. This scopes each ViewModel to its `NavEntry` and clears it when the entry is popped. |
| **R-NAV-8** | On iOS and Desktop (no JVM-style reflection on non-JVM targets), a **polymorphic `SerializersModule`** is mandatory for saving the back stack. Each `feature:*:api` provides a `SerializersModule` registering its routes; `:shared` merges them. |
| **R-NAV-9** | Adaptive layouts (tablet/desktop) use the **Scene** API: conversation list + conversation detail via `ListDetailSceneStrategy` (`listPane()` / `detailPane()` metadata); dialogs via `DialogSceneStrategy`. |
| **R-NAV-10** | Top-level tabs (Chats / Groups / Profile) live in `feature:home`, which hosts a **nested `NavDisplay`** whose back stack holds every tab opened so far (`HomeTabsState`). Selecting a tab **moves** it to the top instead of popping anything, so each tab entry, with its saved UI state and its ViewModels (same two decorators as R-NAV-7), lives until Home leaves the root back stack: nothing reloads on a tab switch. Tab content comes from the root entry provider through `LocalNavEntryProvider`, so Home depends only on the tabs' `:api` routes. Tabs slide horizontally in tab order; system back on a secondary tab returns to the start tab. The floating bottom bar is drawn **above** the tabs, and its measured height is provided as `LocalMetoBottomBarInset`; every tab adds it to its bottom content padding (and consumes no bottom window inset itself). |
| **R-NAV-11** | When the session state changes (sign-in/sign-out), the back stack is **fully replaced**; the user cannot press Back to return to Login, nor return to protected screens after signing out. |
| **R-NAV-12** | Transition animations are defined at the `NavDisplay` level (`transitionSpec`, `popTransitionSpec`, `predictivePopTransitionSpec`) and may differ per graph. A graph presented as a persistent container (the auth graph: one glass sheet over an animated backdrop) hosts its `NavDisplay` *inside* that container, so only the content animates; size changes are animated with `NavDisplay(sizeTransform = …)` because `NavDisplay` overrides the `SizeTransform` of each `ContentTransform`. A step whose destination is presented by a shared element (a [HeroDestination] — the media viewer opened out of its bubble) is the one per-step exception the shell reads itself: `Navigator` records whether the step it just made hands an element over, and that step crossfades while every other step keeps the graph's slide (R-MOT-13). |
| **R-NAV-13** | Deep links (including notification taps) are handled by converting the URI into a list of `NavKey`s and building a **synthetic back stack**. |
| **R-NAV-14** | Nav2 concepts (`NavController`, `NavHost`, `navigate("string")`) are **forbidden**. |
| **R-NAV-15** | Modal bottom sheets are **destinations**: the entry is registered with `metadata = SceneMetadata.bottomSheet()` and the shell's `MetoBottomSheetSceneStrategy` presents it in a Material 3 `ModalBottomSheet` over the still-composed previous entries. Dismissing the sheet pops the entry; popping the entry (`navigator.goBack()`) animates the sheet out. Features never show a `ModalBottomSheet` for a destination themselves. |
| **R-NAV-16** | Transient menus and confirmations that act on the screen's own state (message actions, "delete?" dialogs) are **not** destinations: the ViewModel exposes them in `UiState` (e.g. `messageActions`, `messageDeletion`) and the **screen** renders them, so they survive configuration changes with the state and never touch the back stack. In-screen back handling (closing a composer panel or mode) uses `NavigationBackHandler` from `androidx.navigationevent:navigationevent-compose`; the deprecated `BackHandler` is forbidden. |

### 7.2 Route definitions (feature `api`)

```
// feature/chat/api/.../ChatRoute.kt
@Serializable
data class ChatRoute(val conversationId: String) : NavKey

// feature/conversations/api/.../ConversationsRoute.kt
@Serializable
data object ConversationsRoute : NavKey

// feature/chat/api/.../ChatNavSerializers.kt
val chatNavSerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(ChatRoute::class, ChatRoute.serializer())
    }
}
```

### 7.3 Entry registration contract (`core:navigation`)

Features register their own entries without knowing about the app shell:

```
// core/navigation/.../EntryProviderInstaller.kt
fun interface EntryProviderInstaller {
    fun EntryProviderScope<NavKey>.install(navigator: Navigator)
}
```

```
// feature/chat/impl/.../navigation/ChatEntryInstaller.kt
internal object ChatEntryInstaller : EntryProviderInstaller {
    override fun EntryProviderScope<NavKey>.install(navigator: Navigator) {
        entry<ChatRoute>(metadata = ListDetailSceneStrategy.detailPane()) { route ->
            ChatScreen(
                viewModel = koinViewModel { parametersOf(route.conversationId) },
                onBack = navigator::goBack,
                onProfileClick = { userId -> navigator.navigate(ProfileRoute(userId)) },
            )
        }
    }
}

// feature/chat/impl/.../di/ChatModule.kt
val chatModule = module {
    viewModelOf(::ChatViewModel)
    single<EntryProviderInstaller>(named("chat")) { ChatEntryInstaller }
}
```

### 7.4 App shell (`:shared`)

    @Composable
    fun MetoChatNavDisplay(
        navigationState: NavigationState,
        navigator: Navigator,
        modifier: Modifier = Modifier,
    ) {
        val koin = getKoin()
        val installers = remember(koin) { koin.getAll<EntryProviderInstaller>() }
        val listDetailStrategy = rememberListDetailSceneStrategy<NavKey>()
        val entries = remember(installers, navigator) {
            entryProvider<NavKey> { installers.forEach { with(it) { install(navigator) } } }
        }

        NavDisplay(
            backStack = navigationState.currentBackStack,
            onBack = navigator::goBack,
            modifier = modifier,
            sceneStrategy = listDetailStrategy,
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
            entryProvider = entries,
        )
    }

> **Note:** Koin's `navigation<T> { }` DSL and `koinEntryProvider()` return an `Any`-typed entry provider, which can cause a type mismatch with a typed `SceneStrategy<NavKey>` ([InsertKoinIO/koin#2336](https://github.com/InsertKoinIO/koin/issues/2336)). Therefore, the typed `EntryProviderInstaller` pattern above is the **mandatory** pattern. It will be re-evaluated via an ADR once the Koin integration resolves this issue.

---

## 8. Supabase Rules

All backend capabilities of the app are provided by Supabase:

| Need | Supabase module (`supabase-kt`) |
| --- | --- |
| Authentication, session | `auth-kt` (native social sign-in via the `id_token` grant, see §8.2.1) |
| Database (CRUD, queries) | `postgrest-kt` |
| Real-time messages, typing, presence | `realtime-kt` (Postgres Changes, Broadcast, Presence) |
| Avatars and attachments | `storage-kt` (+ `coil3-integration`) |
| Push notifications, server-side logic | `functions-kt` (Edge Functions) |

### 8.1 Client setup

- A single `SupabaseClient` is created as a **Koin `single`** inside `core:network`.
- Versions are aligned through `supabase-bom`.
- The Ktor engine is chosen per platform: Android → `ktor-client-okhttp`, iOS → `ktor-client-darwin`, Desktop → `ktor-client-okhttp` (or `cio`).
- `SUPABASE_URL` and `SUPABASE_PUBLISHABLE_KEY` (anon/publishable key) are read via **BuildKonfig** from `local.properties` / CI secrets; they MUST NOT be written in source code.
- **The `service_role` / secret key MUST NEVER be present in the client.**

```
val networkModule = module {
    single {
        createSupabaseClient(
            supabaseUrl = BuildKonfig.SUPABASE_URL,
            supabaseKey = BuildKonfig.SUPABASE_PUBLISHABLE_KEY,
        ) {
            defaultSerializer = KotlinXSerializer(get<Json>())
            install(Auth)
            install(Postgrest)
            install(Realtime) { maxAttempts = 1 } // §8.5, ADR 0007
            install(Storage)
            install(Functions)
        }
    }
    single { get<SupabaseClient>().auth }
    single { get<SupabaseClient>().postgrest }
    single { get<SupabaseClient>().realtime }
    single { get<SupabaseClient>().storage }
}
```

### 8.2 Authentication

- Session state is exposed from `auth.sessionStatus` (`StateFlow<SessionStatus>`) to the domain as `Flow<AuthState>`; the UI never sees `SessionStatus` directly.
- Session persistence and automatic token refresh stay enabled (`autoLoadFromStorage`, `alwaysAutoRefresh`).
- The navigation root is determined by `AuthState` (see R-NAV-11).
- Deep link scheme for OAuth flows: `metochat://auth-callback`.

#### 8.2.1 Social sign-in (Google, Apple)

Native platform UI is mandatory wherever the platform offers it; the browser is only a fallback.

| Platform | Google | Apple |
| --- | --- | --- |
| Android | **Native**: Credential Manager + `GetSignInWithGoogleOption` (`androidx.credentials`, `googleid`) | Browser (Custom Tabs): Apple ships no Android SDK |
| iOS | **Native**: GoogleSignIn-iOS SDK (Swift Package) | **Native**: AuthenticationServices (`ASAuthorizationAppleIDProvider`) |
| Desktop (JVM) | System browser + loopback redirect + PKCE (RFC 8252) | Same |

| ID | Rule |
| --- | --- |
| **R-AUTH-1** | Native flows produce an OIDC ID token that is exchanged with `auth.signInWith(IDToken)`; the browser OAuth flow (PKCE) is used only when `NativeIdTokenSource.isAvailable` is `false` or it returns `Unavailable`. |
| **R-AUTH-2** | Every native request uses a fresh cryptographically random nonce: the provider gets its SHA-256 (hex), Supabase gets the raw value. "Skip nonce check" stays **off** in the Supabase dashboard. |
| **R-AUTH-3** | Native SDKs live behind `NativeIdTokenSource` (`core:data`): Android implementation in `core:data/androidMain`, iOS implementation in Swift (`iosApp/iosApp/NativeSignIn/`) exposed to Kotlin through `IosNativeSignInBridge` (`:shared/iosMain`). Feature modules never see these types (R-MOD-3). |
| **R-AUTH-4** | Embedded web views MUST NOT be used for OAuth (Google blocks them; RFC 8252). |
| **R-AUTH-5** | Dismissing a native sheet is not an error and shows no message. Apple's display name (sent only on the first authorization, never in the ID token) is stored in `user_metadata.display_name` right after sign-in. |
| **R-AUTH-6** | OAuth client IDs are configuration, not code: Android reads `GOOGLE_WEB_CLIENT_ID` from `local.properties` (BuildKonfig), iOS reads `GOOGLE_IOS_CLIENT_ID_PREFIX` / `METO_NATIVE_APPLE_SIGN_IN` from the git-ignored `iosApp/Configuration/Local.xcconfig`. Empty values disable the native flow gracefully. |
| **R-AUTH-7** | Signing out also clears native provider state (Credential Manager `clearCredentialState`, `GIDSignIn.signOut`). |

### 8.3 Database schema & migrations

- The schema is versioned via the **Supabase CLI** as SQL migration files under `supabase/migrations/`. Manual schema changes through the dashboard are **forbidden**.
- Core tables: `profiles` (with `first_name` / `last_name` / `bio` since `20261019120000`; `display_name` stays the column every RPC reads and is kept equal to `first_name last_name` by the `profiles_sync_display_name` trigger once a first name exists — [ADR 0017](docs/adr/0017-profile-editing.md)), `friendships`, `conversations`, `conversation_participants`, `messages` (with a `kind` enum and location columns), `message_attachments` (one row per file, [ADR 0003](docs/adr/0003-media-messages.md)), and private per-user `sticker_packs` / `sticker_pack_items` for the recoverable sticker-library backup ([ADR 0012](docs/adr/0012-sticker-library-backup.md)). Reactions live in `message_reactions`, per-user deletions in `message_hidden` and `conversation_participants.cleared_at` / `hidden_at`; "delete for everyone" leaves a tombstone row ([ADR 0005](docs/adr/0005-message-actions.md)). `conversation_participants` also carries the per-participant mute (`muted_until`), pin (`pinned_at`) and archive (`archived_at`) — three independent states of one member, never columns of the conversation ([ADR 0013](docs/adr/0013-notifications.md), [ADR 0032](docs/adr/0032-conversation-pinning.md), [ADR 0033](docs/adr/0033-conversation-archive.md)). Read receipts are a per-participant cursor (`conversation_participants.last_read_at`) instead of a `message_reads` table ([ADR 0002](docs/adr/0002-messaging-architecture.md)).
- Message kinds: `text`, `image`, `multi_image`, `video`, `audio` (a **voice message** recorded in the app, with a waveform), `audio_file` (a **picked audio file**: keeps its file name, may have a caption, its length is optional), `document`, `location`. A new kind needs a migration, a `MessageKind`/`MessageKindDto` value, and every exhaustive `when` updated; unknown kinds render as "unsupported" ([ADR 0009](docs/adr/0009-audio-file-messages.md)).
- **Row Level Security (RLS) MUST be enabled on every table.** Users can only read and write conversations and messages they participate in.
- **Relationships** ([ADR 0029](docs/adr/0029-contact-info.md)): `user_blocks` (one row per blocker/blocked pair, switched off with `unblocked_at` rather than deleted; readable by the blocker only — the blocked user is never told) and `user_reports` (no client policies; written through `report_user`). Blocks are enforced by triggers, not by the clients: direct messages, friend requests and new direct chats between two users are refused with `MC017` while either has blocked the other. `get_user_relationship`, `block_user`, `unblock_user`, `remove_friend` (an accepted friendship becomes `declined`, like an answered request) and `report_user` are the RPCs. `get_blocked_users(p_before_created_at, p_before_id, p_limit)` (`20261109120000_blocked_users_list.sql`) is the keyset-paged list behind the Profile tab's blocked-accounts sheet; it is `security invoker` and returns only the caller's active outgoing blocks.
- **Account deletion / right to be forgotten** ([ADR 0036](docs/adr/0036-account-deletion.md)): `delete_account(p_email, p_code)` (`20261030120000_account_deletion.sql`) is a single transactional `security definer` RPC after a two-stage confirmation + email/OTP verification (`auth.reauthenticate()`) in Profile. It verifies the caller's email (`MC022`) and fresh SHA-224 reauthentication token (`MC023`), removes all owned Storage objects across `avatars`, `sticker-library`, `dsar-exports`, and `chat-media` (with `storage.allow_delete_query = 'true'`), deletes 1:1 conversations, removes the user from groups (triggering admin succession when needed) and hard-deletes their group messages while recording PII-free `message_tombstones` so `get_message_changes` evicts them from surviving peers' Room caches, and finally deletes `auth.users` (cascading `profiles`, `friendships`, `sticker_packs`, `device_tokens`, `notification_preferences`, `user_blocks`, `user_reports`, and `dsar_export_jobs`).
- **DSAR data export / right to data portability** ([ADR 0037](docs/adr/0037-dsar-data-export.md)): `request_data_export(p_delivery_method)` and `get_latest_data_export_job()` (`20261031120000_dsar_data_export.sql`) manage asynchronous per-user export jobs in `public.dsar_export_jobs` with a 1-per-24-hours rate limit (`MC024`) and single-active-job guard (`MC025`). The `export-user-data` Edge Function packages the user's profile, friendships, outgoing blocks, conversation metadata, visible messages, reactions, stars, poll votes, sticker metadata, and 24-hour signed media URLs into a `.zip` archive in the private `dsar-exports` bucket (time-bounded RLS) and broadcasts `data_export_changed` on `inbox:<uid>`.
- Frequently queried columns MUST be indexed: `messages(conversation_id, created_at desc, id)`, `conversation_participants(user_id)`.
- Multistep operations with side effects (e.g. "create conversation + add participants") MUST NOT be done as sequential client requests; they are done atomically via a **Postgres RPC function** (`postgrest.rpc`).
- Generated Supabase types (`supabase gen types`) are kept under `supabase/types/` as a reference; DTOs are updated accordingly.

### 8.4 Queries & pagination

- `select("*")` is **forbidden**; select only the required columns (`Columns.list(...)`).
- All network calls are wrapped in a `Result` type inside `core:data`; exceptions MUST NOT leak into the UI.

**Every list that can grow without bound is paginated** — today: messages, conversations, friends, incoming friend requests, and private sticker-backup metadata. Loading a whole table "because it is small for now" is **forbidden**.

| ID | Rule |
| --- | --- |
| **R-PAGE-1** | Pagination is **keyset (cursor)** based; `offset` is never used. The order is **total**: the sort column plus `id` as tie-breaker (`(created_at, id)`, `(pinned, coalesce(last_message_at, created_at), id)` — the chat list leads with the pinned chats, [ADR 0032](docs/adr/0032-conversation-pinning.md); the Archive is the same order over the archived chats, a list of its own rather than a filter over this one, [ADR 0033](docs/adr/0033-conversation-archive.md) —, `(profile_sort_key, id)`), and every list has a matching composite index. |
| **R-PAGE-2** | Chat/social pages are read through `security invoker` RPCs (`get_messages`, `search_messages`, `get_my_conversations`, `get_friends`, `get_incoming_friend_requests`) taking the cursor of the last item and `p_limit`. No cursor means the first page; the server clamps `p_limit` to 1–100. The private sticker-backup synchronizer is the exception: it keyset-selects its metadata directly through PostgREST under RLS, in pages of 100. Page size in user-facing lists: **50** (30–50). |
| **R-PAGE-3** | Name-ordered lists compare `profile_sort_key(...)` with `collate "C"` (byte order), so the device database (SQLite `BINARY`) orders exactly like the server and cursors stay valid. |
| **R-PAGE-4** | Paginated lists reach the domain as `Flow<AppResult<PagedList<T>, E>>` plus a `loadMore…(): EmptyResult<E>` use case. `PagedList.hasMore` decides whether the UI asks for more; `isLoaded = false` means "nothing known yet" (show a placeholder, not an empty state). |
| **R-PAGE-5** | In the UI, the next page is requested by `LoadMoreNearEnd` (a few rows before the end) and its state is shown by `LoadMoreFooter` (`core:ui`). ViewModels drive it with `LoadMoreController`, exposing a `LoadMoreStatus` (`Idle` / `Loading` / `Failed`). |
| **R-PAGE-6** | A failed page load sets `Failed` and **stops automatic loading** until the user taps retry: a list must never spin in a request loop while the server is unreachable. |
| **R-PAGE-7** | Live updates never reload every page: a change signal refetches the **first page** and reconciles it with the stored items (§8.8); older pages stay as they are. |
| **R-PAGE-8** | Searching a paginated list is a **server question**: the list's RPC takes the term (`p_query`) and returns a page of the matching rows in the same order, never a filter over the pages already loaded (the device only holds those, so anything further down would be missed). Term and cursor travel together, a new term restarts from the first page, and while the server is unreachable the UI may fall back to matching what is stored (`MetoUserSearch`), so a search offline still finds the pages the device knows. A search the server could not answer is surfaced as its own state with a retry, never as "nothing matches"; the answer is a snapshot, so its rows are shown from the store when the store has them (a chat read or muted since) and a chat deleted meanwhile leaves the results. The chat list searches through `search_my_conversations` (`p_query` beside the cursor) and leaves `get_my_conversations` untouched — and a search answers inside the list on screen, the Archive included (`p_archived`, [ADR 0033](docs/adr/0033-conversation-archive.md)) —, because its plan cuts the page before the per-row work while a search must read the newest message of every candidate to match its text; the term covers the peer's name and handle and the newest visible message's text, and the server's matches are not re-matched on the device — they were found on the message text, which a formatted preview no longer holds. A search inside a plaintext chat goes through `search_messages` and has **no** offline fallback: the pages the device holds are the newest ones, so matching them would answer "no matches" for text that is simply further up — the bar says the search needs a connection instead. Conversation message search owns a separate `ChatSearchRoute(conversationId)` and route-scoped ViewModel, not the chat's state or composer ([ADR 0055](docs/adr/0055-conversation-search-destination.md)); the chat and search share a bounded account-scoped ciphertext opener in memory. An end-to-end encrypted chat is the explicit exception ([ADR 0054](docs/adr/0054-encrypted-chat-device-search.md)): the query never leaves the device, and the search matches the already opened timeline locally. Its UI must say the scope is on-device / loaded messages only, so unloaded older history is never silently reported as "no matches". |

### 8.5 Realtime

- Each chat screen subscribes **only** to its own conversation channel (`conversation:$id`), plus the app-wide shared `inbox:$userId` channel that the chat list already holds.
- Channels are **never** created, subscribed or removed directly: every channel is held through `RealtimeChannelSupervisor.hold` ([ADR 0007](docs/adr/0007-self-healing-realtime.md)). It replaces a channel whenever it stops being joined (closed by the server, a late `phx_close`, an error, or a dead socket) and leaves it when collection stops. It also lets only one holder per topic exist at a time, waiting until the previous channel has left. The subscription ends when the screen is left (`WhileSubscribed(5_000)`).
- supabase-kt returns the **existing** channel when a topic is reused. Therefore, every Postgres Changes collection uses a **unique topic** (`"$prefix:${Uuid.random()}"`, see `tableChangeSignals`), with all `postgresChangeFlow`s registered in `attach`, **before** the channel joins. Private Broadcast topics have fixed names (authorization is per topic), so they are shared through the reference-counted `SharedRealtimeChannels` pool (declared as `BroadcastTopic`s with all their events). That pool keeps a topic for 15 s after its last user so leaving and reopening a chat reuses the joined channel.
- `install(Realtime) { maxAttempts = 1 }` is required: supabase-kt's own rejoin after a channel error runs inside its message loop and can stall the whole socket; the supervisor rejoins instead.
- The app reports its foreground state (`SetAppInForegroundUseCase` from `App`); returning after 10 s in the background, or the network coming back, renews the socket at once (`RealtimeConnection.reconnect`) instead of waiting for the heartbeat. Change signal flows are consumed with `keepListening` (retry with backoff), never with a terminal `catch`.
- Lists (chats, friends, friend requests, messages) are **live queries**: Realtime events are only *invalidation signals* (conflated) that trigger a refetch of the first page through a `security definer` RPC, written to the device database (R-PAGE-7, §8.8); the first page is also refetched after every (re)`SUBSCRIBED` and when the connection returns, so nothing is missed while disconnected. Event payloads are never trusted as data.
- Online status uses one **private** Presence channel (`online-users`, protected by Realtime Authorization policies), shared app-wide by the `PresenceRepository` (`shareIn(applicationScope, WhileSubscribed)`), re-`track`ed on every reconnect, with exponential-backoff retry.
- The typing indicator uses client **Broadcast**, online status uses **Presence**, and new messages / chat list changes use **database Broadcast** (`realtime.send` from triggers, private channels `conversation:<id>` and `inbox:<uid>`). Signal payloads are refresh hints only; data is always re-read through RLS-protected RPCs ([ADR 0002](docs/adr/0002-messaging-architecture.md)). Postgres Changes remains acceptable for low-traffic lists (e.g. `friendships`).
- Typing events are rate-limited with `debounce`/`throttle` (e.g. at most 1 event per 2 seconds).
- Sent messages appear instantly via **optimistic updates** and are reconciled with the server response / Realtime event through a `client_id`, so no duplicates appear.

### 8.6 Storage

- Buckets: `avatars` (public, 2 MiB per JPEG/PNG/WebP file, paths `{user_id}/{photo_id}.jpg`, owner-folder RLS for writes, never overwritten — a new photo is a new path and the previous object is deleted afterward; [ADR 0017](docs/adr/0017-profile-editing.md)), `chat-media` (private, 50 MB per file, RLS-protected; [ADR 0003](docs/adr/0003-media-messages.md)), and `sticker-library` (private, 5 MiB per PNG/WebP/GIF file, owner-folder RLS; [ADR 0012](docs/adr/0012-sticker-library-backup.md), GIF since [ADR 0022](docs/adr/0022-stickers.md)).
- Object path layout: `chat-media/{conversation_id}/{sender_id}/{client_id}/{index}.{ext}`. Object names never contain user input (the original file name is stored in `message_attachments.file_name`); extensions are reduced to `[a-z0-9]{1,8}`.
- Objects in `chat-media` are **immutable**: upload with `upsert = false`, never update. A path therefore always means the same bytes and may be cached forever.
- Storage RLS: participants read every file of their conversations; users upload only into their own `{sender_id}` folder of a conversation they belong to; senders delete only their own files that no message references.
- Files are uploaded **first**; the message is then committed through the `send_message` RPC, which verifies that every referenced object exists in that message's folder and takes size and MIME type from Storage metadata, never from the client.
- Private images are loaded through the **authenticated Storage URL + `Authorization` header** (stable Coil cache keys). Time-limited **signed URLs** (`createSignedUrl`, 6 h, cached) are used only where headers cannot be sent (video/audio players).
- Photos are compressed on the client before upload: oriented, max **2048 px** on the long edge at Standard quality or **4096 px** when the sender chose HD for that photo (`MediaQuality`, carried per file in `MessageDraft.Images.qualities`), JPEG (PNG keeps transparency, GIF is sent untouched), metadata (EXIF/GPS) stripped. Edits made in the media editor (crop, turns, drawing, text) are baked into a rendered copy in `cacheDir/edited/` before that step; the picked original stays staged until the message is sent ([ADR 0024](docs/adr/0024-media-editor.md)).
- Videos are **transcoded on the client before upload** where the platform can: Android with Media3 Transformer, iOS with AVFoundation. The Desktop cannot — the JDK has no video toolkit and the app installs and bundles nothing — so a desktop video is sent **exactly as picked** and must fit the file limit at the pick ([ADR 0044](docs/adr/0044-desktop-videos-as-picked.md)). Trimmed and muted as chosen in the media editor, and re-encoded to the quality level's short side and bit rate — **720 px / 2.5 Mbit/s** Standard, **1080 px / 6 Mbit/s** HD — only when the video is larger than the level (`VideoCompressionPolicy`, the single place for what a level means and for the size estimate the editor shows). The edits travel as `VideoEdits` in `MessageDraft.Video`; nothing is rendered in the editor. A picked video may be up to 2 GB; the copy that is sent must fit the file limit. The bubble shows `OutgoingMessageStatus.Preparing` progress meanwhile ([ADR 0028](docs/adr/0028-video-tools.md)). Where a platform cannot reduce a video at all, the video goes out as picked and the app says so **before** the send — the size in the editor and on the tile, a warning over the limit, Send held back, and its own words when the pick is refused — never a silent degrade ([ADR 0044](docs/adr/0044-desktop-videos-as-picked.md)). That device's picked video must fit the file limit already (`CompressVideoUseCase.maxSourceBytes`), so the limit is enforced at the pick rather than after an upload. At most two videos are prepared at once on a device.
- Uploads run on the application scope with bounded parallelism, report progress, survive leaving the screen, and are idempotent on retry (same paths, already uploaded files are skipped).
- A file this device downloaded on purpose is **read from that copy**: `SupabaseMediaRepository` asks `MediaFileRepository.localFileFor` before it downloads anything, so the image loader, sticker rendering and playback use the copy under the app's media directory — which the OS does not clear, and which for an object the bucket has lost is the only copy left. A sealed object that cannot be turned into a plain copy is **reported as a failure** (the loader's error state, never a black page), never re-requested through its ciphertext URL ([ADR 0063](docs/adr/0063-media-viewer-black-page.md) §5).
- Sticker backups are separate from chat media: the offline-first library syncs private PNG/WebP/GIF objects at `sticker-library/{user_id}/{pack_id}/{sticker_id}.{ext}`. Storage writes and reads are restricted to the first-level owner folder; message sending uploads its own copy through `chat-media` ([ADR 0012](docs/adr/0012-sticker-library-backup.md)). What a sticker may be — formats, size, frame and pixel budget — is `StickerFormats` in `core:model`, read by the library, the synchronizer, and `MessagePreparer` alike and mirrored by the database. Animations beyond the budget are normalized on import, never refused for being animated ([ADR 0022](docs/adr/0022-stickers.md)).

### 8.7 Maps & geocoding (OpenStreetMap, free only)

> Paid map SDKs and APIs that need a billing account (Google Maps, Mapbox, …) are **forbidden**. Maps use OpenStreetMap data and must respect its usage policies.

- Map tiles: `tile.openstreetmap.org`, drawn by the `OsmMap` / `OsmStaticMap` composables in `core:ui` and loaded through Coil (cached). Every map shows the **"© OpenStreetMap contributors"** attribution — in full, as `OsmAttribution`'s small scrim pill (its compact form on still maps inside a tappable card), never shortened or hidden; the full form links to the copyright page. Tiles are never prefetched or bulk-downloaded, and a camera flight (`OsmMapState.animateTo`) only animates short hops, jumping otherwise, so no flight streams the tiles of every level on the way. In a dark theme the tiles are drawn through the color matrix in `OsmTileLayer` (the night inversion of web maps); no second tile set is requested ([ADR 0021](docs/adr/0021-location-sharing.md)).
- Geocoding (place search, reverse lookup): public **Nominatim**, only inside `core:network`, at most **1 request per second** (serialized client), results cached. Search runs on explicit submit only — **no autocomplete / search-as-you-type**. Reverse lookups are debounced until the map is idle.
- Every request to an OpenStreetMap service sends the identifying `User-Agent` (and `Referer` for tiles) from `AppHttpIdentity`; generic library user agents are blocked by the policies.
- Device location uses platform APIs without proprietary services (Android `LocationManager`, iOS `CLLocationManager`); permissions are requested at the moment of use.
- If usage outgrows the public servers, switch to a self-hosted or another free/OSM-based provider behind the existing `LocationRepository` — UI code must not change.

### 8.8 Offline first & local database

> The app MUST stay usable without a connection: everything loaded before is shown at once, and messages written offline are sent when the connection returns ([ADR 0004](docs/adr/0004-offline-first-pagination.md)).

| ID | Rule |
| --- | --- |
| **R-OFF-1** | The **device database is the single source of truth** for server-backed chat/social lists: repositories read them from Room (`core:database`) and only *write* what the network returns. The UI never waits for the network to show stored data. The user-authored sticker library is the explicit exception and follows R-OFF-11. |
| **R-OFF-2** | Paginated lists go through `KeysetPager` (`core:data`): it observes the stored rows, refreshes the first page on start / change signal / reconnect, loads more from the database first and from the server beyond it, and reconciles every fetched page (removed items are deleted, gaps drop the stale tail). Page writes run in **one transaction** (`LocalTransactions`). |
| **R-OFF-3** | Connectivity comes from `NetworkMonitor` (Android `ConnectivityManager` and Apple `NWPathMonitor` callbacks; Desktop checks its network interfaces every 3 s, without traffic) and reaches the UI through `ObserveConnectivityUseCase`. Offline, background work **pauses** (no retries, no error messages) and resumes when the connection returns. The chat list and the chat screen show `OfflineBanner`. |
| **R-OFF-4** | Online failures of background refreshes are reported **once** per streak and retried with exponential backoff (2 s → 30 s); fatal errors (session expired, not found) stop the retries. |
| **R-OFF-5** | Writes made offline are queued, not rejected: sent messages go to the **outbox** table (with their prepared files under the app's files directory) and are delivered in order when online, also after an app restart; read receipts go to `pending_reads`. Network failures while sending are retried, never shown as "failed". |
| **R-OFF-6** | The database belongs to **one account**: it is erased (with outbox and sticker-library files) on sign-out and on an account switch, never on the "session loading" state at start. Repositories only read and write for `LocalDataOwner.userId`. |
| **R-OFF-7** | Server-backed tables are a cache: a schema change without a migration recreates them (`fallbackToDestructiveMigration`). The outbox, the user-authored sticker library and the composer drafts contain data that may not exist on the server yet; schema changes touching them MUST ship a migration. Schemas are exported to `core/database/schemas/` and committed. |
| **R-OFF-8** | Server-backed stored lists are bounded: when nobody watches a list it is trimmed (conversations 500, friends 1 000, requests 500, messages 1 000 per conversation); the rest is fetched again when scrolled to. User-authored sticker packs and their assets are retained locally and are not cache-trimmed. |
| **R-OFF-9** | Times are stored as epoch **microseconds** (`*_micros`, Postgres precision) so keyset cursors round-trip exactly; polymorphic content is stored as JSON of the domain model (`LocalJson`), and unreadable rows degrade (e.g. `MessageContent.Unsupported`) instead of crashing. |
| **R-OFF-10** | Actions that depend on the server's current state or on time windows (edit, delete, react, delete chat, pin, archive) are **online-only**: offline they fail at once with a network error instead of being queued; on success the server's answer is written to the stored copy. Changes of stored messages reach the device through `get_message_changes` after each refresh ([ADR 0005](docs/adr/0005-message-actions.md)). |
| **R-OFF-11** | The sticker library is user-authored data, not a server-backed cache: Room and app-private files are its offline working copy, backed up asynchronously to the signed-in user's private Supabase rows and Storage bucket when online. Sync runs after local mutations, app/session startup and reconnection; reads are keyset-paginated, retries pause offline, and deletion tombstones prevent resurrection. It is not realtime across devices. Sign-out still clears the device copy; offline changes not yet synchronized cannot be recovered ([ADR 0012](docs/adr/0012-sticker-library-backup.md)). |
| **R-OFF-12** | A download **shows that it started**: the moment the user asks, the control turns (indeterminate) and only becomes a determinate arc once there is a fraction worth drawing — `0f`, `null` and a sub-1 % tick with no fraction yet are *no answer*, not an empty ring, and a zero-degree arc is the untouched button. All media controls read this from `MediaDownloadUi`; a tap on a running control **stops** it — no failure state, no error message, the file is offered again, and an automatic fetch does not restart what the user stopped until they ask again (`MediaDownloads.wasCancelled`) ([ADR 0065](docs/adr/0065-a-download-shows-that-it-started.md)). |

---

## 9. Koin (Dependency Injection) Rules

> All dependencies (Supabase client, repositories, use cases, ViewModels, entry installers) are provided by **Koin**. Hand-rolled singleton objects, ad-hoc service locators, or global variables are **forbidden**.

| Rule | Description |
| --- | --- |
| **R-DI-1** | Versions are aligned via `koin-bom`. For KMP use `koin-core`, `koin-compose`, `koin-compose-viewmodel`. |
| **R-DI-2** | Every Gradle module defines **its own Koin module** (`chatModule`, `dataModule`, `networkModule`…). `:shared` combines them with `includes(...)`. |
| **R-DI-3** | Use constructor injection. Preferred definition styles: `singleOf(::Impl) { bind<Interface>() }`, `factoryOf(::X)`, `viewModelOf(::X)`. |
| **R-DI-4** | Interface → implementation binding is mandatory (DIP). Features inject interfaces, never implementations. |
| **R-DI-5** | In composables, ViewModels are obtained with `koinViewModel()` **only at the entry/Screen level**; route arguments are passed via `parametersOf(...)`. |
| **R-DI-6** | `koinInject()` is used only for UI infrastructure objects (e.g. `ImageLoader`); repositories are never injected into composables. |
| **R-DI-7** | Koin is started from **a single place** at app startup: `KoinMultiplatformApplication(config = …)` (or `startKoin` at platform startup) — inside `:shared`. |
| **R-DI-8** | Platform-specific dependencies are provided via `expect val platformModule: Module`. |
| **R-DI-9** | The **entire module graph** is tested in `commonTest` with `verify()` / `checkModules`; a missing definition fails CI. |

```
val dataModule = module {
    singleOf(::OfflineFirstMessageRepository) { bind<MessageRepository>() }
    singleOf(::SupabaseAuthRepository) { bind<AuthRepository>() }
    factoryOf(::SendMessageUseCase)
    factoryOf(::ObserveMessagesUseCase)
}
```

---

## 10. Coil (Image Loading) Rules

| Rule | Description |
| --- | --- |
| **R-IMG-1** | Images are loaded **only with Coil 3** (`io.coil-kt.coil3:coil-compose` + `coil-network-ktor3`). |
| **R-IMG-2** | There is **a single `ImageLoader`** app-wide, set up in `:shared` via `setSingletonImageLoaderFactory`. Memory cache (~25% of app memory) and disk cache (~100 MB) are configured. |
| **R-IMG-3** | Supabase Storage images are requested with the domain model `MediaSource` (`Remote(path)` / `Local(uri)`); the app-wide `StoredMediaInterceptor` in `:shared` turns remote paths into authenticated Storage requests. supabase-kt types never reach UI modules ([ADR 0003](docs/adr/0003-media-messages.md)). |
| **R-IMG-4** | A thumbnail MUST ask the loader for **the pixels it draws**: the request carries the size (`ImageRequest.Builder.size(wPx, hPx)`, `rememberThumbnail` for chat tiles, `rememberAvatarRequest` for avatars), with `Scale.FILL` where the image is cropped. A `Modifier.size(...)` alone does **not** size a decode — Coil reads the size from the request, never from the layout — so a fixed-size tile without one is still decoded at the file's own 2048 px and evicts the memory cache on every scroll ([ADR 0064](docs/adr/0064-images-decode-at-the-size-they-draw.md)). |
| **R-IMG-5** | `ImageRequest` objects MUST NOT be recreated on every recomposition; use `remember(url) { … }` when needed. For simple cases `model = url` is sufficient. |
| **R-IMG-6** | Every image MUST have a placeholder/error state and a meaningful English `contentDescription` (`null` if decorative). |
| **R-IMG-7** | `crossfade` is enabled only for large images; it is disabled in avatar lists. |
| **R-IMG-8** | The avatar component is a single `MetoAvatar` composable in `core:ui` (placeholder glyph, optional presence dot cut out of the image); features never write their own image-loading logic. |
| **R-IMG-9** | A thumbnail's reveal is **paid once per slow load**: a photo that is in the loader's cache, or decodes within 120 ms, is drawn at once; only a photo that took longer fades in. A tile that scrolls back into view MUST NOT replay a blank-then-fade, which reads as loading forever ([ADR 0064](docs/adr/0064-images-decode-at-the-size-they-draw.md) §2). |
| **R-IMG-10** | A bubble answers with what it has: `MediaDownloads.hasAnswered` is false until the device's store has been read once, and until then a tile draws the photo it was given instead of offering a download for a file the device may already hold ([ADR 0064](docs/adr/0064-images-decode-at-the-size-they-draw.md) §3). |

---

## 11. Compose Multiplatform & Material 3 Rules

> **Reuse before you author (R-COMP-55).** No UI is written from scratch before the design system
> has been searched. A new element — a dialog, a field, a tile, a chip, a button, an empty state, a
> sheet, a piece of chrome — is built from the components that already exist (`core:designsystem`:
> `MetoAlertDialog`, `MetoTextField`/`MetoPasswordField`, `MetoPrimaryButton`/`MetoSecondaryButton`,
> `MetoSettingTile`, `MetoSectionCaption`, `MetoIconDisc`, `MetoEmptyState`,
> `MetoGlassModalBottomSheet`, `MetoDropdownMenu`, `MetoFilterChip`, `MetoLabeledIconButton`,
> `MetoErrorBanner`, the `MetoGlass*` wrappers, …) and their content slots. A new component is
> added only when an existing one cannot be made to mean it as a parameter, a state or a
> composition, and the PR must say what was tried and why it fell short — "it looked different",
> "it was quicker" and "Material has it" are not answers.
>
> Material's widgets — `AlertDialog`, `TextField`/`OutlinedTextField`, `TextButton`/`Button`/
> `FilledTonalButton`, `DropdownMenu`, `FilterChip`, `Slider`, `Checkbox`, `RadioButton`, `Switch`,
> `Card`, `Snackbar`, and a `Scaffold`/`TopAppBar` used as a screen's chrome — MUST NOT appear in a
> feature module, **not even inside a feature-local wrapper**: the wrapper is the defect, not the
> mitigation. A screen-local helper that redraws the app's own look (a hand-built card, sheet, pill
> or dialog) breaks the same rule. Call sites that predate the rule are debt, not precedent: new
> code never adds one, and a file that is materially changed is brought up to the rule in the same
> PR. On review, the PR is changed to the design-system component; it is never merged with a TODO.
> It is checked rather than remembered: `python3 tools/design-system-reuse-check.py` fails on a new
> Material widget in a feature module, and the files that predate the rule are counted debt inside
> that script — the list only ever shrinks.
> Details: [`core/designsystem/COMPONENT_RULES.md`](core/designsystem/COMPONENT_RULES.md).

### 11.1 Compose Multiplatform

- All UI code is written in **`commonMain`**. Platform-specific UI is written only when unavoidable, via `expect/actual`, in the narrowest scope.
- Only **JetBrains multiplatform artifacts** are used: `org.jetbrains.compose.*`, `org.jetbrains.androidx.lifecycle.*`, `org.jetbrains.androidx.navigation3.*`, `org.jetbrains.compose.material3.*`.
- Resources (strings, images, fonts) are managed through **Compose Resources** (`composeResources/`); Android `res/` is used only for the launcher icon, manifest, notification channels, and the native-only widget surface (R-LANG-3, §11.9).
- No user-facing text is hard-coded; use `stringResource(Res.string.xxx)`. All strings are English (see [R-LANG-3](#0-language-policy-english-only)).
- Compose Resources strings are **not Android strings**: the converter only unescapes `\n`, `\t`, `\uXXXX` and `\\`, and only positional `%1$s` / `%1$d` placeholders are replaced. Write apostrophes plainly (`can't`, never `can\'t`), a literal percent sign as `%` (never `%%`), and no `%s` / `%d` without a position — anything else shows up verbatim in the UI.
- Every `…Content` composable has `@Preview`s (light + dark theme).

### 11.2 Material 3 (latest version)

- The **latest published version** of `org.jetbrains.compose.material3:material3` is used; Material 2 (`compose.material`) is **forbidden**.
- The theme is defined as `MetoChatTheme` in `core:designsystem`: color schemes (light/dark), typography, shapes.
- Typography uses **Manrope** (Google Fonts, SIL OFL 1.1), bundled as static weights in `core:designsystem` `composeResources/font` (license in `core/designsystem/licenses/`). Downloadable/platform font providers are not used, so text renders identically on every target.
- **Dynamic color** is supported on Android 12+ (`expect fun dynamicColorScheme()`).
- Material 3 Expressive APIs are used only inside `core:designsystem`, wrapped with `@OptIn(ExperimentalMaterial3ExpressiveApi::class)`; features use the wrapped components.
- Colors, dimensions, and corner radii MUST NOT be hard-coded; use `MaterialTheme.colorScheme`, `MaterialTheme.typography`, `MaterialTheme.shapes`, and the `Spacing` tokens in `core:designsystem`. **Exception:** a Glance `RemoteViews` widget has no `MaterialTheme`; its palette is resolved once in `WidgetTheme.kt` from `core:designsystem`'s seed colours and the app theme preference (§11.9).
- Adaptive layouts use `material3-adaptive` (`currentWindowAdaptiveInfo()`, `NavigationSuiteScaffold`).
- Glass effects are built with Haze and encapsulated in `core:designsystem` (`MetoStarBackdrop`, `MetoGlassSheet`, `MetoGlassSurface`, `MetoGlassNavigationBar`, `MetoDropdownMenu`, `MetoMessageField`, `MetoGlassFab`, `MetoGlassIconButton`, `MetoGlassDefaults`, `MetoBackdropState`). Feature modules MUST NOT depend on Haze directly. Every glass surface is filled through the internal `glassFill()`, and clear selection lenses through `glassLens()` ([ADR 0010](docs/adr/0010-liquid-glass.md), [ADR 0011](docs/adr/0011-draggable-liquid-glass-tab-bar.md)); `MetoGlass.kt` encapsulates the `ExperimentalHazeApi` opt-in. With a backdrop it uses Material 3 liquid glass (`GlassStyle.regular.material3()`, `haze-glass-material3`) where runtime shaders exist, and frosted blur (`HazeMaterials.thin`) on Android below 13. Without a backdrop it uses an opaque container. Glass has no outline: Glass's lit rim is turned off in `glassFill()` and components draw no borders on glass. The only exception is the bottom bar (`MetoGlassNavigationBar`), which keeps its rim (`withRim = true`) or, on frosted and opaque glass, its 2dp border. Glass follows iOS Liquid Glass ([ADR 0010](docs/adr/0010-liquid-glass.md)): it is untinted except on prominent controls, glass holding text over busy content is `fullyBlurred`, and interactive glass passes its `InteractionSource` (light under the finger) and swells with `glassPressScale`. Menu rows do not swell.
- Overflow and context menus use `MetoDropdownMenu` (`core:designsystem`): a stack of frosted-glass pills, `MetoSpacing.xxs` apart, that springs out of its anchor one pill after another. Material `DropdownMenu` / `DropdownMenuItem` MUST NOT be used in feature modules. Items are declared with the builder (`item(label, icon, isDestructive, enabled) { … }`); choosing one closes the menu first, so callers do not close it themselves. Menus blur `LocalMetoOverlayBackdropState`: the app shell captures the whole screen of every non-auth graph as that backdrop (`RootNavigation`), and a menu without any backdrop is opaque. Because Android gives a menu its own window but **iOS draws it inside the same one**, the capture encloses the menu there; the pills therefore sample the state explicitly (`glassFill(ownLayer = true)`, `HazeSourceSelection.All`, [ADR 0010](docs/adr/0010-liquid-glass.md) decision 8), and so does every surface Material presents in a layer of its own (a bottom sheet, a dialog). Glass drawn inside the capture's own pass — a toast, a bar within a screen — must keep the default `Behind` selection; sampling the source it draws into is the loop Haze refuses to render.
- Dialogs — confirmations, a question with a field, or a short list of choices — use `MetoAlertDialog` (`core:designsystem`, [ADR 0030](docs/adr/0030-meto-alert-dialog.md)). It renders a glass card over the whole graph's capture with the subject's lit disc, the question, the body, and whatever input it asks for. The app's buttons are stacked below (confirm filled, in the error color when destructive; alternatives tonal; the way out quiet and last). It grows out of the center and hosts the covered layer's toasts over its bottom edge. Material `AlertDialog` / `BasicAlertDialog` MUST NOT be used in feature modules.
- Glass that floats over scrolling content (the chat top bar, composer and scroll-to-bottom button) needs that content as its backdrop: the screen marks the content with `metoBackdropSource`, provides the state through `LocalMetoBackdropState` to the floating layer only, and lets the content run on underneath, with a top or bottom padding that follows the floating layer's height. Read that height in the layout phase (e.g. a `PaddingValues` that reads it in `calculateTopPadding` / `calculateBottomPadding`), never in composition. Floating top bars are iOS-style separate pieces, not a full-width bar: round `MetoGlassIconButton`s for back and the overflow menu, and the title (the chat peer, the media sender) in a fully blurred glass pill, all tinted with `MetoGlassDefaults.chromeTint`. The scroll-to-bottom button is a round `MetoGlassFab` (`shape = CircleShape`), and it is the chat's only floating action over the list. The keyboard's way out is a **control in the field**, not a floating button and not a gesture: `MetoMessageField` and `MetoTextField` show `MetoKeyboardDismissButton` in their end cap while they hold focus, on the platforms that have no dismissal of their own (`hasSystemKeyboardDismissal`, `core:ui/keyboard`; the shell hands it down as `LocalMetoKeyboardDismissal`, `core:designsystem/keyboard`, and a field never asks the platform itself). No modifier may take a tap or a drag for it ([ADR 0061](docs/adr/0061-keyboard-dismissal.md)). The message field holds its buttons (attach, send / record) inside the glass pill, and anything shown above the text (quoted message, picked files) is passed through its `header` slot. A list screen's top — the Chats tab's title pill and round buttons, the search bar that swaps into the title row's place, and the filter chips under them (`MetoFilterChip`: a solid neutral pill at rest, the bottom bar's tint and clear selection lens while chosen over its own private backdrop, R-COMP-54, [ADR 0053](docs/adr/0053-filter-chip-selection-lens.md)) — floats over its scrolling rows and is laid out and backed the same glass way (R-COMP-53).
- A node that provides a backdrop (`metoBackdropSource`) **draws and nothing else**: no app-wide input rule goes on it. The outside-tap keyboard dismissal the shell's capture node carried is what made the kebab menus and every bottom sheet draw with no glass on iOS; removing the rule brought the glass back ([ADR 0061](docs/adr/0061-keyboard-dismissal.md), [ADR 0010](docs/adr/0010-liquid-glass.md) decision 8). Behaviour that only reads the finger is at home on a box *inside* the capture, or nowhere. Gestures the content itself owns — a photo's pinch-zoom, a tap that closes a viewer — stay with the content they transform.
- Continuous decorative animations (e.g. `AnimatedRoundedStar`) read animated values only inside draw/layer lambdas (`graphicsLayer { }`), never during composition.
- Accessibility: minimum touch target of 48dp, sufficient contrast, semantic descriptions on all interactive elements.

### 11.3 Composable authoring rules

Reusable components (in `core:designsystem`, and screen-local ones in a feature's `component/`
folder) are authored under the dedicated rule set in
[`core/designsystem/COMPONENT_RULES.md`](core/designsystem/COMPONENT_RULES.md) (**R-COMP-***:
placement, API shape, tokens, motion, accessibility, previews, tests, and the component
Definition of Done). `MetoCheckbox` is its reference implementation. That file supplements this
section; where the two disagree, this document wins.

- The **first optional parameter** of every public composable is `modifier: Modifier = Modifier`, applied only to the root element.
- Composables are designed to be **stateless**; state is hoisted.
- Composable parameters are **stable** types only (primitives, `String`, `@Immutable` models, `ImmutableList`, lambdas).
- Side effects happen only through `LaunchedEffect`, `DisposableEffect`, `rememberCoroutineScope`, with **correct keys**.
- What `rememberSaveable` keeps must be a value the platform's saved state can hold — a primitive, `String`, `Parcelable` or `Serializable` — and with a custom `Saver` that means **the saver's output**: the value it was given is never stored. `SnapshotStateMap.toMap()` is a member function, not the stdlib one: it returns the immutable map Compose keeps inside the state (neither `Serializable` nor `Parcelable`, printing as `{}` when empty), which crashed the media viewer on Android the moment it opened — flatten it into a list instead ([ADR 0066](docs/adr/0066-media-viewer-platform-polish.md) §10).
- A `Saver`'s **restore** never throws: the value comes from another build of the app, so it is untrusted input. Read positions with `getOrNull(…)` and safe casts (`as?`), drop enum entries this build no longer has instead of `valueOf`, and fall back to the screen's default (or return `null`, which runs the `init` block) when nothing is readable. A state that cannot be restored is a degraded screen; one that throws is a screen — or an app — that cannot open ([ADR 0067](docs/adr/0067-saved-state-restore-never-throws.md)).
- Flow collection: `collectAsStateWithLifecycle()` is mandatory; `collectAsState()` is **forbidden**.

### 11.4 Motion

> Every state change the user can see is animated: nothing pops in, jumps or disappears abruptly. Motion explains what happened; it never delays the user.

| ID | Rule |
| --- | --- |
| **R-MOT-1** | `MetoChatTheme` uses `MotionScheme.expressive()`. Animation specs come from **`MaterialTheme.motionScheme`**: `fast/default/slowSpatialSpec()` for movement, size and scale; `fast/default/slowEffectsSpec()` for alpha and color. Explicit `spring()` / `tween()` specs are allowed only for continuous animations (`infiniteRepeatable`: typing dots, decorative rotation) and for motion that follows something outside the theme (e.g., the software keyboard's slide); they are documented where they appear. Older explicit specs move to the motion scheme when their file is touched. |
| **R-MOT-2** | Appearing / disappearing content uses `AnimatedVisibility` (expand + fade); swapped content (icons, numbers, states) uses `AnimatedContent` with a meaningful `transitionSpec` (scale + fade for icons, vertical slide for counts); size changes use `animateContentSize`; colors use `animateColorAsState`. `Crossfade` is used only for whole-screen content. |
| **R-MOT-3** | Lazy rows **never replay** animations when they scroll into view or are reused: rely on `AnimatedVisibility` / `AnimatedContent` (which do not animate their initial state), `Modifier.animateItem()` for inserted / removed rows, and entrance animations only for things created while visible (decided once, in `remember`). Entrance state for a lazy item's children is hoisted out of the lazy list. Rows that can appear **while the list scrolls to them** (the chat's newest messages and typing bubble) must not fade in through `animateItem`: a fade-in that starts during an animated scroll can stay at alpha 0 and leave an empty gap. A row that just **arrived** fades in and rises through its **own** one-shot animation instead (a per-row `Animatable`, decided once in `remember` at first composition; `MessageArrivals` marks arrivals for exactly one frame, so a row that merely scrolls into view is introduced by the scroll alone and never replays the entrance). |
| **R-MOT-4** | Animated values are read in the layer / draw phase (`graphicsLayer { }`, `drawBehind { }`, `offset { }`), never in composition (R-PERF-5). `Animatable`s that drive one-shot entrances live in `remember` and start in a keyed `LaunchedEffect`. |
| **R-MOT-5** | Staggered entrances (rows of choices, quick reactions) use a delay of **30–40 ms** per item and finish within the spatial spec; selection feedback (numbered checks, pressed scale) uses the fast spatial spec. |
| **R-MOT-6** | Gestures settle with the spatial spec (e.g., swipe-to-reply springs back); a long press gives haptic feedback (`MetoHaptics.longPress()`, R-FB-2) plus a brief press-in of the pressed element. |
| **R-MOT-7** | Deleting a message **pops** its bubble: it lights up and breaks into the pieces of its own shell — the cells of a jittered Voronoi scatter, cut against the bubble's rounded rectangle and with their cut corners rounded off, so the shards tile it exactly and each loose piece is a pebble rather than a shard with a spike: while a piece is still on the bubble the corners the rounding took away are painted back under it, so the first frame is the bubble and no crack opens before the pieces part. They spin away, fall under their own gravity and dissolve, with a shockwave ring, a fine spray of droplets and dust behind them. The edges a piece inherited from the bubble keep a fine bright rim, so the shards read as broken glass and not as flat blobs, and each piece is stroked with its own fill so the seams between them close at rest. The first frame of the burst is the bubble the row drew (same bounds, corner radius and container colour, its top-left light kept on the pieces), and the row itself leaves **without** its own fade so the two are never visible at once (`rowAnimation(fadeOutOnRemoval = false)`). The burst is drawn over the list in a click-through, clipped layer **in root coordinates** — the bounds are reported by the bubble, not by the row, and translated by the layer's own position, so a scrolled list or content padding cannot move the pop away from the bubble. One `Animatable` per burst (the motion scheme's spatial spec) is the whole choreography, its phases are pure math over that one progress, and every pose is read in the draw phase (R-MOT-4); the canvas is transformed over a path built once per piece. A multi-delete staggers its pops ~35 ms (R-MOT-5). The scatter is a pure function of the message key — the same deletion always pops the same way — and each burst starts **once**, from the bubble's last laid-out bounds, when its key vanishes from the list — a message deleted for everyone keeps its row and swaps the bubble for a tombstone, so that swap pops the bubble it used to be: a row that was never on screen, a bubble-less row (a sticker) or the conversation opening bursts nothing (R-MOT-3). Under reduce motion none of this runs: the bubble dissolves where it stood over one fast effects spec, because the deletion still has to be visible but nothing has to fly (R-MOT-8). |
| **R-MOT-8** | `rememberMetoReduceMotion()` is the one switch for motion the app authors itself: it is true when the platform's Reduce / Remove Motion setting is on (Android's animator duration scale, iOS's `UIAccessibilityIsReduceMotionEnabled`, desktop's animation preference) or when a host provides `LocalReduceMotion`. Any movement a reader could perceive as the *app* moving — the burst, an arrival's travel, a chip's pop, a tick's scale, the typing loop, a reveal — has a reduced form that keeps the information and drops the travel: a fade over at most the fast effects spec, at the element's resting place. The reduced form is chosen in composition and the spec handed to the animation; draw code only reads the boolean it is given (R-MOT-4). Nothing that carries state is removed by it — a tick still changes, a progress ring still fills, a deleted bubble still leaves. |
| **R-MOT-9** | A row's entrance starts from where the row came from: a message the user just sent enters from the end edge (the composer it left), no more than 12 dp out and 12 dp down, scaled from 0.96 and growing from that corner; a peer's message enters from the start with the same short travel and no scale. The origin and the offset are mirrored in RTL. Entrance state is one-shot per row (R-MOT-3) and never leaves the viewport. A reaction given from the picker starts at the emoji that was tapped: a **ghost chip** — the real chip's shape and type, drawn in a click-through overlay over the list (R-MOT-7's mechanism) in **window** coordinates, because the picker is its own window on Android and the chip's row clips — lifts off the emoji, arcs over the message and settles on the slot the chip will occupy, which waits for it invisible and then fades in on the same spot. The chip claims the flight in composition and reports where it landed in layout; a flight nobody claims in 400 ms is dropped and the reaction arrives through the chip's own entrance, and no chip waits longer than 700 ms — a handoff may never swallow a reaction. It is the only travel in the chat that crosses the screen; everything else starts where it stands. Under reduce motion no flight is launched and the chip fades in place (R-MOT-8). |
| **R-MOT-10** | An animation that is interrupted **retargets, it never restarts**: the running `Animatable` is given the new target (`animateTo` on the same instance, or `snapTo` + a new target), so a value that changes twice in one frame animates once and a bubble that is still arriving when it is deleted finishes from where it is. `AnimatedContent` / `AnimatedVisibility` do this by construction; a hand-rolled `Animatable` must not be re-created under a new key to reflect a new value. A one-shot entrance stays one-shot (R-MOT-3): retargeting is for values that track something, not for entrances that should not replay. |
| **R-MOT-11** | Waiting is shown honestly. A transfer that can report bytes reports them: its ring is **determinate** for as long as the number moves, the ring's own size never changes (so the cancel button does not slide out from under the finger), and the percentage joins the ring only once the transfer has been slow enough to be worth quantifying (3 s) — an unquantified meter reads as noise on a fast upload. An indeterminate spinner is only for work whose length is genuinely unknown (the bytes have not been counted yet). A wait the user can stop is offered a cancel or a retry control, and the progress it showed is kept on the way out (`shownPercent`) so the label does not reset to zero as it leaves. |
| **R-MOT-12** | At most **one looping animation** is on screen, it exists only while the app is waiting on someone else (a typing peer), and it stops under reduce motion: the typing dots are then drawn at rest, because a loop is the one motion a reader cannot finish looking at. The chat's own progress is never a loop — it is a determinate ring (R-MOT-11) — and the typing loop is a named case, not a precedent: a decorative loop that does not carry someone else's wait is not shipped. |
| **R-MOT-13** | One element may cross between **destinations**, and only where the user is following a thing they picked: the photo in a bubble that becomes the photo in the viewer. Both sides carry the *same* key (the media page key), the bounds morph in one `SharedTransitionLayout` that the shell owns above the nav host, and because both sides carry the same picture the transition is a `sharedElement` — only the incoming content is drawn inside the moving bounds, so the bubble's album and the list cannot clip it on the way out. The viewer shares the photo's **fitted image bounds**, not its fullscreen zoom viewport: otherwise the returning bubble's `Crop` image briefly fills the screen. The returning tile's actual outer corners (including its position in a multi-photo album) clip the shared-element overlay throughout the flight, where the album's parent clip cannot reach. Everything else keeps the plain screen transition: a container transform is a hero, and a hero on every tap stops being one (m3.material.io). **The graph must not move the two screens while that element travels**: a destination presented by a shared element is a `HeroDestination`, the `Navigator` remembers whether the step it just made was one, and the shell gives exactly that step a stationary crossfade. On **opening**, the chat remains whole beneath the photo until it lands (a one-frame exit at the end) and the viewer fades in above it over `HERO_TRAVEL_MILLIS`; this working direction is not changed for the return. On **return**, the chat is fully drawn *under* the viewer from the first frame, while the viewer fades out over the photo's travel time; keeping an opaque viewer until the last frame flashes or exposes a fullscreen copy of the image. The shared photo stays in the transition overlay, above both screens, through the landing. A slide underneath a hero puts the same picture on two paths at once; every other step keeps the graph's shared-axis transition. Under reduce motion, and wherever the layout is not provided (a preview, a test, a screen on its own), the modifier draws nothing and the destinations swap as they did before — the element is an enhancement, never a dependency. |


### 11.5 Device access & permissions

| ID | Rule |
| --- | --- |
| **R-PERM-1** | Runtime permissions are requested **only at the moment of use**, after an explicit user action (`rememberPermissionRequest(AppPermission.…)` in `core:ui`). Screens never prompt on open. |
| **R-PERM-2** | Before asking, the UI explains the benefit in place (e.g., the notification settings explain what a notification brings before **Allow**). After a refusal the UI offers **Open settings** (`rememberAppSettingsOpener`) instead of asking again, and the app re-checks access when it returns to the foreground. |
| **R-PERM-3** | Partial grants (approximate location, a limited photo library should one ever be read) are first-class: the feature works with what was granted and says so, and never asks again in a loop. |
| **R-PERM-4** | Every feature behind a permission keeps a **permission-free fallback** (system photo picker, document picker). The app declares **no** photo / video read permission: media is picked with the system pickers, which need none, so it stays outside the Google Play *Photo and Video Permissions* policy ([ADR 0025](docs/adr/0025-remove-recent-media-grid.md)); a feature that would need one is an ADR first. |
| **R-PERM-5** | Device capabilities are reached through domain ports (`DeviceMediaSaver`, `VoiceRecorder`) implemented per platform in `core:data`; platforms without the capability provide an `Unsupported…` implementation and the UI hides the feature. |


### 11.6 Media viewer

| ID | Rule |
| --- | --- |
| **R-VIEW-1** | The full-screen viewer shows **every photo, video, voice message and audio file of the conversation** (documents are opened in other apps instead), opened at the tapped file (`MediaViewerRoute(conversationId, clientId, position)`). Pages are a live view of the conversation's messages (`ObserveConversationMediaUseCase`), newest first in a `HorizontalPager` with `reverseLayout = true`: swiping to the right walks back in time. Older media load through `LoadOlderMessagesUseCase` as the user nears the oldest page; failures wait for the next swipe and never loop ([ADR 0008](docs/adr/0008-media-viewer.md)). |
| **R-VIEW-2** | Pages are keyed `"clientId:position"` (stable across the server's confirmation); neighbors are composed only when swiped to (`beyondViewportPageCount = 0`), and streaming URLs are fetched only for shown videos and sound pages (`ResolvePlayback`). |
| **R-VIEW-3** | Photos **and videos** zoom with **Telephoto** `Modifier.zoomable` only (pinch, double tap, one-finger zoom, mouse wheel), through the shared `rememberMediaZoom` (the video's zoom bounds are its fit box, [ADR 0031](docs/adr/0031-video-zoom-and-ios-media-playback.md)); hand-written transform gestures are not used. Rotation is view-only (the file is never changed). |
| **R-VIEW-4** | The chrome follows other messengers: a top bar with back, the sender ("You" or the peer) and the sent day and time, and an overflow menu with **Save**, **Share** (where the platform has a share sheet), **Rotate** (photos and videos only) and **Delete** (stored messages only); a **Reply** field for active messages. A tap toggles the chrome. The viewer is always dark. The chrome is floating tinted glass over the pages, which are the viewer's own backdrop source (never the chrome itself): round `MetoGlassIconButton`s for back and the menu, the sender and time in a glass pill, and the reply `MetoMessageField`, all tinted with `MetoGlassDefaults.chromeTint`; no gradient scrims. |
| **R-VIEW-5** | Saving goes through the `DeviceMediaSaver` port (FileKit gallery APIs in `core:data`) with `AppPermission.SaveMedia`, asked for at the moment of use (needed only on Android 9 and older and on iOS, add-only). Deleting an album photo deletes the whole message, and the dialog says so. |
| **R-VIEW-6** | Voice messages and audio files are opened in the viewer **only from the long-press actions** (**Open in full screen**); tapping their bubble keeps playing them in place. A sound page shows what it is (voice or file name), a waveform (voice) or seek bar (file), the position and length, and a large play button. It **never plays by itself**, has its own player (the chat's player is unaffected), and pauses when swiped away or when the app goes to the background ([ADR 0009](docs/adr/0009-audio-file-messages.md)). |
| **R-VIEW-7** | Sound is saved with a **"Save as" dialog** (FileKit `rememberFileSaverLauncher`, `SaveFileAs.kt`) on every platform, where the user picks the folder and name: there is no music gallery to add it to, so no permission is asked. Audio files keep the name they were sent with; voice messages are named `MetoChat-<date>-<time>.<ext>`. |
| **R-VIEW-8** | The video seek bar's position is the **app's** (`VideoPlayback`, [ADR 0027](docs/adr/0027-live-video-scrubbing.md)), read from the player's clock every frame while it plays and from `onPlaybackEnded` at the end — never the player's own slider state (`sliderPos`, `userDragging`, `seekStart`, `seekFinished`), which goes stale or freezes. A finger owns the position while it holds the bar; after a seek the position stays the finger's until the player's clock has changed from its pre-seek value (no windows, no timeouts). Scrubbing is live: while a finger holds the bar the video is paused and seeked to the bar at most every 100ms (never on a tap, which seeks once on release) and plays on when the finger lifts unless it left the video at its end (except where seeks land before their target — the desktop player's keyframe seeks, `videoSeeksAreExact` — and there is room to play on from). An ended video is played from its start by `VideoPlayback.play` on every platform (the desktop player stays at the end by itself). A `window` (the kept part of a trimmed video, [ADR 0028](docs/adr/0028-video-tools.md)) confines playback — past its end or before its start the video goes to its start, under a `Looping` owner that hands the bar back only when the clock reads inside the window — and the controls show the `shown` values, mapped onto the window. The caption under the bar is the bar's position. The poster covers the player only until the video has first played, and the loading spinner shows only after 400ms of loading, so a seek never flashes either. |
| **R-VIEW-9** | Each page fits the media **inside the area the system bars leave** (the window minus the status bar and the navigation bar), so a screenshot, a screen recording or a portrait video — media shaped like the screen — opens **whole**, with black above and below, instead of hiding its first and last rows behind the bars (the pages themselves stay full-bleed, and the hero still travels to the exact rectangle the media ends in). The chrome and the keyboard are **not** subtracted: tapping the chrome away or opening the reply field never resizes the media ([ADR 0062](docs/adr/0062-media-fits-the-safe-area.md)). |
| **R-VIEW-10** | A page **never hides its media**: Telephoto is always given the rectangle the page draws (`mediaContentLocation` over `fittedPhotoSize`) and never an `Unspecified` or empty location — which the library answers with a **zero scale** — so a photo or a video whose dimensions are unknown draws as the page's square until they arrive, and its zoom bounds and the shared element's resting rectangle are that same box. A photo that is still loading shows a spinner after 400ms and one that failed says **This photo can't be shown.**, as a video page already did ([ADR 0063](docs/adr/0063-media-viewer-black-page.md)). |
| **R-VIEW-11** | The viewer opens **the copy on this device**: every page is resolved through the app-scoped `MediaDownloads` (`displayed(source)`) — photos and video posters alike — so a file the app has downloaded is a file read, never a second fetch from Storage; a file that is not on the device is fetched by Coil as before ([ADR 0063](docs/adr/0063-media-viewer-black-page.md) §4). |
| **R-VIEW-12** | The viewer **leaves the way a phone's photo viewer does**: a drag down moves the page with the finger (shrinking and fading to 40 % of the travel) and releasing past 96 dp or with a 1200 dp/s flick closes it; a drag that starts inside the reply field, and any drag the zoom or the pager consumed, never does. iOS's edge-swipe back is **not** used here: horizontal drags are the pager's ([ADR 0066](docs/adr/0066-media-viewer-platform-polish.md) §2). |
| **R-VIEW-13** | Every platform's own chrome matches the viewer: `SystemBarsEffect` is a real effect on **iOS** too (a `WindowBarStack` of the surfaces on screen, `overrideUserInterfaceStyle` on the windows), so a black viewer gets white status bar glyphs and home indicator over a light chat, and closing it puts them back. Android keeps `isAppearanceLightStatusBars` ([ADR 0066](docs/adr/0066-media-viewer-platform-polish.md) §1). |
| **R-VIEW-14** | A page whose streaming URL **could not be fetched says why** (`MediaPlaybackFailure`: network, missing object, anything else) and is **asked again** — by tapping the message and by itself when the network returns. A failure is never cached for the life of the viewer, and a URL that resolved is never fetched twice ([ADR 0066](docs/adr/0066-media-viewer-platform-polish.md) §4). |
| **R-VIEW-15** | Playing a video **keeps the screen on** (`KeepScreenOnEffect`: `keepScreenOn` / `idleTimerDisabled`) and, on iOS, plays its sound through a **playback audio session**, so the Ring/Silent switch does not silence it and an interruption (a call) pauses it instead of mixing. The session is given back when the video pauses ([ADR 0066](docs/adr/0066-media-viewer-platform-polish.md) §3). |
| **R-VIEW-16** | A photo page draws a **stand-in decode at half the size it is drawn**, under the sharp 2048-px copy, so a page that was already on screen in the chat has pixels on its first frame; the sharp copy crossfades in. The stand-in is skipped when the drawn size is not yet known, because an unsized request decodes the file whole ([ADR 0066](docs/adr/0066-media-viewer-platform-polish.md) §5). |
| **R-VIEW-17** | A video is drawn **the way its track asks**: a platform that draws the frames itself turns them by `preferredTransform`'s quarter turns; the box and the zoom bounds come from the same **display** size (`videoDisplaySize` — the stored size turned by the transform), read once per item, not per frame. A player that draws upright itself (Android, the desktop) reports `null` and falls back to `metadata` ([ADR 0066](docs/adr/0066-media-viewer-platform-polish.md) §7). |
| **R-VIEW-18** | A photo page **decodes for the size it draws**: the loader is asked for `viewerDecodeEdge(viewport long edge)` — 2× the drawn edge, never past `MessageLimits.MAX_IMAGE_DIMENSION`, never under 640 px, snapped to a 64 px step so a resized window reuses one cache entry per step — and the answer comes from the **viewport**, not from the photo's own size, so the photo's dimensions landing does not trigger a second decode ([ADR 0066](docs/adr/0066-media-viewer-platform-polish.md) §8). |
| **R-VIEW-19** | **Every viewer page says its place**: photo and video pages carry the position in the image's `contentDescription`, and the audio page states it on the page itself (`chat_media_voice_with_position` / `chat_media_audio_with_position`, falling back to `media_viewer_voice` / `media_viewer_audio` outside a pager) ([ADR 0066](docs/adr/0066-media-viewer-platform-polish.md) §9). |

### 11.7 Feedback & haptics

> Every user action gets an answer the user can perceive: the screen changes, a toast reports the outcome, or the hand feels it. Haptics are reserved for what the eyes may miss; they never decorate ordinary taps.

| ID | Rule |
| --- | --- |
| **R-FB-1** | Haptics go through **`MetoHaptics`** (`rememberMetoHaptics()`, `core:designsystem/haptics`). It names *what happened* and maps it to Android's haptic constants (which follow the system touch-feedback setting) and iOS's feedback generators. Feature modules MUST NOT call `LocalHapticFeedback` / `HapticFeedbackType` directly. |
| **R-FB-2** | The vocabulary: `longPress()` (a long press opened something), `thresholdReached()` (a drag passed the point where letting go acts), `started()` / `discarded()` (voice recording begins / is thrown away), `toggled(isOn)` (a reaction given or taken back), `success()` / `error()` (the outcome of an explicit action). Outcomes arriving together are felt once. **No haptics** on plain taps, sending, tab switches, scrolling, selection in grids or navigation. `combinedClickable`'s built-in long-press haptic is kept. |
| **R-FB-3** | Toasts state their **`MetoToastKind`**: `Info` (neutral), `Success` (an explicit action succeeded: a check icon and the success haptic) or `Error` (a failure: an error icon, the error haptic, and it stays longer). Every effect that reports a failure is shown as `Error`. The haptic is played by `MetoToastHost`, never by the caller. A toast is never hidden under a modal sheet: the sheet (`MetoGlassModalBottomSheet`) hosts the toasts of the layer it covers (`LocalMetoToastState`) over its own bottom edge while it is open, and the topmost host alone shows and plays a toast (R-COMP-43). |
| **R-FB-4** | Inline errors are felt and heard: `MetoErrorBanner` and the field error line (`MetoTextField`, `MetoPasswordField`) play the error haptic when a new error appears (not when a screen is restored with one) and are polite live regions for screen readers. |
| **R-FB-5** | Do not repeat the platform: where the system already confirms something (the Android 13+ clipboard preview, `showsSystemCopyConfirmation`), only the haptic is played. |
| **R-FB-6** | Every action is safe against double taps: sheets act once while they close, and one-shot sends are guarded in the ViewModel (a second tap while the screen closes does nothing). |
| **R-FB-7** | Flows end where the user meant to go: creating a chat opens it (the sheet is replaced by the chat), back during a recording discards the recording before it leaves the chat, a search hides the keyboard so the result is visible, on iOS (which has no system keyboard dismissal) **every text field carries its own way out**: a keyboard-down button in the field's end cap while it is being typed in — in the chat, the search bars, the forms, the sheets and the pickers alike — and nothing takes a tap or a drag for it ([ADR 0061](docs/adr/0061-keyboard-dismissal.md)), and destructive or costly actions (delete, log out) are confirmed in a dialog. |
| **R-FB-8** | Platform conventions are kept: tapping the current bottom-bar tab scrolls its list to the top (`OnTabReselected`, `core:ui`); on desktop, Enter sends a message and Shift+Enter starts a new line. Empty states say what to do next and offer the action. |

### 11.8 Notifications

> One message announces itself **once**, on the surface that can actually reach the user, and a tap always lands in the same place.

| ID | Rule |
| --- | --- |
| **R-NOTIF-1** | One announcement, one surface, never two: Android and iOS announce through their OS push channel; Desktop announces through the **in-app banner while its window is focused** and through a **native OS notification while it is not** (system tray, [ADR 0042](docs/adr/0042-desktop-os-notifications.md)). A platform that gains a surface must lose the other one for the same message. |
| **R-NOTIF-2** | Which messages are announced stays in `InAppNotificationDecider` (own messages, silence, switches, the conversation on screen, freshness, mentions — ADR 0013/0040), and the wording stays in the UI: every surface reads it from `InAppNotification.toNotificationCopy()` (`core:ui`). A notification never carries a sentence built anywhere else. |
| **R-NOTIF-3** | A notification tap opens the deep link a push would carry (`metochat://chat/<id>`, R-NAV-13) through `handleDeepLink`, so the back stack behind the chat is the app's own. The link is taken at the moment of the tap, never left pending for a notification the user ignored. |
| **R-NOTIF-4** | The surface is chosen in `commonMain` UI from `observeDesktopWindowFocus()`; the platform work stays behind the `DesktopNotificationService` port (`core:data`, `expect`/`actual`). A platform that already has an OS channel binds the `Unsupported…` implementation, and `commonMain` never references AWT/Swing. |
| **R-NOTIF-5** | The **message previews** switch is honoured by `InAppNotificationDecider`, so every surface — banner, native notification, any future one — shows the *kind* of message instead of its text when previews are off. A surface that renders text the user switched off makes the settings screen a lie. |
| **R-NOTIF-6** | The desktop tray offers **Open** and **Quit**; its labels are UI strings from `composeResources` (resolved by the shell, because the menu is drawn outside a composition), and the quit action is handed in by `:desktopApp`, which owns the window and the process. |

---


### 11.9 Home-screen widgets

> A widget is a **separate process**. It never reaches Koin, Room, Supabase, Compose Resources or
> the shared image loader; it only reads a small, app-private snapshot (ADR 0049).

| ID | Rule |
| --- | --- |
| **R-WIDGET-1** | `WidgetSnapshot` is the only payload. `core:data` publishes it from Room (R-OFF-1) through `WidgetSnapshotSink`; `WidgetReloader` asks the OS to redraw **after** a successful write. No `println`, no `!!`, no swallowed `CancellationException`. |
| **R-WIDGET-2** | Sign-out writes the explicit `WidgetSnapshot.SignedOut`; it must never delete `snapshot.json`. A missing file means "never published" — a different native empty state. |
| **R-WIDGET-3** | A message id is **never** part of a `NavKey`. Widget deep links hand it to the ephemeral `PendingMessageJump` port, consumed once by `feature:chat:impl` through `ChatOpenIntents` (R-NAV-3). |
| **R-WIDGET-4** | The snapshot honours a **fresh server-confirmed** "show previews" switch and `ThemePreference`; unconfirmed/offline at publish time means no message text. Archived chats and own incoming-feed messages are excluded. A sealed row may appear as generic metadata, or as locally opened text only after the chat/timeline trust checks; the **entire signed-in snapshot must be AES-GCM encrypted** with a device-only Android Keystore / iOS shared Keychain widget key before entering a file (especially the iOS App Group). No E2EE identity or sender key is shared with WidgetKit. A widget instance may hide more, never show more; sign-out overwrites the file and invalidates the widget key. |
| **R-WIDGET-5** | Deep-link shape, file names, App Group id, refresh action and all limits live in `WidgetContract`. Native Swift/Android literals mirror them with a cross-reference comment; `scripts/verify-widgets.sh` enforces the agreement. |
| **R-WIDGET-6** | Avatar downloads are HTTPS-only, size-capped and streamed; file names are validated before reading. JSON/bitmap decoding happens on an IO dispatcher, and decoded avatars are downsampled and cached. |
| **R-WIDGET-7** | Options (scope, previews, unread-only, theme) belong to the **widget instance**, not to the snapshot. Android uses a configuration Activity + per-id `SharedPreferences`; iOS uses `AppIntentConfiguration`. Deleting a widget removes its settings and page index. |
| **R-WIDGET-8** | Native widgets ship real picker previews (`previewImage`, `previewLayout` on API 31+, SwiftUI placeholders), content descriptions, and the release checklist at `docs/qa/home-screen-widgets-release-checklist.md`. |

### 11.10 Locally decrypted push previews (ADR 0050)

`send-push` cannot read an E2EE row, so its OS notification is generic. A data-only push may be
opened **on the device** before it is posted; the server is never given the plaintext. These rules
apply to every platform that implements that step (Android in phase 1, an iOS Notification Service
Extension in the separate phase 2).

| Rule | Requirement |
|---|---|
| **R-PUSH-1** | Plaintext never goes to the server: no new RPC, Edge Function field, analytics event or log line carries the opened text. The server keeps its generic sealed-row wording and never attaches a sealed file. |
| **R-PUSH-2** | Opened **notification** plaintext is never persisted: not in Room, an app-owned file, a `PendingIntent` extra, a shortcut or an app-owned `Bundle`. It is passed to the OS notification poster (whose visible notification necessarily contains it); sign-out/dismissal keep existing cleanup. Device-encrypted *widget* snapshots are governed separately by R-WIDGET-4. |
| **R-PUSH-3** | `preview_enabled` is honoured on the server **and** on the device. The device uses `NotificationRepository.confirmedPreferences()` — a fresh server answer — not the in-memory defaults of a freshly started push process or a mirror changed on another device. An unconfirmed, failed or timed-out read means off. |
| **R-PUSH-4** | Opening a pushed row reuses the chat's own path: pinned direct peer keys **or** the group's pinned epoch key plus independent sender signature, the `SealedContent` conversation/client-id binding, and a check that the row's conversation equals the push's conversation. A tampered or moved row cannot inject text. |
| **R-PUSH-5** | Every wait is bounded and every failure is a fallback to the server's wording, not an error: unsigned-in, offline, Koin missing, stale preference, missing row, sync timeout, wrong key, unsupported kind. No `!!`, no `println`, no swallowed `CancellationException`, no PII in Kermit lines. |
| **R-PUSH-6** | Redeploying `send-push` uses `scripts/bundle-send-push.sh` (pinned esbuild, recorded hashes); the live version and its E2EE markers are verified after every deploy. iOS `mutable-content` and the NSE target belong to phase 2, never to an Android change. |

## 12. Performance & Recomposition Rules

> Performance is not a "we'll look at it later" topic; it is checked in every PR.

### 12.1 Stability

| Rule | Description |
| --- | --- |
| **R-PERF-1** | Strong Skipping Mode is enabled (Kotlin 2.x default); disabling it is **forbidden**. |
| **R-PERF-2** | A Compose Compiler **stability configuration file** (`compose-stability.conf`) is applied to all Compose modules through the convention plugin; `kotlin.time.Instant`, ID value classes, etc. are declared stable there. |
| **R-PERF-3** | `List`, `Map`, `Set`, `MutableState`, ViewModels, and `Flow` MUST NOT be passed as composable parameters; use `ImmutableList` and `@Immutable` models. |
| **R-PERF-4** | In the `*-classes.txt` output of the Compose Compiler reports (`-PcomposeCompilerReports=true`), **all UI models MUST be `stable`**; in `*-composables.txt`, screen composables MUST be `restartable skippable`. |

### 12.2 Keeping recomposition to a minimum

| Rule | Description |
| --- | --- |
| **R-PERF-5** | State is **read as late as possible**. Frequently changing values (scroll offset, animations) are read in lambda-based modifiers: `Modifier.offset { }`, `Modifier.graphicsLayer { }`, `Modifier.drawBehind { }`. |
| **R-PERF-6** | Values derived from state that change less often are computed with `derivedStateOf` (e.g. `showScrollToBottom = listState.firstVisibleItemIndex > 3`). |
| **R-PERF-7** | `LazyColumn`/`LazyRow` items MUST have a **`key`** (stable ID) and a **`contentType`**. The message list is rendered with `reverseLayout = true`. |
| **R-PERF-8** | Expensive computations (date formatting, grouping) MUST NOT run inside composables; they run in the ViewModel or mapper and are placed into the UI model as ready-to-display strings. |
| **R-PERF-9** | Lambdas referencing the ViewModel are passed as method references (`viewModel::onAction`) to avoid allocating new lambdas on every recomposition. |
| **R-PERF-10** | The message input field is held with `rememberTextFieldState()`; **keystrokes MUST NOT be written into ViewModel state**. Typing events are produced with `snapshotFlow { state.text }` + `debounce`. |
| **R-PERF-11** | Backwards writes (writing to state during composition) are **forbidden**. |
| **R-PERF-12** | Large screens are split into small, independently skippable composables; a change in one area must not recompose the whole screen. |

### 12.3 Measurable targets

| Scenario | Target |
| --- | --- |
| A new message arrives | Only the **new item** and the list container recompose; existing message items: **0** recompositions |
| Typing a message | Only the input field recomposes; message list: **0** recompositions |
| The "typing…" indicator changes | Only the indicator composable recomposes |
| Scrolling the conversation list | Jank-free (frame time < 16 ms @60Hz, < 8 ms @120Hz) |
| Cold start (Android, mid-range device) | < 1.5 s to first meaningful frame |

Verification tools: Android Studio **Layout Inspector (recomposition counts)**, Compose Compiler reports, **Macrobenchmark** (`:benchmark` module), and **Baseline Profiles** (`:baselineprofile` module). R8 (`isMinifyEnabled = true`) is enabled in release builds.

---

## 13. Coroutines, Flow & Error Handling

- `GlobalScope` is **forbidden**. Use `viewModelScope` in ViewModels and an injected `CoroutineScope`/`DispatcherProvider` in the data layer.
- Dispatchers MUST NOT be hard-coded; a `DispatcherProvider` is injected via Koin (swappable in tests).
- Repositories return **suspend functions** (one-shot) or **`Flow`** (streams); no `LiveData`/callbacks.
- Errors are caught in the data layer and propagated to the domain as `Result<T>` (or the project-specific `AppResult<T, AppError>`). `AppError` is a `@Serializable sealed interface` (Network, Unauthorized, NotFound, Unknown…).
- `CancellationException` MUST **never** be swallowed; it is rethrown wherever `runCatching` is used (a `suspendRunCatching` helper lives in `core:common`).
- Screen state streams that combine into a `UiState` are **`StateFlow`s** (`stateIn(…, WhileSubscribed(5_000), initial)`), never `onStart { emit(empty) }`: when the streams restart after the screen was away (another destination, app in the background), the screen keeps its last content instead of flashing a loading state, which would also recreate lists and lose their positions.
- Lists keep the user's position when the screen comes back: the `LazyListState` and any "already handled" markers used by auto-scroll effects (e.g. `MessageListFollowState`, the newest message already followed) are hoisted to the screen and saved with `rememberSaveable`. Effects react to **changes** only, never to the screen entering composition again.
- Logging uses Kermit; `println` is **forbidden**. Personal data (message content, emails, tokens) MUST NOT be logged. All log messages are English.

---

## 14. Testing Strategy

| Level | Scope | Tools | Location |
| --- | --- | --- | --- |
| Unit | Use cases, mappers, ViewModels | `kotlin-test`, `kotlinx-coroutines-test`, Turbine | `commonTest` |
| DI | Koin graph | `koin-test` (`verify()`) | `:shared` `commonTest` |
| Data | Repositories (with fake data sources) | Fakes (`core:testing`) | `core:data` `commonTest` |
| UI | Composable behavior | Compose Multiplatform UI Test (`runComposeUiTest`) | `commonTest` / `jvmTest` |
| Performance | Startup, scrolling | Macrobenchmark | `:benchmark` |

- **Fake** implementations are preferred over mocking libraries (KMP compatibility and readability).
- Minimum coverage (Kover): **80%** for `core:domain` and `core:data`, **70%** for ViewModels.
- Every bug fix includes a regression test.
- Test naming: `` `function_condition_expectedResult`() `` or a backticked English sentence (`` `emits error effect when sending a message fails`() ``).

---

## 15. Code Quality & Static Analysis

- **Detekt** + **Compose Rules** (`io.nlopez.compose.rules:detekt`) run on all modules; warnings are errors (`maxIssues: 0`).
- **ktlint** (via Spotless) enforces the official Kotlin style (`kotlin.code.style=official`).
- Every `@Suppress` MUST be accompanied by an English justification comment.
- Public APIs are declared in `explicitApi()` mode (MUST for core modules); classes in feature `impl` modules are `internal` by default.
- The `!!` operator is **forbidden** (except in tests).
- TODOs MUST reference an issue number: `// TODO(#42): …`.

---

## 16. Professional Development Process

### 16.1 Git workflow

- Main branch: `main` (always buildable and releasable).
- Working branches: `feature/<short-description>`, `fix/<short-description>`, `chore/<…>`, `refactor/<…>` — in English.
- Direct pushes to `main` are **forbidden**; all changes come through PRs and require at least **1 approval** + green CI.
- Merge strategy: **squash merge**.

### 16.2 Commit messages — Conventional Commits (English)

```
<type>(<scope>): <short description>

feat(chat): add read receipts
fix(auth): prevent session loss after token refresh
refactor(core-data): extract message mapper
perf(conversations): add contentType to list items
test(chat): cover ChatViewModel send flow
docs: update PROJECT_RULES
chore(deps): bump supabase-bom
```

### 16.3 Continuous integration (GitHub Actions)

Runs on every PR, in order; if any step fails, merging is blocked:

1. `./gradlew spotlessCheck detekt`
2. `./gradlew :shared:allTests` and the `allTests` task of every module
3. `./gradlew koverVerify`
4. `./gradlew :androidApp:assembleDebug :desktopApp:packageDistributionForCurrentOS`
5. iOS: `./gradlew :shared:linkDebugFrameworkIosSimulatorArm64` (macOS runner)
6. Compose Compiler stability report check (warn on any unstable UI model)

**No workflow runs today** — this repository has no `.github/` directory. Steps 1 and 3 also name
tasks (`spotlessCheck`, `detekt`, `koverVerify`) that this build does not apply yet; wiring the
pipeline is repository-level work, not part of any one feature.

**When a build dies with `Java heap space`,** the fix is decided by *which* JVM ran out — the three
are configured separately in `gradle.properties` and raising the wrong one changes nothing:

| Failing task | JVM that ran out | Property |
| --- | --- | --- |
| `:shared:linkDebug/ReleaseFrameworkIos*`, `linkPod*`, `embedAndSignAppleFrameworkForXcode` (the stack shows `org.jetbrains.kotlin.backend.konan…`, `DevirtualizationAnalysis`, `CallGraphBuilder`, LTO) | Kotlin/Native (`konan`) compiler — forked, or inside the Gradle daemon when it is not | `kotlin.native.jvmArgs`, otherwise `org.gradle.jvmargs` |
| `compile*Kotlin…`, `ksp*` | Kotlin compile daemon | `kotlin.daemon.jvmargs` |
| Gradle itself, e.g. configuration or a `--no-daemon` run | Gradle daemon | `org.gradle.jvmargs` |

A max heap is a ceiling, not a reservation, so a larger `-Xmx` costs nothing on a machine with free
RAM; on 8 GB or less, lower `org.gradle.workers.max` instead of taking heap away. Release links are
the expensive case (LTO optimizes every module together) — link Debug while developing.
`-XX:+HeapDumpOnOutOfMemoryError` MUST NOT be committed: E2EE plaintext lives only in memory
(ADR 0048) and a heap dump writes it to disk.

### 16.4 Versioning & releases

- **Semantic Versioning** (`MAJOR.MINOR.PATCH`); `versionCode` is incremented automatically by CI.
- `CHANGELOG.md` is updated for every release (Keep a Changelog format).
- Dependency updates arrive as weekly PRs via Renovate/Dependabot.

### 16.5 Documentation

- Architecture decisions are recorded as `docs/adr/NNNN-title.md`.
- Every module root contains a short `README.md` describing its purpose and public API.
- The Supabase schema and RLS policies are summarized in `supabase/README.md`.
- All documentation is written in English (see [R-LANG-6](#0-language-policy-english-only)).

### 16.6 Issue & PR templates

- `bug_report.md` and `feature_request.md` under `.github/ISSUE_TEMPLATE/`.
- `.github/pull_request_template.md` contains the checklist from [section 18](#18-pr-checklist-definition-of-done).

---

## 17. Security

- Secrets (`local.properties`, keystores, `google-services.json`, `.env`) are **never** committed; CI uses GitHub Secrets.
- Only the Supabase **publishable/anon** key is embedded in the client; all authorization is enforced server-side via **RLS**. Client-side checks exist for UX only.
- Session tokens are stored in the platform's secure storage (Android: EncryptedSharedPreferences/DataStore + Keystore, iOS: Keychain) — the supabase-kt `SessionManager` is customized accordingly.
- User input (messages, profile fields) is validated server-side with length/format constraints (`CHECK` constraints).
- R8/obfuscation is enabled in release builds; logs contain no personal data.
- A private relationship decision (a block, a mute, hidden presence) is **never disclosed by its
  reason**: a refused action is reported to the acting user with exactly the same generic failure
  wording as an unexplained error, and the specific reason is written only to an English, PII-free
  Kermit line. A dedicated user-facing string — however generic its wording — is a differential
  oracle and is forbidden ([ADR 0029 §3](docs/adr/0029-contact-info.md)).

---

## 18. PR Checklist (Definition of Done)

The following list must be ticked in every PR description:

**Language**
- [ ] All code, comments, strings, logs, tests, commit messages, and the PR description are in English (R-LANG-*).

**Architecture**
- [ ] Module dependency rules (R-MOD-*) are respected; feature `impl` modules do not depend on each other.
- [ ] Supabase is used only inside `core:network`/`core:data`; Room only inside `core:database`/`core:data`.
- [ ] New growing lists are keyset-paginated (R-PAGE-*) and offline first (R-OFF-*); database schema changes touching the outbox ship a migration.
- [ ] New dependencies were added through `libs.versions.toml` and are KMP-compatible.

**Data classes**
- [ ] All new `data class`/`data object` types are `@Serializable`.
- [ ] All properties are `val`; UI models are `@Immutable` and use `ImmutableList`.
- [ ] DTO / domain / UI models are separate (SRP); mappings live in mappers (OCP).
- [ ] The SOLID review questions (section 6.2) were checked.

**Navigation**
- [ ] New routes are `@Serializable` `NavKey`s in the corresponding `:api` module.
- [ ] Routes carry only IDs/primitives.
- [ ] Routes are registered in the polymorphic `SerializersModule`.
- [ ] Screens don't see the `Navigator`; navigation happens through lambdas.

**UI & performance**
- [ ] `collectAsStateWithLifecycle` is used.
- [ ] Lazy lists have `key` and `contentType`; paginated lists use `LoadMoreNearEnd` + `LoadMoreFooter` and stop autoloading after a failure.
- [ ] No new unstable UI classes in the Compose Compiler report.
- [ ] Recomposition counts were checked with Layout Inspector (section 12.3 targets).
- [ ] No hard-coded text/colors/dimensions; Compose Resources and theme tokens are used.
- [ ] Light/dark `@Preview`s were added.
- [ ] New/changed reusable components follow `core/designsystem/COMPONENT_RULES.md` (R-COMP-*), including its Definition of Done; feature modules use the design-system component instead of a local re-implementation.
- [ ] The design system was searched before any UI was written (R-COMP-55): existing components and their slots are used, no Material widget appears in a feature — directly or behind a local wrapper — and a genuinely new component is justified in the PR.
- [ ] Visible state changes are animated with `MaterialTheme.motionScheme` specs and do not replay on scroll (R-MOT-*).
- [ ] Permissions are asked at the moment of use, with an explanation, a settings path after refusal, and a permission-free fallback (R-PERM-*).
- [ ] Actions give perceivable feedback through `MetoHaptics` and typed toasts (`MetoToastKind`), are safe against double taps, and follow platform conventions (R-FB-*).

**Privacy**
- [ ] No user-facing string or effect reveals a private relationship decision (section 17): a refused action reuses the generic failure copy, and the specific reason appears only in a PII-free diagnostic log.

**Quality**
- [ ] Unit tests were added/updated; `allTests` is green.
- [ ] `spotlessCheck` and `detekt` are clean.
- [ ] Builds on Android, iOS, and Desktop.
- [ ] ADR / README / CHANGELOG updated if needed.
- [ ] Supabase schema changes include a migration + RLS policy.
