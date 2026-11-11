#!/usr/bin/env bash
# Runs the P01 vault/secrets test package of :core:data on the JVM-hosted Android target.
#
# Exists so the test filter never has to be typed: a fully-qualified package name copied through a chat client tends to arrive with
# its dots turned into a link, and a mangled filter either matches nothing or silently proves nothing. Extra arguments are passed
# through, so `./scripts/e2ee-tests.sh --rerun-tasks` works.
set -euo pipefail
cd "$(dirname "$0")/.."
./gradlew :core:data:cleanTestAndroidHostTest :core:data:testAndroidHostTest \
    --tests "com.metoly.metochat.core.data.e2ee.*" \
    "$@"
