#!/usr/bin/env python3
"""P04-028: per-epoch Welcome delivery is tracked and resumed, but not surfaced.

The box asks for two things and the tree has one of them:

  "Track per-epoch Welcome delivery and join completion by leaf"
      -> BUILT.  MlsWelcomeAcknowledgementStore keys an entry by (conversation,
         receipt, group, epoch, commit hash, device) and carries `joined: Boolean`,
         with enqueue/markJoined/pending/delete. The coordinator uses it in production
         at four sites, filters `!it.joined`, and walks the commit log in bounded pages
         to find the exact receipt - so a staged Welcome is resumed rather than lost.

  "a partially joined member set is visible"
      -> NOT BUILT. Nothing outside that store reads `joined`. The only `welcome`
         surfaces in `feature/` and `app/` are `showWelcomeEnabled` / `isWelcomeEnabled`
         - the "no groups yet" empty state of the groups list, not a per-leaf join
         state. (`showWelcomeEmpty` / `isWelcomeEmpty`.) A user cannot see that C is
         in the group but has not joined.

  "and can resume without duplicating committed Adds"
      -> BUILT.  The staged-receipt path matches on epoch + commit hash + receipt, and
         MlsAtomicCommit carries a dedupe marker durably alongside the commit.

So the box stays [ ] on its middle clause. Closing it would record "visible" as done
when the only reader of the join state is the retry loop.

Figures pinned here:
  STORE_FIELDS        6  - identity + joined in the acknowledgement entry
  PRODUCTION_JOIN_READS 4 - coordinator sites reading `.joined`
  UI_JOIN_SURFACE     0  - places where a user can see a partial join
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

STORE_FIELDS = 6
PRODUCTION_JOIN_READS = 4
UI_JOIN_SURFACE = 0

STORE = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsWelcomeAcknowledgementStore.kt"
COORD = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"
# The UI roots in this repo are the platform apps plus `feature`/`shared`.
# There is no top-level `app/` directory - an earlier scan assumed one and silently
# measured nothing there. The gate asserts the roots exist so that cannot recur.
APP_ROOTS = ("feature", "shared", "androidApp", "desktopApp", "iosApp")

failures: list[str] = []


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        failures.append(f"missing file: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8", errors="ignore")


store = read(STORE)
coord = read(COORD)


# --- 1. the entry can identify one leaf in one epoch -----------------------

fields = 0
block = re.search(r"data class MlsWelcomeAcknowledgement\b(.*?)\n\}", store, re.S)
if block is None:
    failures.append("MlsWelcomeAcknowledgement is not a data class any more; re-read the store")
else:
    body = block.group(1)
    for name in ("conversationId", "receiptId", "groupId", "epoch", "commitHash", "deviceId"):
        if not re.search(rf"\bval {name}:", body):
            failures.append(
                f"MlsWelcomeAcknowledgement no longer carries `{name}`; P04-028's "
                "measurement is about identity being per-leaf and per-epoch"
            )
        else:
            fields += 1
    if not re.search(r"\bval joined: Boolean", body):
        failures.append("MlsWelcomeAcknowledgement no longer carries `joined`")

if fields != STORE_FIELDS:
    failures.append(f"acknowledgement identity fields: measured {fields}, pins {STORE_FIELDS}")


# --- 2. the retry loop reads it in production ------------------------------

join_reads = len(re.findall(r"\.joined\b", coord))
if join_reads != PRODUCTION_JOIN_READS:
    failures.append(
        f"coordinator sites reading `.joined`: measured {join_reads}, pins "
        f"{PRODUCTION_JOIN_READS}. These are the resume path, not a UI surface."
    )


# --- 3. nothing surfaces a partial join -----------------------------------

# A surface would be a state name or a field a screen can render: something like
# `partiallyJoined`, `awaitingJoin`, `notYetJoined`, `memberJoinedCount`.
# These are *stems*, not whole words. `\b` after a stem would miss every compound the
# codebase would actually use - `partiallyJoinedLeafIds`, `partialJoinState` - which is
# how this gate first failed to notice its own fixture.
SURFACE = re.compile(
    r"(?:partiallyJoined|partialJoin|awaitingJoin|notYetJoined|pendingJoin|"
    r"unjoined|joinCompletion|memberJoinedCount)\w*",
    re.I,
)

surfaces: list[str] = []
scanned_roots = 0
for root_name in APP_ROOTS:
    base = ROOT / root_name
    if not base.is_dir():
        # A root that does not exist would make the surface count trivially 0 and the
        # gate would pass by looking nowhere.
        failures.append(f"UI root `{root_name}/` does not exist; the surface scan measured nothing")
        continue
    scanned_roots += 1
    for p in base.rglob("*"):
        if not p.is_file() or p.suffix not in (".kt", ".java"):
            continue
        text = p.read_text(encoding="utf-8", errors="ignore")
        for m in SURFACE.finditer(text):
            surfaces.append(f"{p.relative_to(ROOT)}:{m.group(0)}")

if len(surfaces) != UI_JOIN_SURFACE:
    failures.append(
        f"join-state surfaces outside the store: measured {len(surfaces)}, pins "
        f"{UI_JOIN_SURFACE} ({surfaces[:3]}). If one was added, the middle clause of "
        "P04-028 may now hold - re-measure before trusting this gate."
    )


# --- 4. the page must carry its own figures --------------------------------

PAGE = ROOT / "docs/security/p04-028-welcome-delivery-and-partial-join.md"
if not PAGE.is_file():
    failures.append("docs/security/p04-028-welcome-delivery-and-partial-join.md is missing")
else:
    page = PAGE.read_text(encoding="utf-8")
    if "MEASURED:" not in page:
        failures.append("the page carries no MEASURED: block")
    header = re.search(r"^\*\*Box:\*\*\s*(P04-\d{3})", page, re.M)
    if header is None or header.group(1) != "P04-028":
        failures.append("the page's **Box:** line does not name P04-028")
    # The page claims a feature-count that a future edit could falsify silently.
    m = re.search(r"`feature/` contains (\d+) mentions of \"Welcome\"", page)
    feature_mentions = 0
    base = ROOT / "feature"
    if base.is_dir():
        for f in base.rglob("*.kt"):
            feature_mentions += sum(
                1 for line in f.read_text(encoding="utf-8", errors="ignore").splitlines() if "welcome" in line.lower()
            )
    if m is None:
        failures.append("the page no longer states how many Welcome mentions `feature/` holds")
    elif int(m.group(1)) != feature_mentions:
        failures.append(
            f"the page says `feature/` contains {m.group(1)} Welcome mentions, measured {feature_mentions}"
        )


if failures:
    print("FAIL: P04-028 welcome delivery")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    "PASS: P04-028 - per-leaf tracking built "
    f"({STORE_FIELDS} identity fields + joined), resume path built "
    f"({PRODUCTION_JOIN_READS} coordinator reads), join state NOT surfaced "
    f"({UI_JOIN_SURFACE} UI surfaces across {scanned_roots} roots) - box stays open on 'visible'"
)
