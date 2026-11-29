#!/usr/bin/env python3
"""Gate for the membership-policy carrier page (roadmap P04-004 — a box this gate keeps OPEN).

The box asks for the membership policy to ride in MLS group context extensions, authenticated by the group state. The
tree does not do that, so the page's job is to say precisely where each named payload lives today, and this gate's job
is to keep that sentence honest in *both* directions:

  E1  the page exists, carries its six clauses, and cites the owners of what it borrows (P04-012's authority gate,
      ADR 0068, P04-030's ceiling equality, P04-003's config gate, and P03-035, which owns the committed leaf set).
  E2  the seven `MEASURED:` clauses are re-derived from `native/mls-core/src/*.rs` and `supabase/migrations/`.
      Unknown keys and non-integers are refused.
  E3  the checkbox rule, both ways. Ticking P04-004 while the carrier still does not exist is a finding; leaving the
      box open after the carrier has arrived is *also* a finding, because then the page's "today" column has expired
      and the next reader inherits a stale absence. This is the only gate in `tools/` whose default state is "the box
      stays open" — which is exactly why it must be able to fail in the other direction too.
  E4  the four structural facts the page rests on are re-read from source each run: `send.rs` still calls
      `group.set_aad(...)`; `validate.sh` still forbids `extensions-draft`; the projection leaf cap still sits
      inside `encode_committed_leaf_set`; and the Kotlin still epoch-checks the parsed leaf set before trusting it.
  E5  overreach lint, negation-aware: the page may not say the DS persists the roster, may not call the per-message
      AAD group-state authentication, and may not describe a policy version as existing.
  E6  the AAD projection's field count is measured on the *Rust* side (`transport_aad.rs`), which P04-002's gate
      does not cover: that one compares the Kotlin envelope's wire list against the Kotlin AAD list. Both are needed
      — a projection that changes on one side of the FFI and not the other is the bug — so this rule cites P04-002
      rather than duplicating it.
  E7  the scope admission and the live read-back shape: per-layer verdicts, and a dated `select`-only read that
      quotes numbers, never both a read and an admission of none.

Read-only: nothing here queries a database, builds, or runs `cargo`. `--report` prints what was measured.

Usage:
    python3 tools/verify-mls-membership-policy-carriers.py [--report]
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOC = "docs/security/mls-membership-policy-carriers.md"
SRC = "native/mls-core/src"
MIG = "supabase/migrations"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
VALIDATE = "native/mls-core/validate.sh"
COORDINATOR = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"
BOX = "P04-004"
LIFECYCLE_TABLES = ("mls_conversation_groups", "mls_group_commit_events", "mls_group_commit_acknowledgements")

CITED_AUTHORITIES = (
    "tools/verify-admin-sql-authority.py",
    "ADR 0068",
    "tools/verify-leaf-ceiling-and-size-bounds.py",
    "tools/verify-mls-group-creation-config.py",
    "P03-035",
)

CLAUSES = (
    "## 1. The box asks for a carrier; the tree has three different ones",
    "## 2. Per-message AAD is not group-state authentication, and OpenMLS says so",
    "## 3. What carries \"admin\" is SQL, and it is unversioned by design",
    "## 4. The roster projection: strongest and weakest part of the picture",
    "## 5. Why the box's mechanism is excluded rather than merely undone",
    "## 6. The acceptance precondition, as a measurement",
)

MEASURED_KEYS = (
    "MLS group context extensions carried by this tree",
    "fields in the transport AAD projection",
    "policy or roster columns in the migration tree",
    "roster-shaped columns on the three MLS lifecycle tables",
    "leaves the committed projection may carry",
    "group leaves the product policy permits",
    "functions that compare a commit sender to an active registered device",
)

# What the box would have to grow before its checkbox may move: an extension-carried policy, and a roster digest the
# server can see. The two are enough to make "authenticated by the group state" a non-vacuous claim.
EXTENSION_CARRIER = re.compile(r"MlsGroupExtensions|set_safe_aad|required_capabilities|RequiredCapabilities|"
                               r"\.set_extensions\(|Extensions::new")
LIFECYCLE_COLUMN = re.compile(r"^\s*(?:add column if not exists |add column )?([a-z0-9_]+)\s+"
                              r"(text|integer|bigint|smallint|boolean|uuid|jsonb|json|timestamptz|numeric|bytea)",
                              re.I | re.M)
DIGEST_COLUMN = re.compile(r"leaf_set|roster|digest", re.I)
POLICY_COLUMN = re.compile(r"\b[a-z0-9_]*(?:policy|roster)[a-z0-9_]*\b", re.I)
FN_DEF = re.compile(r"create(?:\s+or\s+replace)?\s+function\s+public\.([a-z_][a-z0-9_]*)\s*\(", re.I)
AAD_FIELDS = re.compile(r"let fields = \[([\s\S]{0,700}?)\n\s*\];")
# The app-level AAD equality guard, and where it is *called*. In the default-feature build the owner ran on
# 2026-11-17, `require_expected_aad`, `release_application_plaintext` and `AadContextError::ContextMismatch` were all
# reported as never used: the guard exists, and only `#[cfg(test)]` code reaches it. Production refuses a foreign
# route in Kotlin (`MlsTransportEnvelope.parse` → `WrongConversation` / `WrongEpoch`), which is a different arm.
AAD_RELEASE_CALL = re.compile(r"(?<!fn )release_application_plaintext\s*\(")
AAD_REQUIRE_CALL = re.compile(r"(?<!fn )require_expected_aad\s*\(")
KOTLIN_ROUTE_GUARD = re.compile(r"MlsTransportEnvelopeFailure\.Wrong(?:Conversation|Epoch)")

STATUS_MARKER = "**Layer status.**"
LAYERS = ("gradle", "cargo", "unit-test", "device", "probe")
_UNRUN = re.compile(r"\bno\b|\bnot\b|\bnone\b|\bnever\b|unobserved|unrun|\bnot run\b", re.I)
_RAN = re.compile(r"\b(?:run|ran|executed|passed|verified)\b", re.I)
_DATED = re.compile(r"\d{4}-\d{2}-\d{2}")
_COUNT = re.compile(r"\d+ (?:passed|tests|tasks|failed)")

LIVE_MARKER = "**Live read-back"
NO_LIVE_ADMISSION = re.compile(r"no live (?:catalog|database) read|no live read was made|none was run for this box",
                               re.I)
LIVE_ROUTE = re.compile(r"`select`-only", re.I)
LIVE_REF = re.compile(r"\b[a-z0-9]{20}\b")

# "The server persists the roster" / "the AAD is group state" / "a policy version exists" — the three sentences this
# page must not drift into. Each is negation-aware: the page says the opposite on purpose in several places.
OVERREACH = [
    (re.compile(r"\b(?:the\s+ds|the\s+server|the\s+lifecycle\s+table|postgres)\b[^.]{0,120}?"
                r"\b(?:stores?|persists?|records?|keeps?|saves?|materialises?|indexes?)\b[^.]{0,120}?"
                r"\b(?:roster|leaf\s+set|committed\s+leaf)", re.I),
     "the Delivery Service stores the roster digest"),
    (re.compile(r"\b(?:the\s+)?aad\b[^.]{0,120}?\b(?:is|belongs|lives|rides)\b[^.]{0,120}?"
                r"\b(?:group\s+state|group\s+context|tree\s+hash|confirmed\s+transcript)", re.I),
     "the per-message AAD is part of the group state"),
    (re.compile(r"\b(?:admin\s+policy|policy)\s+version\b[^.]{0,120}?\b(?:column|field|exists|lives|is\s+stored|is\s"
                r"\s+carried)", re.I),
     "an admin policy version exists as stored data"),
]
AAD_GUARD_DEAD_ADMISSION = re.compile(r"(?:has|still has) no production caller|no production call site", re.I)

NEGATOR = re.compile(r"\b(?:not|never|no\b|nothing|cannot|can't|won't|without|only|refus\w+|forbid\w+|absent|"
                     r"instead|rather\s+than|zero|\b0\b)", re.I)
HEDGE = re.compile(r"overclaim|would be wrong|is false|not true|no claim|deliberately not claimed|the box's word|"
                   r"does not exist|not\b", re.I)


def read(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8", errors="ignore")
    except OSError:
        return ""


def strip_rs(text: str) -> str:
    text = re.sub(r"/\*[\s\S]*?\*/", " ", text)
    return re.sub(r"//[^\n]*", "", text)


def production(text: str) -> str:
    m = re.search(r"#\[cfg\(test\)\]", text)
    return text[: m.start()] if m else text


def strip_sql_comments(text: str) -> str:
    return re.sub(r"--[^\n]*", "", text)


def migrations(root: Path) -> list[Path]:
    return sorted((root / MIG).glob("*.sql"))


def table_columns(root: Path, table: str) -> list[str]:
    """Column names of `table`, over every create-table *and* alter-add statement for it in the tree.

    Reading only `create table` would make a later `add column committed_leaf_set_digest` invisible, and E3's
    precondition rule keys on exactly that: a carrier arriving in a follow-up migration is still a carrier.
    """
    names: list[str] = []
    for path in migrations(root):
        text = strip_sql_comments(read(path))
        for m in re.finditer(r"create table if not exists public\." + re.escape(table) + r" \(([\s\S]{0,4000}?)\n\);",
                             text, re.I):
            for c in LIFECYCLE_COLUMN.finditer(m.group(1)):
                names.append(c.group(1))
        for c in re.finditer(r"alter table (?:if exists )?public\." + re.escape(table) +
                             r"\s+add column (?:if not exists )?([a-z0-9_]+)\s+"
                             r"(?:text|integer|bigint|smallint|boolean|uuid|jsonb|json|timestamptz|bytea)\b",
                             text, re.I):
            names.append(c.group(1))
    return names


def function_bodies(root: Path) -> list[tuple[str, str]]:
    out: list[tuple[str, str]] = []
    for path in migrations(root):
        text = strip_sql_comments(read(path))
        for m in FN_DEF.finditer(text):
            start = text.find("$$", m.end())
            if start < 0:
                continue
            stop = text.find("$$;", start + 2)
            out.append((m.group(1), text[start + 2: stop if stop > 0 else len(text)]))
    return out


def measured(root: Path) -> dict[str, int]:
    ext = 0
    for path in sorted((root / SRC).glob("*.rs")):
        if path.name.startswith("uniffi-bindgen"):
            continue
        ext += len(EXTENSION_CARRIER.findall(production(strip_rs(read(path)))))
    aad = 0
    am = AAD_FIELDS.search(read(root / SRC / "transport_aad.rs"))
    if am:
        # Count entries, not commas: the Rust list carries a trailing comma, so `1 + count(",")` reads one too many.
        aad = len([line for line in am.group(1).split("\n") if line.strip()])
    policy_cols = len({c for t in ("mls_conversations", "conversations", "mls_conversation_groups",
                                  "mls_group_commit_events", "mls_group_commit_acknowledgements",
                                  "mls_devices", "mls_key_packages", "conversation_participants", "messages")
                       for c in table_columns(root, t) if POLICY_COLUMN.fullmatch(c)})
    roster_cols = 0
    for table in LIFECYCLE_TABLES:
        roster_cols += len([c for c in table_columns(root, table) if DIGEST_COLUMN.search(c)
                            or c == "leaf_count"])
    life_caps = re.findall(r"const MAX_LEAVES: usize = ([^;]+);", read(root / SRC / "lifecycle.rs"))
    caps: list[str] = []
    for expr in life_caps:
        expr = expr.strip()
        if expr.isdigit():
            caps.append(expr)
        elif "max_group_leaves" in expr:
            # Leaf-ceiling work: the projection cap is now the policy ceiling itself.
            ceiling_m = re.search(r"const MAX_GROUP_LEAVES: usize = (\d+);", read(root / SRC / "operational_policy.rs"))
            if ceiling_m:
                caps.append(ceiling_m.group(1))
    ceiling = re.findall(r"const MAX_GROUP_LEAVES: usize = (\d+);", read(root / SRC / "operational_policy.rs"))
    senders = sorted({name for name, body in function_bodies(root) if "device_not_active" in body})
    return {
        MEASURED_KEYS[0]: ext,
        MEASURED_KEYS[1]: aad,
        MEASURED_KEYS[2]: policy_cols,
        MEASURED_KEYS[3]: roster_cols,
        MEASURED_KEYS[4]: int(caps[0]) if caps else 0,
        MEASURED_KEYS[5]: int(ceiling[0]) if ceiling else 0,
        MEASURED_KEYS[6]: len(senders),
    }


def sender_functions(root: Path) -> list[str]:
    return sorted({name for name, body in function_bodies(root) if "device_not_active" in body})


def aad_release_path(root: Path) -> tuple[int, int]:
    """(times native production code calls the authenticated release entry point, times the release entry point
    itself calls the equality check). Today that is `(0, 1)`: the check is wired inside the function, and nothing in
    production calls the function — which is exactly what the owner's build warnings said."""
    release = requires = 0
    for path in sorted((root / SRC).glob("*.rs")):
        if path.name.startswith("uniffi-bindgen"):
            continue
        text = production(strip_rs(read(path)))
        release += len(AAD_RELEASE_CALL.findall(text))
        requires += len(AAD_REQUIRE_CALL.findall(text))
    return release, requires


KOTLIN_ENVELOPE = "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/MlsTransportEnvelope.kt"


def kotlin_route_guards(root: Path) -> int | None:
    """The two arms that refuse a route change today, or `None` when the tree under inspection has no Kotlin side
    (a mutation case copies `native/mls-core` alone, and must not be scored on a file it never carried)."""
    text = read(root / KOTLIN_ENVELOPE)
    return len(KOTLIN_ROUTE_GUARD.findall(text)) if text else None


def parse_measured(raw: str) -> dict[str, int] | None:
    m = re.search(r"MEASURED:(.*?)(?:\n[ \t]*\n)", raw + "\n\n", re.S)
    if not m:
        return None
    flat = " ".join(m.group(1).split()).replace("`", "")
    out: dict[str, int] = {}
    for chunk in flat.split(";"):
        if "=" not in chunk:
            continue
        key, _, value = chunk.rpartition("=")
        key = " ".join(key.split())
        value = value.strip()
        if not re.fullmatch(r"-?\d+", value):
            return {f"!bad {key}": -1}
        out[key] = int(value)
    return out


def prose_only(raw: str) -> str:
    text = re.sub(r"```[\s\S]*?```", " ", raw)
    text = re.sub(r"MEASURED:.*?(?:\n[ \t]*\n)", "\n", text, flags=re.S)
    text = re.sub(r"`[^`\n]*`", " ", text)
    text = re.sub(r"^\s*(?:<!--.*?-->\s*)+$", "", text, flags=re.M)
    return text


def overreach(sentence: str) -> str | None:
    for pattern, label in OVERREACH:
        m = pattern.search(sentence)
        if not m:
            continue
        if NEGATOR.search(sentence[: m.end()]) or HEDGE.search(sentence):
            continue
        return label
    return None


def status_findings(flat: str) -> list[str]:
    if STATUS_MARKER not in flat:
        return [f"{DOC}: no `{STATUS_MARKER}` block; the page must say per layer ({', '.join(LAYERS)}) whether a "
                f"result underlies it"]
    tail = flat.split(STATUS_MARKER, 1)[1]
    found = sorted((tail.find(f"`{lay}`:"), lay) for lay in LAYERS if f"`{lay}`:" in tail)
    out: list[str] = []
    for n, (pos, lay) in enumerate(found):
        stop = found[n + 1][0] if n + 1 < len(found) else min(len(tail), pos + 340)
        text = tail[pos + len(f"`{lay}`:"):stop].strip(" -,.;")
        ran_at, unrun_at = _RAN.search(text), _UNRUN.search(text)
        if unrun_at and (not ran_at or unrun_at.start() <= ran_at.start()):
            continue
        if ran_at:
            if not (_DATED.search(text) and _COUNT.search(text)):
                out.append(f"{DOC}: the `{lay}` verdict reads as a run but cites no date and no reported count "
                           f"(text: \"{text[:80]}\")")
            continue
        out.append(f"{DOC}: the `{lay}` verdict (\"{text[:80]}\") is neither an admission of no result nor a dated run")
    for lay in LAYERS:
        if not any(lay == l for _, l in found):
            out.append(f"{DOC}: `{STATUS_MARKER}` carries no verdict for `{lay}`")
    return out


def check(root: Path) -> tuple[list[str], list[str]]:
    findings: list[str] = []
    notes: list[str] = []
    raw = read(root / DOC)
    if not raw:
        return [f"{DOC} is missing; P04-004 has no measured record of where its three payloads live"], notes
    flat = " ".join(raw.split())

    # E1 — clauses and borrowed authority.
    for heading in CLAUSES:
        if heading not in raw:
            findings.append(f"E1: {DOC} lost the clause \"{heading}\"")
    for cited in CITED_AUTHORITIES:
        if cited not in flat:
            findings.append(f"E1: the page no longer cites {cited}, which owns a fact this page borrows rather than "
                            f"proves")
    box_line = next((line for line in raw.split("\n") if line.startswith("**Box:**")), "")
    if not box_line:
        findings.append("E1: the page has no `**Box:**` line; a reader who arrives here from the roadmap needs to "
                        "learn from the page itself which box it answers and what state that box is in")
    elif "closed" in box_line.lower() or "open" not in box_line.lower():
        findings.append("E1: the `**Box:**` line no longer says the box is open; this page is a measured *absence* "
                        "record, and calling it closed is the false green the roadmap most often produces")

    # E2 — the data line.
    want = measured(root)
    got = parse_measured(raw)
    if got is None:
        findings.append("E2: no parseable `MEASURED:` line; every figure is a key = integer pair because a number "
                        "in prose cannot be re-derived")
    else:
        soft = [k for k in got if k.startswith("!bad")]
        if soft:
            findings.append(f"E2: the `MEASURED:` line has a value that is not an integer after "
                            f"`{soft[0][5:].strip()}`")
        else:
            for key in MEASURED_KEYS:
                if key not in got:
                    findings.append(f"E2: the `MEASURED:` line dropped `{key}`")
                elif got[key] != want[key]:
                    findings.append(f"E2: `{key}` reads {got[key]} but the tree gives {want[key]} — the page has "
                                    f"expired, or the tree moved and the page was not re-read")
            for key in got:
                if key not in MEASURED_KEYS:
                    findings.append(f"E2: `{key}` is not a figure this gate can re-derive; extend the gate first")

    # E3 — the checkbox, in both directions.
    roadmap = read(root / ROADMAP)
    ticked = re.search(r"^- \[x\] \*\*" + BOX, roadmap, re.M)
    ready = want[MEASURED_KEYS[0]] >= 1 and want[MEASURED_KEYS[3]] >= 2
    if ticked and not ready:
        findings.append(f"E3: {ROADMAP} has {BOX} checked while the tree carries {want[MEASURED_KEYS[0]]} group "
                        f"context extension(s) and {want[MEASURED_KEYS[3]]} roster column(s) on the lifecycle tables; "
                        f"§6 lists what has to change first, and none of it changed")
    if not ticked and ready:
        findings.append(f"E3: the acceptance precondition in §6 now reads satisfied ({want[MEASURED_KEYS[0]]} "
                        f"extension-bearing call site(s), {want[MEASURED_KEYS[3]]} roster columns) while {BOX} is "
                        f"still open and this page still describes an absence; re-read and either close the box or "
                        f"rewrite §1's table")

    # E4 — the structural facts under the prose.
    if not re.search(r"group\.set_aad\s*\(", read(root / SRC / "send.rs")):
        findings.append("E4: `send.rs` no longer calls `group.set_aad`, so the AAD sentence in §2 describes a binding "
                        "that the send path does not make")
    if "extensions-draft" not in read(root / VALIDATE):
        findings.append("E4: `validate.sh` no longer names `extensions-draft`, so §5's \"the mechanism is excluded, "
                        "not merely undone\" is no longer true — the feature guard moved")
    if not re.search(r"const MAX_LEAVES: usize = (?:\d+|crate::operational_policy::MlsOperationalConfig::max_group_leaves\(\));",
                     read(root / SRC / "lifecycle.rs")):
        findings.append("E4: `encode_committed_leaf_set`'s leaf cap is gone from lifecycle.rs; §4's cap/ceiling "
                        "mismatch has to be re-read")
    if not re.search(r"it\.epoch == nativeLifecycle\.epoch", read(root / COORDINATOR)):
        findings.append("E4: the Kotlin no longer epoch-checks the parsed committed leaf set, which is the only "
                        "thing tying §4's digest to the commit it claims to describe")
    guard_calls = aad_release_path(root)
    if guard_calls[0] == 0 and not AAD_GUARD_DEAD_ADMISSION.search(raw):
        findings.append("E4: the page no longer records that native's AAD equality guard has no production caller. "
                        "The owner's 2026-11-17 build said so in four warnings (`require_expected_aad`, "
                        "`release_application_plaintext`, `ContextMismatch` never used); if the guard is ever wired "
                        "in, §2 has to say which arm refuses the mismatch instead")
    if guard_calls[0] and AAD_GUARD_DEAD_ADMISSION.search(raw):
        findings.append(f"E4: native now calls the authenticated release path ({guard_calls[0]} production call "
                        f"site(s)) while §2 still says it has none — the tree moved and the page did not")
    if (arms := kotlin_route_guards(root)) is not None and arms < 2:
        findings.append(f"E4: the Kotlin envelope throws {kotlin_route_guards(root)} route-refusal arm(s) "
                        f"(`WrongConversation`/`WrongEpoch`); §2 points at those as the production refusal, so a "
                        f"drop here removes the only comparison the claim has")

    # E5 — overreach.
    for para in prose_only(raw).split("\n\n"):
        for sentence in re.split(r"(?<=[.!?])\s+", re.sub(r"\s+", " ", para)):
            label = overreach(sentence)
            if label:
                findings.append(f"E5: this sentence claims {label}, which the tree does not do: "
                                f"\"{sentence.strip()[:150]}\"")
                break

    # E6 — the projection's field count, on the Rust side.
    if want[MEASURED_KEYS[1]] != 6:
        findings.append(f"E6: `transport_aad.rs` serializes {want[MEASURED_KEYS[1]]} field(s) into the projection "
                        f"this page counts as 6; the box's \"conversation ID\" payload rides in that list, so a "
                        f"change here is a change to §1's first row (P04-002's gate owns the Kotlin side of the same "
                        f"projection)")

    # E7 — the live read-back shape, then the layer verdicts.
    if LIVE_MARKER in raw:
        seg = " ".join(raw.split(LIVE_MARKER, 1)[1].split("\n\n", 1)[0].split())
        if not _DATED.search(seg):
            findings.append("E7: the live read-back carries no date")
        if not LIVE_ROUTE.search(seg):
            findings.append("E7: the live read-back does not name its route as `select`-only")
        if not LIVE_REF.search(seg):
            findings.append("E7: the live read-back does not name the project it was run against")
        if len(re.findall(r"\*\*\d+\*\*", seg)) < 2:
            findings.append("E7: the live read-back quotes no numbers, so it reads as 'we also checked'")
        if NO_LIVE_ADMISSION.search(raw):
            findings.append("E7: the page carries a live read-back and also admits there was none — one of the two "
                            "is stale")
    elif not NO_LIVE_ADMISSION.search(raw):
        findings.append("E7: the page neither reports a live catalog read nor admits that there was none")
    findings.extend(status_findings(flat))

    notes.append("MEASURED (re-derived): " + "; ".join(f"{k}={v}" for k, v in want.items()))
    notes.append(f"lifecycle-table columns: " + "; ".join(
        f"{t}=[{', '.join(table_columns(root, t))}]" for t in LIFECYCLE_TABLES))
    notes.append(f"device_not_active raised by: {', '.join(sender_functions(root)) or '(none)'}")
    rel, req = aad_release_path(root)
    notes.append(f"AAD authenticated-release entry points in production native: {rel} (the release fn calls the "
                 f"equality check {req}×); Kotlin route-refusal arms: {kotlin_route_guards(root)}")
    notes.append(f"checkbox: {'ticked' if ticked else 'open'}; §6 precondition satisfied: {ready}")
    return findings, notes


def findings(root: Path) -> list[str]:
    return check(root)[0]


def main(argv: list[str]) -> int:
    found, notes = check(ROOT)
    if "--report" in argv:
        for note in notes:
            print("  " + note)
        return 0 if not found else 1
    if found:
        for f in found:
            print(f"FINDING: {f}")
        print(f"FAIL: MLS membership-policy carriers — {len(found)} finding(s)")
        return 1
    print(f"PASS: MLS membership-policy carriers — {DOC} keeps P04-004 open on measured grounds: no group context "
          f"extension carries policy, the conversation id rides in a per-message AAD, the roster digest is client-side "
          f"and capped at 150 against a 150-leaf ceiling, and no policy version column exists in either layer")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
