#!/usr/bin/env bash
# Reproducible bundle of the `send-push` Edge Function (ADR 0050, §6).
#
# The Supabase CLI bundles the TypeScript entrypoint itself; the dashboard editor and the
# Management API take ONE self-contained file instead. This script produces that file from the
# current source with a pinned esbuild, so the deployed version can always be traced back to a
# commit. It also writes the exact body that the Management API / dashboard receives: the same
# bundle with its string delimiters normalised to single quotes (a lossless transformation here —
# the generated bundle contains no apostrophes), which keeps six regex backslashes as the only
# escaped characters in the JSON payload.
#
# Usage:
#   scripts/bundle-send-push.sh [project-ref]
#   SUPABASE_PROJECT_REF=<ref> scripts/bundle-send-push.sh
#
# Outputs (outside the repository, in /tmp):
#   send-push.mjs          pure esbuild bundle — paste this into the dashboard editor
#   send-push.deploy.mjs   the normalised body shipped by the Management API
#   send-push.deploy.json  connector/Management-API input, when a project ref was given
#
# This does NOT deploy anything. Deploy with `supabase functions deploy send-push`, paste
# send-push.mjs into the dashboard, or pass send-push.deploy.json to the Management API.
set -euo pipefail

cd "$(dirname "$0")/.."

ESBUILD_VERSION="0.28.2"
ENTRYPOINT="supabase/functions/send-push/index.ts"
RAW="/tmp/send-push.mjs"
BODY="/tmp/send-push.deploy.mjs"
INPUT="/tmp/send-push.deploy.json"
PROJECT_REF="${1:-${SUPABASE_PROJECT_REF:-}}"

if [[ ! -f "$ENTRYPOINT" ]]; then
  echo "Missing $ENTRYPOINT; run this script from a checkout of MetoChat." >&2
  exit 1
fi

npx --yes "esbuild@${ESBUILD_VERSION}" "$ENTRYPOINT" \
  --bundle --format=esm --platform=neutral --target=es2022 --minify --outfile="$RAW"

python3 - "$RAW" "$BODY" "$INPUT" "$PROJECT_REF" "$ESBUILD_VERSION" <<'PY'
from __future__ import annotations

import hashlib
import json
import pathlib
import sys

raw_path, body_path, input_path, project_ref, esbuild_version = sys.argv[1:6]
raw = pathlib.Path(raw_path).read_text(encoding="utf-8")

# esbuild emits only double-quoted strings here. If a future source change introduces an
# apostrophe, the normalisation would no longer be lossless: fail loudly rather than shipping a
# function with a changed string. The pure bundle in send-push.mjs is always usable.
if "'" in raw:
    raise SystemExit(
        "The bundle now contains an apostrophe; the single-quote normalisation is no longer "
        "lossless. Deploy send-push.mjs (the raw bundle) through the CLI or dashboard instead."
    )

body = raw.replace('"', "'")
pathlib.Path(body_path).write_text(body, encoding="utf-8")

if project_ref:
    payload = {
        "project_ref": project_ref,
        "function_slug": "send-push",
        "body": body,
        "verify_jwt": False,
    }
    pathlib.Path(input_path).write_text(
        json.dumps(payload, ensure_ascii=False, separators=(",", ":")), encoding="utf-8"
    )

def digest(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()

print(f"esbuild           : {esbuild_version}")
print(f"raw bundle        : {raw_path} ({len(raw)} bytes, sha256 {digest(raw)})")
print(f"deployed body     : {body_path} ({len(body)} bytes, sha256 {digest(body)})")
if project_ref:
    print(f"management input  : {input_path} (project {project_ref})")
else:
    print("management input  : skipped (pass a project ref as the first argument)")
PY

echo
echo "Deploy with: supabase functions deploy send-push"
echo "or paste $RAW into the dashboard editor, then confirm the function version increments."
