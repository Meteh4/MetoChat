#!/usr/bin/env bash
# P00-055 Stage A — APPLY the 77 migrations to the isolated dev project.
#
# This is the write step. It targets ONLY MetoChat-Dev (jvgmwgzewzoruiesfqdn).
# Production (wflcfgmqwymgqnuuxwqc) is refused before any command runs.
#
# Run tools/setup-dev-environment.sh first and review its dry run.
set -euo pipefail

DEV_REF="jvgmwgzewzoruiesfqdn"
PROD_REF="wflcfgmqwymgqnuuxwqc"
GUARD="supabase/migrations/20270118120300_retention_storage_safety_guard.sql"
JOURNAL="supabase/migrations/20270118120400_storage_deletion_journal.sql"
HOLD_DIR=""
HELD=""

say()  { printf '%s\n' "$*"; }
stop() { printf '\nSTOP: %s\n' "$*" >&2; exit 1; }

cleanup() {
    local rc=$?
    if [[ -n "$HELD" && -f "$HELD" ]]; then
        mv "$HELD" "$JOURNAL"
        say "restored: $JOURNAL"
    fi
    [[ -n "$HOLD_DIR" && -d "$HOLD_DIR" ]] && rmdir "$HOLD_DIR" 2>/dev/null || true
    exit $rc
}
trap cleanup EXIT INT TERM

say "== 1. Pre-flight =="
[[ -d supabase/migrations ]] || stop "not a repository root."
command -v supabase >/dev/null 2>&1 || stop "supabase CLI not found."
[[ -f "$GUARD" ]]   || stop "guard migration missing; switch to arena/5c0fb8bf-metochat first."
[[ -f "$JOURNAL" ]] || stop "journal migration missing."

TOTAL=$(find supabase/migrations -name '*.sql' -type f | wc -l | tr -d ' ')
[[ "$TOTAL" == "78" ]] || stop "expected 78 migrations, found $TOTAL."

# Refuse production BEFORE linking, and re-verify AFTER linking. The linked ref
# is the only thing standing between this write and the live database.
CUR_REF=""
[[ -f supabase/.temp/project-ref ]] && CUR_REF=$(tr -d '[:space:]' < supabase/.temp/project-ref)
[[ "$CUR_REF" != "$PROD_REF" ]] || say "currently linked to PRODUCTION; re-linking to dev."

supabase link --project-ref "$DEV_REF"
NEW_REF=$(tr -d '[:space:]' < supabase/.temp/project-ref)
[[ "$NEW_REF" == "$DEV_REF" ]] || stop "linked ref is '$NEW_REF', expected '$DEV_REF'."
[[ "$NEW_REF" != "$PROD_REF" ]] || stop "linked to production. Aborting."
say "target verified: $NEW_REF (MetoChat-Dev)"

say ""
say "== 2. Hold the journal =="
HOLD_DIR=$(mktemp -d)
HELD="$HOLD_DIR/$(basename "$JOURNAL")"
mv "$JOURNAL" "$HELD"
say "held: $(basename "$JOURNAL")"

say ""
say "== 3. Re-assert the dry run before writing =="
OUT="$HOLD_DIR/dryrun.txt"
supabase db push --linked --dry-run 2>&1 | tee "$OUT" || true
PENDING=$(grep -oE '20[0-9]{12}' "$OUT" | sort -u | wc -l | tr -d ' ')
grep -q '20270118120400' "$OUT" && stop "dry run lists the journal. Aborting before any write."
[[ "$PENDING" == "77" ]] || stop "expected 77 pending, got '$PENDING'. Aborting before any write."
say "dry run re-verified: 77 pending, journal excluded."

say ""
say "== 4. APPLY to dev =="
# --linked keeps targeting the hosted project when CLI v3 changes the default.
supabase db push --linked

say ""
say "== 5. Restore the journal and confirm the tree is clean =="
mv "$HELD" "$JOURNAL"; HELD=""
say "restored: $JOURNAL"
if [[ -n "$(git status --porcelain supabase/migrations/ 2>/dev/null)" ]]; then
    git status --porcelain supabase/migrations/
    stop "migration directory is not clean. Report this output."
fi
say "migration directory clean."

say ""
say "== DONE =="
say "Stage A applied to MetoChat-Dev only. Next: run the §5 verification SQL in the"
say "dashboard SQL Editor and send the results. Do NOT push the journal yet."
