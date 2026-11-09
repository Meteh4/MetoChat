#!/usr/bin/env bash
# P00-055 Stage A — reproduce production in the isolated dev project.
#
# READ-ONLY against the database: links the project and runs a DRY RUN.
# It never calls `supabase db push` without --dry-run. The actual push is a
# separate, deliberate step taken only after this output has been reviewed.
#
# Target: MetoChat-Dev (jvgmwgzewzoruiesfqdn). Production
# (wflcfgmqwymgqnuuxwqc) is refused as a target.
set -euo pipefail

DEV_REF="jvgmwgzewzoruiesfqdn"
PROD_REF="wflcfgmqwymgqnuuxwqc"
GUARD="supabase/migrations/20270118120300_retention_storage_safety_guard.sql"
JOURNAL="supabase/migrations/20270118120400_storage_deletion_journal.sql"
HOLD_DIR=""
HELD=""

say()  { printf '%s\n' "$*"; }
stop() { printf '\nSTOP: %s\n' "$*" >&2; exit 1; }

# Always put the journal back, even on error or Ctrl-C. A missing migration file
# is a repository defect, never an acceptable end state of a setup script.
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

say "== 1. Repository checks =="
[[ -d supabase/migrations ]] || stop "not a repository root (no supabase/migrations). cd into the folder that contains supabase/."
command -v supabase >/dev/null 2>&1 || stop "supabase CLI not found on PATH."

if [[ ! -f "$GUARD" ]]; then
    stop "the retention guard migration is missing from this checkout.
Your working tree does not contain the branch this work lives on.
Run:  git fetch origin arena/5c0fb8bf-metochat && git switch arena/5c0fb8bf-metochat
Then re-run this block. Nothing has been changed."
fi
[[ -f "$JOURNAL" ]] || stop "journal migration missing; expected it at $JOURNAL."

TOTAL=$(find supabase/migrations -name '*.sql' -type f | wc -l | tr -d ' ')
say "migrations present: $TOTAL (expected 78)"
[[ "$TOTAL" == "78" ]] || stop "expected 78 migration files, found $TOTAL. Report this number; do not proceed."
say "branch: $(git rev-parse --abbrev-ref HEAD 2>/dev/null || echo unknown)"

say ""
say "== 2. Refuse production =="
CUR_REF=""
[[ -f supabase/.temp/project-ref ]] && CUR_REF=$(tr -d '[:space:]' < supabase/.temp/project-ref)
if [[ "$CUR_REF" == "$PROD_REF" ]]; then
    say "currently linked to PRODUCTION. Re-linking to dev."
fi

say ""
say "== 3. Link the dev project =="
supabase link --project-ref "$DEV_REF"
NEW_REF=$(tr -d '[:space:]' < supabase/.temp/project-ref)
[[ "$NEW_REF" == "$DEV_REF" ]] || stop "linked ref is '$NEW_REF', expected '$DEV_REF'."
[[ "$NEW_REF" != "$PROD_REF" ]] || stop "linked to production. Aborting."
say "linked ref verified: $NEW_REF"

say ""
say "== 4. Hold the journal so Stage A ends at production's head =="
HOLD_DIR=$(mktemp -d)
HELD="$HOLD_DIR/$(basename "$JOURNAL")"
mv "$JOURNAL" "$HELD"
say "held: $(basename "$JOURNAL") (restored automatically on exit)"

say ""
say "== 5. DRY RUN — nothing is applied =="
OUT="$HOLD_DIR/dryrun.txt"
supabase db push --dry-run 2>&1 | tee "$OUT" || true

PENDING=$(grep -oE '20[0-9]{12}' "$OUT" | sort -u | wc -l | tr -d ' ')
say ""
say "distinct migration versions in dry run: $PENDING (expected 77)"

if grep -q '20270118120400' "$OUT"; then
    stop "the dry run still lists the journal (20270118120400). It must not be applied in Stage A."
fi
if ! grep -q '20270118120300' "$OUT"; then
    say "NOTE: the guard is not listed as pending. If the dev project already has"
    say "      migrations applied, this is not the empty project we expect. Report it."
fi
[[ "$PENDING" == "77" ]] || stop "expected 77 pending migrations, got $PENDING. Report this output; do not push."

say ""
say "== RESULT =="
say "Dry run is correct: 77 pending, ending at the guard, journal excluded."
say "NOTHING was applied to any database. Send this output back before the push."
