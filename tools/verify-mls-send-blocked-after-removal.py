#!/usr/bin/env python3
"""P04-026: blocking a send after a NotMember or revoked-device refusal.

The box's own guard is missing on the path it names, and that is the thing this gate has to keep
true. The asymmetry is one function apart: `accept_mls_group_commit` checks the sender's device
against `mls_devices` and refuses with EE025, while `commit_mls_message` checks only that the
account participates and never reads the device table. A removed member is therefore refused by the
server, and the client calls the refusal retryable because no table entry maps that code for that
RPC.

The gate fails if any of those facts moves — including in the direction of a fix, which would make
this page stale rather than wrong.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

DOC = "docs/security/mls-send-blocked-after-removal.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BASELINE = "docs/qa/static-verification-baseline.md"
HANDOFF = "docs/qa/e2ee-owner-handoff.md"
HANDOVER = "docs/qa/e2ee-series-agent-handover.md"
GATE = "tools/verify-mls-send-blocked-after-removal.py"
SUITE = "tools/test_verify_mls_send_blocked_after_removal.py"

SQL_SEQUENCE = "supabase/migrations/20270118131700_mls_group_commit_sequence.sql"
KT_REJECTION = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsRemoteRejection.kt"
KT_COORD = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"
KT_LEAFSET = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsCommittedLeafSet.kt"

BOXD = "P04-026"
DEMAND = "Block sending after NotMember or revoked-device refusal."
ACCEPT = "repeated retry cannot bypass membership removal."

MEASURED_KEYS = (
    "device-lifecycle checks in the send RPC",
    "device-lifecycle checks in the accept RPC",
    "membership check sites in the send RPC",
    "send-RPC refusals with no client mapping",
    "unclassified-by-default rejection policy",
    "permanent device refusals in the classifier",
    "retryable rejections declared",
)

# (file, line, line count, expected snippet)
PINS = (
    (SQL_SEQUENCE, 145, 150, "select 1 from public.mls_devices d"),
    (SQL_SEQUENCE, 150, 150, "raise exception 'device_not_active' using errcode = 'EE025'"),
    (SQL_SEQUENCE, 236, 238, "select 1 from public.mls_devices d"),
    (SQL_SEQUENCE, 435, 435, "join public.conversation_participants cp"),
    (SQL_SEQUENCE, 439, 439, "if not found then"),
    (SQL_SEQUENCE, 440, 440, "raise exception 'conversation_not_found' using errcode = 'EE007'"),
    (KT_REJECTION, 197, 197, 'AcceptDeviceNotActive("accept_mls_group_commit", "EE025"'),
    (KT_REJECTION, 200, 200, 'AckDeviceNotActive("acknowledge_mls_group_commit", "EE025"'),
    (KT_REJECTION, 216, 216, 'Unclassified("", "", MlsFailureCode.RemoteRefused, true)'),
    (KT_COORD, 418, 418, "private suspend fun resolveOutgoingConversationLocked("),
    (KT_LEAFSET, 71, 71, "Only active rows are expected in the set."),
)

COMPANIONS_OPEN = ("P04-025", "P04-027")
COMPANIONS_CLOSED = ("P04-019",)

MAX_LINE = 120
PRODUCTION_ROOTS = ("core", "feature", "app", "native", "supabase")
PRODUCTION_SUFFIXES = (".kt", ".sql")


def read(root: Path, rel: str) -> str:
    return (root / rel).read_text(encoding="utf-8")


def production_files(root: Path) -> list[Path]:
    out: list[Path] = []
    for area in PRODUCTION_ROOTS:
        base = root / area
        if not base.is_dir():
            continue
        for path in sorted(base.rglob("*")):
            if path.suffix not in PRODUCTION_SUFFIXES:
                continue
            text = str(path.relative_to(root))
            if "/build/" in text or "Test" in text or "/commonTest/" in text:
                continue
            out.append(path)
    return out


def strip_comments(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    text = re.sub(r"--[^\n]*", "", text)
    return re.sub(r"//[^\n]*", "", text)


def count_in_production(root: Path, pattern: str) -> int:
    return sum(
        len(re.findall(pattern, strip_comments(p.read_text(encoding="utf-8"))))
        for p in production_files(root)
    )


def function_body(text: str, name: str) -> str:
    """The body of one SQL function, from its `create` to the next one."""
    starts = [(m.start(), m.group(1)) for m in re.finditer(r"create or replace function public\.(\w+)", text)]
    for index, (position, current) in enumerate(starts):
        if current == name:
            end = starts[index + 1][0] if index + 1 < len(starts) else len(text)
            return text[position:end]
    return ""


def send_rpc_bodies(root: Path) -> tuple[str, str]:
    path = root / SQL_SEQUENCE
    if not path.is_file():
        return "", ""
    text = strip_comments(path.read_text(encoding="utf-8"))
    return function_body(text, "commit_mls_message"), function_body(text, "accept_mls_group_commit")


def send_rpc_unmapped_codes(root: Path) -> int:
    """Refusals the send RPC can raise that the client classifier never keys to that RPC.

    Every `raise exception` in `commit_mls_message` carries a SQLSTATE. If `MlsRemoteRejection` has
    no entry for ("commit_mls_message", that state), the client falls back to `Unclassified`.
    """
    send_body, _ = send_rpc_bodies(root)
    if not send_body:
        return -1
    rejection = root / KT_REJECTION
    if not rejection.is_file():
        return -1
    mapping = strip_comments(rejection.read_text(encoding="utf-8"))
    codes = set(re.findall(r"raise exception '[^']*' using errcode = '([A-Z0-9]+)'", send_body))
    return sum(
        1 for code in codes if not re.search(rf'"commit_mls_message",\s*"{code}"', mapping)
    )


def retryable_rejections(root: Path) -> int:
    """Entries of the rejection table whose `retryable` flag is true."""
    path = root / KT_REJECTION
    if not path.is_file():
        return -1
    text = strip_comments(path.read_text(encoding="utf-8"))
    table = re.search(r"internal enum class MlsRemoteRejection\((.*?)\n\}\n", text, re.S)
    body = table.group(1) if table else text
    return len(re.findall(r",\s*true\),", body))


def measured(root: Path) -> dict[str, int]:
    send_body, accept_body = send_rpc_bodies(root)
    return {
        "device-lifecycle checks in the send RPC": len(re.findall(r"mls_devices", send_body)),
        "device-lifecycle checks in the accept RPC": len(re.findall(r"mls_devices", accept_body)),
        "membership check sites in the send RPC": len(
            re.findall(r"join public\.conversation_participants", send_body)
        ),
        "send-RPC refusals with no client mapping": send_rpc_unmapped_codes(root),
        "unclassified-by-default rejection policy": count_in_production(
            root, r'Unclassified\("",\s*"",\s*MlsFailureCode\.RemoteRefused,\s*true\)'
        ),
        "permanent device refusals in the classifier": count_in_production(
            root, r'[A-Za-z]+DeviceNotActive\([^)]*"EE025"[^)]*false\)'
        ),
        "retryable rejections declared": retryable_rejections(root),
    }


def parse_measured(text: str) -> dict[str, int] | None:
    match = re.search(r"(?m)^MEASURED:(.*)$", text)
    if not match:
        return None
    result: dict[str, int] = {}
    for part in match.group(1).split(";"):
        part = part.strip()
        if not part:
            continue
        if "=" not in part:
            return None
        key, value = part.rsplit("=", 1)
        key, value = key.strip(), value.strip()
        if not re.fullmatch(r"-?\d+", value):
            return None
        result[key] = int(value)
    return result


def note_line(lines: list[str], box: str) -> str | None:
    for line in lines:
        if line.startswith("  * **MEASURED") and f"{box}:" in line:
            return line
    return None


def box_line(lines: list[str], box: str) -> tuple[int, str] | None:
    pattern = re.compile(rf"^- \[[ x~]\] \*\*{re.escape(box)}\b")
    for index, line in enumerate(lines):
        if pattern.match(line):
            return index, line
    return None


def findings(root: Path, *, verbose: bool = False) -> list[str]:
    out: list[str] = []

    # ---- F1 ----
    doc_path = root / DOC
    if not doc_path.is_file():
        return [f"F1: missing security page {DOC}"]
    doc = doc_path.read_text(encoding="utf-8")

    if f"**Box:** {BOXD}" not in doc:
        out.append(f"F1: {DOC} does not name {BOXD} in its header")
    if "left OPEN on purpose" not in doc:
        out.append(f"F1: {DOC} must say the box is left OPEN on purpose")
    if re.search(r"\bTODO\b|\bTBD\b|<placeholder>", doc):
        out.append(f"F1: {DOC} contains a TODO/TBD/placeholder")

    if " ".join(DEMAND.split()) not in " ".join(doc.split()):
        out.append(f"F1: {DOC} does not quote the roadmap demand verbatim")
    if " ".join(ACCEPT.split()) not in " ".join(doc.split()):
        out.append(f"F1: {DOC} does not quote the acceptance clause verbatim")

    if len(re.findall(r"(?m)^##\s*\d+\.", doc)) < 5:
        out.append(f"F1: {DOC} needs at least five numbered sections")

    for number, line in enumerate(doc.split("\n"), 1):
        if len(line) > MAX_LINE and not line.lstrip().startswith(("|", "MEASURED")):
            out.append(f"F1: {DOC}:{number} exceeds {MAX_LINE} columns")

    # ---- F2 ----
    stated = parse_measured(doc)
    if stated is None:
        out.append(f"F2: {DOC} has no parsable `MEASURED:` block")
    else:
        if set(stated) != set(MEASURED_KEYS):
            out.append(f"F2: {DOC} MEASURED keys differ from the gate's expectations")
        else:
            actual = measured(root)
            for key in MEASURED_KEYS:
                if stated[key] != actual[key]:
                    out.append(
                        f"F2: {DOC} says {stated[key]} but the tree measures {actual[key]} "
                        f"for '{key}'"
                    )

    # ---- F3 ----
    roadmap_path = root / ROADMAP
    if not roadmap_path.is_file():
        out.append(f"F3: missing {ROADMAP}")
        lines, raw = [], ""
    else:
        lines = roadmap_path.read_text(encoding="utf-8").split("\n")
        found = box_line(lines, BOXD)
        if found is None:
            out.append(f"F3: {ROADMAP} has no box line for {BOXD}")
            raw = ""
        else:
            _, raw = found

    if "- [x]" in raw:
        out.append(
            f"F3: {BOXD} is ticked, but the send RPC never checks device lifecycle and the client "
            "maps neither EE007 nor EE025 for it, so a revoked device can still send"
        )
    if "- [~]" in raw:
        out.append(f"F3: {BOXD} cannot be marked [~] N/A")

    for companion in (COMPANIONS_OPEN if lines else ()):
        entry = box_line(lines, companion)
        if entry is None:
            out.append(f"F3: companion box {companion} missing from {ROADMAP}")
        elif "- [x]" in entry[1]:
            out.append(f"F3: companion box {companion} is now [x]; this box's context changed")
    for companion in (COMPANIONS_CLOSED if lines else ()):
        entry = box_line(lines, companion)
        if entry is None:
            out.append(f"F3: previously closed companion {companion} missing from {ROADMAP}")
        elif "- [x]" not in entry[1]:
            out.append(f"F3: companion box {companion} is no longer closed")

    note = note_line(lines, BOXD) if lines else None
    if lines and note is None:
        out.append(f"F3: {ROADMAP} has no MEASURED sub-bullet for {BOXD}")
    elif note is not None:
        for token in ("(left OPEN on purpose)", DOC, GATE):
            if token not in note:
                out.append(f"F3: {BOXD} MEASURED sub-bullet is missing {token!r}")

    census = re.search(r"(?m)^\|\s*P04\s*\|\s*(\d+)\s*\|\s*(\d+)\s*\|\s*(\d+)\s*\|", "\n".join(lines))
    if census is None:
        if lines:
            out.append("F3: no P04 census row in the roadmap")
    elif (int(census.group(1)), int(census.group(2)), int(census.group(3))) != (67, 21, 46):
        out.append("F3: P04 census drifted from 67 total / 21 completed / 46 remaining")

    closing = re.search(r"(?mis)^##\s*\d+\.[^\n]*clos[^\n]*\n(.*?)(?=^##\s|\Z)", doc)
    if closing is None:
        out.append(f"F3: {DOC} names no closing condition")
    elif not re.search(r"(?m)^\d+\.\s", closing.group(1)):
        out.append(f"F3: {DOC} closing condition is not an enumerated list")

    # ---- F4 ----
    known: dict[str, int] = {}
    full_paths: dict[str, int] = {}
    for rel in (SQL_SEQUENCE, KT_REJECTION, KT_COORD, KT_LEAFSET):
        path = root / rel
        length = len(path.read_text(encoding="utf-8").split("\n")) if path.is_file() else 0
        known[Path(rel).name] = length
        full_paths[rel] = length
    for name, count in known.items():
        if count == 0:
            out.append(f"F4: page cites unknown file or missing source {name}")

    cite = re.compile(r"`([A-Za-z0-9_./]+\.(?:kt|sql)):(\d+)(?:-(\d+))?`")
    for match in cite.finditer(doc):
        name, start = match.group(1), int(match.group(2))
        end = int(match.group(3)) if match.group(3) else start
        if name in known:
            length = known[name]
        elif name in full_paths:
            length = full_paths[name]
        else:
            out.append(f"F4: {DOC} cites unknown file {name}")
            continue
        if start < 1 or end > length or start > end:
            out.append(f"F4: {DOC} cites {name}:{start}-{end} outside 1..{length}")

    for line in doc.split("\n"):
        if re.search(r"`:\d", line) and not re.search(r"`[A-Za-z0-9_.]+\.[a-z]+:\d+", line):
            out.append(f"F4: {DOC} has an orphan bare cite: {line.strip()[:70]}")
            break

    for rel, line_no, line_count, snippet in PINS:
        path = root / rel
        if not path.is_file():
            out.append(f"F4: missing pinned source {rel}")
            continue
        body = path.read_text(encoding="utf-8").split("\n")
        if line_no > len(body):
            out.append(f"F4: {rel}:{line_no} is past the end of a {len(body)}-line file")
            continue
        window = "\n".join(body[line_no - 1 : line_no - 1 + line_count])
        if snippet not in window:
            out.append(f"F4: {rel}:{line_no} no longer carries {snippet!r}")
            continue
        name = Path(rel).name
        if f"{name}:{line_no}" not in doc and f"{rel}:{line_no}" not in doc:
            out.append(f"F4: {DOC} no longer cites pinned witness {name}:{line_no}")

    # ---- F5: the asymmetry itself, in both directions ----
    actual = measured(root)
    if actual["device-lifecycle checks in the send RPC"] != 0:
        out.append(
            "F5: commit_mls_message now checks mls_devices; the page's central asymmetry is gone "
            "and the box may be closable"
        )
    if actual["device-lifecycle checks in the accept RPC"] < 2:
        out.append("F5: accept_mls_group_commit lost a device-lifecycle check")
    if actual["membership check sites in the send RPC"] != 1:
        out.append("F5: commit_mls_message no longer checks participant membership")
    if actual["send-RPC refusals with no client mapping"] < 2:
        out.append(
            "F5: the send RPC's refusals are now all mapped on the client; the retry-loop finding "
            "is stale"
        )
    if actual["unclassified-by-default rejection policy"] != 1:
        out.append("F5: the classifier's retryable-by-default fallback is gone")
    if actual["permanent device refusals in the classifier"] < 2:
        out.append("F5: a permanent device refusal lost its retryable=false")
    if actual["retryable rejections declared"] < 16:
        out.append("F5: the rejection table lost retryable entries")

    # ---- F6 ----
    overreach = (
        re.compile(r"\bsending\s+is\s+(?:now\s+|never\s+)?(?:blocked|prevented)\s+after\b", re.I),
        re.compile(rf"\b{BOXD}\s+is\s+(?:now\s+)?(?:closed|complete|done)\b", re.I),
        re.compile(r"\bthe\s+client\s+(?:now\s+)?classifies\s+EE0?07\b", re.I),
        re.compile(r"\brevoked\s+devices\s+(?:are|can\s+no\s+longer)\s+(?:now\s+)?(?:blocked|stopped)\b", re.I),
    )
    for pattern in overreach:
        for match in pattern.finditer(doc):
            # The exemption is for a negated claim *inside the same sentence*, not for any "not"
            # within a fixed window: the page's own prose negates constantly, and a wide window let
            # a genuine overclaim hide behind an unrelated "is not" 60 characters earlier.
            start = max(doc.rfind(". ", 0, match.start()), doc.rfind("\n\n", 0, match.start()))
            end = doc.find(". ", match.end())
            sentence = doc[start + 1 : (end + 1 if end >= 0 else len(doc))]
            if re.search(r"\b(?:not|never|no|cannot)\b", sentence, re.I):
                continue
            out.append(f"F6: {DOC} claims work the tree does not do: {match.group(0)!r}")
            break

    # ---- F7 ----
    if not (root / GATE).is_file():
        out.append(f"F7: gate file {GATE} is missing")
    if not (root / SUITE).is_file():
        out.append(f"F7: mutation suite {SUITE} is missing")

    baseline = root / BASELINE
    if not baseline.is_file():
        out.append(f"F7: missing {BASELINE}")
    else:
        text = baseline.read_text(encoding="utf-8")
        row = next(
            (line for line in text.split("\n") if line.startswith(f"| `python3 {GATE}` |")),
            None,
        )
        if row is None:
            out.append(f"F7: {GATE} is not registered as an exit-0 entry point in {BASELINE}")
        elif BOXD not in row or DOC not in row:
            out.append(f"F7: the {BASELINE} row for {GATE} must name both {BOXD} and {DOC}")

    for layer in ("static", "gradle", "cargo", "device", "probe"):
        if f"`{layer}`:" not in doc:
            out.append(f"F7: {DOC} carries no verdict for `{layer}`")

    if verbose:
        print(f"P04-026 measurements from {root}:")
        for key in MEASURED_KEYS:
            print(f"  {key} = {actual.get(key, '?')}")
    return out


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", default=".", help="repository root")
    parser.add_argument("--report", action="store_true", help="print the measurements")
    args = parser.parse_args(argv)

    root = Path(args.root).resolve()
    out = findings(root, verbose=args.report)
    if out:
        for finding in out:
            print(f"FAIL: {finding}", file=sys.stderr)
        return 1
    print(
        "PASS: P04-026 open-on-purpose invariants hold "
        "(the send RPC checks membership but never device lifecycle; the accept RPC checks both)"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
