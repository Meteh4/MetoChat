#!/usr/bin/env python3
"""Documentation integrity gate: links, anchors, hub reachability, ADR index.

`DOCUMENTATION.md` is the map of the doc tree and `docs/adr/README.md` is the index of
the decision records. Nothing else checked that the map stayed true, so a new document
could be added without being linked, an ADR could land without an index row, and a
renamed heading could silently strand every `#anchor` pointing at it. This gate makes
the map enforceable instead of remembered:

  1. every relative Markdown link that looks like a path resolves to a real file or
     directory (bare placeholders such as `[Ada](uuid)` are not paths and are skipped);
  2. every `#anchor` on a `.md` link matches a heading in the target file, slugified
     the way GitHub slugs them (punctuation removed, each space becomes a hyphen —
     `Product & platforms` anchors as `#product--platforms`);
  3. every Markdown file in the tree is reachable from `DOCUMENTATION.md` within two
     hops (hub -> index -> document is the deepest legitimate shape);
  4. `docs/adr/README.md` links exactly the `docs/adr/[0-9]{4}-*.md` files present —
     no missing rows, no links to removed records.

Run: `python3 tools/verify-documentation.py [root]` (root defaults to the repo root).
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
HUB = "DOCUMENTATION.md"
ADR_INDEX = "docs/adr/README.md"
LINK_RE = re.compile(r"\[([^\]]+)\]\(([^)]+)\)")
HEADING_RE = re.compile(r"#{1,6}\s+(.*)")
ADR_FILE_RE = re.compile(r"^\d{4}-.*\.md$")
EXTERNAL_PREFIXES = ("http://", "https://", "mailto:", "tel:")


def slugify_heading(text: str) -> str:
    """GitHub's heading slugger, minus inline formatting we pre-strip."""
    text = re.sub(r"!\[([^\]]*)\]\([^)]*\)", r"\1", text)
    text = re.sub(r"\[([^\]]+)\]\([^)]*\)", r"\1", text)
    text = re.sub(r"\s+#+\s*$", "", text.strip())
    text = text.lower()
    text = re.sub(r"[^\w\s-]", "", text, flags=re.UNICODE)
    return re.sub(r"\s", "-", text)


def headings_of(path: pathlib.Path) -> set[str]:
    anchors: set[str] = set()
    seen: dict[str, int] = {}
    in_fence = False
    for line in path.read_text(encoding="utf-8", errors="ignore").splitlines():
        if line.lstrip().startswith("```"):
            in_fence = not in_fence
            continue
        if in_fence:
            continue
        m = HEADING_RE.match(line)
        if m:
            slug = slugify_heading(m.group(1))
            if slug in seen:
                seen[slug] += 1
                slug = f"{slug}-{seen[slug]}"
            else:
                seen[slug] = 0
            anchors.add(slug)
    return anchors


def is_path_like(dest: str) -> bool:
    return "/" in dest or "." in dest


def iter_links(text: str):
    for _label, raw in LINK_RE.findall(text):
        dest = raw.strip().split(" ")[0].strip("<>")
        if dest.startswith(EXTERNAL_PREFIXES):
            continue
        yield dest


def normalize(base_dir: pathlib.Parts, dest: str) -> pathlib.PurePosixPath:
    parts: list[str] = []
    for seg in pathlib.PurePosixPath(*base_dir, dest).parts:
        if seg == "..":
            if parts and parts[-1] != "..":
                parts.pop()
            else:
                parts.append(seg)
        elif seg not in (".", ""):
            parts.append(seg)
    return pathlib.PurePosixPath(*parts) if parts else pathlib.PurePosixPath(".")


def md_files(root: pathlib.Path) -> list[pathlib.Path]:
    out = []
    for p in sorted(root.rglob("*.md")):
        rel = p.relative_to(root)
        if ".git" in rel.parts or "node_modules" in rel.parts:
            continue
        out.append(p)
    return out


def find_findings(root: pathlib.Path) -> list[str]:
    findings: list[str] = []
    files = md_files(root)
    hub = root / HUB
    if not hub.is_file():
        return [f"{HUB} is missing — the documentation hub is the entry point"]

    def rel(p: pathlib.Path) -> str:
        return p.relative_to(root).as_posix()

    def resolve(src: pathlib.Path, dest_path: str) -> pathlib.PurePosixPath:
        base = src.relative_to(root).parent.parts
        return normalize(base, dest_path)  # type: ignore[arg-type]

    heading_cache: dict[pathlib.Path, set[str]] = {}

    def anchors_of(p: pathlib.Path) -> set[str]:
        if p not in heading_cache:
            heading_cache[p] = headings_of(p)
        return heading_cache[p]

    # 1+2: link targets and anchors.
    for src in files:
        for dest in iter_links(src.read_text(encoding="utf-8", errors="ignore")):
            path_part, _, anchor = dest.partition("#")
            if path_part and not is_path_like(path_part):
                continue
            target_path = src if not path_part else root / resolve(src, path_part)
            if path_part and not target_path.exists():
                findings.append(f"{rel(src)}: link to missing target `{dest}`")
                continue
            if anchor and target_path.suffix == ".md" and target_path.is_file():
                if anchor not in anchors_of(target_path):
                    findings.append(f"{rel(src)}: broken anchor `{dest}`")

    # 3: hub reachability within two hops.
    reachable: set[pathlib.Path] = {hub}
    frontier = [hub]
    for _depth in range(2):
        nxt: list[pathlib.Path] = []
        for src in frontier:
            for dest in iter_links(src.read_text(encoding="utf-8", errors="ignore")):
                path_part = dest.split("#", 1)[0]
                if not path_part or not is_path_like(path_part):
                    continue
                t = root / resolve(src, path_part)
                if t.suffix == ".md" and t.is_file() and t not in reachable:
                    reachable.add(t)
                    nxt.append(t)
        frontier = nxt
    for p in files:
        if p not in reachable:
            findings.append(f"{rel(p)}: not reachable from {HUB} within two hops")

    # 4: ADR index completeness, both directions.
    index_path = root / ADR_INDEX
    adr_dir = root / "docs" / "adr"
    if adr_dir.is_dir():
        present = {p.name for p in adr_dir.glob("*.md") if ADR_FILE_RE.match(p.name)}
        linked: set[str] = set()
        if index_path.is_file():
            for dest in iter_links(index_path.read_text(encoding="utf-8", errors="ignore")):
                name = pathlib.PurePosixPath(dest.split("#", 1)[0]).name
                if ADR_FILE_RE.match(name):
                    linked.add(name)
        for name in sorted(present - linked):
            findings.append(f"{ADR_INDEX}: missing index row for ADR file `{name}`")
        for name in sorted(linked - present):
            findings.append(f"{ADR_INDEX}: links removed ADR file `{name}`")

    return findings


def main(argv: list[str] | None = None) -> int:
    args = sys.argv[1:] if argv is None else argv
    root = pathlib.Path(args[0]).resolve() if args else ROOT
    findings = find_findings(root)
    if findings:
        for finding in findings:
            print(f"FAIL: {finding}")
        print(f"FAIL: documentation integrity — {len(findings)} finding(s)")
        return 1
    count = len(md_files(root))
    print(f"PASS: documentation integrity ({count} markdown files; links, anchors, hub reachability and ADR index all resolve)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
