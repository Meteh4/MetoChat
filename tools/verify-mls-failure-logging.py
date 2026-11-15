#!/usr/bin/env python3
"""Static P03-034 guard for MLS diagnostic logging and OpenMLS feature posture."""

from __future__ import annotations

import argparse
import re
from pathlib import Path


KOTLIN_FILES = (
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsFailureDiagnostics.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/E2eeKeyManager.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/SupabaseKeyBackupRepository.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/PersistentGroupKeySessionStore.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/PersistentGroupMemberKeyPins.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/VaultEraser.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/MlsDeviceDirectorySource.kt",
    "core/data/src/androidMain/kotlin/com/metoly/metochat/core/data/e2ee/AndroidMlsFailureDiagnostics.kt",
    "core/data/src/androidMain/kotlin/com/metoly/metochat/core/data/e2ee/AndroidMlsNativeOutgoingAdapter.kt",
    "core/data/src/androidMain/kotlin/com/metoly/metochat/core/data/e2ee/AndroidMlsProviderStateReaderFactory.kt",
    "androidApp/src/debug/kotlin/com/metoly/metochat/MlsReceiveProcessDeathProbeActivity.kt",
)

# These files also contain unrelated product logging. The context pass below audits only log
# expressions whose nearby text is an MLS/E2EE failure, rather than weakening the check or attaching
# a Throwable to every ordinary conversation/sticker/download failure in those files.
MLS_CONTEXT_FILES = (
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/conversation/OfflineFirstConversationRepository.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/conversation/SealedPreviews.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/OfflineFirstMessageRepository.kt",
    "feature/chat/impl/src/commonMain/kotlin/com/metoly/metochat/feature/chat/impl/ui/ChatViewModel.kt",
)
MLS_CONTEXT_WORDS = re.compile(
    r"\b(?:MLS|E2EE|sealed|peer key|safety[- ]number|safety number)\b", re.IGNORECASE
)

# Passing a Throwable to Kermit attaches its class/message/stack to the record even when the
# lambda text is redacted. This is the primary regression P03-034 is intended to prevent.
RAW_THROWABLE_LOG = re.compile(
    r"\blog\.[a-zA-Z]+\(\s*(?:error|failure|cancelled|discardError|throwable|exception|cause|it|e)\s*\)"
)
RAW_THROWABLE_DETAIL = re.compile(
    r"(?:javaClass\.(?:name|simpleName)|::class\.simpleName|\b(?:error|failure|cancelled)\.message|mlsDiagnostic\s*\()"
)

# Failure records must carry one allow-listed code. Sizes, outcomes, and bounded identifiers are
# permitted; serialized bytes, plaintext, and secret values are not.
FAILURE_WORDS = re.compile(
    r"\b(?:failed|failure|refused|unavailable|mismatch|cancelled|malformed|pending|exception|could not|returned false)\b",
    re.IGNORECASE,
)
SENSITIVE_LOG_VALUE = re.compile(
    r"(?:plaintext|ciphertext|serialized(?:GroupState|State|Message)|groupState|epochSecret|privateKey|recoverySecret|secretBytes)\s*=\s*\$\{",
    re.IGNORECASE,
)

FORBIDDEN_OPENMLS_FEATURES = re.compile(
    r"(?:crypto-debug|content-debug|unchecked-conversions|test-utils|all-ciphersuites|generate-kats|"
    r"backtrace|draft-ietf-mls-pq-ciphersuites|extensions-draft|virtual-clients-draft|"
    r"targeted-messages-draft|sqlite-provider|libcrux-provider|0-8-1-storage-format|"
    r"migration-import|js-test|\bjs\b|clonable)"
)


def fail(message: str) -> None:
    raise SystemExit(f"FAIL: {message}")


def check_kotlin(root: Path) -> None:
    for relative in KOTLIN_FILES:
        path = root / relative
        if not path.is_file():
            fail(f"missing audited file: {relative}")
        text = path.read_text(encoding="utf-8")
        lines = text.splitlines()

        match = RAW_THROWABLE_LOG.search(text)
        if match:
            line = text.count("\n", 0, match.start()) + 1
            fail(f"{relative}:{line}: Kermit must not receive a raw Throwable")
        match = RAW_THROWABLE_DETAIL.search(text)
        if match:
            line = text.count("\n", 0, match.start()) + 1
            fail(f"{relative}:{line}: exception class/message detail may not enter MLS diagnostics")

        for index, line in enumerate(lines):
            if "log." in line and SENSITIVE_LOG_VALUE.search(line):
                fail(f"{relative}:{index + 1}: sensitive value interpolation in a log expression")

            if "log." in line and FAILURE_WORDS.search(line):
                window = "\n".join(lines[index : index + 7])
                if "code=" not in window:
                    fail(f"{relative}:{index + 1}: failure log has no typed code")


def check_context_kotlin(root: Path) -> None:
    for relative in MLS_CONTEXT_FILES:
        path = root / relative
        if not path.is_file():
            fail(f"missing MLS-context file: {relative}")
        lines = path.read_text(encoding="utf-8").splitlines()
        for index, line in enumerate(lines):
            if "log." not in line:
                continue
            end = index
            while end + 1 < len(lines) and "}" not in lines[end]:
                end += 1
            expression = "\n".join(lines[index : end + 1])
            if not MLS_CONTEXT_WORDS.search(expression):
                continue
            match = RAW_THROWABLE_LOG.search(expression)
            if match:
                fail(f"{relative}:{index + 1}: Kermit must not receive a raw Throwable in MLS context")
            if RAW_THROWABLE_DETAIL.search(expression):
                fail(f"{relative}:{index + 1}: exception detail may not enter MLS diagnostics")
            if SENSITIVE_LOG_VALUE.search(expression):
                fail(f"{relative}:{index + 1}: sensitive value interpolation in an MLS log expression")
            if FAILURE_WORDS.search(expression) and "code=" not in expression:
                fail(f"{relative}:{index + 1}: MLS/E2EE failure log has no typed code")


def check_feature_posture(root: Path) -> None:
    cargo = (root / "native/mls-core/Cargo.toml").read_text(encoding="utf-8")
    if not re.search(r"^default\s*=\s*\[\s*\]\s*$", cargo, re.MULTILINE):
        fail("native/mls-core/Cargo.toml must keep the default feature set empty")
    if not re.search(r"openmls\s*=\s*\{[^\n]*default-features\s*=\s*false", cargo):
        fail("OpenMLS must disable default features")

    # Only inspect the manifest's dependency/feature declarations here. The full resolved graph is
    # checked by native/mls-core/validate.sh; this guard keeps a forbidden feature out of source.
    for line_number, line in enumerate(cargo.splitlines(), start=1):
        if "features" in line and FORBIDDEN_OPENMLS_FEATURES.search(line):
            fail(f"native/mls-core/Cargo.toml:{line_number}: forbidden OpenMLS feature")

    native_root = root / "native/mls-core/src"
    native = (native_root / "lib.rs").read_text(encoding="utf-8")
    if "pub(crate) fn native_mls_diag(stage: &'static str)" not in native:
        fail("native MLS diagnostic helper must accept only a static stage")
    for path in native_root.rglob("*.rs"):
        text = path.read_text(encoding="utf-8")
        if re.search(r"\b(?:println!|eprintln!|dbg!)", text):
            fail(f"{path.relative_to(root)}: native MLS source contains an unrestricted console diagnostic")
        for match in re.finditer(r"native_mls_diag\(([^)]*)\)", text):
            argument = match.group(1).strip()
            if argument.startswith("_") or argument == "stage" or argument.startswith("stage:"):
                continue
            if not (argument.startswith('"') and argument.endswith('"')):
                fail(f"{path.relative_to(root)}: native MLS diagnostic stage is not a string literal")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    args = parser.parse_args()
    root = args.root.resolve()
    check_kotlin(root)
    check_context_kotlin(root)
    check_feature_posture(root)
    print(
        "PASS: P03-034 MLS logging audit "
        f"({len(KOTLIN_FILES) + len(MLS_CONTEXT_FILES)} Kotlin files; "
        f"{len(MLS_CONTEXT_FILES)} mixed-context files scoped)"
    )
    print("PASS: default OpenMLS features disabled and static native diagnostic boundary present")


if __name__ == "__main__":
    main()
