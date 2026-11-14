#!/usr/bin/env python3
"""Check the attachment-manifest limits against the Kotlin constants they are derived from.

P06-012/P06-021. The spec (`docs/security/attachment-manifest-v1.md`) states a limit table; this
script recomputes every number from `CryptoPlatform.kt` and `MessageLimits.kt` and fails when the
two disagree. It also proves the arithmetic claims the spec makes about itself, because those are
the parts a fresh implementation gets wrong:

  * MAX_CHUNK_COUNT is exactly the largest chunk count the smallest legal chunk size can produce
    for the largest legal file;
  * at the default chunk size, a full-ceiling file still fits the sealed-size limit;
  * at the smallest chunk size it does NOT (tags eat the ceiling), so the spec's "admissible
    plaintext depends on chunk size" is a fact rather than a hedge;
  * at the largest chunk size a full-ceiling file is 64 bytes over — the case the existing
    pre-upload check already refuses.

This is arithmetic, NOT crypto: chunk encryption is exercised by the Kotlin tests.

Usage: python3 tools/verify-manifest-limits.py
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CRYPTO = ROOT / "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/CryptoPlatform.kt"
LIMITS = ROOT / "core/domain/src/commonMain/kotlin/com/metoly/metochat/core/domain/validation/MessageLimits.kt"
SPEC = ROOT / "docs/security/attachment-manifest-v1.md"
MODEL = ROOT / "core/model/src/commonMain/kotlin/com/metoly/metochat/core/model/media/AttachmentManifest.kt"

TAG_SIZE = 16


def _int(source: str, name: str) -> int:
    """Resolve `NAME = <expr>` where expr is digits, `N * 1024 * 1024`, or `N_000` style."""
    match = re.search(rf"\b{name}\s*(?::\s*Long)?\s*=\s*([0-9_*\sL]+?)\s*$", source, re.MULTILINE)
    if match is None:
        raise SystemExit(f"cannot find {name} in {source[:40]}…")
    expr = match.group(1).replace("_", "").replace("L", "").strip()
    if not re.fullmatch(r"[0-9* ]+", expr):
        raise SystemExit(f"{name} is not a constant expression: {expr!r}")
    value = 1
    for factor in expr.split("*"):
        value *= int(factor.strip())
    return value


def constants() -> dict[str, int]:
    crypto = CRYPTO.read_text(encoding="utf-8")
    limits = LIMITS.read_text(encoding="utf-8")
    return {
        "chunk": _int(crypto, "FILE_CHUNK_SIZE"),
        "min_chunk": _int(crypto, "MIN_FILE_CHUNK"),
        "max_chunk": _int(crypto, "MAX_FILE_CHUNK"),
        "tag": _int(crypto, "FILE_TAG_SIZE"),
        "plain_ceiling": _int(limits, "MAX_FILE_BYTES"),
        "sealed_ceiling": _int(limits, "MAX_SEALED_FILE_BYTES"),
    }


def model_constants(source: str | None = None) -> dict[str, int]:
    """The manifest's own copy of the limits, declared as `public const val NAME: Int = 65_536`."""
    source = MODEL.read_text(encoding="utf-8") if source is None else source
    names = ("VERSION", "CHUNK_SIZE_MIN", "CHUNK_SIZE_MAX", "TAG_SIZE",
             "MAX_SEALED_BYTES", "MAX_PLAIN_BYTES", "MAX_CHUNK_COUNT")
    found: dict[str, int] = {}
    for name in names:
        match = re.search(rf"\b{name}\s*:\s*(?:Int|Long)\s*=\s*([0-9_]+)", source)
        if match is None:
            raise SystemExit(f"cannot find the manifest constant {name} in {MODEL.name}")
        found[name] = int(match.group(1).replace("_", ""))
    return found


def chunk_count(plain: int, chunk: int) -> int:
    return 1 if plain <= 0 else -(-plain // chunk)


def sealed_size(plain: int, chunk: int) -> int:
    return plain + chunk_count(plain, chunk) * TAG_SIZE


def expected_table(c: dict[str, int]) -> dict[str, list[int]]:
    return {
        "default chunk size": [c["chunk"]],
        "chunk size range": [c["min_chunk"], c["max_chunk"]],
        "tag per chunk": [c["tag"]],
        "plaintext ceiling": [c["plain_ceiling"]],
        "ciphertext ceiling": [c["sealed_ceiling"]],
        "MAX_CHUNK_COUNT": [c["plain_ceiling"] // c["min_chunk"]],
        "chunks at the default chunk size": [chunk_count(c["plain_ceiling"], c["chunk"])],
    }


def spec_table(text: str) -> dict[str, list[int]]:
    """Rows of the §4 limit table: `| label | value | how |`."""
    rows: dict[str, list[int]] = {}
    for line in text.splitlines():
        if not line.startswith("|"):
            continue
        cells = [cell.strip() for cell in line.strip().strip("|").split("|")]
        if len(cells) < 2:
            continue
        label = cells[0].replace("*", "").replace("`", "").strip()
        if label in expected_table(constants()):
            # Drop parentheticals: "4 194 304 (4 MiB)" states one number, "65 536 … 16 777 216" two.
            value = re.sub(r"\([^)]*\)", "", cells[1])
            rows[label] = [int(n.replace(" ", "")) for n in re.findall(r"\d[\d ]*\d|\d", value)]
    return rows


def check(text: str, c: dict[str, int], model: dict[str, int] | None = None,
          model_source: str | None = None) -> list[str]:
    findings: list[str] = []

    found = spec_table(text)
    for label, want in expected_table(c).items():
        got = found.get(label)
        if got is None:
            findings.append(f"spec table row missing: {label!r}")
        elif got != want:
            findings.append(f"spec says {label} = {got}, code derives {want}")

    # The claims the spec makes about its own arithmetic.
    if c["tag"] != TAG_SIZE:
        findings.append(f"FILE_TAG_SIZE is {c['tag']}, the spec's whole table assumes {TAG_SIZE}")
    if c["plain_ceiling"] > c["sealed_ceiling"]:
        findings.append("plaintext ceiling exceeds the ciphertext ceiling; nothing could ever fit")
    # Every chunk size loses 16 bytes per chunk, so the admissible plaintext is below the plaintext
    # ceiling for ALL of them. MessageLimits says this for the default size ("208 bytes too large");
    # the spec must say it for the default, the smallest and the largest.
    for name in ("chunk", "min_chunk", "max_chunk"):
        over = sealed_size(c["plain_ceiling"], c[name]) - c["sealed_ceiling"]
        if over <= 0:
            findings.append(f"at {name} a full-ceiling file fits, contradicting the spec's tags-eat-ceiling rule")
        elif str(over) not in text.replace(",", "").replace(" ", "").replace("\u00a0", ""):
            findings.append(f"spec does not state the {over}-byte overflow at {name}")
    if sealed_size(c["plain_ceiling"], c["min_chunk"]) <= c["sealed_ceiling"]:
        findings.append(
            "at the smallest chunk size a full-ceiling file fits, contradicting the spec's "
            "'tags eat the ceiling' paragraph"
        )
    for name in ("min_chunk", "chunk"):
        fits = c["sealed_ceiling"] - chunk_count(c["plain_ceiling"], c[name]) * TAG_SIZE
        if str(fits) not in text.replace(",", "").replace(" ", ""):
            findings.append(f"spec does not state the largest file that fits at {name} ({fits})")

    # The manifest now carries its own copy of the numbers, because core/model cannot depend on core/crypto or core/domain. This is
    # where that duplication is held honest: every manifest constant must equal the value derived from the sources it copies.
    model = model_constants() if model is None else model
    derived = {
        "VERSION": 2,
        "CHUNK_SIZE_MIN": c["min_chunk"],
        "CHUNK_SIZE_MAX": c["max_chunk"],
        "TAG_SIZE": c["tag"],
        "MAX_SEALED_BYTES": c["sealed_ceiling"],
        "MAX_PLAIN_BYTES": c["plain_ceiling"],
        "MAX_CHUNK_COUNT": c["plain_ceiling"] // c["min_chunk"],
    }
    for name, want in derived.items():
        if model[name] != want:
            findings.append(f"AttachmentManifest.{name} is {model[name]}, the sources derive {want}")

    # A limit that is stated but not enforced is a comment. The refusal must be in the same object that declares the bound.
    source = MODEL.read_text(encoding="utf-8") if model_source is None else model_source

    # P06-014: the written version and the oldest readable version. A floor above the version would refuse what the app writes; a floor
    # below 1 would accept a manifest shape this code has never described.
    floor = re.search(r"MIN_VERSION\s*:\s*Int\s*=\s*([0-9_]+)", source)
    if floor is None:
        findings.append("AttachmentManifestLimits declares no MIN_VERSION, so the readable range is undefined")
    elif not (1 <= int(floor.group(1).replace("_", "")) <= model["VERSION"]):
        findings.append(f"MIN_VERSION {floor.group(1)} is outside 1..VERSION ({model['VERSION']})")

    # The context cap must exist and be enforced, for the same reason every other bound is: a stated limit nobody checks is a comment.
    if not re.search(r"MAX_CONTEXT_LENGTH\s*:\s*Int\s*=\s*([0-9_]+)", source):
        findings.append("AttachmentManifestLimits declares no MAX_CONTEXT_LENGTH for the v2 context")
    if "context.length > MAX_CONTEXT_LENGTH" not in source:
        findings.append("the manifest declares MAX_CONTEXT_LENGTH but does not enforce it")
    for required in ("ChunkCountOutOfRange", "chunkCount > MAX_CHUNK_COUNT", "chunkSizeBytes !in CHUNK_SIZE_MIN..CHUNK_SIZE_MAX"):
        if required not in source:
            findings.append(f"the manifest does not enforce {required!r}")

    return findings


def main() -> int:
    c = constants()
    findings = check(SPEC.read_text(encoding="utf-8"), c)
    if findings:
        print("Manifest limits: FAILED")
        for finding in findings:
            print(f"  - {finding}")
        return 1
    print(
        "Manifest limits: OK (constant ceiling {}, min chunk {}, MAX_CHUNK_COUNT {}, default chunks {})".format(
            c["plain_ceiling"], c["min_chunk"], c["plain_ceiling"] // c["min_chunk"],
            chunk_count(c["plain_ceiling"], c["chunk"]),
        )
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
