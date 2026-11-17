#!/usr/bin/env python3
"""Keeps the P04-006 record honest: does an Add commit consume claimed KeyPackages, and is the leaf validated?

The box's acceptance is *"revoked/pending devices are never added and every added leaf's credential is validated"*,
and the tree meets both halves — so, like the P04-005 gate, this is not an admission of absence but a **coupling**:
the tick stands only while the guards that earned it stand, and every figure on the page is re-derived from the
files rather than quoted from them. Three of the eight figures count things that must *stay* absent (0 proposal
sites, 0 lifecycle check in the claim RPC, 0 conversation columns on the mailbox), which is the part a page about
an implemented box tends to lose.

  F1  the page carries its clauses and cites the sources this gate borrows authority from, in the closed form
  F2  every number on the MEASURED line is recomputed; a figure that no longer matches is a finding
  F3  the roadmap checkbox and the guard set must agree, in both directions
  F4  the structural facts the prose leans on, including the absences that must not quietly become presences
  F5  four negation-aware overreach patterns: the claim does not check lifecycle, the store does not verify a
      signature, nothing here promises a complete set, and "Add proposals" is not what this tree builds
  F6  the store's consumption predicates are counted as top-level WHERE conditions, not as `and` keywords
  F7  the layer verdicts, and the shape of a dated `select`-only live read-back

Run:  python3 tools/verify-mls-add-proposal-keypackage-consumption.py [--report]
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOC = "docs/security/mls-add-proposals-and-claimed-keypackages.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BOX = "P04-006"

NATIVE_DIR = "native/mls-core/src"
NATIVE_CRATE = ("lifecycle.rs", "send.rs", "receive.rs", "storage.rs", "operational_policy.rs")
LIFECYCLE = f"{NATIVE_DIR}/lifecycle.rs"
SEND = f"{NATIVE_DIR}/send.rs"
COORDINATOR = ("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/"
               "MlsDeviceLifecycleCoordinator.kt")
CODEC = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsNativeLifecycle.kt"
REJECTION = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsRemoteRejection.kt"
DIRSOURCE = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/MlsDeviceDirectorySource.kt"
MIG = "supabase/migrations"

ACCEPT_FN = "accept_mls_group_commit"
CLAIM_FN = "claim_mls_key_package"
LIST_FN = "get_mls_key_packages"
MAILBOX_TABLE = "mls_key_packages"
DECODE_FN = "decode_key_packages"

MEASURED_KEYS = (
    "native production sites that build an Add commit",
    "validation steps a claimed package must pass before it reaches the tree",
    "refusal branches inside that decode boundary",
    "predicates the store applies to each package at consumption",
    "SQL predicates that gate a KeyPackage on the device being `active`",
    "client rows that type the store's EE024 for the two RPCs",
    "conversation or group columns on the KeyPackage mailbox",
    "native production sites that build a standalone proposal or a commit from proposals",
)

# Each of these appears exactly once in `decode_key_packages`; the figure is how many of them the function holds.
VALIDATION_STEPS = (
    r"KeyPackageIn::tls_deserialize_exact",
    r"\.validate\(\s*&openmls_rust_crypto::RustCrypto::default\(\),\s*ProtocolVersion::Mls10",
    r"package\.ciphersuite\(\) != CIPHERSUITE",
    r"credential\.credential_type\(\) != CredentialType::Basic",
    r"parse_device_binding\(basic\.identity\(\)\)",
)

CONSUME_PREDICATES = (
    r"p\.device_id <> p_sender_device_id",
    r"p\.key_package = package",
    r"p\.claimed_at is null",
    r"exists \(\s*\n\s*select 1 from public\.conversation_participants cp",
    r"d\.lifecycle = 'active'",
)

LIFECYCLE_STATES = ("pending_approval", "active", "revoked", "replaced", "legacy_only")

CLAUSES = {
    "both acceptance halves are named as separate claims": ("every added leaf's credential is validated",
                                                            "revoked/pending devices are never added"),
    "the credential chain is enumerated, not summarised": ("tls_deserialize_exact", "ProtocolVersion::Mls10",
                                                            "CredentialType::Basic", "parse_device_binding"),
    "the lifecycle state space is quoted from the schema": LIFECYCLE_STATES,
    "the claim's missing lifecycle check is admitted, not glossed": ("does **not** check the device lifecycle",
                                                                     "cannot be *consumed*"),
    "no standalone Add proposals, stated as measured absence": ("**0** production sites",),
    "the closed tick is scoped to the acceptance text": ("closed by measurement", "acceptance text"),
}

BORROWED = (
    "tools/verify-key-package-claim-semantics.py",
    "tools/verify-mls-directory-completeness.py",
    "docs/qa/e2ee-owner-handoff.md",
    "20261114144144",
    "20270118130000",
    "20270118130500",
    "20261114143539",
    "20270118123800",
)

ADD_SITE = re.compile(r"\.add_members\(")
PROPOSAL_SITE = re.compile(r"create_add_proposals|create_commit_by_proposer|process_proposals|create_commit\(")
REFUSAL = re.compile(r"return Err|map_err")
LIFECYCLE_EQ = re.compile(r"lifecycle = 'active'")
EE024_ROW = re.compile(r"^\s+(?:Claim|Accept)PackageUnavailable\(\"(?:claim_mls_key_package|accept_mls_group_"
                        r"commit)\", \"EE024\"", re.M)
DECODE_BOUNDS = re.compile(r"MAX_MEMBER_PACKAGES")
CREATE_FN = {fn: re.compile(r"create\s+or\s+replace\s+function\s+public\." + fn + r"\b", re.I)
             for fn in (ACCEPT_FN, CLAIM_FN, LIST_FN)}
CREATE_TABLE = re.compile(r"create table if not exists public\." + MAILBOX_TABLE + r"\s*\(([\s\S]*?)\n\);", re.I)
ADD_COLUMN = re.compile(r"alter table\s+public\." + MAILBOX_TABLE + r"\s+add column(?: if not exists)?\s+"
                        r"([a-z_]+)", re.I)
COLUMN_DEF = re.compile(r"^\s*([a-z_]+)\s+(?:text|uuid|integer|bigint|timestamptz|boolean|jsonb|bytea)\b")
LIFECYCLE_CHECK = re.compile(r"constraint mls_devices_lifecycle_known check \(([\s\S]*?)\n\s*\),", re.I)

LIVE_MARKER = "**Live read-back**"
STATUS_MARKER = "**Layer status.**"
LAYERS = ("gradle", "cargo", "unit-test", "device", "probe")
_UNRUN = re.compile(r"\bno\b|\bnot\b|\bnone\b|\bnever\b|unobserved|unrun|\bnot run\b", re.I)
_RAN = re.compile(r"\b(?:run|ran|executed|passed|verified)\b", re.I)
_DATED = re.compile(r"\d{4}-\d{2}-\d{2}")
_COUNT = re.compile(r"\d+ (?:passed|tests|tasks|failed|classes)|TOTAL \d+ tests")
NEGATOR = re.compile(r"\b(?:not|never|no|none|cannot|does not|isn't|absent)\b", re.I)

OVERREACH = (
    (re.compile(r"(?:the )?claim(?:\s+RPC)?[^.]{0,50}?(?:checks|verifies|requires|guarantees)[^.]{0,40}"
                r"(?:device )?lifecycle", re.I),
     "hands the claim RPC a lifecycle check it does not have: the winning `claim_mls_key_package` body carries 0 "
     "`lifecycle` predicates, and §3 records that as measured absence"),
    (re.compile(r"(?:the )?(?:store|data plane|database)[^.]{0,50}(?:verif|validat|authenticat)\w{0,3}[^.]{0,40}"
                r"(?:signature|credential|key ?package)", re.I),
     "gives the store a crypto check it never runs: consumption compares exact package bytes, and the signature "
     "work is OpenMLS in the client (§2)"),
    (re.compile(r"(?:every|all) eligible devices? (?:are|is|gets|will be) added|the add set is complete", re.I),
     "promises completeness the tree does not implement: `get_mls_key_packages` is an inner join over the "
     "mailbox, so an active device with a drained stock is left out silently (§5)"),
    (re.compile(r"(?:this tree|the client|native) (?:implements|builds|creates|has)\b[^.]{0,40}add proposals",
                re.I),
     "claims the standalone-proposal form, which is measured absent (0 production proposal sites); what exists is "
     "an Add commit with a Welcome (§5)"),
)


def read(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError):
        return ""


def production(text: str) -> str:
    """Drop `#[cfg(test)] mod tests { … }` so a test-only call site cannot satisfy a count here."""
    out, i = [], 0
    for m in re.finditer(r"#\[cfg\(test\)\]\s*\n\s*(?:pub(?:\(crate\)?)?\s+)?mod tests\s*\{", text):
        depth, j = 1, m.end()
        while j < len(text) and depth:
            if text[j] == "{":
                depth += 1
            elif text[j] == "}":
                depth -= 1
            j += 1
        out.append(text[i:m.start()])
        i = j
    out.append(text[i:])
    return "".join(out)


def native_production(root: Path) -> str:
    return "\n".join(production(read(root / NATIVE_DIR / name)) for name in NATIVE_CRATE)


def fn_body(text: str, fn: str) -> str:
    m = re.search(r"(?:pub(?:\(crate\))?\s+)?fn " + re.escape(fn) + r"\s*[(<]", text)
    if not m:
        return ""
    i = text.index("{", m.end())
    depth = 0
    for j in range(i, len(text)):
        if text[j] == "{":
            depth += 1
        elif text[j] == "}":
            depth -= 1
            if depth == 0:
                return text[i:j + 1]
    return text[i:]


def winner_body(root: Path, fn: str) -> tuple[str, str]:
    """(file name, body) of the *last* migration that defines `fn`.

    A file that only GRANTs or COMMENTs on the function must not win: matching `function public.<name>` alone lands
    on the grant line, and the slice after it holds no guards — which reads as "the hardening disappeared".
    """
    for path in sorted((root / MIG).glob("*.sql"), reverse=True):
        text = read(path)
        hits = list(CREATE_FN[fn].finditer(text))
        if hits:
            start = hits[-1].start()
            end = text.find("$$;", start)
            return path.name, text[start:end if end > 0 else len(text)]
    return "", ""


def consume_block(body: str) -> str:
    """The per-package loop, so predicates are counted where a package is actually gated."""
    m = re.search(r"foreach package in array p_key_packages loop([\s\S]*?)end loop;", body)
    return m.group(1) if m else ""


def depth_predicates(block: str) -> int:
    """Top-level `where`/`and` conditions of the consumption UPDATE, ignoring anything inside parentheses."""
    m = re.search(r"\bwhere\b([\s\S]*?)\breturning\b", block, re.I)
    if not m:
        return 0
    text = m.group(1)
    depth, count, i = 0, 1, 0
    while i < len(text):
        ch = text[i]
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
        elif depth == 0 and text[i:i + 3].lower() == "and" and not (text[i - 1:i].isalnum() or text[i - 1:i] == "_")\
                and not text[i + 3:i + 4].isalnum():
            count += 1
            i += 3
            continue
        i += 1
    return count


def mailbox_columns(root: Path) -> list[str]:
    """The mailbox's columns as the migration tree defines them: the create-table block plus every later ALTER."""
    cols: list[str] = []
    for path in sorted((root / MIG).glob("*.sql")):
        text = read(path)
        m = CREATE_TABLE.search(text)
        if m:
            for line in m.group(1).split("\n"):
                c = COLUMN_DEF.match(line)
                if c and c.group(1) not in cols:
                    cols.append(c.group(1))
        for mm in ADD_COLUMN.finditer(text):
            if mm.group(1) not in cols:
                cols.append(mm.group(1))
    return cols


def lifecycle_states(root: Path) -> list[str]:
    """The states `mls_devices_lifecycle_known` admits, read from the migration that defines the check."""
    for path in sorted((root / MIG).glob("*.sql"), reverse=True):
        m = LIFECYCLE_CHECK.search(read(path))
        if m:
            return re.findall(r"'([a-z_]+)'", m.group(1))
    return []


def measured(root: Path) -> dict[str, int]:
    native = native_production(root)
    _, accept = winner_body(root, ACCEPT_FN)
    _, claim = winner_body(root, CLAIM_FN)
    _, listing = winner_body(root, LIST_FN)
    decode = fn_body(production(read(root / LIFECYCLE)), DECODE_FN)
    gates = (len(LIFECYCLE_EQ.findall(consume_block(accept))) + len(LIFECYCLE_EQ.findall(listing))
             + len(LIFECYCLE_EQ.findall(claim)))
    cols = mailbox_columns(root)
    return {
        MEASURED_KEYS[0]: len(ADD_SITE.findall(native)),
        MEASURED_KEYS[1]: sum(len(re.findall(p, decode)) for p in VALIDATION_STEPS),
        MEASURED_KEYS[2]: len(REFUSAL.findall(decode)),
        MEASURED_KEYS[3]: depth_predicates(consume_block(accept)),
        MEASURED_KEYS[4]: gates,
        MEASURED_KEYS[5]: len(EE024_ROW.findall(read(root / REJECTION))),
        MEASURED_KEYS[6]: len([c for c in cols if re.search(r"conversation|group", c)]),
        MEASURED_KEYS[7]: len(PROPOSAL_SITE.findall(native)),
    }


def parse_measured(raw: str) -> dict[str, int] | None:
    lines = raw.split("\n")
    start = next((n for n, l in enumerate(lines) if l.startswith("MEASURED:")), None)
    if start is None:
        return None
    stop = start + 1
    while stop < len(lines) and lines[stop].strip():
        stop += 1
    body = re.sub(r"\s+", " ", "\n".join(lines[start:stop])[len("MEASURED:"):])
    out: dict[str, int] = {}
    for chunk in body.split(";"):
        chunk = chunk.strip()
        if not chunk:
            continue
        m = re.match(r"(?P<k>.+?)\s*=\s*(?P<v>\d+)$", chunk, re.S)
        if not m:
            # Not `key=<int>` is a finding, never a skipped chunk: dropping the odd one out is how a gate ends up
            # agreeing with a page that says something else.
            return None
        out[" ".join(m.group("k").split())] = int(m.group("v"))
    return out if out else None


def tick_state(root: Path) -> bool | None:
    for line in read(root / ROADMAP).split("\n"):
        if BOX in line and re.match(r"\s*-\s*\[[ xX]\]", line):
            return line.lower().count("[x") > 0
    return None


def prose(text: str) -> str:
    """Page prose with code spans and the MEASURED line removed, so a quote of the tree is not linted as a claim."""
    text = re.sub(r"```[\s\S]*?```", " ", text)
    return re.sub(r"`[^`]*`", " ", "\n".join(l for l in text.split("\n") if not l.startswith("MEASURED:")))


def status_findings(flat: str) -> list[str]:
    if STATUS_MARKER not in flat:
        return [f"{DOC}: no `{STATUS_MARKER}` block; the page must say per layer ({', '.join(LAYERS)}) whether a "
                f"result underlies it"]
    tail = flat.split(STATUS_MARKER, 1)[1]
    found = sorted((tail.find(f"`{lay}`:"), lay) for lay in LAYERS if f"`{lay}`:" in tail)
    out: list[str] = []
    for n, (pos, lay) in enumerate(found):
        stop = found[n + 1][0] if n + 1 < len(found) else min(len(tail), pos + 460)
        text = tail[pos + len(f"`{lay}`:"):stop].strip(" -,.;")
        ran_at, unrun_at = _RAN.search(text), _UNRUN.search(text)
        if unrun_at and (not ran_at or unrun_at.start() <= ran_at.start()):
            continue
        if ran_at:
            if not (_DATED.search(text) and _COUNT.search(text)):
                out.append(f"{DOC}: the `{lay}` verdict reads as a run but cites no date and no reported count "
                           f"(text: \"{text[:80]}\")")
            continue
        out.append(f"{DOC}: the `{lay}` verdict (\"{text[:80]}\") is neither an admission of no result nor a dated "
                   f"run")
    for lay in LAYERS:
        if not any(lay == l for _, l in found):
            out.append(f"{DOC}: `{STATUS_MARKER}` carries no verdict for `{lay}`")
    return out


def check(root: Path) -> tuple[list[str], list[str]]:
    findings: list[str] = []
    notes: list[str] = []
    raw = read(root / DOC)
    if not raw:
        return [f"{DOC} is missing; {BOX} has no measured record of what consumes a claimed KeyPackage"], notes

    for label, needles in CLAUSES.items():
        missing = [n for n in needles if n not in raw]
        if missing:
            findings.append(f"F1: the page does not carry the clause \"{label}\" (missing: {', '.join(missing)})")
    for src in BORROWED:
        if src not in raw:
            findings.append(f"F1: the page never cites {src}, which is where this gate takes the fact from")
    box = next((l for l in raw.split("\n") if l.startswith("**Box:**")), "")
    if not box:
        findings.append("F1: the page has no `**Box:**` line naming what this measurement does and does not settle")
    elif BOX not in box or "closed by measurement" not in box:
        findings.append(f"F1: the Box line must read `**Box:** {BOX} — **closed by measurement on <date> …`; "
                        f"found: {box[:70]!r}")
    elif re.search(r"\bnot closed\b|\bstill open\b", box, re.I):
        findings.append(f"F1: the Box line says the box is both closed and open; pick one and let F3 hold you to it")

    # F2 — every figure is a claim about files, so re-derive it.
    got = measured(root)
    stated = parse_measured(raw)
    if stated is None:
        findings.append("F2: no parsable `MEASURED:` line; every figure on this page has to be re-derivable")
    else:
        if set(stated) != set(MEASURED_KEYS):
            findings.append("F2: the MEASURED keys do not match the gate's (missing "
                            f"{sorted(set(MEASURED_KEYS) - set(stated))}, unexpected "
                            f"{sorted(set(stated) - set(MEASURED_KEYS))}); a key this gate cannot recompute is a "
                            "figure it cannot catch going stale")
        for key, value in stated.items():
            if key in got and got[key] != value:
                findings.append(f"F2: `{key}` reads {value} on the page but the tree gives {got[key]}")

    # F3 — the tick and the guard set must agree.
    _, accept = winner_body(root, ACCEPT_FN)
    _, claim = winner_body(root, CLAIM_FN)
    _, listing = winner_body(root, LIST_FN)
    block = consume_block(accept)
    guards_ok = (got[MEASURED_KEYS[0]] == 1 and got[MEASURED_KEYS[1]] == len(VALIDATION_STEPS)
                 and all(re.search(p, block) for p in CONSUME_PREDICATES) and got[MEASURED_KEYS[7]] == 0)
    ticked = tick_state(root)
    if ticked is None:
        findings.append(f"F3: no {BOX} checkbox found in the roadmap; the box cannot be neither open nor closed")
    elif ticked and not guards_ok:
        findings.append(f"F3: the roadmap ticks {BOX} while the guards that earned it are not all present "
                        f"(Add sites {got[MEASURED_KEYS[0]]}, validation steps {got[MEASURED_KEYS[1]]}/"
                        f"{len(VALIDATION_STEPS)}, consumption predicates {got[MEASURED_KEYS[3]]}, proposal sites "
                        f"{got[MEASURED_KEYS[7]]})")
    elif not ticked and guards_ok:
        findings.append(f"F3: the tree satisfies the acceptance text (one Add site, the five-step credential chain, "
                        f"the five consumption predicates) while the box is still open and the page still describes "
                        f"the guards as measured — close it, or say what this gate misread")

    # F4 — the structural facts, and the absences that must stay absent.
    lifecycle_prod = production(read(root / LIFECYCLE))
    coord, codec = read(root / COORDINATOR), read(root / CODEC)
    for pattern, why in (
        (r"if !selected_identities\.insert\(identity\) \{", "the one-package-per-device refusal in `prepare_group`"),
        (r"member\.signature_key\.as_slice\(\) == signature_key", "the already-a-leaf skip in `prepare_group`"),
        (r"group\.members\(\)\.count\(\) \+ new_packages\.len\(\)", "the roster ceiling applied to the Add batch"),
        (r"\.add_members\(&staged_provider, &signing_key, &new_packages\)",
         "the Add commit being built against the staged provider, not the durable one"),
        (r"never flush a group that contains an unaccepted Add", "the comment binding hop 6 to hop 9"),
    ):
        if not re.search(pattern, lifecycle_prod):
            findings.append(f"F4: {why} is gone from `lifecycle.rs` (pattern {pattern!r}), and §1/§2 rest on it")
    if len(DECODE_BOUNDS.findall(lifecycle_prod)) < 2:
        findings.append(f"F4: `MAX_MEMBER_PACKAGES` is used {len(DECODE_BOUNDS.findall(lifecycle_prod))} time(s) "
                        "in production `lifecycle.rs`; §4's four-way bound needs both the count and the length uses")
    if "ZeroizingBytes(member_key_packages)" not in read(root / SEND):
        findings.append("F4: `send.rs` no longer zeroes the incoming package blob it was handed, which is the only "
                        "reason §1's hop 4 is a security statement rather than a plumbing one")
    for needle, why in (
        ("distinctBy { it.accountId to it.deviceId }", "the client-side one-row-per-device step"),
        ("group.selectedKeyPackages.size > 64", "the client's ceiling on the returned subset"),
        ("it.deviceId != deviceId", "the exclusion of the sender's own installation"),
        ("loadKeyPackages(conversationId)", "the single mailbox read the Add set is built from"),
    ):
        if needle not in coord:
            findings.append(f"F4: {why} (`{needle}`) is not in the coordinator any more; §1 and §4 name it as a hop")
    for needle in ("packageCount !in 0..64", "selectedKeyPackages.any { it.isEmpty() }",
                   "Kind.Joined && selectedKeyPackages.isNotEmpty()"):
        if needle not in codec:
            findings.append(f"F4: the codec guard `{needle}` is gone, and §1's \"four guards\" sentence is built "
                            "on all of them")
    if "Public, unclaimed KeyPackages for active devices" not in read(root / DIRSOURCE):
        findings.append("F4: the mailbox read's own doc comment no longer says active-only, which is the wording §3 "
                        "quotes as the listing layer's contract")
    if re.search(r"lifecycle", claim):
        findings.append("F4: the claim RPC now mentions `lifecycle`, so §3's measured absence — the sentence saying "
                        "the claim does *not* check it — is stale and the page must be rewritten")
    if "d.lifecycle = 'active'" not in listing:
        findings.append("F4: `get_mls_key_packages` no longer filters on an active device row, which is the first "
                        "of §3's three enforcement points")
    if "updated <> 1" not in block or "'key_package_unavailable'" not in block:
        findings.append("F4: the consumption loop no longer aborts on a 0-row update, so §3's \"the entire commit is "
                        "aborted, not partially applied\" is false")
    if "and p.claimed_at is null" not in claim:
        findings.append("F4: the claim lost its `claimed_at is null` guard; `verify-key-package-claim-semantics.py` "
                        "is the ratchet that owns that, but §3 quotes the guard too")
    cols = mailbox_columns(root)
    listed = re.search(r"has \*\*(\d+)\*\* columns — `([^`]+)`", raw)
    if not cols:
        findings.append("F4: no `create table … mls_key_packages` region could be read, so the column census is "
                        "unmeasurable rather than zero")
    elif not listed:
        findings.append("F4: §6 no longer lists the mailbox columns, so the count on the MEASURED line has nothing "
                        "to be compared against")
    elif [c.strip() for c in listed.group(2).split(",")] != cols or int(listed.group(1)) != len(cols):
        findings.append(f"F4: §6 lists {listed.group(1)} columns ({listed.group(2)[:64]}…) but the migration tree "
                        f"defines {len(cols)}: {cols}")
    states = lifecycle_states(root)
    if tuple(states) != LIFECYCLE_STATES:
        findings.append(f"F4: `mls_devices_lifecycle_known` admits {list(states)}, not the five states §3 quotes; a "
                        "new state is a new way for a device to be added or refused")
    for st in LIFECYCLE_STATES:
        if f"`{st}`" not in raw:
            findings.append(f"F4: the page no longer names `{st}`, which the schema's own check admits")

    # F5 — overreach, negation-aware.
    for sentence in re.split(r"(?<=[.!?])\s+", prose(raw)):
        for pattern, why in OVERREACH:
            if pattern.search(sentence) and not NEGATOR.search(sentence):
                findings.append(f"F5: overreach — {why}. Found: \"{sentence.strip()[:110]}\"")

    # F6 — predicates counted at parenthesis depth 0, not by `and` keywords.
    inner = len(re.findall(r"\band\b", block))
    if got[MEASURED_KEYS[3]] < len(CONSUME_PREDICATES):
        findings.append(f"F6: the consumption UPDATE matches {got[MEASURED_KEYS[3]]} top-level predicate(s) out of "
                        f"{inner} `and` keywords; the page's \"five predicates\" needs the list to say so too")
    elif got[MEASURED_KEYS[3]] > len(CONSUME_PREDICATES) and re.search(r"five predicates", raw):
        findings.append(f"F6: the store now gates a consumed package on {got[MEASURED_KEYS[3]]} top-level "
                        "predicates while the page still counts five — the prose has to move with the check")

    # F7 — the read-back shape, then the layer verdicts.
    flat = " ".join(raw.split())
    if LIVE_MARKER not in flat:
        findings.append("F7: no `**Live read-back**` marker; this page asserts what three deployed functions "
                        "contain, so it has to say when that was read and how")
    else:
        tail = flat.split(LIVE_MARKER, 1)[1]
        if STATUS_MARKER in tail:
            # The read-back region is the read-back: a date in the layer verdicts below must not vouch for a
            # paragraph that stopped carrying one.
            tail = tail.split(STATUS_MARKER, 1)[0]
        tail = tail[:1400]
        if "select" not in tail.lower():
            findings.append("F7: the read-back does not say it was `select`-only; reading definitions is fine, "
                            "flipping a device row from a verification page is not")
        if not _DATED.search(tail):
            findings.append("F7: the read-back carries no date; `pg_get_functiondef` drifts without one")
        if "wflcfgmqwymgqnuuxwqc" not in tail:
            findings.append("F7: the read-back does not name the project ref it read, so the number cannot be "
                            "re-checked against anything")
        for needle in (ACCEPT_FN, CLAIM_FN, LIST_FN, MAILBOX_TABLE):
            if needle not in tail:
                findings.append(f"F7: the read-back must report `{needle}`; that is what the box's store claims "
                                "rest on")
    findings.extend(status_findings(flat))

    if findings:
        return findings, notes
    m = measured(root)
    notes.append("MEASURED: " + "; ".join(f"{k}={m[k]}" for k in MEASURED_KEYS))
    notes.append(f"consume block {len(block)} chars, {inner} `and` keywords, {got[MEASURED_KEYS[3]]} top-level "
                 f"predicates; mailbox columns {len(cols)}; lifecycle states {len(states)}")
    notes.append(f"winning files: accept/listing/claim read from {sorted({winner_body(root, f)[0] for f in (ACCEPT_FN, LIST_FN, CLAIM_FN)})}")
    notes.append(f"checkbox: {'ticked' if ticked else 'open'}; guards complete: {guards_ok}")
    return [], notes


def findings(root: Path) -> list[str]:
    """The gate's verdict for a tree, without the PASS/MEASURED chatter — the shape the mutation cases assert on."""
    return check(root)[0]


def main(argv: list[str]) -> int:
    fnd, notes = check(ROOT)
    for note in notes:
        print("  " + note)
    if fnd:
        for f in fnd:
            print(f"FINDING: {f}")
        print(f"FAIL: MLS Add-proposal KeyPackage consumption — {len(fnd)} finding(s)")
        return 1
    print("PASS: MLS Add-proposal KeyPackage consumption — " + DOC + " keeps " + BOX + "'s tick tied to the one "
          "Add site, the five-step credential chain, the five consumption predicates, and the absences (no "
          "lifecycle check at claim time, no conversation column on the mailbox, no standalone proposals)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
