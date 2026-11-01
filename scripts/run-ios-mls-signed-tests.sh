#!/usr/bin/env bash
# Run the actual Kotlin/Native iOS tests in a separate, signed simulator app process.
# Gradle's xcrun simctl spawn --standalone process has no app Keychain (errSecNotAvailable).
# This runner never reads the production app's sandbox, Keychain service or account.
# Usage: ./scripts/run-ios-mls-signed-tests.sh [smoke|all] [simulator-UDID]
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
[[ "$(uname -s)" == Darwin ]] || { echo "An Xcode-equipped Mac is required." >&2; exit 1; }
for tool in xcrun codesign python3; do
    command -v "$tool" >/dev/null || { echo "Missing $tool." >&2; exit 1; }
done

mode="${1:-smoke}"
[[ "$mode" == smoke || "$mode" == all ]] || { echo "Usage: $0 [smoke|all] [simulator-UDID]" >&2; exit 1; }
bin_dir="$ROOT/core/data/build/bin/iosSimulatorArm64/debugTest"
shopt -s nullglob
binaries=("$bin_dir"/*.kexe)
shopt -u nullglob
[[ ${#binaries[@]} -eq 1 && -s "${binaries[0]}" ]] || {
    echo "Expected one linked iOS simulator test executable in $bin_dir." >&2
    echo "Run ./gradlew :core:data:linkDebugTestIosSimulatorArm64 --stacktrace --no-daemon first." >&2
    exit 1
}

device="${2:-}"
if [[ -z "$device" ]]; then
    device="$(xcrun simctl list -j devices booted | python3 -c '
import json, sys
devices = [d for runtime in json.load(sys.stdin)["devices"].values() for d in runtime
           if d.get("state") == "Booted" and d.get("isAvailable", True)
           and (d.get("name", "").startswith("iPhone") or d.get("name", "").startswith("iPad"))]
if len(devices) == 1:
    print(devices[0]["udid"])
elif len(devices) > 1:
    sys.exit("Multiple iOS simulators booted: pass one simulator UDID as the second argument")
')"
    if [[ -z "$device" ]]; then
        device="$(xcrun simctl list -j devices available | python3 -c '
import json, sys
devices = [d for runtime in json.load(sys.stdin)["devices"].values() for d in runtime
           if d.get("isAvailable", True) and d.get("name", "").startswith("iPhone")]
if not devices:
    sys.exit("No available iPhone simulator: install an iOS simulator in Xcode")
print(devices[0]["udid"])
')"
        echo "Booting dedicated iOS test simulator $device"
        xcrun simctl boot "$device"
    fi
fi
xcrun simctl bootstatus "$device" -b

# A test-only bundle ID and an isolated app sandbox are essential. Never sign or install the
# production app here. Keep the disposable bundle out of Git, but retain the local test log.
bundle_id="com.metoly.metochat.mls.signedtests"
log_dir="$ROOT/core/data/build/ios-mls-signed-tests"
mkdir -p "$log_dir"
work="$(mktemp -d "${TMPDIR:-/tmp}/metochat-mls-tests.XXXXXXXX")"
trap 'rm -rf "$work"' EXIT
app="$work/MetoChatMlsTests.app"
mkdir -p "$app"
cp "${binaries[0]}" "$app/MetoChatMlsTests"
chmod 755 "$app/MetoChatMlsTests"
cat > "$app/Info.plist" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleIdentifier</key><string>$bundle_id</string>
<key>CFBundleExecutable</key><string>MetoChatMlsTests</string>
<key>CFBundleName</key><string>MetoChat MLS Tests</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleShortVersionString</key><string>1.0</string>
<key>CFBundleVersion</key><string>1</string>
<key>LSRequiresIPhoneOS</key><true/>
<key>MinimumOSVersion</key><string>18.2</string>
<key>CFBundleSupportedPlatforms</key><array><string>iPhoneSimulator</string></array>
<key>UIDeviceFamily</key><array><integer>1</integer><integer>2</integer></array>
</dict></plist>
EOF
# A code signature without an application identifier/keychain group still returns -34018
# (errSecMissingEntitlement) on modern iOS simulators. Grant ONLY this disposable test app
# its own Keychain group; never reuse the production app ID or request App Groups/APNs.
entitlements="$work/MetoChatMlsTests.entitlements"
cat > "$entitlements" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>application-identifier</key><string>$bundle_id</string>
<key>keychain-access-groups</key><array><string>$bundle_id</string></array>
</dict></plist>
EOF
codesign --force --sign - --timestamp=none --identifier "$bundle_id" \
    --entitlements "$entitlements" "$app"
codesign --verify --strict "$app"
# Record the ACTUAL embedded signing metadata before the temporary bundle is removed. A
# successful codesign command by itself does not prove that SpringBoard accepts the entitlement.
{
    codesign --display --verbose=2 "$app"
    codesign --display --entitlements :- "$app"
} > "$log_dir/$mode-signature.log" 2>&1 || true
# Switching an already-installed disposable app from no entitlements to an entitled signature
# can leave stale LaunchServices state. Uninstall ONLY this test bundle, never the product app.
if xcrun simctl get_app_container "$device" "$bundle_id" app >/dev/null 2>&1; then
    xcrun simctl uninstall "$device" "$bundle_id"
fi
xcrun simctl install "$device" "$app"
log="$log_dir/$mode.log"
echo "Running $mode tests in signed app $bundle_id on $device; log: $log"
# simctl launch attaches to this app's console. Unlike Gradle's bare simctl spawn, launch
# supplies an installed app identity and Keychain context. Do not suppress test exit codes.
launch=(--terminate-running-process --console "$device" "$bundle_id")
if [[ "$mode" == smoke ]]; then
    launch+=('--ktest_filter=*IosMlsNativeSmokeTest*')
fi
if ! xcrun simctl launch "${launch[@]}" 2>&1 | tee "$log"; then
    # A generic SBMainWorkspace denial hides its real Security/NotFound/Launch error. Capture
    # only recent, test-bundle-related simulator records; never infer a security cause from it.
    diagnostic="$log_dir/$mode-launch-diagnostics.log"
    xcrun simctl spawn "$device" log show --last 4m --info --style compact \
        --predicate '(eventMessage CONTAINS[c] "com.metoly.metochat.mls.signedtests" OR eventMessage CONTAINS[c] "MetoChatMlsTests")' \
        > "$diagnostic" 2>&1 || true
    echo "Simulator rejected the test app. Signature: $log_dir/$mode-signature.log"
    echo "Simulator launch diagnostics: $diagnostic"
    tail -n 45 "$diagnostic" || true
    exit 1
fi

# simctl may exit 0 even when the app crashes or exits before it prints a result. Fail closed
# unless every selected test ran, all three Keychain/SQLCipher cases passed, and no test failed.
python3 - "$log" "$mode" <<'PY'
import re
import sys
from pathlib import Path

text = Path(sys.argv[1]).read_text(errors='replace')
mode = sys.argv[2]
started = re.findall(r'\[\s*RUN\s*\]\s*([^\r\n]+)', text)
passed = re.findall(r'\[\s*OK\s*\]\s*([^\r\n]+)', text)
summary = re.findall(r'\[\s*PASSED\s*\]\s*(\d+) tests?\.', text)
required = (
    'keychainSqlcipherSignerAndExactPackagesSurviveColdReopen',
    'deletedKeychainItemAndPartialReservationNeverRegenerate',
    'serviceScopedErasureClearsOrphanedKeysAndReservations',
)
minimum = 3 if mode == 'smoke' else 501  # the last user-reported suite ran 501 tests
ok = (len(summary) == 1 and int(summary[0]) == len(started) == len(passed)
      and len(started) >= minimum and not re.search(r'\[\s*(?:FAILED|SKIPPED)\s*\]', text)
      and all(any(name in line for line in passed) for name in required))
if not ok:
    sys.exit(f'Signed iOS test verification failed (ran {len(started)}, passed {len(passed)}). '
             f'Inspect {sys.argv[1]}; no iOS smoke is claimed as passing.')
print(f'Signed iOS {mode} test verification passed: {len(passed)} real simulator tests.')
PY
