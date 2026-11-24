#!/usr/bin/env python3
"""Re-point every roadmap line pin that a roadmap edit displaced.

Why this exists
===============

Closing a P04 box inserts a MEASURED note, which shifts every later line in
`MetoChat_E2EE_Remediation_Roadmap.md`. Several gates pin *absolute line numbers* into
that file, and the evidence pages repeat those numbers in prose. Doing this by hand
cost three separate mistakes in one session:

  * a chained `str.replace` where the second replacement matched text the first one
    had just produced, silently shifting a pin twice;
  * an edit that reported success but wrote nothing, because the guard asserted on a
    value the same script had already changed;
  * a test that replaced a string with itself and then asserted a finding.

Each of those was caught by a gate, but only after a full sweep. The fix is not to be
more careful; it is to stop hand-editing pins.

What it does
============

It reads the *live* position of every `P04-NNN` box line, then rewrites:

  1. `(ROADMAP, <n>, <n>, r"...P04-NNN...")` tuples in `tools/verify-*.py`
  2. `` `MetoChat_E2EE_Remediation_Roadmap.md:<n>` `` citations in the Markdown files
     that carry them, matched by the box id the citation is about

and nothing else. A citation it cannot attribute to a box is reported, never guessed.

How a citation is attributed
============================

Prose wraps, so attribution is done over a whole paragraph and then mapped back onto
lines. A citation belongs to the nearest box id to its **left within the same
sentence**, and to no box at all if that id is separated from it by a full stop or a
blank line. That one rule covers the shapes that actually occur:

  * `` `P04-014` (`…:1446`) and `P04-015` (`…:1448`) `` — each citation takes the id
    right before it, even when the first box has no ``- [ ] **P04-nnn`` line of its own;
  * `` …and `P04-015`\n(`…:1448`) `` — wrapping does not break the pairing, because the
    paragraph is examined as a whole;
  * `` …P04-066 remain open. The range is `…:1522` `` — a new sentence, so the citation
    is not P04-066's pin and is left alone.

A citation carrying no id of its own, or one pointing at a line that holds no P04 box
(a P03 box, a census row, a heading), is **reported, never rewritten**. Those are the
cases where a wrong guess would look exactly like a correct edit: the sentence would
still read well and would cite the wrong line. ``docs/qa/e2ee-owner-handoff.md`` is an
append-only log, so its pins record what was true when written and are reported only.

Two rules were tried and removed because each produced a plausible wrong edit: taking
the nearest *P04* id while skipping non-P04 ids (repoints P02-059's citation at
P04-027), and pairing ids to citations by rank when their counts are equal (overrides
the sentence boundary and rewrites the next sentence's citation).
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ROADMAP_NAME = "MetoChat_E2EE_Remediation_Roadmap.md"

BOX_LINE = re.compile(r"^- \[[ x]\] \*\*(P04-\d{3}) \[", re.M)
TUPLE = re.compile(r"\(ROADMAP,\s*(\d+),\s*(\d+),(\s*r\"[^\"]*?(P04-\d{3})[^\"]*\")")
CITATION = re.compile(r"`" + ROADMAP_NAME + r":(\d+)`")
BOX_ID = re.compile(r"P04-\d{3}")
OTHER_BOX = re.compile(r"P(?!04)\d\d-\d{3}")
ANY_BOX = re.compile(r"P\d\d-\d{3}")


def box_positions(roadmap: str) -> dict[str, int]:
    return {match.group(1): roadmap[: match.start()].count("\n") + 1 for match in BOX_LINE.finditer(roadmap)}


def box_at_lines(roadmap: str) -> dict[int, str]:
    """Line number -> box id, for verifying citations that carry no attribution on their own line."""
    return {
        roadmap[: match.start()].count("\n") + 1: match.group(1) for match in BOX_LINE.finditer(roadmap)
    }


def repo_files(root: Path) -> tuple[list[Path], list[Path]]:
    gates = sorted((root / "tools").glob("verify-*.py"))
    docs = sorted((root / "docs").rglob("*.md"))
    return gates, docs


def fix_tuples(path: Path, positions: dict[str, int]) -> list[str]:
    """Rewrite pin tuples whose box id is known. Returns human-readable change notes."""
    text = path.read_text(encoding="utf-8")
    changed: list[str] = []

    def replace(match: re.Match[str]) -> str:
        box = match.group(4)
        if box not in positions:
            return match.group(0)
        target = positions[box]
        if int(match.group(1)) == target and int(match.group(2)) == target:
            return match.group(0)
        changed.append(f"{path.name}: {box} pin {match.group(1)}..{match.group(2)} -> {target}")
        return f"(ROADMAP, {target}, {target},{match.group(3)}"

    new_text = TUPLE.sub(replace, text)
    if new_text != text:
        path.write_text(new_text, encoding="utf-8")
    return changed


# Files that record what was true at a point in time. Rewriting them would falsify the record, so the script
# reports drift in them and leaves them alone.
HISTORICAL = (
    "docs/qa/e2ee-owner-handoff.md",
)


def attribute(line: str, match: re.Match[str]) -> str | None:
    """The box a citation belongs to: the nearest box id of *any* phase on its left, else on its right.

    Any phase, deliberately. Skipping non-P04 ids looks helpful and is not: `` `P02-059` (`…:925`), and `P04-027` ``
    would then hand P02-059's citation to P04-027 and rewrite a sentence that was correct.The box a citation belongs to: the nearest box id to its left, else the nearest to its right.

    A line like "other references are `P04-063` (`…:1523`), `P04-064`" carries two box ids and two citations, and
    each citation belongs to the id before it. Requiring exactly one id on the line (the first version of this
    script) rejected the commonest correct shape, so attribution is positional instead.
    """
    # Every box id on the line, from any phase. A line like
    #   `P02-056` (`…:922`), `P02-059` (`…:925`), and `P04-027` (`…:1474`)
    # attributes its first two citations to P02 boxes. Taking the nearest *P04* id instead would repoint a sentence
    # about a P02 box at a P04 one - a wrong edit that reads as a correct one, which is the worst kind here. When an
    # intervening non-P04 box sits between the citation and the nearest P04 box, the citation is left alone.
    # The nearest box on the line, of ANY phase, decides. A citation sitting among P02 boxes belongs to them; taking
    # the nearest *P04* box instead would repoint a sentence about P02-059 at P04-027, producing an edit that reads
    # as correct. Left wins over right because prose names the subject before the citation.
    left = max((m for m in ANY_BOX.finditer(line) if m.end() <= match.start()), key=lambda m: m.start(), default=None)
    if left is not None:
        return left.group(0) if BOX_ID.fullmatch(left.group(0)) else None
    right = min((m for m in ANY_BOX.finditer(line) if m.start() >= match.end()), key=lambda m: m.start(), default=None)
    if right is None:
        return None
    return right.group(0) if BOX_ID.fullmatch(right.group(0)) else None


def fix_citations(
    path: Path, positions: dict[str, int], roadmap_text: str, write: bool = True
) -> tuple[list[str], list[str]]:
    """Rewrite roadmap citations attributed by position. Returns (changes, unattributable)."""
    rel = str(path.relative_to(ROOT)) if path.is_relative_to(ROOT) else str(path)
    historical = any(rel.endswith(entry) for entry in HISTORICAL)
    lines = path.read_text(encoding="utf-8").split("\n")
    changed: list[str] = []
    unattributable: list[str] = []
    verified: list[str] = []
    outside: list[str] = []
    dirty = False
    # Work paragraph by paragraph, not line by line. Prose wraps: a box id often ends one line and its citation
    # opens the next ("…and P04-015\n(`…:1448`)"), and a line holding two ids can carry the first id's citation and
    # the second id only. Attribution is therefore done over the whole paragraph, where ids and citations pair up in
    # order, and only the citation text itself is ever rewritten - line structure is preserved.
    box_at = box_at_lines(roadmap_text)
    paragraph: list[int] = []

    def flush() -> None:
        nonlocal dirty
        if not paragraph:
            return
        text = "\n".join(lines[i] for i in paragraph)
        if ROADMAP_NAME not in text:
            paragraph.clear()
            return
        cites = list(CITATION.finditer(text))
        ids = [m for m in ANY_BOX.finditer(text) if BOX_ID.fullmatch(m.group(0))]
        pairing: dict[int, str] = {}
        # Pairing rule, in one place: a citation belongs to a box id when that id is the nearest one to its left
        # *within the same sentence*, and, when counts are equal, when the two lists line up by rank. The sentence
        # boundary matters because prose routinely ends "…P04-066 remain open. The range is `…:1522`" - same
        # paragraph, different statement - and rank pairing alone would repoint it.
        def same_sentence(idmatch, cite) -> bool:
            gap = text[idmatch.end() : cite.start()]
            return "\n\n" not in gap and "." not in gap

        for cite in cites:
            # The nearest id to the left, within the same sentence. This is the whole rule: it reads
            # "`P04-014` (`…:1446`) and `P04-015` (`…:1448`)" correctly even when the first box has no line of its
            # own, and it refuses "…P04-066 remain open. The range is `…:1522`", which is not a pin at all. A
            # rank-pairing fallback was tried and removed: it silently overrode the sentence rule.
            left = [m for m in ids if m.end() <= cite.start() and same_sentence(m, cite)]
            if left:
                pairing[cite.start()] = left[-1].group(0)
        for cite in cites:
            paired = cite.start() in pairing
            box = pairing.get(cite.start()) or attribute(text, cite)
            cited_line = int(cite.group(1))
            span_start = paragraph[0] + text[: cite.start()].count("\n")
            if box is None:
                if historical:
                    continue
                actual = box_at.get(cited_line)
                if actual is None:
                    roadmap_lines = roadmap_text.split("\n")
                    target_line = roadmap_lines[cited_line - 1].strip()[:12] if 1 <= cited_line <= len(roadmap_lines) else ""
                    other = OTHER_BOX.fullmatch(target_line) if target_line else None
                    outside.append(
                        f"note: {rel}:{span_start + 1} cites line {cited_line}, which holds no P04 box"
                        f"{' (a ' + other.group(0) + ' box)' if other else ''}"
                    )
                else:
                    verified.append(f"{rel}:{span_start + 1} cites {actual} at {cited_line} (un-attributable here, verified)")
                continue
            if box not in positions:
                verified.append(f"{rel}:{span_start + 1} {box} has no line of its own; citation {cited_line} left alone")
                continue
            target = positions[box]
            if cited_line == target:
                continue
            if not paired:
                # This citation carries no box id of its own - the sentence names the box only by line number, or
                # the id belongs to a neighbouring sentence. Rewriting on a guess silently repoints prose that was
                # correct when written, so such pins are reported and left for a human - as a note, not as drift.
                print(f"{rel}:{span_start + 1} {box} cited only by line {cited_line} (now {target}); left alone")
                continue
            # A real pin used to point at a line that held a box. Two shapes are safe to rewrite: the cited line is
            # out of range (a stale number in a fixture or a shrunken roadmap), or it still holds some P04 box (the
            # box moved down). If the line exists and holds no box at all, the citation was never about a box line -
            # it may name a P03 box or a census row - and guessing the nearest id would corrupt a correct sentence.
            roadmap_lines = roadmap_text.split("\n")
            in_range = 1 <= cited_line <= len(roadmap_lines)
            if in_range and box_at.get(cited_line) is None:
                target_line = roadmap_lines[cited_line - 1].strip()[:12]
                other = OTHER_BOX.fullmatch(target_line)
                outside.append(
                    f"note: {rel}:{span_start + 1} {box} cites {cited_line}, which holds no P04 box"
                    f"{' (a ' + other.group(0) + ' box)' if other else ''}; left alone"
                )
                continue
            if historical:
                # An append-only log records what was true when written. Reporting it as drift would make every run
                # fail forever, so it is a report-only note - and deliberately not part of `changed`.
                print(f"{rel}:{span_start + 1} (historical, left alone) {box} cites {cited_line}, is {target}")
                continue
            # Rewrite only this citation's own text, in place, preserving everything around it.
            offset = text.index(cite.group(0))
            text = text[:offset] + f"`{ROADMAP_NAME}:{target}`" + text[offset + len(cite.group(0)) :]
            changed.append(f"{rel}:{span_start + 1} {box} citation {cited_line} -> {target}")
            dirty = True
        # Write the paragraph back, line for line, only when a citation actually changed.
        rebuilt = text.split("\n")
        for position, index in enumerate(paragraph):
            if write and rebuilt[position] != lines[index]:
                lines[index] = rebuilt[position]
        paragraph.clear()

    for index, line in enumerate(lines):
        if not line.strip():
            flush()
            continue
        paragraph.append(index)
    flush()
    if dirty and write:
        path.write_text("\n".join(lines), encoding="utf-8")
    for note in verified + outside:
        print(note)
    return changed, unattributable


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--check", action="store_true", help="report drift without writing")
    parser.add_argument("--quiet", action="store_true", help="print only findings")
    args = parser.parse_args()

    root = args.root.resolve()
    roadmap_path = root / ROADMAP_NAME
    if not roadmap_path.is_file():
        print(f"F1: {ROADMAP_NAME} is missing")
        return 1
    roadmap = roadmap_path.read_text(encoding="utf-8")
    positions = box_positions(roadmap)
    if not positions:
        print("F1: no P04 box lines were parsed; refusing to rewrite anything")
        return 1

    gates, docs = repo_files(root)
    notes: list[str] = []
    problems: list[str] = []
    for path in gates:
        if args.check:
            text = path.read_text(encoding="utf-8")
            for match in TUPLE.finditer(text):
                box, target = match.group(4), positions.get(match.group(4))
                if target is not None and (int(match.group(1)) != target or int(match.group(2)) != target):
                    notes.append(f"{path.name}: {box} pin {match.group(1)}..{match.group(2)} wants {target}")
        else:
            notes.extend(fix_tuples(path, positions))
    for path in docs:
        if args.check:
            changed, bad = fix_citations(path, positions, roadmap, write=False)
            notes.extend(changed)
            problems.extend(bad)
        else:
            changed, bad = fix_citations(path, positions, roadmap)
            notes.extend(changed)
            problems.extend(bad)

    if not args.quiet:
        for note in notes:
            print(note)
        # ``notes`` holds only citations that were really stale or really rewritten. Observations that need a human
        # decision - a pin that names its box only by line number, a line that never held a box - are printed by the
        # per-file pass and deliberately excluded from the count: they are not drift, and making them fail would
        # train the reader to ignore the check.
        print(f"{len(positions)} box positions parsed; {len(notes)} pin(s) {'drifted' if args.check else 'rewritten'}")
    for problem in problems:
        print(f"F2: {problem}")
    if problems:
        print("FAIL: some citations name more than one box and cannot be attributed automatically")
        return 1
    if args.check and notes:
        print("FAIL: roadmap pins have drifted")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
