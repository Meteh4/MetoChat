#!/usr/bin/env python3
"""Host-only checks for the product app's native MLS link and Xcode build phase.

These tests do not replace a signed Xcode build or inspect a compiled Rust archive.
"""

import json
import os
import re
import subprocess
import tempfile
import unittest
from pathlib import Path


REPO = Path(__file__).resolve().parents[2]
PROJECT = (REPO / "iosApp/iosApp.xcodeproj/project.pbxproj").read_text()
CONFIG = (REPO / "iosApp/Configuration/Config.xcconfig").read_text()


def object_block(object_id: str) -> str:
    match = re.search(rf"\t\t{object_id} /\*[^\n]*\*/ = \{{", PROJECT)
    if match is None:
        raise AssertionError(f"Missing Xcode project object {object_id}")
    end = PROJECT.index("\n\t\t};", match.end())
    return PROJECT[match.start():end]


def kotlin_build_phase() -> str:
    phase = object_block("048A2A515BBBA498235B8F66")
    match = re.search(r'\bshellScript = ("(?:\\.|[^"\\])*");', phase)
    if match is None:
        raise AssertionError("Missing or malformed Kotlin framework build phase")
    return json.loads(match.group(1))


class IOSMLSXcodeLinkingTest(unittest.TestCase):
    def test_app_only_has_selected_native_archive_at_final_link(self) -> None:
        self.assertRegex(CONFIG, r"(?m)^METO_MLS_RUST_TARGET=aarch64-apple-ios$")
        self.assertRegex(CONFIG, r"(?m)^METO_MLS_RUST_TARGET\[sdk=iphonesimulator\*\]=aarch64-apple-ios-sim$")
        self.assertNotIn("OTHER_LDFLAGS=", CONFIG)  # Shared xcconfig must not link the extensions.
        self.assertEqual(PROJECT.count('"-lmetochat_mls_native_namespaced",'), 2)
        for object_id in ("3949259FD73A1B934294FD98", "B598F5CBB0391281062486FA"):
            with self.subTest(configuration=object_id):
                app = object_block(object_id)
                self.assertIn('"$(inherited)"', app)
                self.assertIn('$(METO_MLS_RUST_TARGET)/release', app)
                self.assertIn('"-lmetochat_mls_native_namespaced"', app)
                self.assertIn('"-framework",\n\t\t\t\t\tSecurity,', app)
                self.assertNotIn("CODE_SIGNING_ALLOWED = NO", app)
        for object_id in (
            "AEEEEEEEEEEEEEEEEEEEEEEE", "AFFFFFFFFFFFFFFFFFFFFFFF",  # ShareExtension
            "B10B00000000000000000001", "B10C00000000000000000001",  # WidgetExtension
        ):
            with self.subTest(extension=object_id):
                # Extension build configurations are intentionally single-line project objects.
                lines = [line for line in PROJECT.splitlines()
                         if f"{object_id} /*" in line and "isa = XCBuildConfiguration;" in line]
                self.assertEqual(len(lines), 1)
                self.assertNotIn("-lmetochat_mls_native_namespaced", lines[0])
        target = object_block("E0C057958CCE04AF95F3D679")
        self.assertLess(target.index("/* Compile Kotlin Framework */"), target.index("/* Sources */"))

    def run_build_phase(self, platform: str, *, native_fails: bool = False,
                        ide_skips: bool = False, configuration: str = "Debug"
                        ) -> tuple[subprocess.CompletedProcess[str], str]:
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / "iosApp").mkdir()
            (root / "scripts").mkdir()
            events = root / "events"
            native = root / "scripts/build-ios-mls-native.sh"
            native.write_text(
                '#!/bin/sh\nprintf "rust:%s\\n" "$1" >> "$STUB_EVENTS"\n'
                '[ "${STUB_NATIVE_FAIL:-0}" != 1 ] || exit 42\n'
            )
            native.chmod(0o755)
            gradlew = root / "gradlew"
            gradlew.write_text('#!/bin/sh\nprintf "gradle:%s\\n" "$*" >> "$STUB_EVENTS"\n')
            gradlew.chmod(0o755)
            phase = root / "phase.sh"
            phase.write_text(kotlin_build_phase())
            result = subprocess.run(
                ["sh", str(phase)], capture_output=True, text=True, check=False,
                env={**os.environ, "SRCROOT": str(root / "iosApp"), "PLATFORM_NAME": platform,
                     "CONFIGURATION": configuration, "STUB_EVENTS": str(events),
                     "STUB_NATIVE_FAIL": str(int(native_fails)),
                     "OVERRIDE_KOTLIN_BUILD_IDE_SUPPORTED": "YES" if ide_skips else "NO"},
            )
            return result, events.read_text() if events.exists() else ""

    def test_phase_builds_correct_sdk_before_gradle(self) -> None:
        phase = kotlin_build_phase()
        self.assertTrue(phase.startswith("set -e\n"), "Native failures must stop the Xcode build")
        self.assertIn("$HOME/.cargo/bin", phase)  # Finder-launched Xcode needs rustup in PATH.
        self.assertNotIn("CODE_SIGNING_ALLOWED=NO", phase)
        for platform, target in (("iphoneos", "device"), ("iphonesimulator", "simulator")):
            with self.subTest(platform=platform):
                result, events = self.run_build_phase(platform)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(
                    events, f"rust:{target}\ngradle::shared:embedAndSignAppleFrameworkForXcode\n"
                )

    def test_build_fails_closed_when_native_fails_or_platform_is_unsupported(self) -> None:
        result, events = self.run_build_phase("iphoneos", native_fails=True)
        self.assertEqual(result.returncode, 42)
        self.assertEqual(events, "rust:device\n")  # Gradle must never run after a failed build.
        result, events = self.run_build_phase("appletvos")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Unsupported MLS Apple platform", result.stderr)
        self.assertEqual(events, "")

    def test_ide_sync_remains_noop(self) -> None:
        result, events = self.run_build_phase("iphoneos", ide_skips=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(events, "")

    def test_release_cannot_skip_native_or_kotlin_build(self) -> None:
        result, events = self.run_build_phase("iphoneos", configuration="Release", ide_skips=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Cannot skip native MLS or Kotlin framework build", result.stderr)
        self.assertEqual(events, "")
        result, events = self.run_build_phase("iphoneos", configuration="Release")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(events, "rust:device\ngradle::shared:embedAndSignAppleFrameworkForXcode\n")


if __name__ == "__main__":
    unittest.main()
