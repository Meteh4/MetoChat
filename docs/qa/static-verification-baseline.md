# Static verification baseline — what runs, what passes, and why one check is red

**Measured:** 2026-11-09, repository root, sandbox toolchain (Python 3.11; no JDK/Gradle/Xcode run).
**Task:** P00-105.
**Scope:** the repository's toolchain-free verifiers. **None of this is a build, a device test, a
cryptographic test, or a deployment.** Owner-run Gradle/Xcode/device procedures are separate and
remain open.

---

## 1. Why this document exists

The repository has nine separate verifier entry points and no aggregate runner. Nothing recorded
which of them actually pass, so a red check could sit unnoticed — or worse, be assumed broken and
ignored. Two problems were found by running all of them and reading the failures:

1. `scripts/verify-chat-encryption-ui.sh` was **failing on stale assertions**, not on a security
   regression (§3).
2. `tools/verify-room-schemas.py` fails **correctly** and must not be "fixed" (§4).

## 2. Measured baseline

Exit codes measured directly, not through a pipe (see §5 on that measurement trap).

| Command | Exit | Meaning |
| --- | --- | --- |
| `python3 scripts/verify-app-icons.py` | 0 | Android/iOS/desktop/Play icon structure OK |
| `python3 scripts/verify-compose-resources.py` | 0 | 1379 XML values; no iOS bundle checked |
| `python3 tools/design-system-reuse-check.py` | 0 | No new Material widgets; 25 files of known debt |
| `python3 tools/verify-storage-erasure.py` | 0 | Ratchet holds: 3 known-unsafe baselined, no new offender |
| `python3 tools/verify-product-claims.py` | 0 | 15 rules, 12 locales + README, §6a disclosure present |
| `bash scripts/verify-chat-encryption-ui.sh` | 0 | **Repaired under P00-105** (§3) |
| `bash scripts/verify-rich-push.sh` | 0 | ADR 0050 wiring/trust-boundary structure |
| `bash scripts/verify-widgets.sh` | 0 | ADR 0049 structure |
| `python3 -m unittest discover -s tools -p 'test_*.py'` | 0 | **51 tests** |
| `python3 -m unittest discover -s scripts/tests -p 'test_*.py'` | 0 | **15 tests** |
| `python3 tools/verify-room-schemas.py` | **1** | **Expected — see §4. Not a defect.** |

Every verifier above is structural. A green row means the static property holds, never that the
feature works on a device.

## 3. The chat-encryption gate was red for the wrong reason — repaired

`scripts/verify-chat-encryption-ui.sh` failed 2 of its 4 tests. Both failures were **stale
assertions left behind by a refactor**, not a weakening of the encryption indicator:

| Assertion expected | Current source | Verdict |
| --- | --- | --- |
| `isEncrypted = state.isEncrypted` | `isEncrypted = securityUi.isEncrypted` | Holder extracted to a collected UI state |
| `else if (!state.isUnavailable)` | `else if (!availabilityUi.isUnavailable)` | Same rename |

`securityUi` and `availabilityUi` are real collected holders (`ChatScreen.kt:980–981`). The security
intent was verified intact before touching the test: the lock is still gated on `isEncrypted` in
`ChatTopBar.kt:412`, the forbidden `isVerified`-driven wiring is absent, `directSecurity?.attention()`
is still present, and `chat_e2ee_unverified` does not appear.

The assertions now accept **any holder name** while still requiring the flag to originate from an
`isEncrypted` property and never from the local verification record.

**Why this mattered:** a security gate that is permanently red trains people to ignore it. That is
worse than no gate, because it also hides the next real failure.

**The repair is not a rubber stamp — proven by mutation.** On a scratch copy of the module:

| Mutation | Result |
| --- | --- |
| `isEncrypted = securityUi.isVerified` (lock driven by the verification record) | **exit 1** |
| `if (securityAttention != null)` → `if (false)` (key-change interrupt removed) | **exit 1** |
| Unmutated control copy | **exit 0** |

Both regressions the tests were written to catch are still caught.

## 4. `verify-room-schemas.py` is red on purpose — do not "fix" it

It reports 21 missing exports (versions 1–21); `--current-only` reports 1 (version 21).
`core/database/schemas/` contains **only `README.md`**, and that README states plainly:

> **Status: no schema JSON is committed.** This README is not a schema export. Do not create JSON
> or identity hashes by hand: Room uses the generated schema to validate database upgrades.

So exit 1 is the check doing its job. The exports are **compiler-produced** and require the owner's
JDK/Gradle/Android SDK toolchain:

```bash
./gradlew :core:database:kspKotlinJvm
git add core/database/schemas
python3 tools/verify-room-schemas.py --current-only
```

A current-source build exports **21.json only**; it does not recreate 1–20. The full-history run must
remain a release gate until real historical exports are recovered from a trusted artifact or from
builds at the exact commits where each version was current.

**Forbidden shortcuts:** hand-writing JSON, editing `database.version`/`identityHash`, re-running
today's entities under an older version number, or relaxing the check to make CI green. Any of those
would produce invalid migration references while appearing to pass. This is an **owner action**, not
an agent task, and it is not closed by this document.

## 5. A measurement trap worth recording

The first sweep printed `exit=0` for the failing Room check. The harness read `$?` **after piping
through `tail`**, so it captured `tail`'s status, not Python's. Capturing output into a variable first
and reading `$?` immediately exposed the real `exit=1`.

If a future audit reports "all checks pass", verify how the exit code was captured before believing
it. The same class of error silently produced a clean bill for the SQL parse harness in an earlier
turn.

## 6. Repository hygiene

`tools/__pycache__/design-system-reuse-check.cpython-311.pyc` was **tracked in Git** despite
`__pycache__/` being listed in `.gitignore` — ignore rules do not apply to already-tracked paths. It
was untracked with `git rm --cached` (file left on disk). No other bytecode or build output is
tracked. `gradle/wrapper/gradle-wrapper.jar` remains tracked deliberately: it is the standard Gradle
wrapper convention, not incidental output.

## 7. Running everything

No aggregate runner or CI job was added; the constraint that the owner runs all builds and tests is
unchanged. To reproduce this baseline:

```bash
for f in scripts/verify-app-icons.py scripts/verify-compose-resources.py \
         tools/design-system-reuse-check.py tools/verify-storage-erasure.py \
         tools/verify-product-claims.py; do
  out=$(python3 "$f" 2>&1); code=$?; printf '%-42s exit=%s\n' "$f" "$code"
done
for f in scripts/verify-chat-encryption-ui.sh scripts/verify-rich-push.sh scripts/verify-widgets.sh; do
  out=$(bash "$f" 2>&1); code=$?; printf '%-42s exit=%s\n' "$f" "$code"
done
python3 -m unittest discover -s tools -p 'test_*.py'
python3 -m unittest discover -s scripts/tests -p 'test_*.py'
# Expected to fail until the owner exports Room schemas (§4):
python3 tools/verify-room-schemas.py
```

`--ios`/`--bundle` variants of the resource check additionally need an Xcode build and are **not**
covered by this baseline.
