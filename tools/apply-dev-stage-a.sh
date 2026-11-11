#!/usr/bin/env bash
# P00-055 Stage A — APPLY the 77 migrations to the isolated dev project.
# *** HISTORICAL: the isolated dev project has been deleted. See the retirement notice below. ***
#
# This WAS the write step, targeting ONLY MetoChat-Dev (jvgmwgzewzoruiesfqdn) and refusing
# production (wflcfgmqwymgqnuuxwqc) before any command ran. Both halves of that rule are obsolete:
# the dev project is gone and the single project is now the only permitted target.
#
# Run tools/setup-dev-environment.sh first and review its dry run. (Also retired.)
set -euo pipefail

# =============================================================================================
# RETIRED — N/A BY OWNER DECISION 2026-11-10. THIS SCRIPT REFUSES TO RUN.
#
# The second Supabase project this script targeted (MetoChat-Dev, jvgmwgzewzoruiesfqdn) HAS BEEN
# DELETED: GET /v1/projects/jvgmwgzewzoruiesfqdn returns `404 Resource has been removed` and
# list_projects returns exactly one project. The owner's decision, restated 2026-11-10: "Metochat
# dev kullanılmayacak. Dev diye bir şey yok... uygulama henüz yayınlanmadığı için ana proje zaten
# dev görevi görüyor. İçerisindeki tüm veri vazgeçilebilir test verileri."
#
# So the whole premise below is gone: there is no "production vs dev" pair to keep apart, no Stage A
# parity to reproduce, no set of files to hold out of a dry run, and the single project
# wflcfgmqwymgqnuuxwqc is now the only permitted target rather than a refused one.
#
# The file is KEPT, not deleted, so the reasoning and the guard technique stay traceable (owner's
# choice: retire under an N/A banner). Its constants are historical: EXPECTED_TOTAL/EXPECTED_PENDING
# and UNAPPLIED_VERSIONS describe the tree as it was on 2026-11-10, and the 13/13 stub-CLI evidence
# in AUDIT-078 refers to this script BEFORE the hard stop below was added.
#
# What to do instead: apply migrations with `supabase db push` against wflcfgmqwymgqnuuxwqc as
# described in docs/qa/p06-isolated-verification-runbook.md §2 (owner-run, all seven files, journal
# included). Do not resurrect this script by editing DEV_REF.
# =============================================================================================
cat >&2 <<'RETIRED'
STOP: this script is retired (N/A) by owner decision 2026-11-10.
The dev project it targeted no longer exists (404 Resource has been removed), and the single
project wflcfgmqwymgqnuuxwqc is now the only target — the opposite of what this script enforces.
See docs/qa/p06-isolated-verification-runbook.md §2 for the procedure that replaces it.
RETIRED
exit 2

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
RESERVATION="supabase/migrations/20270118121100_upload_reservation.sql"
BRANCH="arena/39eca1a8-metochat"

# Migrations present in this tree but NOT applied to production. Stage A applies
# production's exact set, so each one is held out of the tree and restored afterwards.
# Adding a new unapplied migration REQUIRES adding it here and to EXPECTED_TOTAL.
# The seven P06 files are ORDER-DEPENDENT: 120600 references a table created by 120500,
# 120700/120800 reference both, and 120900 depends on all four (both tables, two of
# 120700's primitives, its gate table and the physical_state column 120800 adds), and
# 121000 depends on the same four, and 121100 (P06-007) depends on 120500's table and state
# vocabulary, on 120700's register_attachment_object (which it replaces), on 120700's gate table
# and on 120600's references table (its new trigger), so a partial application fails on
# unresolved relations, functions or columns.
UNAPPLIED="$JOURNAL $REGISTRY $REFERENCES $CAPTURE $BACKFILL $GROUP_PHOTO $REMAINING $RESERVATION"
UNAPPLIED_VERSIONS="20270118120400 20270118120500 20270118120600 20270118120700 20270118120800 20270118120900 20270118121000 20270118121100"
EXPECTED_TOTAL=112     # every *.sql on disk; the number had drifted (85 vs 111) before P02-009/010 added one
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
