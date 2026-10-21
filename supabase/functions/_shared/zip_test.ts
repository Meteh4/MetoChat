// Copyright MetoChat contributors.
import { buildZipArchive, crc32 } from "./zip.ts";

Deno.test("crc32 computes IEEE 802.3 checksum for standard test vector", () => {
  const bytes = new TextEncoder().encode("123456789");
  if (crc32(bytes) !== 0xcbf43926) {
    throw new Error(`Expected 0xcbf43926, got 0x${crc32(bytes).toString(16)}`);
  }
});

Deno.test("buildZipArchive writes valid local headers, central directory, and EOCD signature", () => {
  const archive = buildZipArchive([
    { name: "profile.json", content: '{"username":"metin_k"}' },
    { name: "README.txt", content: "MetoChat Data Export" },
  ]);

  const view = new DataView(archive.buffer);
  // Local file header signature PK\x03\x04
  if (view.getUint32(0, true) !== 0x04034b50) {
    throw new Error("Missing PK\\x03\\x04 local file header signature");
  }
  // End of central directory signature PK\x05\x06 at archive.length - 22
  const eocdOffset = archive.length - 22;
  if (view.getUint32(eocdOffset, true) !== 0x06054b50) {
    throw new Error("Missing PK\\x05\\x06 EOCD signature");
  }
  const entryCount = view.getUint16(eocdOffset + 10, true);
  if (entryCount !== 2) {
    throw new Error(`Expected 2 entries in EOCD, got ${entryCount}`);
  }
});
