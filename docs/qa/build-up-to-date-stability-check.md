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
| **DOES NOT CONVERGE** | builds 2 **and** 3 executed tasks | the task graph never settles: a real defect, and the listed names localise it. Record first, fix as its own reviewed change |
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

```bash
bash tools/verify-build-up-to-date-stability.sh                    # the measurement
bash tools/verify-build-up-to-date-stability.sh --config-cache     # project default instead (see below)
bash tools/verify-build-up-to-date-stability.sh --keep-logs /tmp/p06-build-logs
bash tools/verify-build-up-to-date-stability.sh --task :shared:assembleDebug
bash tools/verify-build-up-to-date-stability.sh --self-test        # parser check, needs no JDK
```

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

If the verdict is **DOES NOT CONVERGE**, the fix is a separate reviewed change to `build-logic`, not an
edit made in the same breath as the measurement; migrations and build logic in this repository are changed
as their own atomic commits with their own evidence.
