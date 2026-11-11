#!/usr/bin/env bash
# Kept so the earlier instruction keeps working; the implementation is scripts/selftest.
exec "$(dirname "$0")/selftest" "$@"
