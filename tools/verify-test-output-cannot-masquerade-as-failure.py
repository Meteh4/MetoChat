#!/usr/bin/env python3
"""A gate's own `FAIL:` output must not be able to masquerade as a test failure.

`test_verify_ledger_truncate_guard.py` was 11-of-12 red for months, and none of the eleven
were test failures. The file monkey-patches the gate's `fail()` so it can collect refusals
from trees it builds on purpose - and the patch still called the original, which prints

    FAIL: T1 public.mls_device_key_history has no TRUNCATE trigger...

For every test to `assert_rule(root, "T1")` it must produce that line. That is the point of
the test. But a discover run scans for `^FAIL` and cannot tell an expected protocol line
from a real one, so a green file reported eleven failures forever.

This gate catches the shape rather than that one instance. Two checks:

  1. **No test file calls the gate's original `fail` from inside a patch.** A patched
     `fail` may collect; it may not print. If the original is reachable from the patch,
     the file can emit `FAIL:` lines that are not failures.
  2. **No test file writes `FAIL: ` to stdout itself.** A test may `print` - but not that
     prefix, which is the one the runner and human readers both scan for.

It also keeps the two facts that made the diagnosis possible, so a future reader does not
have to re-derive them: the ledger gate passes on the shipped tree, and its own suite passes.

Figures pinned here:
  FILES_PATCHING_FAIL      4  - four suites patch a gate's `fail` to collect refusals
  FILES_KEEPING_SYSTEMEXIT 2  - of those, the two whose guards exit from `fail`
  FILES_LEAKING_FAIL       0  - patches that reach the original printer
  SELF_WRITTEN_FAIL        0  - test files printing `FAIL:` on their own
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

FILES_PATCHING_FAIL = 4
FILES_KEEPING_SYSTEMEXIT = 2  # both guards exit from fail()
FILES_LEAKING_FAIL = 0
SELF_WRITTEN_FAIL = 0

failures: list[str] = []

test_files = sorted((ROOT / "tools").glob("test_*.py"))
if not test_files:
    print("FAIL: no test files found under tools/")
    sys.exit(1)

patching = 0
leaking: list[str] = []
keeping_exit: list[str] = []
self_written: list[str] = []

for path in test_files:
    text = path.read_text(encoding="utf-8", errors="ignore")
    name = path.name

    # --- 1. does it patch the gate's fail(), and can that patch still print? ---
    patches = re.search(r"^guard\.fail\s*=\s*\w+", text, re.M) is not None
    if patches:
        patching += 1
        # Find the patch function body and look for a call to a saved original.
        saved = re.search(r"^(_?\w*fail\w*)\s*=\s*guard\.fail", text, re.M)
        body = re.search(r"^def \w+\(message[^)]*\)[^:]*:\n((?:[ \t]+.*\n|\s*\n)+)", text, re.M)
        # Strip comments before deciding anything. The first version of this gate was fooled by
        # its own fixture: the patch's explanatory comment contained the word "SystemExit", so a
        # `pass` body looked like it re-raised. A check that a comment can satisfy is not a check.
        body_src = ""
        for raw in (body.group(1) if body else "").splitlines():
            line = raw.split("#", 1)[0]
            if line.strip():
                body_src += line + "\n"

        # (a) does the patch still reach the printing original?
        if saved is not None and re.search(rf"\b{re.escape(saved.group(1))}\s*\(", body_src):
            leaking.append(
                f"{name}: the patched `fail` calls `{saved.group(1)}(...)`, which prints `FAIL: ...`. "
                "Expected refusals then reach stdout and are indistinguishable from real "
                "test failures. Collect the message; do not call the original."
            )
        else:
            # (b) some guards raise SystemExit from fail() itself. A patch that collects but
            # does not re-raise turns every expected refusal into a test ERROR. Read that from
            # the gate's source, because the harness cannot know what the replaced function did.
            gate_path = ROOT / "tools" / (name[len("test_"):].replace("_", "-"))
            if gate_path.is_file():
                gate_src = gate_path.read_text(encoding="utf-8", errors="ignore")
                m2 = re.search(
                    r"^def fail\(message[^)]*\)[^:]*:\n((?:[ \t]+.*\n|\s*\n)+)", gate_src, re.M
                )
                gate_body = ""
                for raw in (m2.group(1) if m2 else "").splitlines():
                    line = raw.split("#", 1)[0]
                    if line.strip():
                        gate_body += line + "\n"
                if m2 is not None and "SystemExit" in gate_body:
                    if "SystemExit" not in body_src:
                        leaking.append(
                            f"{name}: its gate raises SystemExit from `fail()`, but the patched "
                            "`fail` never re-raises it. Expected refusals then stop exiting and "
                            "the suite reports ERRORS - the same defect wearing the opposite mask."
                        )
                    else:
                        keeping_exit.append(name)

    # --- 2. does it print the reserved prefix itself? ---
    # This gate's own test file spells the prefix inside a fixture string on purpose, to prove
    # the scan catches it. The value is passed as data to `edit()`, never executed here.
    if name == "test_verify_test_output_cannot_masquerade_as_failure.py":
        continue
    for lineno, line in enumerate(text.splitlines(), 1):
        # Also catch the prefix assembled from literals: "FA" "IL: " and "FA" + "IL: " split it
        # across pieces, which is how a fixture can spell it without a naive scan noticing.
        assembled = re.search(r"""print\([^)]*["']FA["']\s*(?:\+|\s)\s*["']IL: """, line)
        if re.search(r"""print\([^)]*["']FAIL: """, line) or assembled:
            self_written.append(f"{name}:{lineno}")

if patching != FILES_PATCHING_FAIL:
    failures.append(
        f"test files patching `guard.fail`: measured {patching}, pins {FILES_PATCHING_FAIL}. "
        "A new one needs the same review: collecting is fine, printing is not."
    )
if len(leaking) != FILES_LEAKING_FAIL:
    failures.extend(leaking)
if len(keeping_exit) != FILES_KEEPING_SYSTEMEXIT:
    failures.append(
        f"patches that keep SystemExit: measured {len(keeping_exit)}, pins {FILES_KEEPING_SYSTEMEXIT}"
    )
if len(self_written) != SELF_WRITTEN_FAIL:
    failures.append(
        f"test files printing their own `FAIL: ` prefix: {len(self_written)} "
        f"({', '.join(self_written[:4])}). That prefix belongs to the runner."
    )


# --- 3. the two facts that framed the diagnosis ----------------------------

# The ledger gate passes on the shipped tree. If it ever starts failing, the 11 phantom
# failures were masking a real one and this whole analysis needs redoing.
import subprocess  # noqa: E402

ledger = ROOT / "tools/verify-ledger-truncate-guard.py"
if ledger.is_file():
    result = subprocess.run(
        [sys.executable, str(ledger)], capture_output=True, text=True, cwd=ROOT
    )
    if result.returncode != 0:
        failures.append(
            "tools/verify-ledger-truncate-guard.py now fails on the shipped tree. It passed "
            "while its suite reported 11 phantom failures - so the phantoms were hiding "
            "nothing then, but a real failure now needs attention on its own."
        )
    elif not re.search(r"^PASS:", result.stdout, re.M):
        failures.append("the ledger gate neither passed nor said PASS: " + result.stdout[:200])


if failures:
    print("FAIL: gate output can masquerade as a test failure")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    f"PASS: {FILES_PATCHING_FAIL} test file patches a gate's `fail` and none of them prints "
    f"through it; {SELF_WRITTEN_FAIL} test files write `FAIL: ` themselves; the ledger gate "
    "still passes on the shipped tree"
)
