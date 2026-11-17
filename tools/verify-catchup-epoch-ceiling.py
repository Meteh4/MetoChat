#!/usr/bin/env python3
"""P04-032 gate: one epoch ceiling, stated once in each language, and a route that says "gone" instead of "wrong".

    python3 tools/verify-catchup-epoch-ceiling.py [--report]

The box asks for the offline catch-up limit to be *defined consistently* with the 5-epoch retention ceiling of
ADR 0078 §2, with an explicit resync requirement. Measured, there is no second catch-up number to reconcile: the
tree defines the ceiling in exactly three places — Rust (`native/mls-core/src/operational_policy.rs`), Kotlin
(`MlsLeafProcessingStore.kt`, which is what the catch-up path consults), and the ADR table — and the client-side
`reachFor()` turns "older than the ceiling" into `OutsideRetainedEpochs`, which the repository surfaces as
`GroupEpochAccess.OutsideRetainedEpochs` and the processor as `MlsLeafRefusalReason.OutsideRetainedEpochs`.

So the risk here is not a missing constant; it is drift. A retention change in Rust that does not reach the Kotlin
helper would make the client claim a message is unreachable when it is not, or — the dangerous direction — claim it
is reachable past the window and then treat the resulting failure as a damaged ciphertext. That is a
documentable-equality failure, so it is checked as one:

* R1 — the three definitions must name the same number, and the document must state that number as data.
* R2 — a fourth catch-up-shaped epoch ceiling in Kotlin is a finding: two numbers for one policy is what the box
  exists to prevent, so a successor who adds one must reconcile them here rather than in prose.
* R3 — the two routing arms must still exist in their files, and the enum's own words ("nothing may be read as one
  of these values", quoted from the source) must still be quotable: an acceptance about *not silently discarding*
  authenticity is carried by those lines.
* R4 — the resync requirement is stated as a requirement, not as a capability: the document may not promise a
  resync that does not exist.
* R5 — the scope admission: one `**Layer status.**` verdict per layer (`gradle`, `build`, `device`,
  `unit-test`). Unrun is allowed and was the honest answer when this box closed; “run” is allowed only with a date
  and a count, which is what turns the artefact-vs-result distinction from prose into a checkable claim.

Run from the repository root.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

DOC = "docs/qa/p04-032-offline-catchup-limit.md"
RUST = "native/mls-core/src/operational_policy.rs"
KOTLIN_STORE = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsLeafProcessingStore.kt"
KOTLIN_ACCESS = "core/model/src/commonMain/kotlin/com/metoly/metochat/core/model/message/GroupEpochAccess.kt"
KOTLIN_PROCESSOR = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/MlsIncomingMessageProcessor.kt"
KOTLIN_REPO = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/OfflineFirstMessageRepository.kt"
ADR = "docs/adr/0078-mls-operational-policy.md"
KOTLIN_TEST = "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/e2ee/MlsLeafProcessingStoreTest.kt"
ROUTING = {
    KOTLIN_PROCESSOR: "MlsLeafEpochReach.OutsideRetainedEpochs -> MlsLeafRefusalReason.OutsideRetainedEpochs",
    KOTLIN_REPO: "MlsLeafEpochReach.OutsideRetainedEpochs -> GroupEpochAccess.OutsideRetainedEpochs",
}
# A quote from the enum's KDoc: the sentence that makes "we do not guess about history" a property of the type.
ACCESS_QUOTE = "no server answer may be read as one of these values"
CATCHUP_SHAPE = re.compile(r"(?:const val|const|let)\s+\w*(?:CATCH|LOOKBACK|SKIPPED)\w*(?:EPOCH|GEN)\w*\s*[:=]\s*(\d+)", re.I)


def sources(root: Path) -> dict[str, str]:
    out = {}
    for rel in (RUST, KOTLIN_STORE, KOTLIN_ACCESS, KOTLIN_PROCESSOR, KOTLIN_REPO, ADR):
        path = root / rel
        out[rel] = path.read_text(encoding="utf-8") if path.exists() else ""
    return out


def ceilings(texts: dict[str, str]) -> dict[str, int | None]:
    rust = re.search(r"const\s+MAX_PAST_EPOCHS\s*:\s*usize\s*=\s*(\d+)", texts[RUST])
    kotlin = re.search(r"MAX_RETAINED_PAST_EPOCHS\s*:\s*Long\s*=\s*(\d+)L", texts[KOTLIN_STORE])
    # The ADR contains two `MaxEpochs(n)` values on purpose: §Context names OpenMLS' upstream default
    # (`MaxEpochs(0)`), §Decision sets ours (`MaxEpochs(5)`). Reading the first match compared the client to the
    # upstream default and reported the drift backwards, so the decision row is anchored.
    adr = re.search(r"`past_epoch_deletion_policy`\s*\|[^|]*`MaxEpochs\((\d+)\)`", texts[ADR])
    return {"rust": int(rust.group(1)) if rust else None,
            "kotlin": int(kotlin.group(1)) if kotlin else None,
            "adr": int(adr.group(1)) if adr else None}


def findings(root: Path) -> list[str]:
    """Findings only, for `tools/test_verify_catchup_epoch_ceiling.py`."""
    return check(root)[0]


def check(root: Path) -> tuple[list[str], list[str]]:
    findings: list[str] = []
    notes: list[str] = []
    texts = sources(root)
    doc_path = root / DOC
    if not doc_path.exists():
        return [f"{DOC} is missing; P04-032 has no written definition of the catch-up limit to check"], notes
    doc = doc_path.read_text(encoding="utf-8")
    flat = " ".join(doc.split())
    if not any(texts[rel] for rel in (RUST, KOTLIN_STORE, ADR)):
        return ["none of the three ceiling sources could be read; the gate cannot compare nothing"], notes

    # R1 — one number, three places, and the document carries it.
    nums = ceilings(texts)
    for label, value in nums.items():
        if value is None:
            findings.append(f"R1: the {label} ceiling is not readable in its file — the definition moved, and "
                            f"this gate plus {DOC} both need re-reading")
    present = {k: v for k, v in nums.items() if v is not None}
    if len(set(present.values())) > 1:
        findings.append(f"R1: the ceiling disagrees across the tree ({present}) — one policy, one number; "
                        f"whatever the ADR says is what the client must compute")
    stated = re.search(r"\bepoch_ceiling\s*=\s*(\d+)", doc)
    if not stated:
        findings.append(f"{DOC}: `epoch_ceiling = <n>` is not stated, so the document's number cannot be compared "
                        f"to the code's")
    elif present and int(stated.group(1)) != sorted(set(present.values()))[0]:
        findings.append(f"{DOC}: epoch_ceiling = {stated.group(1)}, the tree defines {sorted(set(present.values()))}")

    # R2 — no second catch-up ceiling appears behind the first's back.
    for rel in (KOTLIN_STORE, KOTLIN_PROCESSOR, KOTLIN_REPO, KOTLIN_ACCESS):
        for m in CATCHUP_SHAPE.finditer(texts[rel]):
            findings.append(f"R2: {rel} defines a separate catch-up/skipped ceiling of {m.group(1)} while the "
                            f"retention ceiling is {present.get('kotlin')}; two numbers for one policy is the "
                            f"defect this box exists to remove — reconcile them and update {DOC}")

    # R3 — the route that refuses to guess.
    for rel, needle in ROUTING.items():
        if needle not in texts[rel]:
            findings.append(f"R3: {rel} no longer routes `OutsideRetainedEpochs` as this document describes — the "
                            f"acceptance is about where an exceeded limit *lands*, and the landing site is code")
    if ACCESS_QUOTE not in " ".join(texts[KOTLIN_ACCESS].split()):
        findings.append(f"R3: {KOTLIN_ACCESS} no longer carries the disclaimer " + repr(ACCESS_QUOTE) +
                        " — that sentence is what keeps an unavailable history from being reported as a " +
                        "corruption")
    if not (root / KOTLIN_TEST).exists():
        findings.append(f"R3: {KOTLIN_TEST} is gone; the reach computation had a unit test and this document says "
                        f"so — either restore it or stop citing it")

    # R4 — resync: a requirement, not a promise.
    if "resync" not in flat.lower():
        findings.append(f"{DOC}: the box asks for an *explicit resync requirement* and the document does not "
                        f"state one")
    promise = re.compile(r"resync\w*[^.]{0,60}(automatically|without the user|from the server|will recover)", re.I)
    negate = re.compile(r"\b(not|never|cannot|no|without|impossible)\b", re.I)
    for sentence in re.split(r"(?<=[.!?])\s+", flat):
        # Negation read across the whole sentence, as in P09-030's wording rule: the honest sentences in this
        # document are of the form "a resync from the server is not available" and "the gate fails this file if
        # it ever promises recovery", and a rule that looked only on one side of the word fined both of them.
        # The cost is stated in the document's limits: a promise wrapped in an unrelated negation slips through.
        if promise.search(sentence) and not negate.search(sentence):
            findings.append(f"{DOC}: promises a resync path that recovers history — the Delivery Service stores "
                            f"ciphertext only, so nothing on the server can restore a key this device no longer "
                            f"has (the sentence reads: \"{sentence[:90]}…\")")
            break
    if "P04-048" not in doc or "P04-049" not in doc:
        findings.append(f"{DOC}: does not name P04-048/P04-049, which is where ADR 0078 §2 puts the measurement "
                        f"that could justify changing the ceiling")

    # R5 — scope admission.
    findings.extend(status_findings(flat, DOC, LAYERS))
    return findings, notes


# --- L7/ADMISSION: the scope statement, read as a structure rather than as a phrase.
#
# Why this is not a word-grep: the box was written on a tree where nothing had been executed, so the honest admission
# was "no Gradle run, no `cargo test`, no build, no device". On 2026-11-17 the owner ran `cargo test` and that
# sentence became false while its *words* stayed put — a gate that only looks for the word "gradle" cannot tell a gap
# that was admitted from a gap that was quietly dropped, and it cannot accept an honest correction. So the document
# owes one verdict per layer, and a verdict of "executed" has to be citable: a date and a reported count.

STATUS_MARKER = "**Layer status.**"
_UNRUN = re.compile(r"\bno\b|\bnot\b|\bnone\b|\bnever\b|unobserved|unrun", re.I)
_RAN = re.compile(r"\b(?:run|ran|executed|passed|verified)\b", re.I)
_DATED = re.compile(r"\d{4}-\d{2}-\d{2}")
_COUNT = re.compile(r"\d+ (?:passed|tests|tasks|failed)")


def layer_verdicts(flat: str, layers: tuple[str, ...]) -> dict[str, str]:
    """`layer -> the verdict text written after its backticked token`, from the `**Layer status.**` bullet.

    Read on flattened text because the document wraps at ~110 columns and a verdict spans several lines.
    """
    i = flat.find(STATUS_MARKER)
    if i < 0:
        return {}
    tail = flat[i + len(STATUS_MARKER):]
    found = sorted((tail.find(f"`{lay}`:"), lay) for lay in layers if f"`{lay}`:" in tail)
    out: dict[str, str] = {}
    for n, (pos, lay) in enumerate(found):
        stop = found[n + 1][0] if n + 1 < len(found) else min(len(tail), pos + 340)
        out[lay] = tail[pos + len(f"`{lay}`:"):stop].strip(" -,.;")
    return out


def status_findings(flat: str, doc_name: str, layers: tuple[str, ...]) -> list[str]:
    """Findings for a document that does not give every listed layer a classifiable verdict."""
    if STATUS_MARKER not in flat:
        return [f"{doc_name}: no `{STATUS_MARKER}` bullet. The box has to state, per layer ({', '.join(layers)}), "
                f"whether a result underlies it; an unstructured admission went stale the day the owner's run made "
                f"the old sentence false without removing any of its words"]
    verdicts = layer_verdicts(flat, layers)
    out: list[str] = []
    for lay in layers:
        text = verdicts.get(lay, "")
        if not text:
            out.append(f"{doc_name}: `{STATUS_MARKER}` carries no verdict for `{lay}` — a layer the document stopped "
                       f"naming is a layer it stopped admitting")
            continue
        ran_at, unrun_at = _RAN.search(text), _UNRUN.search(text)
        if unrun_at and (not ran_at or unrun_at.start() <= ran_at.start()):
            continue  # an admitted gap is the honest state, not a finding
        if ran_at:
            if not (_DATED.search(text) and _COUNT.search(text)):
                out.append(f"{doc_name}: the `{lay}` verdict reads as a run but cites no date and no reported count; "
                           f"an executed check is citable or it is not a result (text: \"{text[:90]}\")")
            continue
        out.append(f"{doc_name}: the `{lay}` verdict (\"{text[:90]}\") is neither an admission of no result nor a "
                   f"dated run, so the document is not answering the question the layer asks")
    return out

LAYERS = ("gradle", "build", "device", "unit-test")  # the four layers this box could have evidence from


def main(argv: list[str]) -> int:
    root = Path(__file__).resolve().parent.parent
    texts = sources(root)
    nums = ceilings(texts)
    if "--report" in argv:
        print("  ceilings: " + " ".join(f"{k}={v}" for k, v in nums.items()))
        for rel, needle in ROUTING.items():
            print(f"  {'routed' if needle in texts[rel] else 'MISSING '} {rel}")
        print(f"  kotlin unit test present: {(root / KOTLIN_TEST).exists()} (existence only — nothing was run)")
        print("  admitted limit: this gate compares definitions and reads the routing arms; whether the client "
              "actually shows the unavailable-history state is a device observation owned by P04-049")
        return 0
    findings, notes = check(root)
    for note in notes:
        print(f"note: {note}")
    if findings:
        for f in findings:
            print(f"FINDING: {f}")
        print(f"FAIL: P04-032 catch-up ceiling — {len(findings)} finding(s)")
        return 1
    print(f"PASS: P04-032 — the offline catch-up ceiling is one number ({nums['kotlin']}) in Rust, Kotlin and "
          f"ADR 0078 §2, no second catch-up constant exists, `OutsideRetainedEpochs` still routes to "
          f"`MlsLeafRefusalReason`/`GroupEpochAccess` rather than to a corruption, and "
          f"{DOC} states the resync requirement without promising a recovery the schema cannot provide")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
