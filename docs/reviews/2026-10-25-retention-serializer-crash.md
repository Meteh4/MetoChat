<!--suppress SpellCheckingInspection -->
# Incident review — iOS crash on the retention screen (`RetentionRunLogDto`)

- **Date:** 2026-10-25 · **Branch:** `arena/f60a8c8b-metochat`
- **Symptom:** `kotlinx.serialization.SerializationException: Serializer for class
  'RetentionRunLogDto' is not found`, uncaught in a `StandaloneCoroutine` on
  `Dispatchers.Main.immediate`, terminating the iOS app when the retention screen opened.
- **Stack anchor:** `io.github.jan.supabase.serializer.KotlinXSerializer#decode(KType, String)` →
  `RetentionJobRepositoryImpl.observeRetentionRuns$1.invokeSuspend`.

## 1. Root cause

`core:data/.../RetentionJobRepositoryImpl.kt` declared its own private DTO:

```kotlin
private data class RetentionRunLogDto( ... )   // no @Serializable
```

and read it with `supabase.postgrest.from("retention_run_log")…decodeList<RetentionRunLogDto>()`.
`decodeList<T>()` → `KotlinXSerializer.decode(typeInfo<T>(), body)` →
`SerializersModule.serializer(KType)`. That lookup needs the serializer the
**kotlinx.serialization compiler plugin** generates for `@Serializable` classes. On Kotlin/Native
there is no reflection fallback: the lookup ends in
`platformSpecificSerializerNotRegistered`, exactly as the stack trace shows. It is a platform
difference, not a network error — the HTTP response was already in hand.

This DTO was the **only** type passed to a Supabase `decode*<T>()` / `upsert(value)` boundary in
the entire repository without `@Serializable`. Every one of the other 13 network DTOs is public,
`@Serializable`, lives in `core:network/.../dto`, uses `@SerialName` and camelCase, and has
defaults for nullable columns. The retention DTO had been written ad hoc inside the repository,
which is why it escaped review. It also broke `R-DC-1` (`@Serializable`), `R-DC-5`
(`@SerialName`), `R-DC-6` (defaults), `R-DC-7` (`toDomain()` inside the data class) and
`R-DC-10` (timestamps as `String`).

**Why it crashed instead of showing an error:** `observeRetentionRuns()` was a bare `flow { }` with
no `try/catch`. `RetentionViewModel` calls `.first()` in both `init` and `refresh()` inside
`viewModelScope.launch` with no handler, so any exception — serialization, offline, RLS — became an
uncaught coroutine exception and killed the process.

## 2. Fix

| Change | File |
| --- | --- |
| New public `@Serializable` DTO with `@SerialName`, typed `kotlin.time.Instant` via `InstantIso8601Serializer`, and defaults for nullable/optional columns. | `core:network/.../message/dto/RetentionRunLogDto.kt` |
| Mapping extracted out of the DTO. | `core:data/.../message/RetentionRunLogMapper.kt` |
| Repository uses the shared DTO; both RPC paths go through `suspendRunCatching` (cancellation is rethrown). A failed audit read logs an English warning and emits an empty history instead of crashing. | `core:data/.../message/RetentionJobRepositoryImpl.kt` |
| Regression tests: decode real PostgREST payloads with the exact `SupabaseJson` installed as the client's `defaultSerializer`; mapper round-trip. | `core:network/.../RetentionRunLogDtoTest.kt`, `core:data/.../RetentionRunLogMapperTest.kt` |
| `R-DC-1` now states the Kotlin/Native consequence and requires a decode test for every new network DTO. | `PROJECT_RULES.md` |

No migration, RLS change, new dependency, UI string or composable was needed.

## 3. Verification

Static checks pass: brace/paren/bracket balance, import-usage scan, no stale references to the old
private DTO, and the DTO field set matches the eight columns selected and the
`20261108120000_retention_job.sql` table (`finished_at` / `error_message` nullable, counters
`NOT NULL DEFAULT 0`). **No JDK/Gradle exists in this sandbox**, so CI must run:

1. `./gradlew :core:network:jvmTest :core:data:jvmTest` — the decode tests resolve the serializer
   through `serializer(typeOf<T>())`, the exact failing path.
2. `./gradlew :core:network:iosSimulatorArm64Test` (macOS runner) — confirms the Kotlin/Native
   lookup that produced the original stack trace.
3. `./gradlew :shared:allTests`, `./gradlew spotlessCheck detekt`,
   `./gradlew :shared:linkDebugFrameworkIosSimulatorArm64`.

## 4. Residual items (not part of this fix)

- **Silent degradation.** On a failed audit read the screen shows an empty history with only a
  Kermit warning; the repository interface returns `Flow<List<RetentionRunLog>>` and has no error
  channel. Surfacing a retryable error would require changing the interface, the use case and the
  ViewModel — a separate UX task.
- **`R-DC-1` is not universally satisfied.** A static scan found 98 `data class` declarations
  without `@Serializable`, mostly local UI helper/state types and Room entities that never cross a
  kotlinx.serialization boundary. This audit verified every `decode*<T>()`, `upsert(value)` and
  `Json.encodeToString<T>()` target in the repo; `RetentionRunLogDto` was the only outlier.
  `core:domain` does not apply the serialization plugin, so annotating its two retention models
  would be a build-graph decision, not a one-line fix.
- **`runRetentionJob()`** still surfaces raw `Throwable.message` to the UI; it predates this crash
  and is outside its scope.
