# Build up-to-date stability check (AUDIT-072 follow-up, owner-run)

**One command, on the owner's build machine:**

```bash
bash tools/verify-build-up-to-date-stability.sh
```

It runs `:androidApp:assembleDebug` twice with no source change, compares the task counts, lists any task
the second build re-executed, checks whether any generated Compose resource file changed content or mtime,
and counts the P00-118 collector warnings. Then it prints a report block to paste back. **The agent cannot
run it**: its sandbox has no JDK, which is why a tool exists instead of a result.

---

## 1. The question, exactly

`build-logic/convention/src/main/kotlin/KmpComposeConventionPlugin.kt` rewrites the Kotlin that Compose
Multiplatform generates, in two places:

| Where | Line | Scope |
| --- | --- | --- |
| Configuration time, every build | `:74-76` | the whole `build/generated/compose/resourceGenerator/kotlin` tree of every module applying `metochat.kmp.compose` — `shared`, `core/designsystem`, `core/ui` directly, and every `feature:*:impl` through `KmpFeatureImplConventionPlugin:18` |
| `doLast` on each generator task | `:85-86`, `:99` | that task's own declared outputs |

Rewriting a task's outputs is how Gradle comes to consider that task out of date on the next build. If that
happened here, every build would re-run resource generation and recompilation forever — slow builds, log
noise, and a standing risk of the P00-118 class of defect (an upstream task deciding behaviour by reading
generated **text**). AUDIT-072 recorded this as **not measured**: the P00-118 validation build reported
"426 tasks: 102 executed, 324 up-to-date", which argues against wholesale churn but says nothing about a
second, no-change build.

## 2. What is already known statically — and why it is still not an answer

Reading the post-processor rather than assuming it produced one new finding, recorded here because
AUDIT-072 did not have it:

- **The write is guarded.** `:127-128` writes a file only `if (updated != original)`. So once a generated
  file has been rewritten, a later pass computes the same text and touches nothing — no write, no new
  mtime, nothing for Gradle's up-to-date check to notice.
- **The suppression header round-trips exactly.** `:106` strips an existing `@file:Suppress(…)` with a
  non-greedy match up to the first `)`, and `:107` re-adds a canonical header that contains no nested
  parenthesis, so strip-then-add is a fixed point: pass two produces byte-identical output.
- **The three surviving rewrites are idempotent by construction**: `` .`impl`. `` → `.impl.` cannot match
  twice; `map.put(a, b)` → `map[a] = b` no longer matches the `put(` regex; `"composeResources/x" + path` →
  `"composeResources/x$path"` no longer matches the concatenation regex.
- **The declared input is stable**: `inputs.property("suppressGeneratedIdeWarnings", 19)` at `:85` changes
  only when someone edits that number, which invalidates the generator tasks once, deliberately.

So churn is *unlikely*. That is an argument, not a measurement, and the whole point of AUDIT-072's open item
is that the difference matters: the argument covers the code paths read here, and says nothing about
Gradle's own snapshotting, the configuration cache, other plugins, or a task whose inputs include something
this rewrite touches indirectly.

## 3. What the tool measures, and what each verdict means

| Verdict | Condition | Meaning |
| --- | --- | --- |
| **PASS** | build 2 executed **0** tasks, no generated file changed content or mtime, 0 collector warnings | up-to-date stability measured; AUDIT-072's open item closes on this |
| **CHURN** | build 2 executed tasks, build 3 executed **0** | one-time churn that converges — usually an input that changed once (a bumped `inputs.property`, a regenerated `build-logic` jar). Record the task names |
| **PASS_WITH_ACCEPTED_FLOOR** | builds 2 **and** 3 executed **only** the 25 accepted-floor instances (§8.6), no generated-file change, 0 collector warnings | the permanent Kotlin-plugin floor and nothing else. Exit 0. A warning or a rewrite still outranks it |
| **DOES NOT CONVERGE** | builds 2 **and** 3 executed tasks | the task graph never settles. The tool then groups the executed tasks by name and classifies them (§8): a floor made only of the Kotlin plugin's per-module diagnostics hook is upstream and by design; anything else is a real defect localised by the listed names. Record first either way |
| **REGRESSION** | `is not found in the` appears in build 2 | P00-118 is back — upstream is dropping resource chunks again. Different and worse than churn |
| **REWRITTEN** | Gradle reported nothing executed, yet generated files changed | outputs are being rewritten behind Gradle's back, which can invalidate the next build's check or hide a change from it |
| **INVALID** | a build failed | says nothing about stability. Build 2 is not even started if build 1 fails |

For reference, the builds already recorded in this repository: P00-118 validation
`426 tasks: 102 executed, 324 up-to-date`; P00-062 `426 tasks: 91 executed, 4 from cache, 331 up-to-date`;
P00-117 cold `426 actionable tasks: 395 executed, 18 from cache, 13 up-to-date`. The tool parses all of
these phrasings, plus a missing counter (`426 actionable tasks: 426 up-to-date` → executed 0).

## 4. Running it

**Preconditions:** the owner's Mac checkout (a JDK, `./gradlew` present), at least 6 GB free — a build here
has already failed on `No space left on device` (AUDIT-067/AUDIT-068) and the tool refuses rather than
record a second disk failure as if it were a result — and nothing else building or syncing at the same
time. A dirty working tree is allowed and recorded, but an IDE writing to the checkout *during* the run is
flagged, because it would break "no source change".

The block contains **no comments on purpose**: interactive zsh treats a pasted `#` as an argument, not a
comment, so the command aborts (see AUDIT-080). What each form does:

```bash
bash tools/verify-build-up-to-date-stability.sh
bash tools/verify-build-up-to-date-stability.sh --config-cache
bash tools/verify-build-up-to-date-stability.sh --keep-logs /tmp/p06-build-logs
bash tools/verify-build-up-to-date-stability.sh --task :shared:assembleDebug
bash tools/verify-build-up-to-date-stability.sh --self-test
```

| Form | What it is |
| --- | --- |
| no flag | the measurement |
| `--config-cache` | the project default instead (see below) |
| `--keep-logs <dir>` | keeps the raw build logs for inspection |
| `--task <task>` | measures one task path instead of the default |
| `--self-test` | parser check only, needs no JDK |

Build 1 is a warm-up and may execute anything. If the tree is already warm, both builds take a couple of
minutes; a cold build 1 took 16m 5s when it was last measured.

**Why `--no-configuration-cache` is the default.** `gradle.properties:29` sets
`org.gradle.configuration-cache=true`. With the configuration cache *reused*, the configuration-time
rewrite pass at `:74` does not run at all on the second build — the suspected cause would be disabled by
the measurement. Disabling it forces configuration on every build, which is the worst case and the honest
test, and it matches the flags used for the recorded P00-118 run so the numbers are comparable. Running both
modes is more informative than either: if churn appears only with `--no-configuration-cache`, the cause is
the configuration-time pass and not the `doLast` one.

**Send back** the block between `COPY THIS BLOCK BACK` and `END BLOCK`. It carries HEAD, dirty-path count,
platform, Java version, free disk, the task, the config-cache mode, both summary lines, the count of
distinct tasks build 2 executed, the changed-file counts, the warning counts and the verdict. If the
verdict is not PASS, also paste the executed task names the tool printed.

## 5. What was verified about the tool itself

The tool was written in an environment with no JDK, so it was verified in the two ways that environment
allows, and both are recorded rather than implied:

- **`--self-test`: 28 assertions, exit 0.** The summary-line parser is exercised against the four real
  phrasings above (including a singular `1 actionable task`, a missing `executed` counter, a failed build
  and an empty log), the executed-task-name filter against a log mixing `UP-TO-DATE`, `FROM-CACHE`,
  `NO-SOURCE`, `SKIPPED` and bare lines (including a duplicate, which must be de-duplicated), the warning
  counter, and the verdict precedence (churn is reported before a warning or rewrite count, because it
  decides whether a third build is needed).
- **A stub `gradlew` harness, six scenarios.** With a fake `java` and a fake `gradlew` that emits scripted
  logs, and two fake generated-resource directories plus a `build-logic` one that must be ignored: happy →
  PASS exit 0 with `content=0 mtime=0`; converging churn → CHURN exit 1; non-converging churn → DOES NOT
  CONVERGE exit 1; two collector warnings → REGRESSION exit 1 with `build2=2`; a file rewritten during
  build 2 → REWRITTEN exit 1 with `content=1 mtime=1`; build 1 failing → INVALID exit 1 with build 2 never
  started. The harness proves the **tool's** logic. It says nothing about the real build.

Neither check compiles anything, and no claim is made about the real task graph until the owner runs §4.

## 6. What a PASS does not establish

- Not a runtime test: no screen is exercised and no resource is read at runtime.
- Not artifact determinism: two builds producing the same task counts says nothing about APK bytes.
- Not a measurement of other targets: `:androidApp:assembleDebug` covers the Android target; iOS and
  desktop regenerate on their next build. Use `--task` to measure another one.
- Not a clean-build measurement, and deliberately so: `clean` would destroy the state whose stability is
  being measured.
- Not P00-118's acceptance, which was validated separately at `021661c` (AUDIT-071) and stays validated.
- Not evidence about any backend, migration or erasure question. Nothing here touches Supabase.

## 7. Filing the result

There is **no roadmap task** for this measurement: AUDIT-072 framed it as "a cheap owner check at any
time", so it is an audit follow-up and the task census is unchanged by this document or by the tool. When
the report comes back, it is recorded as a new audit entry in `docs/qa/e2ee-owner-handoff.md` and
AUDIT-072's boundary paragraph gets an update line pointing at it — including the verdict if it is not
PASS, since a non-PASS is a finding worth more than a PASS.

If the verdict is **DOES NOT CONVERGE**, the fix is a separate reviewed change, not an edit made in the
same breath as the measurement; migrations and build logic in this repository are changed as their own
atomic commits with their own evidence. Note that "the fix" is not necessarily in `build-logic` at all —
the first real measurement (§8) localised the floor in the Kotlin Gradle Plugin, where the available levers
are two Gradle properties rather than a code change.

---

## 8. First real measurement (owner-run, 2026-11-10): DOES NOT CONVERGE — and what it turned out to mean

The owner ran the tool on their Mac at HEAD `e228b5c5` (the commit that added it). Verbatim report block:

```
AUDIT-072 up-to-date stability, 2026-11-10 10:04 UTC
HEAD e228b5c5 | dirty 15->15 | Darwin arm64 | java openjdk version "26" 2026-03-17
task :androidApp:assembleDebug | config-cache off | free 31 GB
build1: 426 actionable tasks: 25 executed, 401 up-to-date
build2: 426 actionable tasks: 25 executed, 401 up-to-date
build3: 426 actionable tasks: 25 executed, 401 up-to-date
build2 executed task names: 25 distinct
generated files changed during build2: content=0 mtime=0
collector warnings: build1=0 build2=0
RESULT: DOES NOT CONVERGE
```

The 25 executed tasks, in all three builds, were **all** `kmpPartiallyResolvedDependenciesChecker` — one per
KMP module: `:shared`, the ten `:core:*` modules and the fourteen `:feature:*:api`/`:impl` modules. That is
exactly the 25 modules which apply a `metochat.kmp.*` convention plugin (the other two includes in
`settings.gradle.kts` are `:androidApp` and `:desktopApp`, which do not).

### 8.1 AUDIT-072's own hypothesis is refuted by this measurement

The item AUDIT-072 left open was whether rewriting generated Compose sources at configuration time and
again in a `doLast` makes the generator tasks never up-to-date. The measurement says no, three ways:

- **`content=0 mtime=0`** — across build 2, not one generated `.kt` file under any discovered Compose
  resource-generator root changed content or mtime. Ten roots were discovered and hashed.
- **`collector warnings: 0` in both builds** — the P00-118 signature (`is not found in the`) did not
  reappear, so the renamed-collector repair is still holding.
- **No generator or compile task is in the executed list.** The 25 names are all one diagnostics task;
  `generateResourceAccessors*`, `generateComposeResClass*`, `copy*ResourcesTo*` and every `compile*` task
  were up-to-date (401 of 426).

So the configuration-time rewrite pass is content-idempotent in practice, not merely in argument, and §2's
static reading of the `if (updated != original)` guard is now corroborated by a run. **This closes the item
AUDIT-072 named.** The verdict is not PASS only because the tool defines convergence as "zero executed
tasks", and there is a permanent floor of 25 — which is a different subject, and the next section is about
it.

### 8.2 The floor is upstream, and it cannot be up-to-date by construction

Read from Kotlin Gradle Plugin **v2.4.21** (this repository's `kotlin = "2.4.21"`,
`gradle/libs.versions.toml:32`), `libraries/tools/kotlin-gradle-plugin/src/common/kotlin/org/jetbrains/kotlin/gradle/plugin/diagnostics/checkers/KmpPartiallyResolvedDependenciesChecker.kt`:

- **:38-48** the task class: `@DisableCachingByDefault(because = "This task is not intended for execution")`,
  an `abstract class … : DefaultTask()` with **no `@Input`, no `@Output`, no declared properties at all**,
  whose only `@TaskAction` is `fun noop() { throw StopExecutionException() }`; `TASK_NAME =
  "kmpPartiallyResolvedDependenciesChecker"`.
- **:110-112** every `KotlinCompileTool` task is wired `dependsOn` it, which is why it appears in
  `:androidApp:assembleDebug`'s graph at all.
- **:95-105** when an Android plugin is applied (it is, in every KMP module here) the actual diagnostic work
  runs in `task.doFirst { validationProvider.get() }`, i.e. at execution time on every build, because AGP
  forbids resolving configurations before `taskGraph.whenReady`.
- **:280-281** (with the early return at **:53**) the whole checker is enabled by
  `isPartiallyResolvedDependenciesCheckerEnabled` = multiplatform extension present **and**
  `kotlinPropertiesProvider.unresolvedDependenciesDiagnostic`; the task-based ("eager") shape is chosen at
  **:67-68** by `eagerUnresolvedDependenciesDiagnostic`.

A Gradle task that declares no outputs has nothing to compare against, so it is never up-to-date and runs
every build — and this measurement corroborates that empirically rather than only doctrinally: three
consecutive no-change builds each executed exactly those 25 instances, and Gradle's own summary counted
them as `executed`, not `up-to-date`. The annotation states the intent plainly: this task *is not intended for execution* — it exists
as a graph node whose `doFirst` carries a diagnostic. **25 executed tasks per build is therefore the number
of KMP modules, not a measure of repeated work.** Nothing in `build-logic`, any module build script or this
repository's Gradle configuration produces it.

### 8.3 The two verified levers — both default `true`, neither applied here

From the same tag, `…/gradle/plugin/PropertiesProvider.kt`:

| Property (key at :853-854) | Default (:653-660) | Setting it `false` does | What it costs |
| --- | --- | --- | --- |
| `kotlin.kmp.unresolvedDependenciesDiagnostic` | `true` | `runChecks` returns before registering anything, so the task never exists | the "KMP dependency resolved only partially" diagnostic is off for the whole build — the warning that a consumed KMP library offers a subset of the targets this project compiles for |
| `kotlin.kmp.eagerUnresolvedDependenciesDiagnostic` | `true` | the task is not registered; validation is hung off `MetadataDependencyTransformationTask` instead, and is **skipped entirely for modules with an Android plugin applied** (`:118-121`) | for this project that means effectively no validation either (every KMP module has an Android target), plus reliance on metadata-transformation tasks running at all |

Either one removes the 25-task floor; neither changes what the APK contains. **This is a build-hygiene
trade-off, not a security or E2EE one**, and it is the owner's decision — nothing in this repository sets
either property, and the tool deliberately does not.

Upstream `master` (checked 2026-11-10) still declares no inputs or outputs for this task, so **a Kotlin
upgrade does not remove the floor**. What master adds is a heuristic mitigation for the eager resolution's
cost — `MAX_KMP_PROJECTS = 20`, skipping the validation *body* when a build applies the multiplatform plugin
to more than 20 projects, with a comment citing KT-89900 and, as the performance reports behind it,
KT-80117 and KT-89574. This build has 25 KMP modules, so on a future Kotlin it would get cheaper instances
and the same count of 25.

### 8.4 What the tool changed after this measurement, and what it did not

The tool's `DOES NOT CONVERGE` interpretation used to assert "that is a real defect" unconditionally. That
was an overstatement the measurement exposed, so the tool now groups executed tasks by name (module path
stripped) and classifies the group: `NONE`, `KGP_KMP_DEPENDENCIES_CHECKER_ONLY` or `MIXED`. When the class
is hook-only it prints §8.2's finding with its citations, the two levers, and an explicit statement that the
floor is not evidence of repeated compilation or resource generation; otherwise it prints the original
"real defect" wording. The classification was verified against the owner's actual 25-line task list: it
collapses to `25 kmpPartiallyResolvedDependenciesChecker` and classifies as
`KGP_KMP_DEPENDENCIES_CHECKER_ONLY`.

**Unchanged at that point, deliberately:** the verdict name, its precedence, and the exit code — a floor was
still not a PASS, because "0 executed" is the property the tool was written to measure and this build does
not have it. §8.6 records the owner's subsequent decision, which added a fifth verdict for exactly this
floor and nothing else.
The tool also still sets no Gradle property and edits nothing; `--self-test` grew from 28 to 35 assertions
covering the grouping and all three classifications.

### 8.5 What this measurement does not establish

It is one machine, one JDK (OpenJDK 26), one task (`:androidApp:assembleDebug`), configuration cache off,
with 15 dirty paths in the checkout that stayed at 15 across the run. It says nothing about release builds,
about iOS linking, about the configuration-cache path (the project default — worth a second run with
`--config-cache` to compare), about CI, or about the contents or signing of any artifact. It does not make
the diagnostic correct or incorrect for this project's dependencies: with the checker running on every
build and reporting nothing, there is no partially-resolved KMP dependency to warn about today, which is a
result in itself but not a guarantee about a future dependency change.

### 8.6 Owner decision (2026-11-10): the floor is accepted, and what that changed

The owner was given the four options — accept and record, set
`kotlin.kmp.unresolvedDependenciesDiagnostic=false`, set
`kotlin.kmp.eagerUnresolvedDependenciesDiagnostic=false`, or defer until a `--config-cache` comparison run —
and chose **accept and record**. They also declined the `--config-cache` comparison run, so §8.5's boundary
stands as written: one measurement, configuration cache off, and the cache-on path remains unmeasured rather
than assumed equivalent.

What the decision means concretely:

- **No Gradle property is set.** `gradle.properties` contains no `kotlin.kmp.*` key and none was added; the
  partially-resolved-KMP-dependency diagnostic keeps running on every build, and it reported nothing, which
  is the useful part of keeping it.
- **The floor is recorded as a baseline in the tool**, because an acceptance that lives only in prose would
  leave every future run permanently red and make a real regression indistinguishable from an accepted
  condition. `ACCEPTED_FLOOR_TASK` (`kmpPartiallyResolvedDependenciesChecker`) and `ACCEPTED_FLOOR_COUNT`
  (**25**) sit next to the classification functions with the citation and the date.
- **A fifth verdict, `PASS_WITH_ACCEPTED_FLOOR`, exit 0**, is returned when — and only when — builds 2 and 3
  executed *nothing but* those 25 instances, no generated file changed content or mtime, and the collector
  warning count is 0. The owner's own run, replayed through the tool's functions, produces exactly that
  verdict; a hypothetical module addition (26) still produces `DOES NOT CONVERGE`, and one collector warning
  on top of the floor still produces `REGRESSION`.
- **Precedence was changed deliberately, in the safe direction.** A collector warning (`REGRESSION`) or a
  generated file rewritten behind Gradle's back (`REWRITTEN`) now outranks the accepted floor. Accepting a
  25-task baseline is not a licence to ignore P00-118 coming back.
- **`CHURN` is untouched.** If build 2 executes tasks and build 3 does not, the verdict is still `CHURN`
  regardless of the floor, because one-time churn is a different observation and the floor argument does not
  apply to it.
- **Re-recording, not loosening.** If the KMP module count changes intentionally, the fix is to re-record
  `ACCEPTED_FLOOR_COUNT` from a fresh measurement in the same commit that changes the module structure —
  never to widen the comparison (for example to "hook-only, any count"), which would let a genuinely new
  per-module task hide inside the accepted floor.

What the decision does **not** mean: it is not a claim that the diagnostic is worthless, nor that the floor
is desirable; it is not a statement about release builds, iOS linking, CI, the configuration-cache path, or
any artifact's contents; and it does not close any roadmap task or move any box. AUDIT-072's open item was
"measure up-to-date stability across consecutive no-change builds", and that item is closed by §8.1's
observations — the accepted floor is the residual, explained, upstream, and now recorded. `--self-test`
covers all of it: **44 assertions**, including the accepted-floor verdict, both precedence cases, a wrong
count, a mixed set, `CHURN` ignoring the floor, and the floor counter on three fixtures.
