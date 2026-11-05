#!/usr/bin/env python3
"""Static native Apple Sign-In build checks (not a signed-build or device test)."""

import plistlib
import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
CONFIG = ROOT / "iosApp/Configuration/Config.xcconfig"
PROJECT = ROOT / "iosApp/iosApp.xcodeproj/project.pbxproj"
APP_INFO = ROOT / "iosApp/iosApp/Info.plist"
BRIDGE = ROOT / "iosApp/iosApp/NativeSignIn/NativeSignInBridge.swift"


class IosAppleSignInConfigTest(unittest.TestCase):
    def test_app_id_matches_registered_value_independent_of_signing_team(self) -> None:
        config = CONFIG.read_text()
        self.assertRegex(
            config,
            r"(?m)^METO_IOS_BUNDLE_ID=com\.metoly\.metochat$",
        )  # The signing team must not become part of the registered bundle ID.
        self.assertRegex(config, r"(?m)^PRODUCT_BUNDLE_IDENTIFIER=\$\(METO_IOS_BUNDLE_ID\)$")
        self.assertRegex(config, r'(?m)^#include\? "Local\.xcconfig"$')
        self.assertIn('DEVELOPMENT_TEAM = "$(TEAM_ID)";', PROJECT.read_text())

    def test_extensions_use_the_same_app_id_for_debug_and_release(self) -> None:
        project = PROJECT.read_text()
        for extension in ("ShareExtension", "WidgetExtension"):
            assignment = f'PRODUCT_BUNDLE_IDENTIFIER = "$(METO_IOS_BUNDLE_ID).{extension}";'
            self.assertEqual(project.count(assignment), 2, f"{extension}: Debug and Release")
            self.assertNotIn(f"MetoChat$(TEAM_ID).{extension}", project)

    def test_native_sheet_requires_both_flags(self) -> None:
        info = plistlib.loads(APP_INFO.read_bytes())
        self.assertEqual(info["MetoNativeAppleSignIn"], "$(METO_NATIVE_APPLE_SIGN_IN)")
        self.assertEqual(info["MetoAppleCapabilities"], "$(METO_APPLE_CAPABILITIES)")
        bridge = BRIDGE.read_text()
        method = re.search(
            r"func isAppleSignInAvailable\(\) -> Bool \{(.*?)\n    \}",
            bridge,
            re.DOTALL,
        )
        self.assertIsNotNone(method)
        self.assertIn('object(forInfoDictionaryKey: "MetoNativeAppleSignIn")', method.group(1))
        self.assertIn('object(forInfoDictionaryKey: "MetoAppleCapabilities")', method.group(1))
        self.assertIn('flag?.uppercased() == "YES" && capabilities?.uppercased() == "YES"', method.group(1))
        request = re.search(
            r"func signInWithApple\(callback: IosNativeSignInCallback\) \{(.*?)\n    \}",
            bridge,
            re.DOTALL,
        )
        self.assertIsNotNone(request)
        self.assertIn("guard isAppleSignInAvailable() else {", request.group(1))
        self.assertIn(
            'callback.onUnavailable(reason: "Native Apple Sign-In is not configured for this build")',
            request.group(1),
        )

    def test_capability_entitlements_stay_available_for_both_builds(self) -> None:
        for name in ("MetoChat.entitlements", "MetoChatProduction.entitlements"):
            entitlements = plistlib.loads((CONFIG.parent / name).read_bytes())
            self.assertEqual(entitlements["com.apple.developer.applesignin"], ["Default"])
            self.assertEqual(
                entitlements["com.apple.security.application-groups"],
                ["group.com.metoly.metochat.Metochat"],
            )


if __name__ == "__main__":
    unittest.main()
