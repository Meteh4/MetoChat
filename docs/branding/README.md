# Application icons

## Source

The assets come from the owner's Google Drive `metochat-logo` folder, file
`metochat-app-icon-kit.zip` (kit v1.1, Aperture m / Liquid Glass / Indigo),
retrieved on 2026-11-05. The default kit was used, not the separate Aurora variant.
The supplied artwork was not redrawn or recolored. The SVG masters in this
folder are retained for future exports; shipping assets use the kit's native
platform exports, not resized screenshots. The original archive and research
previews are deliberately not checked in.

## Integration

- **Android:** legacy square/round icons at mdpi through xxxhdpi; adaptive
  background, transparent foreground and dedicated monochrome layers at 432 px
  (108 dp at xxxhdpi). Both adaptive launcher names resolve to the same layers;
  the launcher applies its own mask. The manifest already references these names.
  The monochrome layer supports Android 13+ themed icons. Obsolete placeholder
  drawables were removed. Notification small icons remain separate: colored
  launcher artwork must not be used as an Android notification small icon.
- **iOS/iPadOS:** the existing Xcode universal single-size AppIcon catalog now
  uses the supplied opaque, alpha-free 1024 px artwork. System masking provides
  rounded corners. Empty dark/tinted entries were removed; no custom dark or
  tinted artwork was supplied. Xcode/system behavior applies to other appearances.
- **Desktop:** Compose native distributions use ICO (Windows), ICNS (macOS,
  supplied padding/shadow), and PNG (Linux). The desktop window explicitly loads
  the bundled PNG even when launched without an installer. Existing tray and
  notification rendering is unchanged.
- **Store:** `play-store-512.png` is the supplied opaque Google Play listing asset.
  The iOS catalog's 1024 px PNG also serves as the App Store source.
- No web/PWA assets are installed: this repository has no web application target.

## Verification

Run `python3 scripts/verify-app-icons.py` from the repository root. It checks PNG
sizes, Android adaptive resource references, iOS/store alpha-free formats, the
Windows ICO size directory and the macOS ICNS container. No dependencies required.

A full Android/desktop Gradle build requires a configured JDK and Android SDK;
iOS asset compilation requires Xcode on macOS. Before release, inspect the icon
on Android launchers with circle/squircle masks and themed icons, an iPhone/iPad,
and each desktop installer. Structural checks do not replace device review.
