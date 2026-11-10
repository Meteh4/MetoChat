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
REGISTRY="supabase/migrations/20270118120500_attachment_object_registry.sql"
REFERENCES="supabase/migrations/20270118120600_attachment_object_references.sql"
CAPTURE="supabase/migrations/20270118120700_attachment_reference_capture.sql"
BACKFILL="supabase/migrations/20270118120800_attachment_registry_backfill.sql"
GROUP_PHOTO="supabase/migrations/20270118120900_group_photo_registration.sql"
REMAINING="supabase/migrations/20270118121000_remaining_media_class_registration.sql"
BRANCH="arena/39eca1a8-metochat"

# Migrations present in this tree but NOT applied to production. Stage A applies
# production's exact set, so each one is held out of the tree and restored afterwards.
# Adding a new unapplied migration REQUIRES adding it here and to EXPECTED_TOTAL.
# The six P06 files are ORDER-DEPENDENT: 120600 references a table created by 120500,
# 120700/120800 reference both, and 120900 depends on all four (both tables, two of
# 120700's primitives, its gate table and the physical_state column 120800 adds), and
# 121000 depends on the same four, so a partial application fails on unresolved relations,
# functions or columns.
UNAPPLIED="$JOURNAL $REGISTRY $REFERENCES $CAPTURE $BACKFILL $GROUP_PHOTO $REMAINING"
UNAPPLIED_VERSIONS="20270118120400 20270118120500 20270118120600 20270118120700 20270118120800 20270118120900 20270118121000"
EXPECTED_TOTAL=84      # production's 77 + journal + P06-002/003/009/004/005/006
EXPECTED_PENDING=77    # exactly production's applied set, ending at the guard
HOLD_DIR=""
HELD=""                # space-separated temp paths currently held

say()  { printf '%s\n' "$*"; }
stop() { printf '\nSTOP: %s\n' "$*" >&2; exit 1; }

cleanup() {
    local rc=$?
    local h
    for h in $HELD; do
        if [[ -f "$h" ]]; then
            mv "$h" "supabase/migrations/$(basename "$h")"
            say "restored: $(basename "$h")"
        fi
    done
    HELD=""
    # rm -rf, not rmdir: the dry-run log lives in this directory, so rmdir always failed
    # and leaked the temp dir. The path is one this script created with mktemp -d.
    [[ -n "$HOLD_DIR" && -d "$HOLD_DIR" ]] && rm -rf "$HOLD_DIR" 2>/dev/null || true
    exit $rc
}
trap cleanup EXIT INT TERM

say "== 1. Pre-flight =="
[[ -d supabase/migrations ]] || stop "not a repository root."
command -v supabase >/dev/null 2>&1 || stop "supabase CLI not found."
[[ -f "$GUARD" ]]    || stop "guard migration missing; switch to $BRANCH first."
[[ -f "$JOURNAL" ]]  || stop "journal migration missing."
[[ -f "$REGISTRY" ]] || stop "P06-002 registry migration missing; it must be present so it can be held out."
[[ -f "$REFERENCES" ]] || stop "P06-003 reference migration missing; it must be present so it can be held out."
[[ -f "$CAPTURE" ]] || stop "P06-009 capture migration missing; it must be present so it can be held out."
[[ -f "$BACKFILL" ]] || stop "P06-004 backfill migration missing; it must be present so it can be held out."
[[ -f "$GROUP_PHOTO" ]] || stop "P06-005 group-photo migration missing; it must be present so it can be held out."
[[ -f "$REMAINING" ]] || stop "P06-006 remaining-classes migration missing; it must be present so it can be held out."

TOTAL=$(find supabase/migrations -name '*.sql' -type f | wc -l | tr -d ' ')
[[ "$TOTAL" == "$EXPECTED_TOTAL" ]] || stop "expected $EXPECTED_TOTAL migrations, found $TOTAL."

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
say "== 2. Hold the unapplied migrations =="
HOLD_DIR=$(mktemp -d)
for f in $UNAPPLIED; do
    [[ -f "$f" ]] || stop "cannot hold $(basename "$f"): not present in the tree."
    mv "$f" "$HOLD_DIR/$(basename "$f")"
    HELD="$HELD $HOLD_DIR/$(basename "$f")"
    say "held: $(basename "$f")"
done

say ""
say "== 3. Re-assert the dry run before writing =="
OUT="$HOLD_DIR/dryrun.txt"
supabase db push --linked --dry-run 2>&1 | tee "$OUT" || true
PENDING=$(grep -oE '20[0-9]{12}' "$OUT" | sort -u | wc -l | tr -d ' ')
for v in $UNAPPLIED_VERSIONS; do
    grep -q "$v" "$OUT" && stop "dry run lists an unapplied migration ($v). Aborting before any write."
done
[[ "$PENDING" == "$EXPECTED_PENDING" ]] || stop "expected $EXPECTED_PENDING pending, got '$PENDING'. Aborting before any write."
say "dry run re-verified: $EXPECTED_PENDING pending, all seven unapplied migrations excluded."

say ""
say "== 4. APPLY to dev =="
# --linked keeps targeting the hosted project when CLI v3 changes the default.
supabase db push --linked

say ""
say "== 5. Restore the held migrations and confirm the tree is clean =="
for h in $HELD; do
    [[ -f "$h" ]] || stop "held migration vanished from $h. Report this; check the tree manually."
    mv "$h" "supabase/migrations/$(basename "$h")"
    say "restored: $(basename "$h")"
done
HELD=""
if [[ -n "$(git status --porcelain supabase/migrations/ 2>/dev/null)" ]]; then
    git status --porcelain supabase/migrations/
    stop "migration directory is not clean. Report this output."
fi
say "migration directory clean."

say ""
say "== DONE =="
say "Stage A applied to MetoChat-Dev only. Next: run the §5 verification SQL in the"
say "dashboard SQL Editor and send the results. Do NOT push the journal or any P06 migration"
say "yet: none is applied to production, the six P06 files are order-dependent, and each"
say "needs its own explicit owner approval."
