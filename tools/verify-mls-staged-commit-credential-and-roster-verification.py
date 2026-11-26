#!/usr/bin/env python3
"""Static verifier for P04-013: staged-commit credential and member-set verification.

Recomputes every MEASURED figure in
docs/security/mls-staged-commit-credential-and-roster-verification.md from the checked-in Rust,
Kotlin, and SQL sources, refuses a premature [x] on P04-013 while any of the five closing
preconditions remains unmet, and refuses the page in the opposite direction as soon as the tree
moves any measured count or closes a companion box.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

DOC = "docs/security/mls-staged-commit-credential-and-roster-verification.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BASELINE = "docs/qa/static-verification-baseline.md"
HANDOFF = "docs/qa/e2ee-owner-handoff.md"
GATE = "tools/verify-mls-staged-commit-credential-and-roster-verification.py"
TEST_FILE = "tools/test_verify_mls_staged_commit_credential_and_roster_verification.py"
BOX = "P04-013"
PROJECT_REF = "wflcfgmqwymgqnuuxwqc"

DEMAND_VERBATIM = (
    "Verify the committer's leaf credential and the resulting member set client-side before "
    "merging a staged commit."
)
ACCEPTANCE_VERBATIM = (
    "**Acceptance:** server acceptance alone cannot silently rewrite the cryptographic roster."
)
REGISTER_COMMENT_QUOTE = (
    "The signature is not verified here — pgcrypto has no Ed25519 verifier and ADR 0077 puts "
    "the Authentication Service in the client."
)

NATIVE_DIR = "native/mls-core/src"
RS_LIFE = f"{NATIVE_DIR}/lifecycle.rs"
RS_RECV = f"{NATIVE_DIR}/receive.rs"
RS_SEND = f"{NATIVE_DIR}/send.rs"
RS_POLICY = f"{NATIVE_DIR}/operational_policy.rs"

KT_E2EE = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee"
KT_DEV = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device"
KT_MSG = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message"
KT_TEST_E2EE = "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/e2ee"

KT_COORD = f"{KT_E2EE}/MlsDeviceLifecycleCoordinator.kt"
KT_LEAF = f"{KT_E2EE}/MlsCommittedLeafSet.kt"
KT_NATIVE = f"{KT_E2EE}/MlsNativeLifecycle.kt"
KT_OUT = f"{KT_E2EE}/MlsOutgoingMessageSender.kt"
KT_DIR = f"{KT_DEV}/MlsDeviceDirectorySource.kt"
KT_LEDGER = f"{KT_DEV}/KeyHistoryLedger.kt"
KT_IN = f"{KT_MSG}/MlsIncomingMessageProcessor.kt"
KT_LEAF_TEST = f"{KT_TEST_E2EE}/MlsCommittedLeafSetTest.kt"
KT_CATCH_TEST = f"{KT_TEST_E2EE}/MlsDeviceLifecycleCoordinatorCatchUpTest.kt"

MIG_DIR = "supabase/migrations"
SQL_HARD = f"{MIG_DIR}/20261114144144_mls_group_lifecycle_runtime_hardening.sql"
SQL_EXP = f"{MIG_DIR}/20270118130000_mls_key_package_lifetime_expiry.sql"
SQL_PUB = f"{MIG_DIR}/20270118130100_mls_key_package_publish_quota.sql"
SQL_RED = f"{MIG_DIR}/20270118130800_mls_group_commit_welcome_redaction.sql"
SQL_REG = f"{MIG_DIR}/20270118131300_mls_device_key_update_quota.sql"
SQL_FETCH = f"{MIG_DIR}/20270118131600_mls_directory_fetch_bound.sql"
ADR_0077 = "docs/adr/0077-mls-as-ds-split-and-commit-ordering.md"

RELATED_DOCS = (
    "docs/adr/0068-mls-group-lifecycle-and-admin-authority.md",
    ADR_0077,
    "docs/security/mls-membership-policy-carriers.md",
    "docs/security/mls-commit-binding-and-replay-context.md",
    "docs/security/mls-add-proposals-and-claimed-keypackages.md",
    "docs/security/mls-group-epoch-sender-authentication.md",
    "docs/security/mls-rotation-on-removal-revocation-and-compromise.md",
    "docs/security/mls-group-commit-log-and-welcome-tables.md",
    "docs/qa/p04-012-admin-sql-authority.md",
)

OPEN_SIBLINGS = ("P02-056", "P02-059", "P04-004", "P04-010", "P04-027")

SHORT_FILE_MAP = {
    "lifecycle.rs": RS_LIFE,
    "receive.rs": RS_RECV,
    "send.rs": RS_SEND,
    "operational_policy.rs": RS_POLICY,
    "MlsDeviceLifecycleCoordinator.kt": KT_COORD,
    "MlsCommittedLeafSet.kt": KT_LEAF,
    "MlsNativeLifecycle.kt": KT_NATIVE,
    "MlsOutgoingMessageSender.kt": KT_OUT,
    "MlsDeviceDirectorySource.kt": KT_DIR,
    "KeyHistoryLedger.kt": KT_LEDGER,
    "MlsIncomingMessageProcessor.kt": KT_IN,
    "MlsCommittedLeafSetTest.kt": KT_LEAF_TEST,
    "MlsDeviceLifecycleCoordinatorCatchUpTest.kt": KT_CATCH_TEST,
    "20261114144144_mls_group_lifecycle_runtime_hardening.sql": SQL_HARD,
    "20270118130000_mls_key_package_lifetime_expiry.sql": SQL_EXP,
    "20270118130100_mls_key_package_publish_quota.sql": SQL_PUB,
    "20270118130800_mls_group_commit_welcome_redaction.sql": SQL_RED,
    "20270118131300_mls_device_key_update_quota.sql": SQL_REG,
    "20270118131600_mls_directory_fetch_bound.sql": SQL_FETCH,
}

MEASURED_KEYS = (
    "client commit and Welcome sender-binding checks",
    "structural predicates in parse_device_binding",
    "sender identity fields compared by binding_matches_sender",
    "pre-merge proposal or member inspections on StagedCommit",
    "recipient encode_committed_leaf_set gates",
    "peer signature-key-to-fingerprint checks",
    "commit-apply or Welcome-join consumers of committedLeafSet",
    "commit-apply or Welcome-join directory or key-history reads",
    "outgoing-only directory and key-history checkpoints",
    "unit tests invoking recipient commit or Welcome entry points",
)

CLOSING_ZERO_KEYS = (
    "pre-merge proposal or member inspections on StagedCommit",
    "peer signature-key-to-fingerprint checks",
    "commit-apply or Welcome-join consumers of committedLeafSet",
    "commit-apply or Welcome-join directory or key-history reads",
    "unit tests invoking recipient commit or Welcome entry points",
)

EXPECTED_HOPS = (
    (1, "pre-native", "MlsDeviceLifecycleCoordinator.kt"),
    (2, "pre-merge", "lifecycle.rs"),
    (3, "pre-merge", "lifecycle.rs"),
    (4, "pre-merge", "lifecycle.rs"),
    (5, "pre-merge", "lifecycle.rs"),
    (6, "in-memory merge", "lifecycle.rs"),
    (7, "post-merge, pre-flush", "lifecycle.rs"),
    (8, "durable flush", "lifecycle.rs"),
    (9, "Welcome & retry twins", "lifecycle.rs"),
    (10, "post-flush, Kotlin", "MlsDeviceLifecycleCoordinator.kt"),
)

# (relpath, start_line, end_line, required_substring)
PINS: tuple[tuple[str, int, int, str], ...] = (
    (ROADMAP, 924, 924, "**P02-056"),
    (ROADMAP, 927, 927, "**P02-059"),
    (ROADMAP, 1446, 1446, "**P04-013 [IMPL]**"),
    (ROADMAP, 1478, 1478, "**P04-027"),
    (ADR_0077, 26, 33, "BasicCredential"),
    (RS_POLICY, 24, 24, "MAX_GROUP_LEAVES: usize = 150"),
    (RS_RECV, 601, 601, "struct StagedMlsStorageBackend"),
    (RS_RECV, 639, 639, "pub(crate) fn new(host: Arc<ForeignMlsStorageBackend>)"),
    (RS_RECV, 724, 754, "pub(crate) fn flush(&self)"),
    (RS_LIFE, 166, 166, "fingerprint(&public)"),
    (RS_LIFE, 189, 189, "BasicCredential::new(record.binding.clone())"),
    (RS_LIFE, 298, 298, "member.signature_key.as_slice() == signature_key"),
    (RS_LIFE, 360, 360, "encode_committed_leaf_set(&group)"),
    (RS_LIFE, 491, 491, "encode_committed_leaf_set(&group)"),
    (RS_LIFE, 849, 849, "merge_pending_commit"),
    (RS_LIFE, 1003, 1003, "apply_existing_group_commit"),
    (RS_LIFE, 988, 988, "already_applied_group_commit"),
    (RS_LIFE, 1064, 1064, "staged.members().count()"),
    (RS_LIFE, 1311, 1311, "binding_matches_sender"),
    (RS_LIFE, 747, 747, "CredentialType::Basic"),
    (RS_LIFE, 1417, 1417, "binding_matches_sender"),
    (RS_LIFE, 1131, 1131, "staged.into_group"),
    (RS_LIFE, 657, 657, "encode_committed_leaf_set(&group)"),
    (RS_LIFE, 853, 853, ".flush()"),
    (RS_LIFE, 1181, 1181, "fn process_existing_group_commit"),
    (RS_LIFE, 1269, 1269, "fn already_applied_group_commit"),
    (RS_LIFE, 315, 315, "max_group_leaves()"),
    (RS_LIFE, 595, 595, "CredentialType::Basic"),
    (RS_LIFE, 1683, 1683, "binding_matches_sender"),
    (RS_LIFE, 811, 811, "encode_committed_leaf_set(&group)"),
    (RS_LIFE, 1346, 1346, "fn apply_existing_group_commit"),
    (RS_LIFE, 1403, 1403, "process_message(&staged_provider, protocol)"),
    (RS_LIFE, 1088, 1088, "binding_matches_sender"),
    (RS_LIFE, 1427, 1427, "StagedCommitMessage(staged_commit)"),
    (RS_LIFE, 1435, 1435, "staged_commit.group_context().group_id()"),
    (RS_LIFE, 1451, 1451, "merge_staged_commit(&staged_provider, *staged_commit)"),
    (RS_LIFE, 1153, 1153, "encode_committed_leaf_set(&group)"),
    (RS_LIFE, 1471, 1471, "if group_tag != accepted_tag"),
    (RS_LIFE, 322, 322, "encode_committed_leaf_set(&group)"),
    (RS_LIFE, 325, 325, ".flush()"),
    (RS_LIFE, 1648, 1648, "fn parse_device_binding"),
    (RS_LIFE, 1683, 1683, "fn binding_matches_sender"),
    (RS_LIFE, 1756, 1756, "fn fingerprint("),
    (RS_LIFE, 1765, 1765, "fn device_binding("),
    (RS_LIFE, 1811, 1811, "struct ParsedDeviceBinding"),
    (RS_LIFE, 600, 600, "parse_device_binding(basic.identity())"),
    (RS_LIFE, 1876, 1876, "fn encode_committed_leaf_set"),
    (RS_LIFE, 1880, 1880, "const MAX_LEAVES: usize = crate::operational_policy::MlsOperationalConfig::max_group_leaves();"),
    (RS_LIFE, 1912, 1912, ".windows(2)"),
    (RS_LIFE, 2164, 2164, "fn device_binding_round_trips_only_the_bound_account_and_device"),
    (KT_IN, 99, 99, "lifecycle.synchronizeAcceptedEvents"),
    (KT_NATIVE, 122, 122, "senderBinding.isNotEmpty()"),
    (KT_NATIVE, 129, 129, "committedLeafSet.isEmpty()"),
    (KT_LEAF, 109, 116, "fun resolveCommittedLeafSet"),
    (KT_LEAF, 128, 128, "MAX_LEAVES = 150"),
    (KT_OUT, 303, 303, "CredentialChangeBlocked"),
    (KT_OUT, 566, 566, "lifecycle.validateCommittedLeafSet"),
    (f"{KT_DEV}/DeviceKeyHistory.kt", 41, 41, "data object FirstSeen : KeyChangeClass"),
    (f"{KT_DEV}/DeviceKeyHistory.kt", 81, 81, "fun classify(checkpoint: KeyHistoryCheckpoint?"),
    (KT_LEDGER, 141, 155, "?: return false"),
    (KT_DIR, 139, 139, "data class MlsGroupCommitEvent"),
    (KT_DIR, 36, 36, '"signing_key_fingerprint"'),
    (KT_DIR, 48, 48, '"change_kind"'),
    (KT_DIR, 811, 811, '"p_binding_signature"'),
    (KT_COORD, 276, 276, "synchronizeAcceptedEventsLocked"),
    (KT_COORD, 235, 235, "bindingSignature"),
    (KT_COORD, 328, 328, "transportBase64.decode(row.keyPackage)"),
    (KT_COORD, 384, 384, "acceptGroupCommit"),
    (KT_COORD, 161, 161, "native.commitGroup"),
    (KT_COORD, 357, 357, "resolveOutgoingConversationLocked"),
    (KT_COORD, 552, 552, "resolveCommittedLeafSet"),
    (KT_COORD, 531, 531, "MlsNativeCommittedLeafSetCodec.parse"),
    (KT_COORD, 552, 552, "resolveCommittedLeafSet"),
    (KT_COORD, 564, 564, "fun validateCommittedLeafSet"),
    (KT_COORD, 525, 733, "fun joinAcceptedEventInternal"),
    (KT_COORD, 642, 642, "event.senderDeviceId.isBlank()"),
    (KT_COORD, 665, 665, "event.recipientDeviceIds"),
    (KT_COORD, 787, 787, "native.joinGroup"),
    (KT_COORD, 800, 800, "native.processExistingGroupCommit"),
    (KT_COORD, 842, 842, "bindingMatchesSender"),
    (KT_COORD, 2133, 2133, "bindingMatchesSender"),
    (KT_COORD, 1665, 1665, "fun synchronizeAcceptedEventsLocked"),
    (KT_COORD, 2129, 2129, "Only the account/device fields are compared"),
    (KT_COORD, 2133, 2133, "fun bindingMatchesSender"),
    (SQL_HARD, 125, 153, "if p_key_packages is not null then"),
    (SQL_EXP, 27, 71, "function public.get_mls_key_packages"),
    (SQL_PUB, 16, 77, "function public.publish_mls_key_package"),
    (SQL_RED, 41, 55, "function public.get_mls_group_commit_events"),
    (SQL_REG, 198, 203, "pgcrypto has no"),
    (SQL_FETCH, 97, 162, "function public.get_mls_conversation_devices"),
    (HANDOFF, 16214, 16214, "TOTAL 584 tests 0 failed 0 errors 0 skipped (76 classes)"),
)


def mask_c_like(src: str) -> str:
    """Replace comments and double-quoted string bodies while keeping newlines intact."""
    pattern = re.compile(
        r"/\*.*?\*/"
        r"|//[^\n]*"
        r'|"(?:\\.|[^"\\])*"',
        re.S,
    )

    def repl(match: re.Match[str]) -> str:
        tok = match.group(0)
        if tok.startswith('"'):
            inner = "".join("\n" if ch == "\n" else " " for ch in tok[1:-1])
            return f'"{inner}"'
        return "".join("\n" if ch == "\n" else " " for ch in tok)

    return pattern.sub(repl, src)


def mask_c_comments_only(src: str) -> str:
    """Strip C/Rust/Kotlin comments while preserving string literals."""
    src = re.sub(r"/\*.*?\*/", lambda m: "\n" * m.group(0).count("\n"), src, flags=re.S)
    return re.sub(r"//[^\n]*", "", src)


def split_rust_prod_and_test(src: str) -> tuple[str, str]:
    match = re.search(r"(?m)^\s*#\[cfg\(test\)\]\s*mod\s+\w+", src)
    if not match:
        return src, ""
    return src[: match.start()], src[match.start() :]


def extract_brace_body(src: str, header_regex: str) -> str | None:
    match = re.search(header_regex, src)
    if not match:
        return None
    brace = src.find("{", match.end() - 1)
    if brace < 0:
        return None
    depth = 0
    for idx in range(brace, len(src)):
        ch = src[idx]
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return src[brace : idx + 1]
    return None


def parse_measured_block(doc_text: str) -> tuple[dict[str, int] | None, list[str]]:
    errors: list[str] = []
    lines = doc_text.splitlines()
    start = None
    for idx, line in enumerate(lines):
        if line.startswith("MEASURED:"):
            if start is not None:
                errors.append("F2: document carries more than one MEASURED: block")
                return None, errors
            start = idx
    if start is None:
        return None, ["F2: missing MEASURED: block"]

    block_lines: list[str] = []
    for idx in range(start, len(lines)):
        line = lines[idx]
        if idx > start and not line.strip():
            break
        if len(line) > 104:
            errors.append(f"F1: MEASURED line {idx + 1} is {len(line)} cols (> 104)")
        block_lines.append(line)

    joined = " ".join(
        (ln[len("MEASURED:") :] if i == 0 else ln).strip() for i, ln in enumerate(block_lines)
    ).strip()
    if joined.endswith(";"):
        errors.append("F2: MEASURED: block ends with a trailing semicolon")
        return None, errors

    parsed: dict[str, int] = {}
    for raw_chunk in joined.split(";"):
        chunk = raw_chunk.strip()
        m = re.fullmatch(r"([^=]+)=(-?\d+)", chunk)
        if not m:
            errors.append(f"F2: malformed MEASURED chunk: {chunk!r}")
            return None, errors
        key = re.sub(r"\s+", " ", m.group(1).strip())
        if key in parsed:
            errors.append(f"F2: duplicate MEASURED key: {key!r}")
            return None, errors
        parsed[key] = int(m.group(2))
    return parsed, errors


def compute_tree_measurements(root: Path) -> tuple[dict[str, int], dict[str, int], list[str]]:
    """Return (measured_10, aux_counts, structural_errors)."""
    errs: list[str] = []
    rust_prod_parts: list[str] = []
    rust_test_parts: list[str] = []
    cargo_test_count = 0

    native_dir = root / NATIVE_DIR
    if not native_dir.is_dir():
        return {}, {}, [f"F2: missing native source directory {NATIVE_DIR}"]

    for rs_path in sorted(native_dir.glob("*.rs")):
        raw = rs_path.read_text(encoding="utf-8")
        cargo_test_count += len(re.findall(r"(?m)^\s*#\[test\]", raw))
        prod_raw, test_raw = split_rust_prod_and_test(raw)
        rust_prod_parts.append(mask_c_like(prod_raw))
        if test_raw:
            rust_test_parts.append(mask_c_like(test_raw))

    all_rust_prod = "\n".join(rust_prod_parts)
    all_rust_test = "\n".join(rust_test_parts)

    life_raw = (root / RS_LIFE).read_text(encoding="utf-8")
    life_prod_raw, life_test_raw = split_rust_prod_and_test(life_raw)
    life_prod = mask_c_like(life_prod_raw)
    life_prod_with_strings = mask_c_comments_only(life_prod_raw)
    life_test = mask_c_like(life_test_raw)

    coord_code = mask_c_like((root / KT_COORD).read_text(encoding="utf-8"))
    dir_raw = mask_c_comments_only((root / KT_DIR).read_text(encoding="utf-8"))
    in_code = mask_c_like((root / KT_IN).read_text(encoding="utf-8"))

    # 1. Sender credential binding checks on recipient commit / Welcome paths.
    rust_sender_sites = 0
    for fn_name in ("join_group_with_mode", "already_applied_group_commit", "apply_existing_group_commit"):
        body = extract_brace_body(life_prod, rf"\bfn\s+{fn_name}\b[^{{]*\{{")
        if body is None:
            errs.append(f"F2: missing Rust function {fn_name} in {RS_LIFE}")
        else:
            rust_sender_sites += len(re.findall(r"\bbinding_matches_sender\s*\(", body))

    join_kt_body = extract_brace_body(
        coord_code, r"\bsuspend\s+fun\s+joinAcceptedEventInternal\b[^{]*\{"
    )
    sync_kt_body = extract_brace_body(
        coord_code, r"\bsuspend\s+fun\s+synchronizeAcceptedEventsLocked\b[^{]*\{"
    )
    kt_sender_sites = 0
    if join_kt_body is None:
        errs.append(f"F2: missing joinAcceptedEventInternal in {KT_COORD}")
    else:
        kt_sender_sites += len(re.findall(r"\bbindingMatchesSender\s*\(", join_kt_body))
    if sync_kt_body is None:
        errs.append(f"F2: missing synchronizeAcceptedEventsLocked in {KT_COORD}")
    else:
        kt_sender_sites += len(re.findall(r"\bbindingMatchesSender\s*\(", sync_kt_body))
    sender_binding_checks = rust_sender_sites + kt_sender_sites

    # 2. Structural predicates enforced by parse_device_binding.
    pdb_body = extract_brace_body(
        life_prod_with_strings, r"pub\(crate\)\s+fn\s+parse_device_binding\b[^{]*\{"
    )
    pdb_predicates = 0
    if pdb_body is None:
        errs.append(f"F2: missing parse_device_binding in {RS_LIFE}")
    else:
        if_conds = re.findall(r"\bif\s+([^{]+)\{\s*return\s+None\s*;\s*\}", pdb_body, re.S)
        for cond in if_conds:
            if "DEVICE_BINDING_LABEL" in cond and "binding.len()" in cond:
                pdb_predicates += 1
            else:
                pdb_predicates += len([d for d in cond.split("||") if d.strip()])

    # 3. Sender identity fields compared by binding_matches_sender.
    bms_body = extract_brace_body(life_prod, r"\bfn\s+binding_matches_sender\b[^{]*\{")
    bms_fields = 0
    if bms_body is None:
        errs.append(f"F2: missing binding_matches_sender in {RS_LIFE}")
    else:
        bms_fields = len(re.findall(r"\bparsed\.([a-z0-9_]+)\s*(?:==|!=)", bms_body))

    # 4. Pre-merge proposal or member inspections on StagedCommit (and pre-into_group member walk).
    staged_commit_methods = re.findall(r"\bstaged_commit\s*\.\s*([a-z0-9_]+)\s*\(", all_rust_prod)
    pre_merge_inspections = sum(
        1 for name in staged_commit_methods if name not in ("epoch", "group_context")
    )
    join_rs_body = extract_brace_body(life_prod, r"\bfn\s+join_group_with_mode\b[^{]*\{")
    if join_rs_body is not None:
        into_idx = join_rs_body.find("into_group")
        pre_into = join_rs_body[:into_idx] if into_idx >= 0 else join_rs_body
        # Any staged.members() usage other than staged.members().count() counts as a member walk.
        for m in re.finditer(r"\bstaged\s*\.\s*members\s*\(\s*\)\s*\.\s*([a-z0-9_]+)", pre_into):
            if m.group(1) != "count":
                pre_merge_inspections += 1
        # A loop over every staged Welcome member is the member walk itself (P04-013 item 2).
        pre_merge_inspections += len(re.findall(r"\bfor\s+\w+\s+in\s+staged\s*\.\s*members\s*\(\s*\)", pre_into))

    # 5. Recipient encode_committed_leaf_set gates (and total call count).
    recipient_leaf_gates = 0
    for fn_name in ("join_group_with_mode", "already_applied_group_commit", "apply_existing_group_commit"):
        body = extract_brace_body(life_prod, rf"\bfn\s+{fn_name}\b[^{{]*\{{")
        if body is not None:
            recipient_leaf_gates += len(re.findall(r"\bencode_committed_leaf_set\s*\(", body))
    total_leaf_gates = max(
        0,
        len(re.findall(r"\bencode_committed_leaf_set\s*\(", life_prod))
        - len(re.findall(r"\bfn\s+encode_committed_leaf_set\s*\(", life_prod)),
    )

    # 6. Peer signature-key-to-fingerprint comparisons across native and Kotlin.
    prov_body = extract_brace_body(life_prod, r"pub\(crate\)\s+fn\s+provision_device\b[^{]*\{") or ""
    fn_fp_defs = len(re.findall(r"\bfn\s+fingerprint\s*\(", all_rust_prod))
    all_fp_calls = len(re.findall(r"(?<![.\w])fingerprint\s*\(", all_rust_prod)) - fn_fp_defs
    own_fp_calls = len(re.findall(r"(?<![.\w])fingerprint\s*\(", prov_body))
    peer_fp_checks = max(0, all_fp_calls - own_fp_calls)
    # Count any explicit Sha256::digest over a signature_key in Rust production code.
    peer_fp_checks += len(
        re.findall(r"Sha256::digest\s*\([^)]*signature_key", all_rust_prod)
    )
    # Count any client read selection of leaf_public_key or binding_signature in directory source.
    peer_fp_checks += len(re.findall(r'"(?:leaf_public_key|binding_signature)"', dir_raw))
    # Count any Kotlin verify call referencing bindingSignature or leafPublicKey.
    for kt_file in sorted((root / "core/data/src/commonMain").rglob("*.kt")):
        kc = mask_c_like(kt_file.read_text(encoding="utf-8"))
        peer_fp_checks += len(
            re.findall(
                r"\bverify[A-Za-z0-9_]*\s*\([^)]*(?:bindingSignature|leafPublicKey|signingKeyFingerprint)",
                kc,
            )
        )

    # 7. Commit-apply or Welcome-join consumers of committedLeafSet.
    inbound_bodies = [b for b in (join_kt_body, sync_kt_body, in_code) if b is not None]
    inbound_leaf_consumers = sum(
        len(
            re.findall(
                r"\b(?:committedLeafSet|resolveCommittedLeafSet|MlsNativeCommittedLeafSetCodec)\b",
                b,
            )
        )
        for b in inbound_bodies
    )

    # 8. Commit-apply or Welcome-join directory or key-history reads.
    inbound_dir_reads = sum(
        len(
            re.findall(
                r"\b(?:loadConversationDevices|observeDirectoryKeyHistory|keyHistory|hasUnapprovedChange)\b",
                b,
            )
        )
        for b in inbound_bodies
    )

    # 9. Outgoing-only directory and key-history checkpoints in MlsDeviceLifecycleCoordinator.
    outgoing_checkpoints = 0
    for m in re.finditer(r"\bsuspend\s+fun\s+([A-Za-z0-9_]+)\b[^{]*\{", coord_code):
        fn_name = m.group(1)
        if fn_name in ("joinAcceptedEventInternal", "synchronizeAcceptedEventsLocked", "joinAcceptedEvent", "synchronizeAcceptedEvents"):
            continue
        body = extract_brace_body(coord_code[m.start() :], r"\bsuspend\s+fun\s+[A-Za-z0-9_]+\b[^{]*\{")
        if (
            body
            and re.search(r"\bloadConversationDevices\s*\(", body)
            and re.search(r"\bobserveDirectoryKeyHistory\s*\(", body)
        ):
            outgoing_checkpoints += 1

    # 10. Unit tests invoking recipient commit or Welcome entry points.
    rust_recipient_test_calls = len(
        re.findall(
            r"\b(?:process_existing_group_commit|apply_existing_group_commit|already_applied_group_commit|join_group)\s*\(",
            all_rust_test,
        )
    )
    kt_recipient_test_calls = 0
    core_data_src = root / "core/data/src"
    if core_data_src.is_dir():
        for tf in sorted(core_data_src.rglob("*Test.kt")):
            tc = mask_c_like(tf.read_text(encoding="utf-8"))
            # A *call*, not a declaration. A test fake in `MlsDeviceLifecycleCoordinatorCatchUpTest`
            # overrides `processExistingGroupCommit`, and counting `override` as an invocation would
            # credit P04-013 with a recipient test it does not have — the safe-but-false direction.
            kt_recipient_test_calls += len(
                re.findall(r"\b(?:processExistingGroupCommit|joinGroup)\s*\(", tc)
            )
            # The override itself is then removed by name: a fake implementing the interface is a
            # declaration, and counting it would credit P04-013 with a recipient test it does not have.
            kt_recipient_test_calls -= len(
                re.findall(r"\boverride\s+suspend\s+fun\s+(?:processExistingGroupCommit|joinGroup)\s*\(", tc)
            )
    recipient_test_calls = rust_recipient_test_calls + kt_recipient_test_calls

    # Auxiliary counts used by F3 / F5 / F7.
    policy_code = mask_c_like((root / RS_POLICY).read_text(encoding="utf-8"))
    m_max_group = re.search(r"\bconst\s+MAX_GROUP_LEAVES\s*:\s*usize\s*=\s*(\d+)", policy_code)
    max_group_leaves = int(m_max_group.group(1)) if m_max_group else -1

    ecls_body = extract_brace_body(life_prod, r"\bfn\s+encode_committed_leaf_set\b[^{]*\{") or ""
    m_rs_max_leaves = re.search(r"\bconst\s+MAX_LEAVES\s*:\s*usize\s*=\s*(\d+)", ecls_body)
    rs_max_leaves = int(m_rs_max_leaves.group(1)) if m_rs_max_leaves else -1
    if m_rs_max_leaves is None and re.search(
        r"\bconst\s+MAX_LEAVES\s*:\s*usize\s*=\s*crate::operational_policy::MlsOperationalConfig::max_group_leaves\(\)",
        ecls_body,
    ):
        # Bound to the group ceiling itself (P04-013 item 4); resolved below against MAX_GROUP_LEAVES.
        rs_max_leaves = -2

    leaf_kt_code = mask_c_like((root / KT_LEAF).read_text(encoding="utf-8"))
    m_kt_max_leaves = re.search(r"\bMAX_LEAVES\s*(?::\s*Int\s*)?=\s*(\d+)", leaf_kt_code)
    kt_max_leaves = int(m_kt_max_leaves.group(1)) if m_kt_max_leaves else -1

    life_binding_tests = len(
        re.findall(
            r"#[ \t]*\[test\][\s\S]*?\bfn\s+\w+\s*\(\s*\)\s*\{[^}]*\bbinding_matches_sender\s*\(",
            life_test_raw,
        )
    )
    leaf_kt_tests = len(
        re.findall(r"(?m)^\s*@Test\b", (root / KT_LEAF_TEST).read_text(encoding="utf-8"))
    )
    catch_kt_tests = len(
        re.findall(r"(?m)^\s*@Test\b", (root / KT_CATCH_TEST).read_text(encoding="utf-8"))
    )

    measured = {
        "client commit and Welcome sender-binding checks": sender_binding_checks,
        "structural predicates in parse_device_binding": pdb_predicates,
        "sender identity fields compared by binding_matches_sender": bms_fields,
        "pre-merge proposal or member inspections on StagedCommit": pre_merge_inspections,
        "recipient encode_committed_leaf_set gates": recipient_leaf_gates,
        "peer signature-key-to-fingerprint checks": peer_fp_checks,
        "commit-apply or Welcome-join consumers of committedLeafSet": inbound_leaf_consumers,
        "commit-apply or Welcome-join directory or key-history reads": inbound_dir_reads,
        "outgoing-only directory and key-history checkpoints": outgoing_checkpoints,
        "unit tests invoking recipient commit or Welcome entry points": recipient_test_calls,
    }
    aux = {
        "total_encode_committed_leaf_set_calls": total_leaf_gates,
        "own_provision_fingerprint_calls": own_fp_calls,
        "max_group_leaves": max_group_leaves,
        "rs_projection_max_leaves": max_group_leaves if rs_max_leaves == -2 else rs_max_leaves,
        "kt_projection_max_leaves": kt_max_leaves,
        "cargo_test_count": cargo_test_count,
        "lifecycle_binding_tests": life_binding_tests,
        "mls_committed_leaf_set_tests": leaf_kt_tests,
        "catchup_tests": catch_kt_tests,
    }
    return measured, aux, errs


def replay_winning_functions(mig_dir: Path) -> tuple[dict[str, tuple[str, str, str]], dict[str, str]]:
    """Replay migrations in filename order.

    Returns:
      funcs[name] = (filename, returns_clause, body)
      comments[name] = latest comment string on public.<name>
    """
    fn_re = re.compile(
        r"create\s+(?:or\s+replace\s+)?function\s+public\.([a-z0-9_]+)\s*\((.*?)\)\s*"
        r"returns\s+(.*?)\s+as\s+(\$[a-zA-Z0-9_]*\$)(.*?)\4",
        re.I | re.S,
    )
    drop_re = re.compile(r"(?im)^\s*drop\s+function\s+(?:if\s+exists\s+)?public\.([a-z0-9_]+)\b")
    comment_re = re.compile(
        r"comment\s+on\s+function\s+public\.([a-z0-9_]+)\s*\([^)]*\)\s+is\s+"
        r"((?:'(?:''|[^'])*'\s*)+);",
        re.I | re.S,
    )
    funcs: dict[str, tuple[str, str, str]] = {}
    comments: dict[str, str] = {}
    for sql_file in sorted(mig_dir.glob("*.sql")):
        text = sql_file.read_text(encoding="utf-8")
        events: list[tuple[int, str, tuple[str, ...]]] = []
        for dm in drop_re.finditer(text):
            events.append((dm.start(), "drop", (dm.group(1).lower(),)))
        for fm in fn_re.finditer(text):
            events.append(
                (
                    fm.start(),
                    "create",
                    (fm.group(1).lower(), sql_file.name, fm.group(3).strip(), fm.group(5)),
                )
            )
        events.sort(key=lambda item: item[0])
        for _, kind, payload in events:
            if kind == "drop":
                funcs.pop(payload[0], None)
                comments.pop(payload[0], None)
            else:
                fn_name, fname, ret, body = payload
                funcs[fn_name] = (fname, ret, body)
        for cm in comment_re.finditer(text):
            fn_name = cm.group(1).lower()
            parts = [
                p.replace("''", "'") for p in re.findall(r"'((?:''|[^'])*)'", cm.group(2), re.S)
            ]
            comments[fn_name] = "".join(parts)
    return funcs, comments


def parse_returns_table_cols(returns_clause: str) -> list[str]:
    m = re.search(r"table\s*\((.*)\)", returns_clause, re.I | re.S)
    if not m:
        return []
    cols: list[str] = []
    for raw in m.group(1).split(","):
        line = re.sub(r"--[^\n]*", "", raw).strip()
        if not line:
            continue
        col_m = re.match(r"([a-z0-9_]+)\b", line, re.I)
        if col_m:
            cols.append(col_m.group(1).lower())
    return cols


def check_f1_envelope_and_layout(root: Path, doc_text: str) -> list[str]:
    findings: list[str] = []
    lines = doc_text.splitlines()
    if not lines or not lines[0].startswith("# "):
        findings.append("F1: document must begin with a level-1 title")
    if f"**Box:** {BOX}" not in doc_text:
        findings.append(f"F1: missing '**Box:** {BOX}' banner")
    if DEMAND_VERBATIM not in re.sub(r"\s+", " ", doc_text):
        findings.append("F1: verbatim P04-013 demand missing or altered")
    if ACCEPTANCE_VERBATIM not in re.sub(r"\s+", " ", doc_text):
        findings.append("F1: verbatim P04-013 acceptance clause missing or altered")
    if GATE not in doc_text:
        findings.append(f"F1: document must name its guard {GATE}")
    for rel in RELATED_DOCS:
        if rel not in doc_text:
            findings.append(f"F1: missing related-authority reference {rel}")
        elif not (root / rel).is_file():
            findings.append(f"F1: cited authority file does not exist: {rel}")
    for sib in OPEN_SIBLINGS:
        if sib not in doc_text:
            findings.append(f"F1: missing companion open-box reference {sib}")

    sec_nums = [int(m.group(1)) for m in re.finditer(r"(?m)^## (\d+)\. ", doc_text)]
    if sec_nums != list(range(1, 8)):
        findings.append(f"F1: expected contiguous sections 1..7, found {sec_nums}")

    for idx, line in enumerate(lines, 1):
        if line.startswith("```"):
            findings.append(f"F1: fenced code block prohibited at line {idx}")
        if re.match(r"^\s+`", line):
            findings.append(f"F1: leading-space backtick line prohibited at line {idx}")
        if line.count("`") % 2 != 0:
            findings.append(f"F1: unbalanced backtick on line {idx}")
        if not line.startswith("|") and len(line) > 118:
            findings.append(f"F1: prose line {idx} is {len(line)} cols (> 118)")
        if re.search(r"\b(?:TODO|TBD|FIXME|XXX|HACK|placeholder)\b", line, re.I):
            findings.append(f"F1: unfinished marker on line {idx}")
    return findings


def check_f3_roadmap_bidirectional(
    root: Path, doc_text: str, actual: dict[str, int], aux: dict[str, int]
) -> list[str]:
    findings: list[str] = []
    rm_path = root / ROADMAP
    if not rm_path.is_file():
        return [f"F3: missing {ROADMAP}"]
    rm_text = rm_path.read_text(encoding="utf-8")
    rm_lines = rm_text.splitlines()

    box_idx = None
    box_state = None
    for idx, line in enumerate(rm_lines):
        m = re.match(rf"^- \[([ x~])\] \*\*{re.escape(BOX)} \[IMPL\]\*\* (.*)$", line)
        if m:
            box_idx = idx
            box_state = m.group(1)
            rest = m.group(2).strip()
            expected_rest = f"{DEMAND_VERBATIM} {ACCEPTANCE_VERBATIM}"
            if rest != expected_rest:
                findings.append(f"F3: {BOX} roadmap wording modified at line {idx + 1}")
            break
    if box_idx is None:
        return [f"F3: missing {BOX} entry in {ROADMAP}"]

    unmet_zeroes = [k for k in CLOSING_ZERO_KEYS if actual.get(k, 0) == 0]
    leaf_cap_mismatch = aux.get("rs_projection_max_leaves") != aux.get("max_group_leaves")
    preconditions_met = not unmet_zeroes and not leaf_cap_mismatch
    doc_claims_open = bool(re.search(r"left OPEN on purpose", doc_text))

    if box_state == "x" and not preconditions_met:
        reasons = list(unmet_zeroes)
        if leaf_cap_mismatch:
            reasons.append(
                f"MAX_LEAVES={aux.get('rs_projection_max_leaves')} != "
                f"MAX_GROUP_LEAVES={aux.get('max_group_leaves')}"
            )
        findings.append(
            f"F3: {BOX} is ticked [x] while closing preconditions remain unmet: {', '.join(reasons)}"
        )
    elif box_state == "~":
        findings.append(f"F3: {BOX} cannot be marked [~] N/A")
    elif preconditions_met and (box_state != "x" or doc_claims_open):
        findings.append(
            f"F3: all five {BOX} closing zeroes are now > 0 and MAX_LEAVES matches MAX_GROUP_LEAVES; "
            f"re-verify and update {DOC} and {ROADMAP} together"
        )
    elif not preconditions_met and not doc_claims_open:
        findings.append(
            f"F3: {DOC} dropped 'left OPEN on purpose' while closing preconditions remain unmet"
        )

    # Check measurement sub-bullet directly below P04-013.
    if box_idx + 1 >= len(rm_lines) or not rm_lines[box_idx + 1].startswith("  * **MEASURED "):
        findings.append(f"F3: missing MEASURED sub-bullet directly beneath {BOX}")
    else:
        note = rm_lines[box_idx + 1]
        if DOC not in note or GATE not in note:
            findings.append(f"F3: {BOX} MEASURED sub-bullet must cite both {DOC} and {GATE}")
        if box_state == " " and "left OPEN on purpose" not in note:
            findings.append(f"F3: {BOX} is [ ] so its MEASURED sub-bullet must say 'left OPEN on purpose'")

    # Companion open boxes must remain open while cited as open.
    for sib in (*OPEN_SIBLINGS, "P04-014", "P04-015"):
        sib_m = re.search(rf"(?m)^- \[([ x~])\] \*\*{re.escape(sib)}\b", rm_text)
        if not sib_m:
            findings.append(f"F3: companion box {sib} missing from {ROADMAP}")
        elif sib in OPEN_SIBLINGS and sib_m.group(1) != " ":
            findings.append(
                f"F3: companion box {sib} is now [{sib_m.group(1)}]; re-evaluate {DOC}"
            )

    # Verify §1.3 P04 row and Total row match actual box counts (P-boxes + M-gates).
    p04_states = re.findall(r"(?m)^- \[([ x~])\] \*\*P04-\d{3}[a-z]?\b", rm_text)
    p04_total = len(p04_states)
    p04_closed = sum(1 for s in p04_states if s == "x")
    p04_open = sum(1 for s in p04_states if s == " ")
    m_p04_row = re.search(r"(?m)^\|\s*P04\s*\|\s*(\d+)\s*\|\s*(\d+)\s*\|\s*(\d+)\s*\|", rm_text)
    if not m_p04_row or tuple(int(x) for x in m_p04_row.groups()) != (p04_total, p04_closed, p04_open):
        findings.append(
            f"F3: roadmap §1.3 P04 census drifted from actual ({p04_total}, {p04_closed}, {p04_open})"
        )

    all_states = re.findall(
        r"(?m)^- \[([ x~])\] \*\*(?:P\d{2}-\d{3}[a-z]?|M\d{2})\b", rm_text
    )
    na_unchecked = len(
        re.findall(
            r"(?m)^- \[ \] \*\*(?:P\d{2}-\d{3}[a-z]?|M\d{2})\b[^\n]*\*\* N/A:", rm_text
        )
    )
    tot_all = len(all_states)
    tot_closed = sum(1 for s in all_states if s == "x")
    tot_open = sum(1 for s in all_states if s == " ") - na_unchecked
    m_tot_row = re.search(
        r"(?m)^\|\s*\*\*Total\*\*\s*\|\s*\*\*(\d+)\*\*\s*\|\s*(\d+)\s*\|\s*(\d+)\s*\|",
        rm_text,
    )
    if not m_tot_row or tuple(int(x) for x in m_tot_row.groups()) != (tot_all, tot_closed, tot_open):
        findings.append(
            f"F3: roadmap §1.3 Total census drifted from actual ({tot_all}, {tot_closed}, {tot_open})"
        )
    return findings


def resolve_doc_path(raw_path: str) -> str | None:
    if raw_path in SHORT_FILE_MAP:
        return SHORT_FILE_MAP[raw_path]
    return raw_path


def check_f4_hops_and_citations(root: Path, doc_text: str) -> list[str]:
    findings: list[str] = []

    # 1. Verify §1 hop table shape and order.
    sec1_m = re.search(r"(?ms)^## 1\. .*?(?=^## 2\. )", doc_text)
    if not sec1_m:
        findings.append("F4: missing section 1")
    else:
        rows = []
        for line in sec1_m.group(0).splitlines():
            if not line.startswith("|"):
                continue
            cells = [c.strip() for c in line.strip("|").split("|")]
            if len(cells) != 5 or cells[0] in ("#", "---") or set(cells[0]) == {"-"}:
                continue
            if not cells[0].isdigit():
                findings.append(f"F4: non-numeric hop index {cells[0]!r}")
                continue
            rows.append((int(cells[0]), cells[1], cells[2], cells[3], cells[4]))
        if len(rows) != len(EXPECTED_HOPS):
            findings.append(f"F4: expected {len(EXPECTED_HOPS)} hop rows in §1, found {len(rows)}")
        else:
            for (got_n, got_t, got_site, got_v, got_g), (exp_n, exp_t, exp_file) in zip(
                rows, EXPECTED_HOPS
            ):
                if got_n != exp_n or got_t != exp_t or exp_file not in got_site:
                    findings.append(
                        f"F4: hop {exp_n} expected timing={exp_t!r} site~={exp_file!r}, "
                        f"got ({got_n}, {got_t!r}, {got_site!r})"
                    )
                if not got_v or not got_g:
                    findings.append(f"F4: hop {exp_n} has an empty verification or gap cell")

    # 2. Resolve every inline citation with strictly line-local inheritance.
    file_cache: dict[str, list[str]] = {}

    def get_lines(rel: str) -> list[str] | None:
        if rel not in file_cache:
            fp = root / rel
            if not fp.is_file():
                return None
            file_cache[rel] = fp.read_text(encoding="utf-8").splitlines()
        return file_cache[rel]

    span_re = re.compile(r"`([^`]+)`")
    full_cite_re = re.compile(
        r"([A-Za-z0-9_./-]+\.(?:rs|kt|sql|md|py)):(\d+)(?:-(\d+))?"
        r"((?:\s*,\s*\d+(?:-\d+)?)*)"
    )
    bare_cite_re = re.compile(r"(?<![A-Za-z0-9_./:-]):(\d+)(?:-(\d+))?((?:\s*,\s*\d+(?:-\d+)?)*)")
    bare_name_re = re.compile(r"\b([A-Za-z0-9_./-]+\.(?:rs|kt|sql|md|py))\b")

    def validate_range(rel: str, s_line: int, e_line: int, doc_lineno: int) -> None:
        src_lines = get_lines(rel)
        if src_lines is None:
            findings.append(f"F4: doc line {doc_lineno} cites missing file {rel}")
            return
        if s_line < 1 or e_line < s_line or e_line > len(src_lines):
            findings.append(
                f"F4: doc line {doc_lineno} cite {rel}:{s_line}-{e_line} out of bounds "
                f"(1..{len(src_lines)})"
            )
            return
        if not any(ln.strip() for ln in src_lines[s_line - 1 : e_line]):
            findings.append(f"F4: doc line {doc_lineno} cite {rel}:{s_line}-{e_line} is blank")

    def parse_extra_ranges(tail: str) -> list[tuple[int, int]]:
        out: list[tuple[int, int]] = []
        for part in tail.split(","):
            part = part.strip()
            if not part:
                continue
            rm = re.fullmatch(r"(\d+)(?:-(\d+))?", part)
            if rm:
                a = int(rm.group(1))
                b = int(rm.group(2)) if rm.group(2) else a
                out.append((a, b))
        return out

    cited_ranges: set[tuple[str, int, int]] = set()
    for doc_lineno, line in enumerate(doc_text.splitlines(), 1):
        # Inheritance is strictly line-local (reset on every physical line, except inside one
        # contiguous bullet/paragraph we only allow bare :N when a file was already named on the
        # same line or immediately preceding line of the same paragraph).
        local_file: str | None = None
        for sm in span_re.finditer(line):
            span = sm.group(1)
            matched_full = False
            for fm in full_cite_re.finditer(span):
                matched_full = True
                rel = resolve_doc_path(fm.group(1))
                assert rel is not None
                local_file = rel
                a = int(fm.group(2))
                b = int(fm.group(3)) if fm.group(3) else a
                validate_range(rel, a, b, doc_lineno)
                cited_ranges.add((rel, a, b))
                for ea, eb in parse_extra_ranges(fm.group(4)):
                    validate_range(rel, ea, eb, doc_lineno)
                    cited_ranges.add((rel, ea, eb))
            if matched_full:
                continue
            bm = bare_cite_re.search(span)
            if bm:
                if local_file is None:
                    findings.append(
                        f"F4: doc line {doc_lineno} bare cite `{span}` lacks unambiguous line-local file"
                    )
                    continue
                for bmatch in bare_cite_re.finditer(span):
                    a = int(bmatch.group(1))
                    b = int(bmatch.group(2)) if bmatch.group(2) else a
                    validate_range(local_file, a, b, doc_lineno)
                    cited_ranges.add((local_file, a, b))
                    for ea, eb in parse_extra_ranges(bmatch.group(3)):
                        validate_range(local_file, ea, eb, doc_lineno)
                        cited_ranges.add((local_file, ea, eb))
            else:
                nm = bare_name_re.fullmatch(span.strip())
                if nm:
                    local_file = resolve_doc_path(nm.group(1))

    # 3. Verify every source pin both holds in the source AND is still cited on the page.
    for rel, s_line, e_line, needle in PINS:
        src_lines = get_lines(rel)
        if src_lines is None:
            findings.append(f"F4: pinned file missing: {rel}")
            continue
        if s_line < 1 or e_line > len(src_lines):
            findings.append(
                f"F4: pin {rel}:{s_line}-{e_line} out of bounds (len={len(src_lines)})"
            )
            continue
        window = "\n".join(src_lines[s_line - 1 : e_line])
        if needle not in window:
            findings.append(
                f"F4: pin {rel}:{s_line}-{e_line} no longer holds needle {needle!r}"
            )
        if (rel, s_line, e_line) not in cited_ranges:
            findings.append(
                f"F4: document no longer cites pinned range {rel}:{s_line}"
                + (f"-{e_line}" if e_line != s_line else "")
            )
    return findings


def assert_order(body: str, needles: tuple[str, ...], label: str, findings: list[str]) -> None:
    cursor = -1
    for needle in needles:
        pos = body.find(needle, cursor + 1)
        if pos < 0:
            findings.append(f"F5: {label} missing ordered step {needle!r}")
            return
        cursor = pos


def check_f5_structural_witnesses(
    root: Path, aux: dict[str, int]
) -> list[str]:
    findings: list[str] = []
    life_prod_raw, _ = split_rust_prod_and_test((root / RS_LIFE).read_text(encoding="utf-8"))
    life_prod = mask_c_like(life_prod_raw)

    apply_body = extract_brace_body(life_prod, r"\bfn\s+apply_existing_group_commit\b[^{]*\{") or ""
    assert_order(
        apply_body,
        (
            "Sha256::digest(accepted_commit)",
            "StagedMlsStorageBackend::new",
            "process_message(&staged_provider, protocol)",
            "CredentialType::Basic",
            "binding_matches_sender(",
            "StagedCommitMessage(staged_commit)",
            "merge_staged_commit(&staged_provider, *staged_commit)",
            "max_group_leaves()",
            "confirmation_tag()",
            "encode_committed_leaf_set(&group)",
            ".flush()",
        ),
        "apply_existing_group_commit",
        findings,
    )

    join_body = extract_brace_body(life_prod, r"\bfn\s+join_group_with_mode\b[^{]*\{") or ""
    assert_order(
        join_body,
        (
            "StagedMlsStorageBackend::new",
            "StagedWelcome::new_from_welcome(",
            "staged.welcome_sender_index() != commit_sender",
            "staged.members().count()",
            "staged.welcome_sender()",
            "CredentialType::Basic",
            "binding_matches_sender(",
            "staged.into_group(&staged_provider)",
            "group_confirmation_tag != commit_confirmation_tag",
            "encode_committed_leaf_set(&group)",
            ".flush()",
        ),
        "join_group",
        findings,
    )

    replay_body = extract_brace_body(life_prod, r"\bfn\s+already_applied_group_commit\b[^{]*\{") or ""
    if ".flush(" in replay_body:
        findings.append("F5: already_applied_group_commit must not flush provider storage")
    assert_order(
        replay_body,
        (
            "max_group_leaves()",
            "if accepted_tag != group_tag",
            "CredentialType::Basic",
            "binding_matches_sender(",
            "encode_committed_leaf_set(&group)",
        ),
        "already_applied_group_commit",
        findings,
    )

    ecls_body = extract_brace_body(life_prod, r"\bfn\s+encode_committed_leaf_set\b[^{]*\{") or ""
    assert_order(
        ecls_body,
        (
            "CredentialType::Basic",
            "parse_device_binding(basic.identity())",
            "leaves.len() > MAX_LEAVES",
            ".windows(2)",
        ),
        "encode_committed_leaf_set",
        findings,
    )
    # 8 roster projections: owner bootstrap, member Add, self-update, fork readd, fork reboot,
    # Welcome join, idempotent replay, and existing-member commit apply.
    if aux.get("total_encode_committed_leaf_set_calls") != 8:
        findings.append(
            f"F5: total encode_committed_leaf_set calls drifted from 8 to "
            f"{aux.get('total_encode_committed_leaf_set_calls')}"
        )
    if aux.get("own_provision_fingerprint_calls") != 1:
        findings.append(
            f"F5: provision_device fingerprint() call count drifted from 1 to "
            f"{aux.get('own_provision_fingerprint_calls')}"
        )
    if aux.get("rs_projection_max_leaves") != 150 or aux.get("kt_projection_max_leaves") != 150:
        findings.append(
            f"F5: MAX_LEAVES projection cap changed "
            f"(rs={aux.get('rs_projection_max_leaves')}, kt={aux.get('kt_projection_max_leaves')})"
        )
    if aux.get("max_group_leaves") != 150:
        findings.append(f"F5: MAX_GROUP_LEAVES changed from 150 to {aux.get('max_group_leaves')}")

    dkp_body = extract_brace_body(life_prod, r"\bfn\s+decode_key_packages\b[^{]*\{") or ""
    assert_order(
        dkp_body,
        (
            ".validate(",
            "package.ciphersuite() != CIPHERSUITE",
            "CredentialType::Basic",
            "parse_device_binding(basic.identity())",
        ),
        "decode_key_packages",
        findings,
    )

    coord_code = mask_c_like((root / KT_COORD).read_text(encoding="utf-8"))
    join_kt = extract_brace_body(
        coord_code, r"\bsuspend\s+fun\s+joinAcceptedEventInternal\b[^{]*\{"
    ) or ""
    assert_order(
        join_kt,
        (
            "MlsNativeGroupLifecycle.Kind.Joined",
            "bindingMatchesSender(",
            "lifecycleResult.clear()",
        ),
        "joinAcceptedEventInternal",
        findings,
    )
    kt_bms = extract_brace_body(coord_code, r"\bfun\s+bindingMatchesSender\b[^{]*\{") or ""
    if not (
        "account.contentEquals(" in kt_bms
        and "device.contentEquals(" in kt_bms
        and "fingerprint.contentEquals(" not in kt_bms
    ):
        findings.append("F5: Kotlin bindingMatchesSender field comparison shape changed")

    ledger_code = mask_c_like((root / KT_LEDGER).read_text(encoding="utf-8"))
    unapproved_body = extract_brace_body(
        ledger_code, r"\bfun\s+hasUnapprovedChange\b[^{]*\{"
    ) or ""
    if "?: return false" not in unapproved_body or "current.approved[incoming.keyVersion]" not in unapproved_body:
        findings.append("F5: KeyHistoryLedger.hasUnapprovedChange TOFU or approval check moved")

    dir_src = mask_c_comments_only((root / KT_DIR).read_text(encoding="utf-8"))
    load_dir = extract_brace_body(
        dir_src, r"override\s+suspend\s+fun\s+loadDirectory\b[^{]*\{"
    ) or ""
    load_hist = extract_brace_body(
        dir_src, r"override\s+suspend\s+fun\s+loadHistory\b[^{]*\{"
    ) or ""
    dir_cols = re.findall(r'Columns\.list\((.*?)\)', load_dir, re.S)
    hist_cols = re.findall(r'Columns\.list\((.*?)\)', load_hist, re.S)
    expected_dir_cols = [
        "device_id",
        "key_version",
        "ciphersuite",
        "signing_key_fingerprint",
        "lifecycle",
        "user_id",
    ]
    expected_hist_cols = [
        "device_id",
        "key_version",
        "signing_key_fingerprint",
        "lifecycle",
        "change_kind",
        "recorded_at",
    ]
    got_dir_cols = re.findall(r'"([a-z0-9_]+)"', dir_cols[0]) if dir_cols else []
    got_hist_cols = re.findall(r'"([a-z0-9_]+)"', hist_cols[0]) if hist_cols else []
    if got_dir_cols != expected_dir_cols:
        findings.append(f"F5: loadDirectory selected columns changed to {got_dir_cols}")
    if got_hist_cols != expected_hist_cols:
        findings.append(f"F5: loadHistory selected columns changed to {got_hist_cols}")
    if '"p_leaf_public_key"' not in dir_src or '"p_binding_signature"' not in dir_src:
        findings.append("F5: registration upload of p_leaf_public_key / p_binding_signature moved")

    # Winning SQL function return shapes and bodies.
    funcs, comments = replay_winning_functions(root / MIG_DIR)
    expected_rpc_cols = {
        "get_mls_group_commit_events": [
            "receipt_id",
            "group_id",
            "epoch",
            "commit_seq",
            "claimed_prior_epoch",
            "supersedes_seq",
            # Added by 20270118131700_mls_group_commit_sequence.sql: a row named by a later
            # supersede pointer, which the client discards before decoding its Welcome.
            "superseded_by_seq",
            "commit",
            "commit_hash",
            "welcome",
            "sender_user_id",
            "sender_device_id",
            "recipient_device_ids",
            "accepted_at",
        ],
        "get_mls_conversation_devices": [
            "user_id",
            "device_id",
            "key_version",
            "ciphersuite",
            "signing_key_fingerprint",
            "lifecycle",
        ],
        "get_mls_key_packages": [
            "user_id",
            "device_id",
            "key_version",
            "ciphersuite",
            "key_package",
        ],
    }
    for rpc_name, exp_cols in expected_rpc_cols.items():
        if rpc_name not in funcs:
            findings.append(f"F5: winning SQL function public.{rpc_name} missing")
            continue
        got_cols = parse_returns_table_cols(funcs[rpc_name][1])
        if got_cols != exp_cols:
            findings.append(
                f"F5: public.{rpc_name} return columns drifted: expected {exp_cols}, got {got_cols}"
            )

    if "accept_mls_group_commit" not in funcs:
        findings.append("F5: winning public.accept_mls_group_commit missing")
    else:
        acc_body = funcs["accept_mls_group_commit"][2]
        for req in ("if p_key_packages is not null then", "p.key_package = package", "d.lifecycle = 'active'"):
            if req not in acc_body:
                findings.append(f"F5: accept_mls_group_commit missing expected predicate {req!r}")
        if re.search(r"\b(?:leaf_public_key|binding_signature|signing_key_fingerprint)\b", acc_body, re.I):
            findings.append(
                "F5: accept_mls_group_commit now inspects key/signature/fingerprint columns; update §3/§4/§6"
            )

    if "publish_mls_key_package" not in funcs:
        findings.append("F5: winning public.publish_mls_key_package missing")
    else:
        pub_body = funcs["publish_mls_key_package"][2]
        if re.search(r"\b(?:leaf_public_key|binding_signature|signing_key_fingerprint)\b", pub_body, re.I):
            findings.append(
                "F5: publish_mls_key_package now references key/signature/fingerprint; update §4/§6"
            )

    reg_comment = comments.get("register_mls_device", "")
    if REGISTER_COMMENT_QUOTE not in re.sub(r"\s+", " ", reg_comment):
        findings.append("F5: winning register_mls_device comment no longer carries quoted sentence")

    return findings


NEGATION_RE = re.compile(
    r"\b(?:no|not|never|neither|nor|none|zero|without|cannot|can't|doesn't|does\s+not|"
    r"do\s+not|fails?|refuse[sd]?|reject[sd]?|absent|omitted|skips?|unverified|"
    r"unchecked|unmet|open|until|requires?|must|before\s+P04-013|prevent[sd]?|stops?)\b",
    re.I,
)

OVERREACH_RULES: tuple[tuple[str, re.Pattern[str]], ...] = (
    (
        "box-closed-or-satisfied",
        re.compile(
            r"\bP04-013\s+(?:is\s+)?(?:closed|complete|completed|satisfied|verified\s+end[- ]to[- ]end)\b",
            re.I,
        ),
    ),
    (
        "server-verifies-ed25519-or-keypackage",
        re.compile(
            r"\b(?:server|database|postgres|delivery\s+service|sql|register_mls_device|publish_mls_key_package)"
            r"\s+(?:already\s+)?verif(?:y|ies|ied)\s+(?:the\s+)?(?:ed25519|binding|proof|keypackage)\s+signatures?\b",
            re.I,
        ),
    ),
    (
        "client-verifies-peer-fingerprint-binding",
        re.compile(
            r"\b(?:client|native|rust|kotlin|decode_key_packages|encode_committed_leaf_set)"
            r"\s+(?:already\s+)?(?:verif(?:y|ies|ied)|checks?|binds?)\s+"
            r"(?:every\s+)?peer\s+signature[- ]key[- ]to[- ]fingerprint\b",
            re.I,
        ),
    ),
    (
        "inbound-checks-directory-before-merge",
        re.compile(
            r"\b(?:commit\s+apply|welcome\s+join|joinacceptedevent|apply_existing_group_commit)"
            r"\s+(?:already\s+)?(?:verif(?:y|ies|ied)|checks?|compares?)\s+(?:the\s+)?"
            r"(?:resulting\s+)?(?:member\s+set|roster|committed\s+leaf\s+set)\s+against\s+"
            r"(?:the\s+)?(?:device\s+)?directory\b",
            re.I,
        ),
    ),
    (
        "server-forges-honest-member-commit-signature",
        re.compile(
            r"\b(?:delivery\s+service|server)\s+can\s+forge\s+(?:an?\s+)?(?:valid\s+)?"
            r"(?:ed25519\s+)?(?:commit\s+)?signature\s+(?:over\s+a\s+commit\s+)?for\s+an\s+existing\s+honest\s+(?:member|leaf)\b",
            re.I,
        ),
    ),
)


def check_f6_overreach_lint(doc_text: str) -> list[str]:
    findings: list[str] = []
    # Drop MEASURED block, §5 closing preconditions, and inline code spans before scanning sentences.
    cleaned = re.sub(r"(?ms)^MEASURED:.*?(?:\n\n|\Z)", "\n\n", doc_text)
    cleaned = re.sub(r"(?ms)^## 5\. .*?(?=^## 6\. )", "\n\n", cleaned)
    cleaned = re.sub(r"`[^`]*`", " CODE ", cleaned)
    cleaned = "\n".join(ln for ln in cleaned.splitlines() if not ln.startswith("|"))

    for sentence in re.split(r"(?<=[.!?])\s+|\n\n+", cleaned):
        s = re.sub(r"\s+", " ", sentence).strip()
        if not s:
            continue
        for rule_id, pat in OVERREACH_RULES:
            if pat.search(s) and not NEGATION_RE.search(s):
                findings.append(f"F6 ({rule_id}): un-negated overreach sentence: {s[:120]!r}")
    return findings


def check_f7_catalog_layers_and_baseline(
    root: Path, doc_text: str, aux: dict[str, int]
) -> list[str]:
    findings: list[str] = []

    # §6 live catalog corroboration.
    sec6_m = re.search(r"(?ms)^## 6\. .*?(?=^## 7\. )", doc_text)
    if not sec6_m:
        findings.append("F7: missing section 6")
    else:
        sec6 = re.sub(r"\s+", " ", sec6_m.group(0))
        if not re.search(r"\b20\d\d-\d\d-\d\d\b", sec6):
            findings.append("F7: §6 catalog corroboration missing ISO date")
        if "`select`-only" not in sec6:
            findings.append("F7: §6 must state `select`-only")
        if f"`{PROJECT_REF}`" not in sec6:
            findings.append(f"F7: §6 must name live project `{PROJECT_REF}`")
        if REGISTER_COMMENT_QUOTE not in sec6:
            findings.append("F7: §6 must quote register_mls_device comment verbatim")
        for count_tok in ("**10** columns", "**6** columns", "**5** columns", "**12** columns", "**15**"):
            if count_tok not in sec6:
                findings.append(f"F7: §6 missing live catalog count token {count_tok!r}")
        if re.search(r"\b(?:executed|ran)\s+(?:an?\s+)?(?:insert|update|delete|alter|drop)\b", sec6, re.I):
            findings.append("F7: §6 claims a mutating live query")

    # §7 layer verdicts + verbatim recorded quotes + live test counts.
    sec7_m = re.search(r"(?ms)^## 7\. .*\Z", doc_text)
    if not sec7_m:
        return findings + ["F7: missing section 7"]
    sec7 = re.sub(r"\s+", " ", sec7_m.group(0))
    if "**Layer status.**" not in sec7:
        findings.append("F7: §7 missing '**Layer status.**'")
    if "**What is deliberately not claimed.**" not in sec7:
        findings.append("F7: §7 missing '**What is deliberately not claimed.**'")

    layer_patterns = {
        "gradle": (
            r"`gradle`:\s*(?:not re-run|ran on 20\d\d-\d\d-\d\d)(?:(?!`cargo`:).)*AUDIT-398(?:(?!`cargo`:).)*2026-11-17"
            r"(?:(?!`cargo`:).)*`TOTAL 584 tests 0 failed 0 errors 0 skipped \(76 classes\)`"
        ),
        "cargo": (
            r"`cargo`:\s*(?:not re-run|ran on 20\d\d-\d\d-\d\d)(?:(?!`unit-test`:).)*"
            rf"\*\*{aux.get('cargo_test_count')}\*\*\s*`#\[test\]`"
        ),
        "unit-test": (
            r"`unit-test`:\s*ran on 20\d\d-\d\d-\d\d(?:(?!`device`:).)*`Ran (\d+) tests`, OK"
            r"(?:(?!`device`:).)*\*\*(\d+)\*\* mutation cases"
        ),
        "device": r"`device`:\s*not run(?:(?!`probe`:).)*No connected devices!",
        "probe": r"`probe`:\s*not run",
    }
    for layer, pat in layer_patterns.items():
        if not re.search(pat, sec7):
            findings.append(f"F7: §7 missing or invalid `{layer}` layer verdict")

    # Cross-check AUDIT-398 quote verbatim in handoff.
    handoff_path = root / HANDOFF
    if handoff_path.is_file():
        handoff_text = handoff_path.read_text(encoding="utf-8")
        if "TOTAL 584 tests 0 failed 0 errors 0 skipped (76 classes)" not in handoff_text:
            findings.append(f"F7: quoted AUDIT-398 summary missing from {HANDOFF}")

    # Cross-check exact test-file counts cited in §7.
    expected_test_phrases = (
        f"`MlsCommittedLeafSetTest` (**{aux.get('mls_committed_leaf_set_tests')}** tests",
        f"`MlsDeviceLifecycleCoordinatorCatchUpTest` (**{aux.get('catchup_tests')}** tests",
        f"**{aux.get('lifecycle_binding_tests')}** of them test `binding_matches_sender`",
    )
    for phrase in expected_test_phrases:
        if phrase not in sec7:
            findings.append(f"F7: §7 drifted from live test count phrase {phrase!r}")

    # Cross-check unit-test total against baseline and mutation-case count against test file.
    ut_m = re.search(layer_patterns["unit-test"], sec7)
    base_path = root / BASELINE
    if not base_path.is_file():
        findings.append(f"F7: missing {BASELINE}")
    else:
        base_text = base_path.read_text(encoding="utf-8")
        if f"| `python3 {GATE}` | 0 |" not in base_text:
            findings.append(f"F7: {BASELINE} missing table row for {GATE}")
        if ut_m:
            doc_total = int(ut_m.group(1))
            m_base_total = re.search(r"\*\*(\d+) tests\*\*", base_text)
            if not m_base_total or int(m_base_total.group(1)) != doc_total:
                findings.append(
                    f"F7: §7 unit-test total {doc_total} disagrees with {BASELINE}"
                )

    test_path = root / TEST_FILE
    if ut_m and test_path.is_file():
        doc_cases = int(ut_m.group(2))
        actual_cases = len(
            re.findall(r"(?m)^\s+def\s+test_[a-z0-9_]+\s*\(", test_path.read_text(encoding="utf-8"))
        )
        if actual_cases != doc_cases:
            findings.append(
                f"F7: §7 claims {doc_cases} mutation cases but {TEST_FILE} defines {actual_cases}"
            )

    return findings


def verify_repo(root: Path) -> tuple[list[str], dict[str, int], dict[str, int]]:
    doc_path = root / DOC
    if not doc_path.is_file():
        return [f"F1: missing document {DOC}"], {}, {}

    doc_text = doc_path.read_text(encoding="utf-8")
    findings: list[str] = []

    findings.extend(check_f1_envelope_and_layout(root, doc_text))

    doc_measured, parse_errs = parse_measured_block(doc_text)
    findings.extend(parse_errs)

    actual_measured, aux, tree_errs = compute_tree_measurements(root)
    findings.extend(tree_errs)

    if doc_measured is not None and actual_measured:
        if tuple(doc_measured.keys()) != MEASURED_KEYS:
            findings.append(
                f"F2: MEASURED key list drifted: expected {list(MEASURED_KEYS)}, "
                f"got {list(doc_measured.keys())}"
            )
        for key in MEASURED_KEYS:
            if key in doc_measured and doc_measured[key] != actual_measured[key]:
                findings.append(
                    f"F2: MEASURED {key!r} says {doc_measured[key]} but tree measures "
                    f"{actual_measured[key]}"
                )

    if actual_measured:
        findings.extend(check_f3_roadmap_bidirectional(root, doc_text, actual_measured, aux))
        findings.extend(check_f4_hops_and_citations(root, doc_text))
        findings.extend(check_f5_structural_witnesses(root, aux))
        findings.extend(check_f6_overreach_lint(doc_text))
        findings.extend(check_f7_catalog_layers_and_baseline(root, doc_text, aux))

    return findings, actual_measured, aux


def format_report(actual: dict[str, int], aux: dict[str, int]) -> str:
    lines = [f"{BOX} ({DOC}) — live source measurements:"]
    for key in MEASURED_KEYS:
        lines.append(f"  {key}={actual.get(key)}")
    for key, val in sorted(aux.items()):
        lines.append(f"  [aux] {key}={val}")
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--report", action="store_true", help="print live measurements and exit")
    args = parser.parse_args(argv)

    root = args.root.resolve()
    findings, actual, aux = verify_repo(root)
    if args.report:
        print(format_report(actual, aux))
        if findings:
            for item in findings:
                print(f"FAIL: {item}", file=sys.stderr)
            return 1
        return 0

    if findings:
        for item in findings:
            print(f"FAIL: {item}", file=sys.stderr)
        print(f"{GATE}: {len(findings)} finding(s)", file=sys.stderr)
        return 1

    summary = ", ".join(f"{k}={actual[k]}" for k in MEASURED_KEYS)
    print(f"PASS: {BOX} open-on-purpose invariants hold ({summary})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
