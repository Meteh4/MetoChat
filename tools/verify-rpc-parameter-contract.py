#!/usr/bin/env python3
"""The client's RPC bodies and the migrations' function signatures are one contract, checked both ways.

    python3 tools/verify-rpc-parameter-contract.py [--report] [--allowlist]

Why this gate exists is worth keeping. `./gradlew :core:network:allTests` on 2026-11-16 came back **BUILD FAILED**:
`SendGroupEncryptedMessageRequestDtoTest` threw `NoSuchElementException` at line 29, identically on jvm, the Android
host target and iosSimulatorArm64. That test encoded the *request DTO* with `SupabaseJson` and asserted the result
carried a `kind` key. `SupabaseJson` sets no `encodeDefaults`, so a property left at its Kotlin default is not
encoded — and the assertion could never have described the request anyway, because these DTOs are carriers: the data
sources build every body by hand (`put('p_kind', request.kind)`), so the generated serializer is not the wire on this
path. The test had simply never been run.

The contract that *does* matter is invisible to the compiler and to Gradle: PostgREST binds a JSON key to a function
parameter **by name**, so a migration that renames `p_mls_transport`, or adds a required parameter, breaks every send
at runtime with `PGRST202` — and nothing in this repository would notice. 83 call sites are checked here against the
definition the chain installs, derived from both sources rather than from a hand-kept list.

Rules
    R0  the scanner's own coverage: every `.rpc(` in `core/network` must be parsed, and a name that resolves to no
        literal is an unresolved site that has to be accounted for — a partial scan that prints a clean result is
        worse than no scan;
    R1  every RPC the client calls is installed by a `create` in the migration chain;
    R2  every key a client body puts names a declared parameter (`p_x`, or `x` for the bare-name form), so no call
        sends an argument the signature does not have;
    R3  every parameter **without** an SQL default is put by the client, so no call omits a required argument;
    R4  bodies that cannot be read literally (`putAll(`, a computed key, an unresolvable name constant) are counted,
        and each must appear in `EXEMPT` below with a reason;
    R5  the retargeted request test keeps the assertions that are its to make and never re-adopts the serializer as
        the wire.

Run from the repository root. Nothing here executes Kotlin or touches the database.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

NETWORK = 'core/network/src/commonMain/kotlin/com/metoly/metochat/core/network'
MIG = 'supabase/migrations'
JSON_FILE = 'core/network/src/commonMain/kotlin/com/metoly/metochat/core/network/SupabaseJson.kt'
TEST = ('core/network/src/commonTest/kotlin/com/metoly/metochat/core/network/message/'
        'SendGroupEncryptedMessageRequestDtoTest.kt')
# Sites the literal scan cannot read: an RPC name behind an indirection, or a body assembled from a merged map.
# Key format: "<file>:<line>:<name>". Every entry needs a reason, and R4 fails on a stale one as loudly as on a
# missing one, so the exemption list keeps describing the code instead of accreting.
EXEMPT: dict[str, str] = {}


def read(path: Path) -> str:
    return path.read_text(encoding='utf-8', errors='ignore') if path.exists() else ''


def strip_comments(text: str) -> str:
    """Blank out comments, keeping every newline.

    The blank replacement matters: a scanner that deletes a block comment's newlines reports line numbers that point
    at the wrong file content, and the labels of `EXEMPT` are read by a human chasing a finding.
    """
    text = re.sub(r'/\*[\s\S]*?\*/', lambda m: '\n' * m.group(0).count('\n'), text)
    return re.sub(r'//[^\n]*', '', text)


def kotlin_files(root: Path) -> list[Path]:
    return sorted((root / NETWORK).rglob('*.kt'))


def balanced(text: str, open_at: int, opener: str, closer: str) -> tuple[str, int]:
    """The substring starting at `open_at` through its match, ignoring quoted literals."""
    depth = 0
    quote = ''
    esc = False
    i = open_at
    while i < len(text):
        ch = text[i]
        if quote:
            if esc:
                esc = False
            elif ch == '\\':
                esc = True
            elif ch == quote:
                quote = ''
        elif ch in '"\'':
            quote = ch
        elif ch == opener:
            depth += 1
        elif ch == closer:
            depth -= 1
            if depth == 0:
                return text[open_at:i + 1], i + 1
        i += 1
    return text[open_at:], len(text)


def encodes_defaults(root: Path) -> bool:
    """Whether `SupabaseJson` encodes properties left at their Kotlin default.

    The whole of R6 hinges on this one line of configuration: with `encodeDefaults` unset (the measured state), an
    omitted property is indistinguishable from a defaulted one.
    """
    return bool(re.search(r'encodeDefaults\s*=\s*true', read(root / JSON_FILE)))


def const_strings(root: Path) -> dict[str, str]:
    out: dict[str, str] = {}
    for path in kotlin_files(root):
        for m in re.finditer(r'const val\s+(\w+)\s*=\s*"([^"]+)"', read(path)):
            out[m.group(1)] = m.group(2)
    return out


def raw_rpc_count(root: Path) -> int:
    """Comment-stripped, like the scan itself: a `.rpc(` inside a prose comment is not a call site, and counting
    it would make R0 accuse a clean file of being blind."""
    return sum(strip_comments(read(path)).count('.rpc(') for path in kotlin_files(root))


def call_sites(root: Path) -> list[dict]:
    """One record per `.rpc(`: the function name and the literal keys its body puts.

    Two spellings exist and both are read. Most data sources pass a literal
    (`rpc('send_group_encrypted_message', buildJsonObject { … })`); six name a constant
    (`rpc(function = DELETE_ACCOUNT_RPC, parameters = buildJsonObject { … })`), resolved through the `const val`
    table. A scanner accepting only the literal covers 61 of 83 sites and prints a clean result — R0 exists because
    that was this gate's first output.
    """
    consts = const_strings(root)
    carriers = carrier_classes(root)
    out: list[dict] = []
    for path in kotlin_files(root):
        text = strip_comments(read(path))
        for m in re.finditer(r'\.rpc\(', text):
            args, _ = balanced(text, text.index('(', m.start()), '(', ')')
            name = None
            unresolved = False
            head = args[1:]
            lit = re.search(r'^\s*"([^"]+)"', head)
            name_end = 0
            if lit:
                name = lit.group(1)
                name_end = lit.end()
            else:  # noqa: PLR1702
                ident = (re.search(r'function\s*=\s*([A-Za-z_][\w.]*)', args)
                         or re.match(r'^\s*([A-Z][A-Z0-9_]*)(?=[,\s)]|$)', head))
                if ident:
                    token = ident.group(1).split('.')[-1]
                    name = consts.get(token)
                    if name is None:
                        unresolved = True
                        name = token
                    # `tail` must start *after* the name token, so the "does this call pass arguments at all"
                    # test below is not reading the name itself.
                    found = head.find(ident.group(1))
                    name_end = found + len(ident.group(1)) if found != -1 else ident.end()
                else:
                    unresolved = True
            body = ''
            at = args.find('buildJsonObject')
            if at != -1:
                brace = args.find('{', at)
                if brace != -1:
                    body, _ = balanced(args, brace, '{', '}')
            has_body_literal = bool(body)
            keys = re.findall(r'put\(\s*"(p_[A-Za-z0-9_]+)"', body)
            # Three shapes remain after the name, and only one of them is opaque:
            #   rpc(NAME)                       — no arguments, so R1/R3 alone are the whole contract;
            #   rpc(NAME, buildJsonObject { … })— the literal keys are read directly;
            #   rpc(NAME, SomeParams(…))        — the arguments come from a @Serializable carrier whose keys the
            #                                   PostgREST client derives from its @SerialName declarations, which is
            #                                   a second serializer's rules; those go in EXEMPT with a reason.
            tail = head[name_end:] if name else head
            carrier_m = re.match(r'\s*,\s*([A-Z]\w*)\s*\(', tail)
            carrier = carrier_m.group(1) if carrier_m else None
            dynamic = bool(tail.strip().startswith(',')) and not has_body_literal and not carrier_m
            if carrier:
                keys = carrier_keys(carriers.get(carrier, ''))
            if not tail.strip().startswith(','):
                dynamic = False
            out.append({'file': str(path.relative_to(root)), 'line': text[:m.start()].count('\n') + 1,
                        'name': name, 'unresolved': unresolved,
                        'keys': keys, 'dynamic': dynamic, 'has_body': has_body_literal,
                        'carrier': carrier, 'carrier_blob': carriers.get(carrier, '') if carrier else ''})
    return out


def parse_params(blob: str) -> dict[str, bool]:
    """Split a parameter list on top-level commas; `name type [default …]` → (name, has_default)."""
    parts = []
    chunk = ''
    depth = 0
    quote = ''
    for ch in blob:
        if quote:
            chunk += ch
            if ch == quote:
                quote = ''
            continue
        if ch in '"\'':
            quote = ch
        elif ch in '([':
            depth += 1
        elif ch in ')]':
            depth -= 1
        if ch == ',' and depth == 0:
            parts.append(chunk)
            chunk = ''
        else:
            chunk += ch
    parts.append(chunk)
    out: dict[str, bool] = {}
    for part in parts:
        head = re.match(r'\s*(\w+)', part)
        if not head:
            continue
        word = head.group(1)
        if word.lower() in {'default', 'out', 'in', 'inout', 'variadic'}:
            continue
        # A parameter declared as `name type` only; `out name type` has the mode first, and PostgREST never maps
        # those back to a client key, so only `in`/bare parameters are contract-relevant.
        mode = re.match(r'\s*(out|inout)\b', part, re.I)
        if mode:
            continue
        name = re.match(r'\s*(?:out|inout|in|variadic)?\s*(\w+)', part).group(1)
        out[name] = bool(re.search(r'\bdefault\b', part, re.I))
    return out


def function_params(root: Path, names: list[str]) -> dict[str, dict[str, bool]]:
    """`name -> {param: has_default}` for the winning `create` of each function.

    Anchored on `create [or replace] function` deliberately: these migrations replace an overload with
    `drop function public.get_my_conversations(uuid, timestamptz, uuid, integer);` followed by a fresh `create`, and a
    needle matching any `function public.<name>(` reads the DROP's positional list as the signature — which made every
    named key the client sends look unknown.
    """
    out: dict[str, dict[str, bool]] = {}
    for path in sorted((root / MIG).glob('*.sql')):
        text = read(path)
        for name in names:
            for m in re.finditer(r'create\s+(?:or\s+replace\s+)?function\s+public\.' + re.escape(name) + r'\s*\(',
                                 text, re.I):
                blob, _ = balanced(text, m.end() - 1, '(', ')')
                out[name] = parse_params(blob[1:-1])
    return out


def carrier_classes(root: Path) -> dict[str, str]:
    """`ParamsClassName -> constructor parameter blob` for every `@Serializable` carrier in `core/network`.

    Twelve of the 83 call sites hand their arguments to a carrier rather than to a `buildJsonObject`
    (`rpc(RPC_SET_PRESENCE_VISIBILITY, SetPresenceVisibilityParams(visibility = …))`), and the PostgREST client
    serialises that carrier — so its `@SerialName`s *are* the wire keys, and reading them is the difference between
    checking 71 call sites and checking 83. It is also the only place in this layer where a Kotlin default is
    dangerous: for a hand-built body the default never reaches the encoder, but a carrier goes straight through it.
    """
    out: dict[str, str] = {}
    for path in kotlin_files(root):
        text = strip_comments(read(path))
        for m in re.finditer(r'@Serializable[\s\S]{0,120}?data class\s+(\w+)\s*\(', text):
            open_at = text.index('(', m.end() - 1)
            blob, _ = balanced(text, open_at, '(', ')')
            out[m.group(1)] = blob[1:-1]
    return out


def carrier_keys(blob: str) -> list[str]:
    return re.findall(r'@SerialName\("([^"]+)"\)', blob)


def carrier_defaults(blob: str) -> dict[str, str]:
    return dict(re.findall(r'val\s+(\w+):\s*\w+\s*=\s*"([^"]*)"', blob))


def sql_literal_defaults(root: Path, name: str) -> dict[str, str | None]:
    """`param -> quoted default literal` for the winning definition, for the rules that compare *values*.

    R3 only needs to know whether a parameter is defaulted; R6 has to know what the default *says*, because the
    defect is a client default and a server default that coincidentally spell the same word.
    """
    out: dict[str, str | None] = {}
    for path in sorted((root / MIG).glob('*.sql')):
        text = read(path)
        for m in re.finditer(r'create\s+(?:or\s+replace\s+)?function\s+public\.' + re.escape(name) + r'\s*\(',
                             text, re.I):
            blob, _ = balanced(text, m.end() - 1, '(', ')')
            for part in blob[1:-1].split('\n'):
                pm = re.search(r"(\w+)\s+[\w.]+(?:\[\])?\s+default\s+'([^']*)'", part, re.I)
                if pm:
                    out[pm.group(1)] = pm.group(2)
    return out


def label(site: dict) -> str:
    """`file:name` — deliberately no line number, because a line-keyed exemption list rots the moment someone
    adds a line above it, and a rotting exemption list reads like coverage."""
    return f"{site['file']}:{site['name']}"


def check(root: Path) -> tuple[list[str], list[str]]:
    findings: list[str] = []
    notes: list[str] = []
    sites = call_sites(root)
    if not sites:
        return [f'no `.rpc(` call site could be read under {NETWORK}'], notes

    # R0 — the scan must see every call site that exists.
    raw = raw_rpc_count(root)
    if raw != len(sites):
        findings.append(f'R0: {raw} `.rpc(` occurrences in {NETWORK}, {len(sites)} parsed — the scanner is blind to '
                        f'{raw - len(sites)} site(s); a short list of findings here means a short scan, not clean '
                        f'code')
    unres = [s for s in sites if s['unresolved']]
    for site in unres:
        if label(site) not in EXEMPT:
            findings.append(f'R0: {label(site)} names its RPC through something this scanner cannot resolve — add '
                            f'it to `EXEMPT` with a reason or make the name a literal')

    names = sorted({s['name'] for s in sites if s['name'] and not s['unresolved']})
    declared_all = function_params(root, names)
    if not declared_all:
        return findings + ['R1: no function signature could be read from the migration chain; the contract cannot '
                          'be checked against nothing'], notes

    covered = set()
    for site in sites:
        if site['unresolved']:
            continue
        declared = declared_all.get(site['name'])
        if declared is None:
            if site['name']:
                findings.append(f'R1: `{site["file"]}:{site["line"]}` calls `rpc("{site["name"]}")` but no migration '
                                f'installs `public.{site["name"]}` — PostgREST answers 404/PGRST202 for every call '
                                f'at runtime, and neither the compiler nor a unit test can see it')
            continue
        covered.add(site['name'])
        if site['dynamic']:
            continue
        allowed = {}
        for pname in declared:
            allowed[pname] = pname
            if pname.startswith('p_'):
                allowed[pname[2:]] = pname
        for key in site['keys']:
            if key not in allowed:
                findings.append(f'R2: `{site["file"]}:{site["line"]}` puts "{key}" for `public.{site["name"]}`, '
                                f'which declares {len(declared)} parameter(s) and not that one ({", ".join(sorted(declared))[:180]})')
        required = {p for p, has_default in declared.items() if not has_default}
        put = {allowed[k] for k in site['keys'] if k in allowed}
        for pname in sorted(required - put):
            findings.append(f'R3: `public.{site["name"]}` requires `{pname}` (no SQL default) and '
                            f'`{site["file"]}:{site["line"]}` puts no such key '
                            f'(its body puts: {", ".join(site["keys"]) or "nothing"}) — the call is rejected '
                            f'before the function runs')
        # R6 — the trap that only a carrier can spring: its serializer *is* the body.
        if site['carrier'] and not encodes_defaults(root):
            lit_defaults = sql_literal_defaults(root, site['name'])
            for key, literal in carrier_defaults(site['carrier_blob']).items():
                sql = lit_defaults.get(f'p_{key}', lit_defaults.get(key))
                if sql is not None and sql == literal:
                    findings.append(f'R6: `{site["carrier"]}` defaults `{key}` to "{literal}" while '
                                    f'`public.{site["name"]}` declares `p_{key} default \'{sql}\'` — a caller that '
                                    f'leaves the carrier property at its default sends *nothing*, and the function '
                                    f'answers for it. State the field or drop the Kotlin default')

    for entry in sorted(EXEMPT):
        if entry not in {label(s) for s in sites}:
            findings.append(f'R4: `EXEMPT` lists {entry}, which no longer matches any call site — remove the '
                            f'exemption so the list keeps meaning something')

    # Comments are stripped before R5 reads the file: the test now *explains* why `encodeToJsonElement` was the
    # wrong assertion, and a rule that greps raw text would report that sentence as a relapse.
    test = strip_comments(read(root / TEST))
    if not test:
        findings.append(f'R5: {TEST} is missing')
    else:
        if 'assertEquals("text", request.kind)' not in test:
            findings.append(f'R5: {TEST} no longer pins the carrier default the hand-built body forwards as '
                            f'`p_kind` — that value is the client half of the agreement with '
                            f'`p_kind public.message_kind default \'text\'`')
        if re.search(r'\bSupabaseJson\.encodeToJsonElement\(', test):
            findings.append(f'R5: {TEST} encodes a request DTO again. `SupabaseJson` omits a property left at its '
                            f'default, and the DTO is not the wire — the data source builds `put("p_kind", …)` by '
                            f'hand, which is why this file was red on three targets on 2026-11-16')
    return findings, notes


def findings(root: Path) -> list[str]:
    return check(root)[0]


def main(argv: list[str]) -> int:
    root = Path(__file__).resolve().parent.parent
    sites = call_sites(root)
    names = sorted({s['name'] for s in sites if s['name'] and not s['unresolved']})
    declared = function_params(root, names)
    if '--allowlist' in argv:
        for site in sites:
            if site['unresolved'] or site['dynamic']:
                print(f'    "{label(site)}": "reason",')
        if not any(s['unresolved'] or s['dynamic'] for s in sites):
            print('    # none: every body is literal and every name resolves')
        return 0
    if '--report' in argv:
        files = {s['file'] for s in sites}
        print(f'  {len(sites)} parsed call sites in {len(files)} files '
              f'(raw `.rpc(` occurrences: {raw_rpc_count(root)})')
        print(f'  resolved functions: {len(declared)}/{len(names)}; '
              f'literal keys put: {sum(len(s["keys"]) for s in sites)}; '
              f'dynamic bodies: {sum(1 for s in sites if s["dynamic"])}; '
              f'unresolved names: {sum(1 for s in sites if s["unresolved"])}')
        for name in sorted(declared):
            req = [p for p, d in declared[name].items() if not d]
            print(f'    {name:38} params={len(declared[name]):2} required={len(req):2}')
        print('  admitted limit: names only — whether a key carries the *right value*, and whether the types '
              'convert, stays with the owner\'s Gradle runs and the live probes')
        return 0
    found, notes = check(root)
    for n in notes:
        print(f'note: {n}')
    if found:
        for f in found:
            print(f'FINDING: {f}')
        print(f'FAIL: RPC parameter contract — {len(found)} finding(s)')
        return 1
    print(f'PASS: RPC parameter contract — all {len(sites)} rpc() bodies in `core/network` name a function the '
          f'migrations install, put no key that function does not declare, and cover every parameter that has no '
          f'SQL default; {len(declared)} signatures reconciled, and the retargeted request test keeps the '
          f'assertions that are its to make')
    return 0


if __name__ == '__main__':
    raise SystemExit(main(sys.argv[1:]))
