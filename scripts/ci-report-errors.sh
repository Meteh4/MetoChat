#!/usr/bin/env bash
# Turns a failed Gradle log into check-run annotations.
#
# A red job whose only message is "Process completed with exit code 1" sends the reader to a log
# download; the lines that say *what* broke are `e: …`, `error:`, `FAILED`, `Execution failed` and
# the first `Caused by:`. They are surfaced as annotations, which show up in the pull request's
# checks tab — and are readable through the API, which is how a headless agent sees them at all.
set -uo pipefail

log=${1:-gradle.log}
if [ ! -f "$log" ]; then
    echo "::error::No $log was written; the build died before Gradle produced output"
    exit 0
fi

pattern='^e: |error:|^FAILED|Execution failed|Could not resolve|Could not determine|Caused by: |^> Task .* FAILED|^\[error\]'

# `-a` keeps the log readable even when Gradle wrote raw control characters.
grep -aE "$pattern" "$log" \
    | grep -avE "^w: |warning:" \
    | head -n 20 \
    | while IFS= read -r line; do
        line=${line//$'\r'/}
        line=${line:0:900}
        echo "::error title=Gradle::${line//%/%25}"
    done

echo "::notice::The last 40 lines of $log follow in the job log"
tail -n 40 "$log" | sed 's/\r$//'
