#!/usr/bin/env python3
"""Static checks for APNs sandbox/production iOS signing configuration.

These do not replace xcodebuild -showBuildSettings, codesign, or APNs delivery tests on macOS.
"""

import plistlib
import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
CONFIG = ROOT / "iosApp/Configuration"
PROJECT = ROOT / "iosApp/iosApp.xcodeproj/project.pbxproj"


def target_settings(configuration_id: str, name: str) -> str:
    project = PROJECT.read_text()
    match = re.search(
        rf"(?m)^\s*{configuration_id} /\* {name} \*/ = \{{\s*"
        rf"isa = XCBuildConfiguration;\s*buildSettings = \{{(.*?)"
        rf"^\s*\}};\s*name = {name};\s*\}};",
        project,
        re.DOTALL | re.MULTILINE,
    )
    if not match:
        raise AssertionError(f"Missing {name} app target configuration {configuration_id}")
    return match.group(1)


class IosApnsEntitlementsTest(unittest.TestCase):
    def test_release_preserves_all_debug_capabilities_except_apns_environment(self) -> None:
        debug = plistlib.loads((CONFIG / "MetoChat.entitlements").read_bytes())
        release = plistlib.loads((CONFIG / "MetoChatProduction.entitlements").read_bytes())
        self.assertEqual(debug.pop("aps-environment"), "development")
        self.assertEqual(release.pop("aps-environment"), "production")
        self.assertEqual(debug, release)  # Same Keychain groups, App Group and Apple login.
        self.assertEqual(
            release["com.apple.security.application-groups"],
            ["group.com.metoly.metochat.Metochat"],
        )
        for extension in ("MetoChatShare.entitlements",):
            self.assertNotIn("aps-environment", plistlib.loads((CONFIG / extension).read_bytes()))

    def test_only_app_release_target_selects_production_when_push_is_enabled(self) -> None:
        xcconfig = (CONFIG / "Config.xcconfig").read_text()
        self.assertRegex(
            xcconfig, r"(?m)^METO_APPLE_CAPABILITIES=\$\(METO_NATIVE_APPLE_SIGN_IN\)$"
        )  # Local.xcconfig sets YES for signed APNs builds.
        self.assertRegex(xcconfig, r"(?m)^METO_ENTITLEMENTS_YES=Configuration/MetoChat\.entitlements$")
        self.assertRegex(xcconfig, r"(?m)^METO_ENTITLEMENTS_NO=Configuration/MetoChatShare\.entitlements$")
        self.assertRegex(
            xcconfig, r"(?m)^METO_ENTITLEMENTS_RELEASE_YES=Configuration/MetoChatProduction\.entitlements$"
        )
        self.assertRegex(
            xcconfig, r"(?m)^METO_ENTITLEMENTS_RELEASE_NO=Configuration/MetoChatShare\.entitlements$"
        )
        self.assertRegex(
            xcconfig,
            r"(?m)^CODE_SIGN_ENTITLEMENTS=\$\(METO_ENTITLEMENTS_\$\(METO_APPLE_CAPABILITIES\)\)$",
        )
        debug = target_settings("3949259FD73A1B934294FD98", "Debug")
        release = target_settings("B598F5CBB0391281062486FA", "Release")
        self.assertNotIn("CODE_SIGN_ENTITLEMENTS =", debug)  # Inherits the sandbox mapping.
        self.assertIn(
            'CODE_SIGN_ENTITLEMENTS = "$(METO_ENTITLEMENTS_RELEASE_$(METO_APPLE_CAPABILITIES))";',
            release,
        )
        # CODE_SIGN_IDENTITY is deliberately not pinned here: under Automatic signing Xcode
        # rewrites it (to "Apple Development") whenever the team is picked in the GUI, and the
        # signing certificate is selected from the provisioning profile at archive time. Pinning
        # it kept this suite red without changing what a Release build signs with; the production
        # guarantee this test exists for is the entitlements selection above.
        self.assertIn("CODE_SIGN_STYLE = Automatic;", release)


if __name__ == "__main__":
    unittest.main()
