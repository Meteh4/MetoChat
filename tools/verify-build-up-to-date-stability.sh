#!/usr/bin/env bash
# AUDIT-072 follow-up — do two consecutive no-change builds stay up-to-date?
#
# WHY THIS EXISTS
#   `build-logic/convention/src/main/kotlin/KmpComposeConventionPlugin.kt` rewrites the Kotlin that
#   Compose Multiplatform generates, in two places:
#     1. once at CONFIGURATION time, over the whole
#        `build/generated/compose/resourceGenerator/kotlin` tree of every module that applies the plugin
#        (`shared`, `core/designsystem`, `core/ui` and every `feature:*:impl`, which gets it through
#        `KmpFeatureImplConventionPlugin`);
#     2. again in a `doLast` on each generator task, over that task's own outputs.
#   Rewriting task outputs is exactly how Gradle can be made to consider those tasks out of date on the
#   next build, which would mean re-running resource generation and recompilation on every build forever.
#   AUDIT-072 recorded that this was NOT measured: the P00-118 validation build reported
#   "426 tasks: 102 executed, 324 up-to-date", which argues against wholesale churn but says nothing
#   about a second, no-change build. This script makes that measurement.
#
# WHAT IT MEASURES
#   * the task counts of build 1 and build 2 of `:androidApp:assembleDebug` with no source change;
#   * which tasks (if any) build 2 actually executed, by name;
#   * whether any generated Compose resource file changed CONTENT or MTIME during build 2;
#   * whether the P00-118 collector warning ("A function '_collect…' is not found in the …") reappeared.
#   If build 2 executed tasks, it optionally runs a third build to tell one-time churn (converges) apart
#   from every-build churn (does not converge) — that distinction decides whether anything must be fixed.
#
# WHAT IT DOES NOT DO
#   * It does not clean, delete, regenerate or edit anything in the repository. Its logs live in a temp
#     directory that it removes on exit (keep them with --keep-logs DIR).
#   * It does not touch Gradle's caches or daemons, and it does not run `--stop`: a warm daemon is the
#     normal case and stopping it would change what is being measured.
#   * It is not a runtime test, not an artifact scan and not a determinism proof for the APK. It measures
#     up-to-date stability of one task graph on one machine.
#   * It cannot run without a JDK. The agent's sandbox has none, so this is owner-run by construction.
#
# WHY --no-configuration-cache IS THE DEFAULT
#   The project enables `org.gradle.configuration-cache=true`. With the configuration cache REUSED, the
#   configuration-time rewrite pass does not run at all on the second build, so the churn hypothesis would
#   be measured with the suspected cause disabled. `--no-configuration-cache` forces configuration to run
#   on every build, which is the worst case and the honest test — and it matches the flags used for the
#   recorded P00-118 validation build, so the numbers are comparable. Pass --config-cache to measure the
#   project default instead (or run both and compare).
#
# HOW TO RUN (owner machine, main checkout, nothing else building at the same time)
#   bash tools/verify-build-up-to-date-stability.sh
#   bash tools/verify-build-up-to-date-stability.sh --config-cache      # project default instead
#   bash tools/verify-build-up-to-date-stability.sh --self-test         # parser check, needs no JDK
#
# EXPECTED IF THERE IS NO CHURN
#   build 1 may execute anything (it is the warm-up). Build 2 must report **0 executed** and every task
#   up-to-date / from-cache / no-source, no generated file may change, and the collector warning count
#   must be 0. The script then prints PASS and a copy-paste report; send that report back.
#
# INTERPRETATION
#   PASS                  -> up-to-date stability measured; AUDIT-072's open item can be closed on this.
#   CONVERGES             -> build 2 executed tasks but build 3 did not: one-time churn, worth recording
#                            with the task names, usually an input that changed once (e.g. a bumped
#                            `inputs.property("suppressGeneratedIdeWarnings", …)`).
#   PASS_WITH_ACCEPTED_FLOOR -> builds 2 and 3 executed ONLY the 25 accepted-floor instances (see below),
#                            with no generated-file change and no collector warning. Exit 0. The floor is
#                            the Kotlin plugin's per-module diagnostics hook, accepted by the owner on
#                            2026-11-10; §8.6 of the procedure document records the decision.
#   DOES NOT CONVERGE     -> every build re-executes those tasks. The script also groups them by task name
#                            and classifies the group: if every executed task is the Kotlin plugin's
#                            per-module `kmpPartiallyResolvedDependenciesChecker` diagnostics hook, the floor
#                            is upstream and by design (that task declares no outputs, so it can never be
#                            up-to-date) and is NOT evidence of repeated compilation or resource generation.
#                            Anything else is a real defect to localise from the listed names. Either way:
#                            do not patch build-logic or gradle.properties in the same breath — record first.
#   P00-118 REGRESSION    -> the collector warning is back, which is a different and worse finding.
#
# NOTE ON EVIDENCE: this script prints numbers; it does not file them. The measurement becomes evidence
# only when its report block is recorded in docs/qa/e2ee-owner-handoff.md as an audit entry.
set -euo pipefail

TASK=":androidApp:assembleDebug"
USE_CONFIG_CACHE=0
SELF_TEST=0
KEEP_DIR=""
RUN3=1
MIN_FREE_GB=6          # a build here has already failed on ENOSPC (AUDIT-067/AUDIT-068)
WARN_FREE_GB=12
GRADLE_ARGS=(--console=plain --no-configuration-cache)

say()  { printf '%s\n' "$*"; }
warn() { printf 'WARN: %s\n' "$*" >&2; }
stop() { printf '\nSTOP: %s\n' "$*" >&2; exit 1; }

usage() {
    sed -n '2,60p' "$0" | sed 's/^# \{0,1\}//'
    exit 0
}

# --------------------------------------------------------------------------------------------
# Parsing helpers. Kept as pure functions over a log file so --self-test can exercise them
# without a JDK, a Gradle distribution or a build.
# --------------------------------------------------------------------------------------------

# The last Gradle summary line, e.g. "426 actionable tasks: 102 executed, 324 up-to-date".
# Older and newer Gradle releases phrase this differently ("426 tasks: 91 executed, 4 from
# cache, 331 up-to-date"), and any of the four counters may be absent.
summary_line() {
    grep -E '^[0-9]+ (actionable )?tasks?:' "$1" 2>/dev/null | tail -1
}

# count_of <log> <keyword> -> integer (0 when the keyword is absent from the summary)
count_of() {
    local line n
    line="$(summary_line "$1")"
    [[ -z "$line" ]] && { printf '0\n'; return 0; }
    n="$(printf '%s' "$line" | grep -oE "[0-9]+ ${2}" | grep -oE '^[0-9]+' | head -1 || true)"
    printf '%s\n' "${n:-0}"
}

total_of() {
    local line
    line="$(summary_line "$1")"
    [[ -z "$line" ]] && { printf '0\n'; return 0; }
    printf '%s\n' "$line" | grep -oE '^[0-9]+' | head -1
}

build_ok() { grep -qE '^BUILD SUCCESSFUL' "$1"; }

# Tasks the log shows WITHOUT an UP-TO-DATE / FROM-CACHE / NO-SOURCE / SKIPPED suffix are the
# ones Gradle actually ran. --console=plain prints one "> Task :path:name" line per task.
executed_task_names() {
    grep -E '^> Task :' "$1" 2>/dev/null \
        | grep -vE '(UP-TO-DATE|FROM-CACHE|NO-SOURCE|SKIPPED)[[:space:]]*$' \
        | sed 's/^> Task //' | sort -u
}

# executed_task_families <log> -> "<count> <task name with the module path stripped>", most frequent first.
# Grouping is what tells "the build redoes work in 25 places" apart from "one plugin-registered task exists
# per module": 25 modules running the same task collapse into a single line with count 25.
executed_task_families() {
    executed_task_names "$1" | awk -F: '{print $NF}' | sort | uniq -c | sort -rn -k1,1 \
        | awk '{printf "%s %s\n", $1, $2}'
}

# The Kotlin Gradle Plugin registers one of these per multiplatform module as a tooling-diagnostics hook.
# Read from KGP v2.4.21, .../plugin/diagnostics/checkers/KmpPartiallyResolvedDependenciesChecker.kt:38-48:
# @DisableCachingByDefault(because = "This task is not intended for execution"), DefaultTask with NO declared
# inputs or outputs, and a @TaskAction that throws StopExecutionException. Every KotlinCompileTool dependsOn
# it, so it is in every compile task graph — and a task with no declared outputs cannot be up-to-date.
KGP_DIAGNOSTIC_TASK="kmpPartiallyResolvedDependenciesChecker"

# The owner's decision of 2026-11-10 ACCEPTS this floor
# (docs/qa/build-up-to-date-stability-check.md §8.6): no Gradle property is set, and 25 instances of the
# hook task - one per KMP module at Kotlin 2.4.21 - are recorded as a permanent, upstream-by-design
# condition of :androidApp:assembleDebug with the configuration cache off. Recording the acceptance here is
# what keeps the tool usable: without a baseline every future run would report DOES NOT CONVERGE for a
# condition already decided, and a real regression would be indistinguishable from it. The baseline is
# deliberately narrow - exact task name, exact count, nothing else executed - so anything beyond it still
# fails. If the KMP module count changes intentionally, re-record ACCEPTED_FLOOR_COUNT from a new
# measurement rather than loosening the comparison.
ACCEPTED_FLOOR_TASK="$KGP_DIAGNOSTIC_TASK"
ACCEPTED_FLOOR_COUNT=25

# executed_floor_count <log> -> how many executed task paths belong to the accepted-floor task (0 if none)
executed_floor_count() {
    executed_task_families "$1" | awk -v t="$ACCEPTED_FLOOR_TASK" '$2 == t {print $1; found=1} END{if (!found) print 0}'
}

# executed_floor_class <log> -> NONE | KGP_KMP_DEPENDENCIES_CHECKER_ONLY | MIXED
executed_floor_class() {
    local names
    names="$(executed_task_families "$1" | awk '{print $2}' | sort -u)"
    if [[ -z "$names" ]]; then printf 'NONE\n'; return 0; fi
    if [[ "$names" == "$KGP_DIAGNOSTIC_TASK" ]]; then
        printf 'KGP_KMP_DEPENDENCIES_CHECKER_ONLY\n'; return 0
    fi
    printf 'MIXED\n'
}

# The P00-118 defect signature: upstream dropped a resource chunk because the generated text no
# longer contained the underscored collector name.
collector_warning_count() {
    grep -c "is not found in the" "$1" 2>/dev/null || true
}

# --------------------------------------------------------------------------------------------
# Self-test: fixtures are real summary lines recorded in this repository's own build evidence.
# --------------------------------------------------------------------------------------------

self_test() {
    local tmp n pass=0 fail=0
    tmp="$(mktemp -d)"
    # shellcheck disable=SC2064
    trap "rm -rf '$tmp'" EXIT

    check() { # check <description> <expected> <actual>
        if [[ "$2" == "$3" ]]; then
            pass=$((pass + 1))
        else
            fail=$((fail + 1)); printf '  FAIL %s: expected [%s] got [%s]\n' "$1" "$2" "$3"
        fi
    }

    printf '%s\n' "BUILD SUCCESSFUL in 1m 56s" "426 actionable tasks: 102 executed, 324 up-to-date" \
        > "$tmp/a.log"
    printf '%s\n' "BUILD SUCCESSFUL in 31s" "426 tasks: 91 executed, 4 from cache, 331 up-to-date" \
        > "$tmp/b.log"
    printf '%s\n' "BUILD SUCCESSFUL in 16m 5s" \
        "426 actionable tasks: 395 executed, 18 from cache, 13 up-to-date" > "$tmp/c.log"
    printf '%s\n' "BUILD SUCCESSFUL in 12s" "426 actionable tasks: 426 up-to-date" > "$tmp/d.log"
    printf '%s\n' "BUILD SUCCESSFUL in 9s" "1 actionable task: 1 executed" > "$tmp/e.log"
    printf '%s\n' "BUILD FAILED in 4s" > "$tmp/f.log"
    {
        printf '%s\n' "> Task :shared:compileKotlinAndroid UP-TO-DATE"
        printf '%s\n' "> Task :shared:generateResourceAccessorsForCommonMain"
        printf '%s\n' "> Task :core:ui:generateResClass FROM-CACHE"
        printf '%s\n' "> Task :androidApp:assembleDebug NO-SOURCE"
        printf '%s\n' "> Task :androidApp:packageDebug SKIPPED"
        printf '%s\n' "> Task :shared:generateResourceAccessorsForCommonMain"
        printf '%s\n' "BUILD SUCCESSFUL in 20s"
        printf '%s\n' "426 actionable tasks: 1 executed, 425 up-to-date"
    } > "$tmp/g.log"
    {
        printf '%s\n' "w: A function '_collectCommonMainString0Resources' is not found in the x.kt file!"
        printf '%s\n' "w: A function '_collectCommonMainDrawable0Resources' is not found in the y.kt file!"
        printf '%s\n' "BUILD SUCCESSFUL in 20s"
        printf '%s\n' "426 actionable tasks: 426 up-to-date"
    } > "$tmp/h.log"
    {
        printf '%s\n' "> Task :core:common:kmpPartiallyResolvedDependenciesChecker"
        printf '%s\n' "> Task :core:crypto:kmpPartiallyResolvedDependenciesChecker"
        printf '%s\n' "> Task :shared:kmpPartiallyResolvedDependenciesChecker"
        printf '%s\n' "> Task :shared:compileKotlinAndroid UP-TO-DATE"
        printf '%s\n' "BUILD SUCCESSFUL in 30s"
        printf '%s\n' "426 actionable tasks: 3 executed, 423 up-to-date"
    } > "$tmp/i.log"
    {
        printf '%s\n' "> Task :core:common:kmpPartiallyResolvedDependenciesChecker"
        printf '%s\n' "> Task :shared:generateResourceAccessorsForCommonMain"
        printf '%s\n' "BUILD SUCCESSFUL in 30s"
        printf '%s\n' "426 actionable tasks: 2 executed, 424 up-to-date"
    } > "$tmp/j.log"
    : > "$tmp/empty.log"

    check "a executed"          "102" "$(count_of "$tmp/a.log" executed)"
    check "a up-to-date"        "324" "$(count_of "$tmp/a.log" 'up-to-date')"
    check "a from cache"        "0"   "$(count_of "$tmp/a.log" 'from cache')"
    check "a total"             "426" "$(total_of "$tmp/a.log")"
    check "b executed"          "91"  "$(count_of "$tmp/b.log" executed)"
    check "b from cache"        "4"   "$(count_of "$tmp/b.log" 'from cache')"
    check "b up-to-date"        "331" "$(count_of "$tmp/b.log" 'up-to-date')"
    check "c executed"          "395" "$(count_of "$tmp/c.log" executed)"
    check "d executed absent"   "0"   "$(count_of "$tmp/d.log" executed)"
    check "d up-to-date"        "426" "$(count_of "$tmp/d.log" 'up-to-date')"
    check "e singular total"    "1"   "$(total_of "$tmp/e.log")"
    check "e executed"          "1"   "$(count_of "$tmp/e.log" executed)"
    check "f not successful"    "1"   "$(build_ok "$tmp/f.log" && echo 0 || echo 1)"
    check "a successful"        "0"   "$(build_ok "$tmp/a.log" && echo 0 || echo 1)"
    check "g executed names"    ":shared:generateResourceAccessorsForCommonMain" \
                                "$(executed_task_names "$tmp/g.log" | tr '\n' ' ' | sed 's/ $//')"
    check "g executed count"    "1"   "$(count_of "$tmp/g.log" executed)"
    check "h warnings"          "2"   "$(collector_warning_count "$tmp/h.log")"
    check "a warnings"          "0"   "$(collector_warning_count "$tmp/a.log")"
    check "empty log executed"  "0"   "$(count_of "$tmp/empty.log" executed)"
    check "empty log total"     "0"   "$(total_of "$tmp/empty.log")"
    check "empty log warnings"  "0"   "$(collector_warning_count "$tmp/empty.log")"
    check "empty names"         ""    "$(executed_task_names "$tmp/empty.log")"
    check "i families"          "3 kmpPartiallyResolvedDependenciesChecker" \
                                "$(executed_task_families "$tmp/i.log" | tr '\n' ' ' | sed 's/ $//')"
    check "i count"             "3"   "$(count_of "$tmp/i.log" executed)"
    check "i class hook-only"   "KGP_KMP_DEPENDENCIES_CHECKER_ONLY" "$(executed_floor_class "$tmp/i.log")"
    check "j class mixed"       "MIXED" "$(executed_floor_class "$tmp/j.log")"
    check "j families"          "2"   "$(executed_task_families "$tmp/j.log" | wc -l | tr -d ' ')"
    check "d class none"        "NONE" "$(executed_floor_class "$tmp/d.log")"
    check "empty class none"    "NONE" "$(executed_floor_class "$tmp/empty.log")"

    # Verdict logic, exercised on the same fixtures. The precedence order matters: churn is
    # reported before a warning count or a rewrite count, because it is the finding that decides
    # whether a third build is needed.
    check "verdict all up-to-date" "PASS" "$(verdict 0 0 0 0)"
    check "verdict churn"          "CHURN" "$(verdict 3 0 0 0)"
    check "verdict not converging" "DOES NOT CONVERGE" "$(verdict 3 0 0 5)"
    check "verdict regression"     "REGRESSION" "$(verdict 0 0 2 0)"
    check "verdict rewritten-only" "REWRITTEN" "$(verdict 0 4 0 0)"
    check "verdict churn precedence" "CHURN" "$(verdict 3 4 2 0)"
    # The accepted floor (owner decision 2026-11-10): exact task, exact count, nothing else.
    check "verdict accepted floor"   "PASS_WITH_ACCEPTED_FLOOR" \
          "$(verdict 25 0 0 25 KGP_KMP_DEPENDENCIES_CHECKER_ONLY 25)"
    check "verdict floor warning wins" "REGRESSION" \
          "$(verdict 25 0 2 25 KGP_KMP_DEPENDENCIES_CHECKER_ONLY 25)"
    check "verdict floor rewrite wins" "REWRITTEN" \
          "$(verdict 25 4 0 25 KGP_KMP_DEPENDENCIES_CHECKER_ONLY 25)"
    check "verdict floor wrong count" "DOES NOT CONVERGE" \
          "$(verdict 26 0 0 26 KGP_KMP_DEPENDENCIES_CHECKER_ONLY 26)"
    check "verdict floor mixed"      "DOES NOT CONVERGE" \
          "$(verdict 26 0 0 26 MIXED 25)"
    check "verdict churn ignores floor" "CHURN" \
          "$(verdict 25 0 0 0 KGP_KMP_DEPENDENCIES_CHECKER_ONLY 25)"
    check "floor count fixture i"    "3"   "$(executed_floor_count "$tmp/i.log")"
    check "floor count fixture j"    "1"   "$(executed_floor_count "$tmp/j.log")"
    check "floor count fixture d"    "0"   "$(executed_floor_count "$tmp/d.log")"

    rm -rf "$tmp"
    trap - EXIT
    say ""
    if [[ $fail -eq 0 ]]; then
        say "SELF-TEST PASS ($pass assertions). No JDK, Gradle or build was used."
        return 0
    fi
    say "SELF-TEST FAIL ($fail of $((pass + fail)) assertions)."
    return 1
}

# verdict <executed2> <files_changed_during_run2> <collector_warnings_run2> <run3_executed> \
#         [floor_class] [floor_count]
# run3_executed is only consulted when executed2 > 0; pass 0 when no third build was run. floor_class and
# floor_count are only consulted when builds 2 and 3 both executed tasks; they default to values that can
# never match the accepted floor, so the historical four-argument calls behave exactly as before.
# A collector warning or a rewritten generated file OUTRANKS the accepted floor: an accepted 25-task
# baseline is not a licence to ignore P00-118 coming back or outputs changing behind Gradle's back.
verdict() {
    local exec2="$1" changed="$2" warns="$3" exec3="${4:-0}"
    local fclass="${5:-MIXED}" fcount="${6:-0}"
    if (( exec2 > 0 )); then
        if (( exec3 > 0 )); then
            (( warns > 0 )) && { printf 'REGRESSION\n'; return 0; }
            (( changed > 0 )) && { printf 'REWRITTEN\n'; return 0; }
            if [[ "$fclass" == "KGP_KMP_DEPENDENCIES_CHECKER_ONLY" ]] && \
               (( fcount == ACCEPTED_FLOOR_COUNT )); then
                printf 'PASS_WITH_ACCEPTED_FLOOR\n'; return 0
            fi
            printf 'DOES NOT CONVERGE\n'; return 0
        fi
        printf 'CHURN\n'; return 0
    fi
    (( warns > 0 )) && { printf 'REGRESSION\n'; return 0; }
    (( changed > 0 )) && { printf 'REWRITTEN\n'; return 0; }
    printf 'PASS\n'
}

# --------------------------------------------------------------------------------------------
# Real run
# --------------------------------------------------------------------------------------------

hash_tool() {
    if command -v shasum >/dev/null 2>&1; then printf 'shasum -a 256\n'
    elif command -v sha256sum >/dev/null 2>&1; then printf 'sha256sum\n'
    else stop "neither shasum nor sha256sum is available; cannot snapshot generated sources."
    fi
}

# Every module that applies metochat.kmp.compose (directly or through the feature-impl plugin)
# generates into this path. Discovered, not hardcoded, so a new module cannot be missed. The list
# is written to a file once and reused, because an empty result must not turn into `find` with no
# paths (which errors) or into a hasher reading stdin (which hangs).
generated_roots() {
    find . -type d -path '*/build/generated/compose/resourceGenerator/kotlin' \
        -not -path './build-logic/*' 2>/dev/null | sort
}

# snapshot <rootsfile> <outfile> — one line per generated .kt file: "<sha256>  <path>".
# Hashed one file at a time rather than through xargs, so BSD and GNU userland behave the same
# and an empty directory cannot make the hash tool wait on stdin.
snapshot() {
    local roots="$1" out="$2" hasher root f
    hasher="$(hash_tool)"
    : > "$out"
    while IFS= read -r root; do
        if [[ -n "$root" ]]; then
            while IFS= read -r f; do
                if [[ -n "$f" ]]; then
                    $hasher "$f" >> "$out" 2>/dev/null || true
                fi
            done < <(find "$root" -type f -name '*.kt' 2>/dev/null)
        fi
    done < "$roots"
    sort -o "$out" "$out"
}

# mtime_changed_count <rootsfile> <marker> — generated files touched after the marker, i.e. during
# the build that followed it. Content hashing alone would miss a rewrite that produces identical
# bytes but a new mtime, which is what makes Gradle re-check a task in the first place.
mtime_changed_count() {
    local roots="$1" marker="$2" root c n=0
    while IFS= read -r root; do
        if [[ -n "$root" ]]; then
            c="$(find "$root" -type f -name '*.kt' -newer "$marker" 2>/dev/null | wc -l | tr -d ' ')"
            n=$((n + c))
        fi
    done < "$roots"
    printf '%s\n' "$n"
}

free_gb() { df -Pk . | awk 'NR==2 { printf "%d", $4 / 1048576 }'; }

run_build() { # run_build <label> <log>
    local label="$1" log="$2" rc=0
    say ""
    say "=== $label: ./gradlew $TASK ${GRADLE_ARGS[*]} ==="
    say "(first build after a change can take minutes; the recorded cold build took 16m 5s)"
    ./gradlew "$TASK" "${GRADLE_ARGS[@]}" > "$log" 2>&1 || rc=$?
    say "$label exit code: $rc"
    say "$label summary: $(summary_line "$log" || echo '<none>')"
    return $rc
}

main() {
    local tmp roots log1 log2 log3 snap1 snap2 snap3 marker v_cc
    local exec1 exec2 exec3 upd1 upd2 tot1 tot2 warns1 warns2
    local changed_content changed_mtime changed_names rc1=0 rc2=0 rc3=0
    local dirty_before dirty_after v result f

    if ! command -v java >/dev/null 2>&1; then
        stop "no JDK on PATH. This measurement needs the owner's build machine; the agent's sandbox
has no JDK, which is why this script exists instead of a result. (--self-test runs the parser
without one.)"
    fi
    if [[ ! -x ./gradlew ]]; then
        stop "./gradlew is missing or not executable; run this from the repository root."
    fi

    v="$(free_gb)"
    if (( v < MIN_FREE_GB )); then
        stop "only ${v} GB free. A build in this repository has already failed on 'No space left on
device' (AUDIT-067/AUDIT-068); free space first rather than recording a second disk-exhaustion
failure as if it were a churn result."
    fi
    if (( v < WARN_FREE_GB )); then
        warn "only ${v} GB free; a cold build of this project is large."
    fi

    tmp="$(mktemp -d)"
    if [[ -n "$KEEP_DIR" ]]; then
        tmp="$KEEP_DIR"
        mkdir -p "$tmp"
    fi
    # shellcheck disable=SC2064
    trap "if [[ -z '$KEEP_DIR' ]]; then rm -rf '$tmp'; fi" EXIT INT TERM

    log1="$tmp/build1.log"; log2="$tmp/build2.log"; log3="$tmp/build3.log"
    snap1="$tmp/generated-build1.sha256"; snap2="$tmp/generated-build2.sha256"
    snap3="$tmp/generated-build3.sha256"; marker="$tmp/marker"; roots="$tmp/generated-roots.txt"
    generated_roots > "$roots"

    if [[ $USE_CONFIG_CACHE -eq 1 ]]; then
        v_cc="project default (reused)"
    else
        v_cc="disabled (--no-configuration-cache)"
    fi

    say "AUDIT-072 up-to-date stability measurement"
    say "  repository HEAD : $(git rev-parse --short HEAD 2>/dev/null || echo '<not a git checkout>')"
    dirty_before="$(git status --porcelain 2>/dev/null | wc -l | tr -d ' ')"
    say "  dirty paths     : $dirty_before (recorded, not required to be zero)"
    say "  java            : $(java -version 2>&1 | head -1)"
    say "  gradle wrapper  : $(grep -o 'gradle-[0-9.]*-bin' gradle/wrapper/gradle-wrapper.properties 2>/dev/null || echo '?')"
    say "  platform        : $(uname -sm)"
    say "  free disk       : ${v} GB"
    say "  task            : $TASK"
    say "  configuration cache: $v_cc"
    say "  generated roots : $(wc -l < "$roots" | tr -d ' ') discovered"
    say "  logs            : $tmp"

    if [[ ! -s "$roots" ]]; then
        warn "no build/generated/compose/resourceGenerator/kotlin directory exists yet, so build 1 has
nothing to compare against. It will create them; the content/mtime comparison then covers exactly what
build 2 rewrote, which is still the measurement that matters."
    fi

    # Build 1 is the warm-up: whatever it executes is not the measurement.
    run_build "build 1" "$log1" || rc1=$?
    if (( rc1 != 0 )); then
        say ""
        say "RESULT: INVALID — build 1 failed (rc=$rc1), so build 2 was not started."
        say "A failed build says nothing about up-to-date stability, and a second build would only"
        say "cost time. Fix or record the failure first; the last 25 lines follow."
        tail -25 "$log1" | sed 's/^/  /'
        exit 1
    fi
    generated_roots > "$roots"     # re-discover: build 1 may have created the directories
    snapshot "$roots" "$snap1"

    # Anything written from here on is attributed to build 2.
    touch "$marker"
    run_build "build 2" "$log2" || rc2=$?
    snapshot "$roots" "$snap2"

    if (( rc2 != 0 )); then
        say ""
        say "RESULT: INVALID — build 2 failed (rc=$rc2) after a successful build 1."
        say "A failed build says nothing about up-to-date stability. Fix or record the failure first;"
        say "the last 25 lines follow."
        tail -25 "$log2" | sed 's/^/  /'
        exit 1
    fi

    tot1="$(total_of "$log1")"; exec1="$(count_of "$log1" executed)"; upd1="$(count_of "$log1" 'up-to-date')"
    tot2="$(total_of "$log2")"; exec2="$(count_of "$log2" executed)"; upd2="$(count_of "$log2" 'up-to-date')"
    warns1="$(collector_warning_count "$log1")"; warns2="$(collector_warning_count "$log2")"

    changed_content="$(comm -13 "$snap1" "$snap2" | wc -l | tr -d ' ')"
    changed_mtime="$(mtime_changed_count "$roots" "$marker")"
    changed_names="$(comm -13 "$snap1" "$snap2" | awk '{print $2}' | head -10)"

    exec3=0
    if (( exec2 > 0 && RUN3 == 1 )); then
        say ""
        say "build 2 executed $exec2 task(s), so a third build decides between one-time churn and"
        say "every-build churn. This is the distinction that determines whether anything is a defect."
        run_build "build 3" "$log3" || rc3=$?
        snapshot "$roots" "$snap3"
        if (( rc3 == 0 )); then
            exec3="$(count_of "$log3" executed)"
        else
            warn "build 3 failed; convergence cannot be decided."
            exec3=1
        fi
    fi

    dirty_after="$(git status --porcelain 2>/dev/null | wc -l | tr -d ' ')"
    if [[ "$dirty_before" != "$dirty_after" ]]; then
        warn "the working tree changed during the measurement ($dirty_before -> $dirty_after dirty
paths), so 'no source change' may not hold. An IDE writing to the checkout would do this."
    fi

    floor_class="$(executed_floor_class "$log2")"
    floor_count="$(executed_floor_count "$log2")"
    result="$(verdict "$exec2" "$((changed_content + changed_mtime))" "$warns2" "$exec3" \
                      "$floor_class" "$floor_count")"

    say ""
    say "================ RESULT: $result ================"
    say "build 1: total=$tot1 executed=$exec1 up-to-date=$upd1 collector-warnings=$warns1"
    say "build 2: total=$tot2 executed=$exec2 up-to-date=$upd2 collector-warnings=$warns2"
    if (( exec2 > 0 )); then
        say "build 3: executed=$exec3 total=$(total_of "$log3")"
    fi
    say "generated .kt files whose CONTENT changed during build 2: $changed_content"
    say "generated .kt files whose MTIME changed during build 2:   $changed_mtime"
    if [[ -n "$changed_names" ]]; then
        say "changed files (first 10):"
        printf '%s\n' "$changed_names" | sed 's/^/  /'
    fi

    if (( exec2 > 0 )); then
        say ""
        say "Tasks build 2 executed (first 25):"
        executed_task_names "$log2" | head -25 | sed 's/^/  /'
        say ""
        say "Same tasks grouped by task name, module path stripped (count name):"
        executed_task_families "$log2" | head -15 | sed 's/^/  /'
        say "Classification: $floor_class (accepted-floor task instances: $floor_count of $ACCEPTED_FLOOR_COUNT)"
    fi

    case "$result" in
        PASS)
            say ""
            say "Interpretation: with no source change, the second build re-executed nothing, no generated"
            say "Compose resource file was rewritten, and the P00-118 collector warning did not reappear."
            say "The configuration-time rewrite pass is content-idempotent in practice, not only in argument."
            say "This closes AUDIT-072's open measurement; it is not a runtime or artifact claim."
            ;;
        CHURN)
            say ""
            say "Interpretation: build 2 executed tasks but build 3 did not, so the churn was ONE-TIME."
            say "Record the task names above; the usual cause is an input that changed once, e.g. a bumped"
            say "inputs.property(\"suppressGeneratedIdeWarnings\", …) or a regenerated build-logic jar."
            ;;
        PASS_WITH_ACCEPTED_FLOOR)
            say ""
            say "Interpretation: the only tasks re-executing are the $floor_count instances of"
            say "'$ACCEPTED_FLOOR_TASK', which is the floor the owner accepted on 2026-11-10"
            say "(docs/qa/build-up-to-date-stability-check.md §8.6). It is a Kotlin Gradle Plugin"
            say "diagnostics hook that declares no outputs, so it cannot be up-to-date; its height is the"
            say "KMP module count and it is not repeated compilation or resource generation. No generated"
            say "file changed (content=$changed_content mtime=$changed_mtime) and the collector warning"
            say "count is $warns2, so nothing this repository owns is churning."
            say "No Gradle property is set by this script and none should be set to chase this number."
            say "If the count differs from $ACCEPTED_FLOOR_COUNT on a later run, the module count changed:"
            say "re-record the baseline from that measurement rather than loosening the comparison."
            ;;
        "DOES NOT CONVERGE")
            say ""
            if [[ "$floor_class" == "KGP_KMP_DEPENDENCIES_CHECKER_ONLY" ]]; then
                say "NOTE: the executed set is the diagnostics hook, but the count ($floor_count) is not"
                say "the accepted baseline ($ACCEPTED_FLOOR_COUNT) — most likely the KMP module count"
                say "changed. Confirm that, then re-record ACCEPTED_FLOOR_COUNT from the new measurement."
                say ""
            fi
            if [[ "$floor_class" == "KGP_KMP_DEPENDENCIES_CHECKER_ONLY" ]]; then
                say "Interpretation: builds 2 AND 3 executed tasks, so the graph never settles — but every"
                say "executed task is '$KGP_DIAGNOSTIC_TASK', one instance per KMP module. That task comes"
                say "from the Kotlin Gradle Plugin's tooling diagnostics, not from this repository: it declares"
                say "no inputs and no outputs, is annotated @DisableCachingByDefault(because = \"This task is"
                say "not intended for execution\") and its action throws StopExecutionException, and every"
                say "KotlinCompileTool dependsOn it (KGP v2.4.21,"
                say "plugin/diagnostics/checkers/KmpPartiallyResolvedDependenciesChecker.kt:38-48,110-112)."
                say "A task with no declared outputs can never be up-to-date, so this floor is upstream by"
                say "design and its height is the number of KMP modules. It is NOT evidence that compilation"
                say "or Compose resource generation repeats: this run measured content=$changed_content"
                say "mtime=$changed_mtime and $upd2 of $tot2 tasks up-to-date."
                say "Two verified levers, both default true, both an owner decision — this script sets neither:"
                say "  kotlin.kmp.unresolvedDependenciesDiagnostic=false  -> the checker returns before"
                say "     registering the task, so the diagnostic is off entirely"
                say "     (PropertiesProvider.kt:653-654, key at :853)."
                say "  kotlin.kmp.eagerUnresolvedDependenciesDiagnostic=false -> no such task; validation hangs"
                say "     off MetadataDependencyTransformationTask instead and is skipped for modules with an"
                say "     Android plugin applied (PropertiesProvider.kt:659-660, key at :854)."
                say "Upstream master still declares no outputs, so a KGP upgrade does not remove the floor; it"
                say "adds a heuristic that skips the validation BODY when a build applies the multiplatform"
                say "plugin to more than 20 projects (KT-89900, MAX_KMP_PROJECTS = 20). This build has 25 KMP"
                say "modules, so it would get cheaper instances and the same count."
                say "Record the measurement. Moving it with a Gradle property is its own reviewed change."
            else
                say "Interpretation: builds 2 AND 3 executed tasks, so the task graph never settles. That is a"
                say "real defect and the task names above localise it. Do not patch build-logic in the same"
                say "breath: record the measurement first, then fix it as its own reviewed change."
            fi
            ;;
        REGRESSION)
            say ""
            say "Interpretation: the P00-118 collector warning is back (\"is not found in the\"). That is a"
            say "different and worse finding than churn: upstream is dropping resource chunks again. Grep"
            say "the log for the warning and record every module it names."
            grep -n "is not found in the" "$log2" | head -10 | sed 's/^/  /'
            ;;
        REWRITTEN)
            say ""
            say "Interpretation: Gradle reported nothing executed, yet generated files changed during"
            say "build 2. Outputs are being rewritten behind Gradle's back, which can invalidate the next"
            say "build's up-to-date check or hide a change from it. Record the file list above."
            ;;
    esac

    say ""
    say "================ COPY THIS BLOCK BACK ================"
    say "AUDIT-072 up-to-date stability, $(date -u '+%Y-%m-%d %H:%M UTC')"
    say "HEAD $(git rev-parse --short HEAD 2>/dev/null || echo '?') | dirty $dirty_before->$dirty_after | $(uname -sm) | java $(java -version 2>&1 | head -1 | tr -d '"')"
    say "task $TASK | config-cache $([[ $USE_CONFIG_CACHE -eq 1 ]] && echo on || echo off) | free ${v} GB"
    say "build1: $(summary_line "$log1")"
    say "build2: $(summary_line "$log2")"
    if (( exec2 > 0 )); then
        say "build3: $(summary_line "$log3")"
    fi
    say "build2 executed task names: $(executed_task_names "$log2" | wc -l | tr -d ' ') distinct"
    if (( exec2 > 0 )); then
        say "build2 executed families: $(executed_task_families "$log2" | awk '{printf "%s=%s ", $2, $1}' | sed 's/ $//')"
        say "build2 floor class: $floor_class"
    fi
    say "generated files changed during build2: content=$changed_content mtime=$changed_mtime"
    say "collector warnings: build1=$warns1 build2=$warns2"
    say "RESULT: $result"
    say "================ END BLOCK ================"
    say ""
    if [[ -n "$KEEP_DIR" ]]; then
        say "Logs kept in: $tmp (--keep-logs)"
    else
        say "Logs were in $tmp and are deleted on exit; re-run with --keep-logs DIR to retain them."
    fi

    if [[ "$result" == "PASS" || "$result" == "PASS_WITH_ACCEPTED_FLOOR" ]]; then
        exit 0
    fi
    exit 1
}

# --------------------------------------------------------------------------------------------
# Arguments
# --------------------------------------------------------------------------------------------

while [[ $# -gt 0 ]]; do
    case "$1" in
        --self-test)     SELF_TEST=1; shift ;;
        --config-cache)  USE_CONFIG_CACHE=1; GRADLE_ARGS=(--console=plain); shift ;;
        --no-run3)       RUN3=0; shift ;;
        --task)          TASK="${2:?--task needs a value}"; shift 2 ;;
        --keep-logs)     KEEP_DIR="${2:?--keep-logs needs a directory}"; shift 2 ;;
        -h|--help)       usage ;;
        *)               stop "unknown argument: $1 (try --help)" ;;
    esac
done

if (( SELF_TEST == 1 )); then
    self_test
else
    main
fi
