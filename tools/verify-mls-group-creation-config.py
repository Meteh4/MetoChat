#!/usr/bin/env python3
"""Gate for the group-creation config / identity-binding page (roadmap P04-003).

The box's acceptance is two clauses — *group state is protected* and *the creator's leaf/credential matches the
registered device identity* — and both are properties of source, so both are re-derived here instead of quoted from
the page:

  C1  the page exists, carries its six clauses, and cites the gates that already own the borrowed numbers
      (P04-032's ceiling equality, P04-030's leaf ceiling, P04-012's authority chain, the KeyPackage mailbox gate,
      ADR 0068). A page that re-decides a neighbour's invariant becomes a second authority on it.
  C2  the seven `MEASURED:` clauses are re-derived from `native/mls-core/src/*.rs` (test modules excluded, since a
      test's config tells you nothing about what production builds) and from the *winning* definition of
      `accept_mls_group_commit`. Unknown keys and non-integers are refused, so a number cannot appear without a
      measurement behind it and a measurement cannot disappear without the page being re-read.
  C3  the single door: the one production group-creation call site must still take its config from
      `MlsOperationalConfig::approved()`, and no MLS group config may be built outside `operational_policy.rs`. The
      whole point of the private fields is that a call site cannot fall back to OpenMLS defaults; a second builder
      outside the policy file is that fallback arriving.
  C4  the four sentences the claims live in are checked against the *source*, not the page: the policy file's
      warning about OpenMLS defaults, the staging comment's "never flush a group that contains an unaccepted Add
      commit", `PendingGroupCommit`'s "Dropping this value discards the mutation", and storage.rs's "owns no
      database, file, memory, or plaintext fallback". A deleted code comment is a changed contract.
  C5  the identity-binding shape: the creator credential must still be built from the stored identity record
      (`BasicCredential::new(identity.binding` + `SigningKeyMissing` + the `accepted_epoch`/`accepted_commit_hash`
      receipt guard), and `EE025`'s predicate must still be the device-membership one.
  C6  overreach lint. The DS compares a *device*, not a credential; the sentence that says otherwise is the failure
      this box is most likely to produce, and it is negation-aware so §5's honest "the two stored key columns are
      never mentioned inside that body" stays legal. Capability *negotiation* is likewise not implemented — an edit
      that adds `LeafNodeCapabilities` must arrive with a rewrite of §3, not beside it.
  C7  the box may not be ticked off without naming this gate, and the `**Layer status.**` verdicts must read as
      either an admission or a dated, counted run — same shape as ADR 0068's A8 and P04-002's B7, including the
      live read-back's date, route, project ref and numbers.

Read-only: nothing here queries a database, builds, or runs `cargo`. `--report` prints what was measured.

Usage:
    python3 tools/verify-mls-group-creation-config.py [--report]
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOC = "docs/security/mls-group-creation-config-and-binding.md"
SRC = "native/mls-core/src"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BOX = "P04-003"
ACCEPT_FN = "accept_mls_group_commit"

CITED_AUTHORITIES = (
    "ADR 0068",
    "tools/verify-catchup-epoch-ceiling.py",
    "tools/verify-leaf-ceiling-and-size-bounds.py",
    "tools/verify-admin-sql-authority.py",
    "tools/verify-key-package-claim-semantics.py",
)

CLAUSES = (
    "## 1. One call site, one config, and why both are the point",
    "## 2. Extensions: exactly one, and it is the ratchet tree",
    "## 3. Capabilities: what this tree actually declares",
    "## 4. \"Group state is protected\": four separate things",
    "## 5. The creator's leaf and the registered device identity",
    "## 6. What would make this page wrong",
)

# Sentences quoted *from the source*. Each is (file, pattern); the page quotes them, and a source edit that drops or
# rewords one must be met by a rewrite of the page, not by a silent staleness.
SOURCE_QUOTES = (
    ("operational_policy.rs", re.compile(r"those defaults are\s+not the product policy", re.I)),
    ("lifecycle.rs", re.compile(r"never\s+flush a group that contains an unaccepted Add commit", re.I)),
    ("lifecycle.rs", re.compile(r"Dropping this value discards the mutation without\s+flushing provider state", re.I)),
    ("storage.rs", re.compile(r"owns no\s+database, file, memory, or plaintext fallback", re.I)),
    ("storage.rs", re.compile(r"must not write `?value`? directly to Room, a file, or an unprotected cache", re.I)),
)

MEASURED_KEYS = (
    "production MLS group-creation call sites in native",
    "MLS group configs built outside the policy file",
    "ratchet-tree extension flags in the policy",
    "explicit leaf capability declarations in native",
    "bound-device equality checks in production native",
    "staged flushes in prepare_group outside the no-add branch",
    "DS predicates binding a commit sender to an active registered device",
)

LIVE_MARKER = "**Live read-back"
NO_LIVE_ADMISSION = re.compile(r"no live (?:catalog|database) read|no live read was made|none was run for this box",
                               re.I)
LIVE_ROUTE = re.compile(r"`select`-only", re.I)
LIVE_REF = re.compile(r"\b[a-z0-9]{20}\b")

STATUS_MARKER = "**Layer status.**"
LAYERS = ("gradle", "cargo", "unit-test", "device", "probe")
_UNRUN = re.compile(r"\bno\b|\bnot\b|\bnone\b|\bnever\b|unobserved|unrun|\bnot run\b", re.I)
_RAN = re.compile(r"\b(?:run|ran|executed|passed|verified)\b", re.I)
_DATED = re.compile(r"\d{4}-\d{2}-\d{2}")
_COUNT = re.compile(r"\d+ (?:passed|tests|tasks|failed)")

# Identifier-shaped needles must allow digits: `mls_devices_device_id_is_v4` and `set_group_e2ee_enabled` both end a
# segment with one, and a `[a-z_]+` class truncates them. Seen three times now; keep the class wide.
GROUP_NEW = re.compile(r"MlsGroup::new(?:_with_group_id)?\s*\(")
CONFIG_BUILDER = re.compile(r"MlsGroup(?:Create|Join)Config::builder\s*\(")
APPROVED = re.compile(r"MlsOperationalConfig::approved\s*\(\s*\)")
RATCHET = re.compile(r"use_ratchet_tree_extension\s*\(\s*true\s*\)")
CAPABILITIES = re.compile(r"LeafNodeCapabilities|\.capabilities\s*\(")
DEVICE_EQ = re.compile(r"bound_device_id\s*!=\s*[A-Za-z_.]+")
FLUSH_CALL = re.compile(r"\.flush\s*\(\s*\)")
TEST_MODULE = re.compile(r"#\[cfg\(test\)\]")


def read(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8", errors="ignore")
    except OSError:
        return ""


def strip_rs(text: str) -> str:
    text = re.sub(r"/\*[\s\S]*?\*/", " ", text)
    return re.sub(r"//[^\n]*", "", text)


def comment_prose(text: str) -> str:
    """Comment lines merged into prose, so a sentence that wraps across two source lines stays *one* sentence.

    Stripping comments outright would delete the quoted sentences entirely — every contract sentence in this crate
    lives in a `//!` or `///` comment — and matching them line by line would split each wrapped sentence in half.
    A run of comment lines is therefore joined with a single space, non-comment lines pass through untouched, and
    the patterns match against that. The joining is what makes `never\s+flush a group` work when the source breaks
    the line between the two words.
    """
    text = re.sub(r"/\*[\s\S]*?\*/", " ", text)
    out: list[str] = []
    buf = ""
    for line in text.split("\n"):
        m = re.match(r"^[ \t]*(//[/!]?)[!]?[ \t]?(.*)$", line)
        if m:
            body = m.group(2).rstrip()
            buf = (buf + " " + body).strip() if buf else body
            continue
        if buf:
            out.append(buf)
            buf = ""
        out.append(line)
    if buf:
        out.append(buf)
    return "\n".join(out)


def production(text: str) -> str:
    """Source before the first `#[cfg(test)]`, which is where every test module in this crate starts."""
    m = TEST_MODULE.search(text)
    return text[: m.start()] if m else text


def native_files(root: Path) -> list[Path]:
    d = root / SRC
    return sorted(p for p in d.glob("*.rs") if not p.name.startswith("uniffi-bindgen"))


def count_in(root: Path, pattern: re.Pattern, *, prod: bool = True, skip: str = "") -> int:
    total = 0
    for path in native_files(root):
        if skip and path.name == skip:
            continue
        text = strip_rs(read(path))
        if prod:
            text = production(text)
        total += len(pattern.findall(text))
    return total


def strip_sql_comments(text: str) -> str:
    return re.sub(r"--[^\n]*", "", text)


def winning_body(root: Path, name: str) -> str:
    """The body of the *last* definition of `name` in filename order — the one the deployed schema runs."""
    text_all = ""
    for path in sorted((root / "supabase/migrations").glob("*.sql")):
        text = strip_sql_comments(read(path))
        if re.search(r"create(?:\s+or\s+replace)?\s+function\s+public\." + re.escape(name) + r"\s*\(", text, re.I):
            text_all = text
    hits = list(re.finditer(r"create(?:\s+or\s+replace)?\s+function\s+public\." + re.escape(name) + r"\s*\(",
                            text_all, re.I))
    if not hits:
        return ""
    start = text_all.find("$$", hits[-1].end())
    if start < 0:
        return ""
    stop = text_all.find("$$;", start + 2)
    return text_all[start + 2: stop if stop > 0 else len(text_all)]


def function_body(text: str, name: str) -> str:
    """A `fn name(` body, brace-matched — approximate but enough to localise a flush to its branch."""
    m = re.search(r"\bfn " + re.escape(name) + r"\s*\(", text)
    if not m:
        return ""
    open_brace = text.find("{", m.end())
    if open_brace < 0:
        return ""
    depth = 0
    for i in range(open_brace, len(text)):
        if text[i] == "{":
            depth += 1
        elif text[i] == "}":
            depth -= 1
            if depth == 0:
                return text[open_brace:i + 1]
    return text[open_brace:]


def no_add_branch(body: str) -> str:
    """The `if new_packages.is_empty() { ... }` block inside `prepare_group`, brace-matched."""
    m = re.search(r"if\s+new_packages\.is_empty\s*\(\s*\)\s*\{", body)
    if not m:
        return ""
    depth = 0
    for i in range(m.end() - 1, len(body)):
        if body[i] == "{":
            depth += 1
        elif body[i] == "}":
            depth -= 1
            if depth == 0:
                return body[m.end(): i]
    return ""


def measured(root: Path) -> dict[str, int]:
    lifecycle = production(strip_rs(read(root / SRC / "lifecycle.rs")))
    body = function_body(lifecycle, "prepare_group")
    inside = no_add_branch(body)
    flushes = len(FLUSH_CALL.findall(body))
    inside_flushes = len(FLUSH_CALL.findall(inside))
    accept = winning_body(root, ACCEPT_FN)
    return {
        MEASURED_KEYS[0]: count_in(root, GROUP_NEW),
        MEASURED_KEYS[1]: count_in(root, CONFIG_BUILDER, skip="operational_policy.rs"),
        MEASURED_KEYS[2]: len(RATCHET.findall(strip_rs(read(root / SRC / "operational_policy.rs")))),
        MEASURED_KEYS[3]: count_in(root, CAPABILITIES, prod=False),
        MEASURED_KEYS[4]: count_in(root, DEVICE_EQ),
        MEASURED_KEYS[5]: max(flushes - inside_flushes, 0),
        MEASURED_KEYS[6]: len(re.findall(r"raise\s+exception\s+'device_not_active'", accept, re.I)),
    }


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


def status_findings(flat: str) -> list[str]:
    if STATUS_MARKER not in flat:
        return [f"{DOC}: no `{STATUS_MARKER}` block; the page must say per layer ({', '.join(LAYERS)}) whether a "
                f"result underlies it, in a shape a stale admission cannot also satisfy"]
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


# A sentence that hands the *server* the credential check. `subject` and `object` are what the box does not have.
OVERREACH = [
    (re.compile(r"\b(?:the\s+ds|the\s+delivery\s+service|the\s+server)\b[^.]{0,140}?"
                r"\b(?:verif\w+|check\w*|validat\w+|compare\w*|attest\w+)\b[^.]{0,140}?"
                r"\b(?:credential|leaf\s+credential|signing\s+key|fingerprint|leaf\s+key)\b", re.I),
     "the Delivery Service verifies the creator's credential"),
    (re.compile(r"\b(?:native|the\s+adapter|openmls)\b[^.]{0,140}?\b(?:negotiat\w+|advertis\w+|agrees?\s+on)\b"
                r"[^.]{0,140}?\bcapabilit\w+", re.I),
     "capabilities are negotiated or advertised"),
    (re.compile(r"\b(?:the\s+ds|the\s+server|the\s+delivery\s+service)\b[^.]{0,140}?\bbinds?\b[^.]{0,140}?"
                r"\b(?:every\s+leaf|each\s+leaf|the\s+added\s+leaves?)\b[^.]{0,100}?\b(?:to|against)\b[^.]{0,100}?"
                r"\bkey\s+package\b", re.I),
     "the DS binds each added leaf to its KeyPackage — the claim P04-012's gate owns for the six accept checks"),
]
CAPABILITY_ADMISSION = re.compile(r"not\s+implemented\s+as\s+a\s+capability\s+list", re.I)

NEGATOR = re.compile(r"\b(?:not|never|no\b|nothing|cannot|can't|won't|without|only|refus\w+|forbid\w+|"
                     r"measured|zero|\b0\b)", re.I)


HEDGE = re.compile(r"overclaim|would be wrong|is false|not true|no claim|deliberately not claimed|"
                  r"the failure this box|admission", re.I)


def overreach(sentence: str) -> str | None:
    for pattern, label in OVERREACH:
        m = pattern.search(sentence)
        if not m:
            continue
        # The negator may sit before the subject ("No claim that the DS verifies…") or the hedge after the object
        # ("…would be overclaiming by exactly that margin"), so scan subject..object *and* the whole sentence, in
        # that order. A regex that only looks inside the match bans the honest sentence and admits the lie.
        if NEGATOR.search(sentence[: m.end()]):
            return None
        if HEDGE.search(sentence):
            return None
        return label
    return None


def check(root: Path) -> tuple[list[str], list[str]]:
    findings: list[str] = []
    notes: list[str] = []
    raw = read(root / DOC)
    if not raw:
        return [f"{DOC} is missing; the box has no page to check"], notes
    flat = " ".join(raw.split())

    # C1 — clauses and borrowed authority.
    for heading in CLAUSES:
        if heading not in raw:
            findings.append(f"C1: {DOC} lost the clause \"{heading}\"; the acceptance has two clauses and the box "
                            f"title names three inputs, which is what these sections are for")
    for cited in CITED_AUTHORITIES:
        if cited not in flat:
            findings.append(f"C1: the page no longer cites {cited}, which owns a number this page borrows rather "
                            f"than proves")

    # C2 — the data line.
    want = measured(root)
    got = parse_measured(raw)
    if got is None:
        findings.append("C2: no parseable `MEASURED:` line; every figure on it is a key = integer pair because a "
                        "number in prose cannot be re-derived")
    else:
        soft = [k for k in got if k.startswith("!bad")]
        if soft:
            findings.append(f"C2: the `MEASURED:` line has a value that is not an integer after "
                            f"`{soft[0][5:].strip()}` — a line of counts with prose in it is not a line of counts")
        else:
            for key in MEASURED_KEYS:
                if key not in got:
                    findings.append(f"C2: the `MEASURED:` line dropped `{key}`")
                elif got[key] != want[key]:
                    findings.append(f"C2: `{key}` reads {got[key]} but the tree gives {want[key]} — the page has "
                                    f"expired, or the tree moved and the page was not re-read")
            for key in got:
                if key not in MEASURED_KEYS:
                    findings.append(f"C2: `{key}` is not a figure this gate can re-derive; extend the gate first, so "
                                    f"a number cannot appear on the data line without a measurement behind it")

    # C3 — the single door.
    lifecycle = production(strip_rs(read(root / SRC / "lifecycle.rs")))
    if want[MEASURED_KEYS[0]] != 1:
        findings.append(f"C3: {want[MEASURED_KEYS[0]]} production group-creation call sites; §1's argument is that "
                        f"there is exactly one, and each additional site is a place a config can disagree with the "
                        f"policy")
    creation_site = re.search(r"MlsGroup::new_with_group_id\s*\(([\s\S]{0,500}?)\)\s*\.map_err", lifecycle)
    if not creation_site:
        findings.append("C3: `prepare_group` no longer creates the group with `MlsGroup::new_with_group_id`; if the "
                        "creation moved, the `GroupId` the conversation binds is no longer the one this page describes")
    elif not re.search(r"approved\s*\(\s*\)\s*\.?\s*create_group_config", creation_site.group(1)):
        findings.append("C3: the production group-creation call no longer takes its config from "
                        "`MlsOperationalConfig::approved().create_group_config()`, which is the one thing that makes "
                        "the policy binding rather than advisory")
    if want[MEASURED_KEYS[1]]:
        findings.append(f"C3: {want[MEASURED_KEYS[1]]} MLS group config(s) are built outside `operational_policy.rs`; "
                        f"the private fields exist so that no call site can pick an OpenMLS default")

    # C4 — the source's own sentences.
    for fname, pattern in SOURCE_QUOTES:
        text = comment_prose(read(root / SRC / fname))
        if not pattern.search(text):
            findings.append(f"C4: `{fname}` no longer contains the sentence this page quotes from it — the comment "
                            f"is part of the contract, and its removal means the contract changed")
    if not re.search(r"fields are private on\s+purpose", comment_prose(read(root / SRC / "operational_policy.rs"))):
        findings.append("C4: the policy struct's fields are no longer documented as private on purpose; §1's \"one "
                        "door\" argument rests on that sentence")

    # C5 — the identity binding shape.
    if not re.search(r"BasicCredential::new\s*\(\s*identity\.binding", lifecycle):
        findings.append("C5: the creator credential is no longer built from `identity.binding` — the leaf would then "
                        "carry something other than the registered device's binding, which is the acceptance's "
                        "second clause")
    if "SigningKeyMissing" not in lifecycle:
        findings.append("C5: `SigningKeyMissing` is gone from lifecycle.rs; the private key is no longer read by the "
                        "reference the identity record names, so a foreign key could be used without a refusal")
    if not re.search(r"accepted_epoch\s*!=\s*pending\.epoch\s*\|\|\s*accepted_commit_hash\s*!=\s*pending\.commit_hash",
                     lifecycle):
        findings.append("C5: `commit_group_pending` no longer requires the exact epoch *and* commit hash before "
                        "merging — §4's staging claim depends on that receipt check")
    accept = winning_body(root, ACCEPT_FN)
    if not re.search(r"d\.user_id\s*=\s*me\s+and\s+d\.device_id\s*=\s*p_sender_device_id\s+and\s+d\.lifecycle\s*=\s*"
                     r"'active'", accept, re.I):
        findings.append("C5: the accept path no longer binds the sender to an `active` registered device of the "
                        "caller, so the DS half of §5 has nothing under it")

    # C6 — overreach, in both directions.
    for para in prose_only(raw).split("\n\n"):
        for sentence in re.split(r"(?<=[.!?])\s+", re.sub(r"\s+", " ", para)):
            label = overreach(sentence)
            if label:
                findings.append(f"C6: this sentence claims {label}, which the tree does not do: "
                                f"\"{sentence.strip()[:150]}\"")
                break
    section3 = ""
    if "## 3." in raw:
        section3 = raw.split("## 3.", 1)[1].split("\n## ", 1)[0]
    if want[MEASURED_KEYS[3]]:
        if CAPABILITY_ADMISSION.search(section3):
            findings.append("C6: native now declares leaf capabilities and §3 still says the word is 'not "
                            "implemented as a capability list' — the tree moved and the page did not")
    elif not CAPABILITY_ADMISSION.search(section3):
        findings.append("C6: §3 no longer records that native declares no capability list. While the count is 0 that "
                        "admission is the honest answer, and a page that drops it reads as if capabilities existed")

    # C7 — the roadmap, and the live read-back shape.
    roadmap = read(root / ROADMAP)
    if re.search(r"^- \[ \] \*\*" + BOX, roadmap, re.M):
        findings.append(f"C7: {ROADMAP} still has {BOX} unchecked while the page exists; check it or delete the page")
    closed = re.search(r"^- \[x\] \*\*" + BOX + r"[^\n]*", roadmap, re.M)
    if closed and (DOC not in closed.group(0) or Path(__file__).name not in closed.group(0)):
        findings.append(f"C7: the {BOX} closing note must name both {DOC} and {Path(__file__).name}")
    if LIVE_MARKER in raw:
        seg = " ".join(raw.split(LIVE_MARKER, 1)[1].split("\n\n", 1)[0].split())
        if not _DATED.search(seg):
            findings.append("C7: the live read-back carries no date; a schema read is only as current as the day it "
                            "ran")
        if not LIVE_ROUTE.search(seg):
            findings.append("C7: the live read-back does not name its route as `select`-only, which is the reason a "
                            "catalog read is admissible here at all")
        if not LIVE_REF.search(seg):
            findings.append("C7: the live read-back does not name the project it was run against")
        if len(re.findall(r"\*\*\d+\*\*", seg)) < 2:
            findings.append("C7: the live read-back quotes no numbers, so it reads as 'we also checked' rather than "
                            "as a measurement")
        if NO_LIVE_ADMISSION.search(raw):
            findings.append("C7: the page carries a live read-back and also admits there was none — one of the two "
                            "is stale, and the reader cannot tell which")
    elif not NO_LIVE_ADMISSION.search(raw):
        findings.append("C7: the page neither reports a live catalog read nor admits that there was none; "
                        "'read from the files' and 'read from the deployed schema' are different claims")

    # C7 (cont.) — scope admission.
    findings.extend(status_findings(flat))

    notes.append("MEASURED (re-derived): " + "; ".join(f"{k}={v}" for k, v in want.items()))
    notes.append(f"native files scanned: {', '.join(p.name for p in native_files(root))}")
    notes.append(f"accept body: {len(accept)} chars from the winning `202*/` definition of {ACCEPT_FN}")
    lifecycle_src = production(strip_rs(read(root / SRC / "lifecycle.rs")))
    pg_body = function_body(lifecycle_src, "prepare_group")
    pg_no_add = no_add_branch(pg_body)
    pg_flush, inside_flush = len(FLUSH_CALL.findall(pg_body)), len(FLUSH_CALL.findall(pg_no_add))
    notes.append(f"prepare_group: {pg_flush} flush site(s), {inside_flush} inside the no-add branch")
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
        print(f"FAIL: MLS group creation config/binding — {len(found)} finding(s)")
        return 1
    # The count is interpolated, not spelled out: the sentence said "five" while the tree said 6, which is the same
    # class of bug the gate exists to catch.
    bound = measured(ROOT)[MEASURED_KEYS[4]]
    print(f"PASS: MLS group creation config/binding — {DOC}: one production creation site taking its config from "
          f"approved(), configs unbuildable elsewhere, staging that flushes only the no-add branch, {bound} "
          f"bound-device equality checks, and a DS that binds the sender device and (correctly) nothing more")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
