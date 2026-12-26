#!/usr/bin/env python3
"""Validate shipped launcher assets without third-party dependencies."""
import json
from pathlib import Path
import struct
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "androidApp/src/main/res"
ANDROID = "{http://schemas.android.com/apk/res/android}"


def png(path, size, opaque=False):
    data = path.read_bytes()
    assert data[:8] == b"\x89PNG\r\n\x1a\n", path
    width, height, depth, color = struct.unpack(">IIBB", data[16:26])
    assert (width, height) == (size, size), (path, width, height)
    if opaque:
        assert color in (0, 2), (path, "Expected an alpha-free PNG")
        assert b"tRNS" not in data, (path, "Unexpected transparency")


def main():
    for density, size in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
        for name in ("ic_launcher", "ic_launcher_round"):
            png(RES / f"mipmap-{density}/{name}.png", size)
    for name in ("ic_launcher", "ic_launcher_round"):
        tree = ET.parse(RES / f"mipmap-anydpi-v26/{name}.xml").getroot()
        assert tree.tag == "adaptive-icon"
        for layer in ("background", "foreground", "monochrome"):
            resource = tree.find(layer).attrib[ANDROID + "drawable"]
            assert resource.startswith("@mipmap/")
            png(RES / f"mipmap-xxxhdpi/{resource.split('/')[1]}.png", 432)
    catalog = ROOT / "iosApp/iosApp/Assets.xcassets/AppIcon.appiconset"
    for entry in json.loads((catalog / "Contents.json").read_text())["images"]:
        png(catalog / entry["filename"], 1024, opaque=True)
    icons = ROOT / "desktopApp/src/main/resources/icons"
    png(icons / "metochat.png", 512)
    ico = (icons / "metochat.ico").read_bytes()
    reserved, kind, count = struct.unpack("<HHH", ico[:6])
    assert reserved == 0 and kind == 1 and count >= 7
    sizes = {ico[6 + i * 16] or 256 for i in range(count)}
    assert {16, 24, 32, 48, 64, 128, 256} <= sizes
    icns = (icons / "metochat.icns").read_bytes()
    assert icns[:4] == b"icns" and struct.unpack(">I", icns[4:8])[0] == len(icns)
    png(ROOT / "docs/branding/play-store-512.png", 512, opaque=True)
    print("App icon checks passed: Android, iOS, desktop and Play Store.")


if __name__ == "__main__":
    main()
