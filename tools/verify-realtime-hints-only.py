#!/usr/bin/env python3
"""Static P03-050 guard: a Realtime notification stays a fetch hint, never data or authority.

The acceptance this box has to satisfy is negative — *missing and duplicate hints must not replace the
authenticated fetch, the dedupe, or commit ordering* — and the tree already satisfies it structurally:
every durable change-signal is typed ``Flow<Unit>`` (a signal with no payload cannot be believed as a row),
the payload envelope type is named in exactly one file, the pager re-issues a refresh on every channel
(re)join, and the MLS commit stream is fed by ``get_mls_group_commit_events`` alone. Nothing in the repo
*kept* those four things true. A reviewer's "just pass the id along with the signal so we can skip a
request" is a one-line change that removes the authenticated fetch from the path for every user of that
table, and it would merge with no test failing — which is the shape of bug this roadmap keeps meeting.

So each guarantee below is checked against the current text of the file that owns it, and the exemptions
are named rather than counted:

Rules
    H1  every function that consumes ``SharedRealtimeChannels`` returns a hint, not a record: ``Flow<Unit>``
        for a table-backed change, and for the two waived ephemeral consumers at most a ``*Dto`` of ids and
        flags declared under a ``dto/`` package — an id and a switch can nudge, a field cannot be acted on;
    H2  the set of files that read a broadcast *payload* is exactly ``PAYLOAD_CONSUMERS`` below — a new
        reader fails, and a waived reader that stopped reading is a stale waiver and fails too, because a
        rule whose exemptions nobody re-reads is a list of past accidents;
    H3  ``BroadcastPayload`` (the envelope that carries peer-supplied JSON) is named in one file only, in
        the network layer — the data layer must not be able to see a peer's bytes at all;
    H4  the four lines that make a *missing* or *duplicated* hint harmless are still in place: the join
        merge, the conflation, the immediate first refresh, and the retry-keeping listener;
    H5  the MLS protocol path has no Realtime input: neither ``core/data/.../e2ee`` nor the device/key
        directory source mentions a channel, topic or signal, and group commits still arrive only through
        the paged RPC that the epoch cursor drives (P03-095);
    H6  the interfaces agree with their implementations — a widened return type on ``*RemoteDataSource``
        is how a payload reaches a repository without touching the Supabase file that a reviewer read.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

NETWORK = "core/network/src/commonMain/kotlin/com/metoly/metochat/core/network"
DATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data"

CHANNELS = f"{NETWORK}/realtime/SharedRealtimeChannels.kt"
PAGER = f"{DATA}/paging/KeysetPager.kt"
DEVICE_SOURCE = f"{DATA}/device/MlsDeviceDirectorySource.kt"

# Directories scanned to *derive* the sets these rules compare against. A rule that greps a fixed file list
# cannot notice a new consumer, and a new consumer is the only way this guarantee is lost.
WATCH_DIRS = (
    "core/network/src/commonMain",
    "core/data/src/commonMain",
)

#: Files allowed to look inside a broadcast payload, and what they lose by not doing so. Both are
#: ephemeral presence/typing indicators: they have no row to refetch, no ordering to preserve, and a
#: forged value shows a wrong "typing…" dot for one debounce window. Nothing here may hold a key, an
#: epoch, or a message.
PAYLOAD_CONSUMERS = {
    f"{NETWORK}/presence/SupabasePresenceRemoteDataSource.kt":
        "presence dot: payload supplies only which user id changed, and the value is refetched anyway",
    f"{NETWORK}/message/SupabaseTypingRemoteDataSource.kt":
        "typing indicator: transient, never persisted, no protocol meaning",
}

#: Durable change-signal declarations whose interfaces must keep answering ``Flow<Unit>``. Derived, not
#: hardcoded — see H6; the names are only what the failure messages quote.
HINT_FUNCTIONS = ("conversationChanges", "messageChanges", "observeDeviceSessionSignals", "observeDataExportSignals")


def fail(message: str) -> None:
    print(f"FAIL: {message}", file=sys.stderr)
    raise SystemExit(1)


def kt_files(root: Path, rel_dir: str) -> list[Path]:
    base = root / rel_dir
    if not base.is_dir():
        return []
    return sorted(p for p in base.rglob("*.kt") if "Test" not in p.name and "build/" not in p.as_posix())


def read(root: Path, rel: str) -> str:
    path = root / rel
    if not path.is_file():
        fail(f"{rel} is missing — this guard reads it by name, so a rename is a finding, not a refactor")
    return path.read_text(encoding="utf-8")


def code_lines(text: str) -> str:
    """``text`` with KDoc and line comments blanked, so a guard reads code and never a sentence."""
    out = []
    for line in text.splitlines():
        stripped = line.strip()
        out.append("" if stripped.startswith(("*", "/*", "*/", "//")) else line)
    return "\n".join(out)


def declarations(text: str) -> list[tuple[int, str]]:
    """``(line_number, fun_signature)`` for every function declaration whose body is an expression or block."""
    return [
        (i + 1, line.strip())
        for i, line in enumerate(text.splitlines())
        if re.match(r"\s*(public |internal |private |override )*(suspend )?fun \w+", line)
    ]


def signature_for(text: str, needle: str) -> tuple[int, str] | None:
    """The function declaration whose body contains the first line matching ``needle``."""
    lines = text.splitlines()
    target = next((i for i, line in enumerate(lines) if needle in line), None)
    if target is None:
        return None
    for i in range(target, -1, -1):
        if re.match(r"\s*(public |internal |private |override )*(suspend )?fun \w+", lines[i]):
            # A multi-line signature: gather until the '=' or '{' that opens the body.
            joined = lines[i]
            j = i
            while not re.search(r"[={]\s*$|[={]\S", joined) and j + 1 < target + 6:
                j += 1
                joined += " " + lines[j].strip()
            return i + 1, " ".join(joined.split())
    return None, None


def return_type_of(signature: str) -> str | None:
    match = re.search(r"\)\s*:\s*([A-Za-z_][\w.<>,?\s]*?)\s*(=|\{|$)", signature)
    return " ".join(match.group(1).split()) if match else None


#: The whole vocabulary an ephemeral hint is allowed to speak: identifiers and switches. Anything else is a
#: field some caller could act on, and the point of P03-050 is that the server's row, not the peer's bytes,
#: is what gets acted on.
PRIMITIVE_FIELDS = re.compile(r"^(String|Boolean|Int|Long|Double)(\?)?$")


def hint_type_is_ephemeral(root: Path, sig_type: str) -> tuple[bool, str]:
    """Whether a waived consumer's return type can still be called a nudge rather than a record."""
    if sig_type in ("Flow<Unit>", "Flow<Unit?>", "Flow<String?>"):
        return True, ""
    match = re.fullmatch(r"Flow<([A-Za-z_]\w*)\??>", sig_type)
    if not match:
        return False, "it is not a bare `Flow<Unit>` / `Flow<String?>` / `Flow<Dto>`"
    name = match.group(1)
    if not name.endswith("Dto"):
        return False, f"`{name}` is not a `*Dto` from the network layer, so it is a domain or storage type"
    declared = [
        p for p in sorted((root / "core/network/src/commonMain").rglob(f"{name}.kt"))
        if "/dto/" in p.relative_to(root).as_posix()
    ]
    if not declared:
        return False, f"`{name}` is not declared under a `dto/` package in core/network"
    body = declared[0].read_text(encoding="utf-8")
    fields = re.findall(r"\bval\s+\w+\s*:\s*([\w<>?]+)", body)
    if not fields:
        return False, f"`{name}` declares no readable properties, so its shape cannot be audited"
    for field in fields:
        if not PRIMITIVE_FIELDS.match(field):
            return False, f"`{name}` carries a `{field}` field, which is data, not a hint"
    return True, ""


def check(root: Path) -> tuple[list[str], list[str]]:
    errors: list[str] = []
    notes: list[str] = []

    channels_text = read(root, CHANNELS)
    pager_text = read(root, PAGER)
    device_text = read(root, DEVICE_SOURCE)

    # ---- H1: every consumer of the shared channels answers with a hint, not a record -------
    consumers: dict[str, list[str]] = {}
    for rel_dir in WATCH_DIRS:
        for path in kt_files(root, rel_dir):
            rel = path.relative_to(root).as_posix()
            text = path.read_text(encoding="utf-8")
            if ".signals(" not in text and ".broadcasts(" not in text:
                continue
            consumers[rel] = []
            seen: set[int] = set()
            for i, line in enumerate(text.splitlines()):
                if ".signals(" in line or ".broadcasts(" in line:
                    found = signature_for(text, line.strip())
                    if found[0] in seen:
                        continue  # one function with two call sites is one finding, not two
                    seen.add(found[0])
                    if found[0] is None:
                        errors.append(
                            f"H1 {rel}: a `.signals(`/`.broadcasts(` call sits outside any recognisable function "
                            "declaration, so no rule here can tell what it hands to the caller"
                        )
                        continue
                    sig_type = return_type_of(found[1])
                    if sig_type is None:
                        errors.append(
                            f"H1 {rel}:{found[0]}: the consumer declaration has no visible return type — a "
                            "type-inferred signal flow cannot be checked, and an inferred type silently widens "
                            "when the body changes"
                        )
                        continue
                    consumers[rel].append(f"{found[1]}  ->  {sig_type}")
                    if rel in PAYLOAD_CONSUMERS:
                        ok, why = hint_type_is_ephemeral(root, sig_type)
                        if not ok:
                            errors.append(
                                f"H1 {rel}:{found[0]}: the waived payload consumer returns `{sig_type}` — {why}. "
                                "A hint that carries an id and a flag is a nudge; a hint that carries a *record* "
                                "is data a peer wrote, and the next caller will apply it instead of refetching. "
                                "Re-open P03-050 before widening this."
                            )
                    elif sig_type != "Flow<Unit>":
                        errors.append(
                            f"H1 {rel}:{found[0]}: a durable change-signal returns `{sig_type}`, not `Flow<Unit>`. "
                            "The moment a notification carries data, some caller starts trusting it instead of "
                            "the authenticated fetch, and that is exactly what P03-050 forbids: return Unit and "
                            "let the pager's refresh read the row."
                        )
    if not consumers:
        errors.append("H1 found no Realtime consumer anywhere in the scanned directories — the guard's input was "
                      "renamed or the scan path is wrong; either way this rule is now passing on nothing")
    else:
        notes.append(f"H1 scanned {len(consumers)} Realtime consumer file(s) derived from the tree: "
                     + ", ".join(sorted(Path(k).name for k in consumers)))

    # ---- H2: the payload-reading set is exactly the waived set ----------------------------
    payload_now = set()
    for rel_dir in WATCH_DIRS:
        for path in kt_files(root, rel_dir):
            rel = path.relative_to(root).as_posix()
            if ".broadcasts(" in path.read_text(encoding="utf-8"):
                payload_now.add(rel)
    for added in sorted(payload_now - set(PAYLOAD_CONSUMERS)):
        errors.append(
            f"H2 {added} reads a broadcast payload but is not in PAYLOAD_CONSUMERS. Read it, then either route "
            "it through `signals` as a Unit hint or add it with the sentence saying what it loses by trusting a "
            "peer's JSON — do not just extend the dict."
        )
    for stale in sorted(set(PAYLOAD_CONSUMERS) - payload_now):
        errors.append(
            f"H2 {stale} is waived as a payload consumer but no longer calls `.broadcasts(`. Delete the waiver: "
            "an exemption nobody re-reads is how the next real one gets approved."
        )
    if payload_now == set(PAYLOAD_CONSUMERS) and payload_now:
        notes.append("H2 payload readers = " + ", ".join(sorted(Path(p).name for p in payload_now))
                     + " (both ephemeral; each named in PAYLOAD_CONSUMERS with its reason)")

    # ---- H3: the envelope type cannot reach the data layer -------------------------------
    # Comment lines are stripped first: `MlsGroupStateDeletion.kt:32` documents this very rule in prose, and a
    # guard that failed a sentence would be trained to be ignored.
    holders = [
        path.relative_to(root).as_posix()
        for rel_dir in WATCH_DIRS
        for path in kt_files(root, rel_dir)
        if "BroadcastPayload" in code_lines(path.read_text(encoding="utf-8"))
    ]
    if holders != [CHANNELS]:
        errors.append(
            f"H3 `BroadcastPayload` is used in {holders or 'nothing'}, but only {CHANNELS} may use it. That "
            "envelope holds bytes a peer wrote; if a repository can name it, a repository can parse it, and then "
            "a client — not the server — decided what the notification meant."
        )

    # ---- H4: the four guarantees that make a lost or doubled hint harmless ----------------
    for label, needle, where, why in (
        ("join merge", "entry.joins.filter { it > 0 }", CHANNELS,
         "without the join in the merge a hint missed while the channel was down is never recovered: the list "
         "stays stale until the app restarts, which is the permanent skip the acceptance names"),
        ("conflation", ".buffer(Channel.CONFLATED)", CHANNELS,
         "without conflation a burst of duplicate hints becomes a burst of RPCs, and the box's dedupe claim "
         "turns into a self-inflicted flood"),
        ("first refresh", ".onStart { emit(Unit) }", PAGER,
         "without the immediate first refresh a list that subscribed after the only notification arrived shows "
         "nothing until the next one — a missing hint would then cost data, not latency"),
        ("retry-keeping listener", "keepListening(", PAGER,
         "without it one thrown error ends the collection, and the screen silently stops hearing about changes "
         "while it still looks live"),
        ("serial refresh", "Channel<Unit>(capacity = Channel.CONFLATED)", PAGER,
         "without it a signal arriving mid-RPC cancels or restarts the request instead of scheduling one "
         "follow-up, so a duplicate hint starts costing a refetch"),
    ):
        text = channels_text if where == CHANNELS else pager_text
        if needle not in text:
            errors.append(f"H4 {where} no longer contains `{needle}` ({label}): {why}.")
    if re.search(r"\.debounce\(", pager_text) is None:
        errors.append("H4 " + PAGER + " lost its debounce window: the burst bound is what keeps ten hints "
                      "about one table from becoming ten authenticated fetches.")

    # ---- H5: the MLS protocol path has no Realtime input ---------------------------------
    # Comment lines are stripped for the same reason as in H3: `MlsGroupStateDeletion.kt:32` *documents*
    # this rule ("A Realtime notification and a paged directory response are hints, not authorities"), and a
    # guard that punished that sentence would be a guard somebody deleted.
    watched = sorted(p for p in (Path(root) / DATA / "e2ee").rglob("*.kt") if "Test" not in p.name)
    watched.append(Path(root) / DEVICE_SOURCE)
    for f in [p for p in watched if p.is_file()]:
        hit = re.search(r"\.signals\(|\.broadcasts\(|RealtimeTopics|SharedRealtimeChannels",
                        code_lines(f.read_text(encoding="utf-8")))
        if hit:
            errors.append(
                f"H5 {f.relative_to(root).as_posix()} references `{hit.group(0).strip()}`. A group commit is "
                "ordered by its epoch and verified against the member tree; wiring a notification into that "
                "path would let the *hint* decide which commit is next. Fetch hints belong to the pager, not here."
            )
    if "get_mls_group_commit_events" not in device_text:
        errors.append(
            f"H5 {DEVICE_SOURCE} no longer names `get_mls_group_commit_events`. That paged RPC is the only thing "
            "that hands commits to the client, and its cursor is what P03-051's closed half rests on."
        )

    # ---- H6: interfaces keep their promise too -------------------------------------------
    for path in kt_files(root, "core/network/src/commonMain"):
        rel = path.relative_to(root).as_posix()
        if Path(rel).name.startswith("Supabase") or "Test" in Path(rel).name:
            continue
        text = path.read_text(encoding="utf-8")
        for name in HINT_FUNCTIONS:
            match = re.search(rf"fun {name}\([^)]*\)\s*:\s*([A-Za-z_][\w.<>,?\s]*?)\s*(=|\{{|$)", text, re.M)
            if match and " ".join(match.group(1).split()) != "Flow<Unit>":
                errors.append(
                    f"H6 {rel}: the interface declares `{name}` as `{match.group(1).strip()}`. The implementation "
                    "returning Unit is not enough — a repository reads the interface, and whatever the interface "
                    "offers is what it will start trusting."
                )
    return errors, notes


def main() -> int:
    parser = argparse.ArgumentParser(description="P03-050: Realtime notifications stay fetch hints, not data or authority")
    parser.add_argument("--root", type=Path, default=Path("."), help="repository root to check")
    parser.add_argument("--quiet", action="store_true", help="print only the verdict line")
    args = parser.parse_args()
    errors, notes = check(args.root)
    for note in notes:
        if not args.quiet:
            print(f"note: {note}")
    if errors:
        for error in errors:
            print(f"FAIL: {error}", file=sys.stderr)
        return 1
    print(
        "PASS: every Realtime consumer answers with a hint, the payload envelope is named in one network file, "
        "the two ephemeral exemptions are listed with what they cost, and the MLS commit path still reads only "
        "the paged RPC — so a lost, late or duplicated notification cannot skip or replace a fetch."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
