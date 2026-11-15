#!/usr/bin/env bash
# P00-055 Stage A — reproduce production in the isolated dev project.
# *** HISTORICAL: the isolated dev project has been deleted. See the retirement notice below. ***
#
# READ-ONLY against the database: links the project and runs a DRY RUN.
# It never calls `supabase db push` without --dry-run. The actual push is a
# separate, deliberate step taken only after this output has been reviewed.
#
# Target WAS: MetoChat-Dev (jvgmwgzewzoruiesfqdn), with production
# (wflcfgmqwymgqnuuxwqc) refused. That inversion no longer holds.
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

# Migrations present in this tree but NOT applied to production. Stage A reproduces
# production exactly, so each one is held out of the tree for the dry run and restored
# afterwards. Adding a new unapplied migration to the repository REQUIRES adding it here
# and to EXPECTED_TOTAL, or Stage A silently changes what it would apply.
# The seven P06 files are also ORDER-DEPENDENT: 120600 references a table created by
# 120500, 120700/120800 reference both, and 120900 depends on all four (it inserts into
# both tables, calls two of 120700's primitives, reads its gate table and writes the
# physical_state column 120800 adds), and 121000 depends on the same four (both tables,
# 120700's primitives and gate table, 120800's physical_state column), and 121100
# (P06-007) depends on 120500's table and state vocabulary, replaces 120700's
# register_attachment_object, reads 120700's gate table and adds a trigger to 120600's
# references table, so a partial application fails on unresolved relations, functions
# or columns.
UNAPPLIED="$JOURNAL $REGISTRY $REFERENCES $CAPTURE $BACKFILL $GROUP_PHOTO $REMAINING $RESERVATION"
UNAPPLIED_VERSIONS="20270118120400 20270118120500 20270118120600 20270118120700 20270118120800 20270118120900 20270118121000 20270118121100"
EXPECTED_TOTAL=112     # every *.sql on disk; the number had drifted (85 vs 111) before P02-009/010 added one
EXPECTED_PENDING=77    # exactly production's applied set, ending at the guard
HOLD_DIR=""
HELD=""                # space-separated temp paths currently held

say()  { printf '%s\n' "$*"; }
stop() { printf '\nSTOP: %s\n' "$*" >&2; exit 1; }

# Always put held migrations back, even on error or Ctrl-C. A missing migration file
# is a repository defect, never an acceptable end state of a setup script.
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

say "== 1. Repository checks =="
[[ -d supabase/migrations ]] || stop "not a repository root (no supabase/migrations). cd into the folder that contains supabase/."
command -v supabase >/dev/null 2>&1 || stop "supabase CLI not found on PATH."

if [[ ! -f "$GUARD" ]]; then
    stop "the retention guard migration is missing from this checkout.
Your working tree does not contain the branch this work lives on.
Run:  git fetch origin $BRANCH && git switch $BRANCH
Then re-run this block. Nothing has been changed."
fi
[[ -f "$JOURNAL" ]]  || stop "journal migration missing; expected it at $JOURNAL."
[[ -f "$REGISTRY" ]] || stop "P06-002 registry migration missing; expected it at $REGISTRY.
It is unapplied, but Stage A still needs it present so it can be held out of the dry run."
[[ -f "$REFERENCES" ]] || stop "P06-003 reference migration missing; expected it at $REFERENCES.
It is unapplied, but Stage A still needs it present so it can be held out of the dry run."
[[ -f "$CAPTURE" ]] || stop "P06-009 capture migration missing; expected it at $CAPTURE.
It is unapplied, but Stage A still needs it present so it can be held out of the dry run."
[[ -f "$BACKFILL" ]] || stop "P06-004 backfill migration missing; expected it at $BACKFILL.
It is unapplied, but Stage A still needs it present so it can be held out of the dry run."
[[ -f "$GROUP_PHOTO" ]] || stop "P06-005 group-photo migration missing; expected it at $GROUP_PHOTO.
It is unapplied, but Stage A still needs it present so it can be held out of the dry run."
[[ -f "$REMAINING" ]] || stop "P06-006 remaining-classes migration missing; expected it at $REMAINING.
It is unapplied, but Stage A still needs it present so it can be held out of the dry run."

TOTAL=$(find supabase/migrations -name '*.sql' -type f | wc -l | tr -d ' ')
say "migrations present: $TOTAL (expected $EXPECTED_TOTAL = production's 77 + 7 unapplied)"
[[ "$TOTAL" == "$EXPECTED_TOTAL" ]] || stop "expected $EXPECTED_TOTAL migration files, found $TOTAL. Report this number; do not proceed."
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
say "== 4. Hold the unapplied migrations so Stage A ends at production's head =="
HOLD_DIR=$(mktemp -d)
for f in $UNAPPLIED; do
    [[ -f "$f" ]] || stop "cannot hold $(basename "$f"): not present in the tree."
    mv "$f" "$HOLD_DIR/$(basename "$f")"
    HELD="$HELD $HOLD_DIR/$(basename "$f")"
    say "held: $(basename "$f") (restored automatically on exit)"
done

say ""
say "== 5. DRY RUN — nothing is applied =="
OUT="$HOLD_DIR/dryrun.txt"
supabase db push --dry-run 2>&1 | tee "$OUT" || true

PENDING=$(grep -oE '20[0-9]{12}' "$OUT" | sort -u | wc -l | tr -d ' ')
say ""
say "distinct migration versions in dry run: $PENDING (expected $EXPECTED_PENDING)"

for v in $UNAPPLIED_VERSIONS; do
    if grep -q "$v" "$OUT"; then
        stop "the dry run still lists an unapplied migration ($v). It must not be applied in Stage A."
    fi
done
if ! grep -q '20270118120300' "$OUT"; then
    say "NOTE: the guard is not listed as pending. If the dev project already has"
    say "      migrations applied, this is not the empty project we expect. Report it."
fi
[[ "$PENDING" == "$EXPECTED_PENDING" ]] || stop "expected $EXPECTED_PENDING pending migrations, got $PENDING. Report this output; do not push."

say ""
say "== RESULT =="
say "Dry run is correct: $EXPECTED_PENDING pending, ending at the guard, with all seven unapplied"
say "migrations excluded (journal, P06-002 registry, P06-003 references, P06-009 capture,"
say "P06-004 backfill, P06-005 group photos, P06-006 remaining classes). NOTHING was applied to"
say "any database. Send this output back before the push."
