# OpenMLS host spike — P00-083 procedure

**Purpose:** produce the evidence P00-083 actually asks for — the *exact resolved crate versions*, the
*pinned toolchain*, the *enabled feature graph*, and the *advisory status* — in a disposable directory
outside this repository.

**Status:** P00-083 **executed and evidence recorded** (2026-11-09). Evidence set: `EV-2026-11-09-P00-083-macos`. Build succeeded on pinned Rust 1.91.0, feature allowlist assertion passed, and advisory check captured. See §6. Roadmap **P00-083 is closed** with this identifier; the resolved lockfile it produced unblocks **P00-116** (license re-verification at resolved versions). Artefacts remain owner-held under `~/MetoChatEvidence/` and were not read by the agent.

## 0. Safety and scope

- The spike lives **outside** the repository. No `Cargo.toml`, `Cargo.lock`, or Rust source is added to
  MetoChat by this procedure, and no Gradle file changes. Creating the real core crate is **P03-086**,
  which is still open.
- No production write, no deployment, no Supabase change.
- Nothing here is a passed test. It is an owner-run manual procedure; the owner records the result.
- Do not paste secrets. The outputs requested below contain crate names and versions only.

## 1. What the 2026-11-09 attempt established

The owner ran the four commands from the M00 briefing at the repository root
(`/Users/bordo/AndroidStudioProjects/MetoChat`) and reported:

```
rustc 1.99.1 (58cf8f9c3 2026-10-13) (Homebrew)
cargo 1.99.1 (5f94df478 2026-08-27) (Homebrew)
could not find `Cargo.toml` in `/Users/bordo/AndroidStudioProjects/MetoChat` or any parent directory
error: no such command: `audit`
```

Three findings, none of which is an owner error:

| Observation | Meaning |
| --- | --- |
| No `Cargo.toml` at the repo root | **The briefing's instructions were wrong.** This repository contains no Rust project — zero tracked `.rs`, `Cargo.toml`, `Cargo.lock`, or `rust-toolchain.toml` files, and no cargo/NDK wiring in any Gradle file. The 2026-11-08 host build happened in a spike directory elsewhere. The commands must be run **there**, not here. |
| `1.99.1 … (Homebrew)` | The toolchain in use is **not** the pinned `1.91.0`, and it is Homebrew's `rust` formula, not a rustup proxy. See §2 — this silently defeats a pin file. |
| `no such command: audit` | `cargo-audit` is not installed. The advisory half of the acceptance is **untouched**, not clean. |

**Correction to the record.** The M00 briefing called P00-083 "the cheapest unblock in the whole
phase" on the grounds that "the build already succeeded; only the recorded versions and advisory check
are missing". That understated the work: the successful build ran on an unpinned, floating toolchain,
so "build the core **with the pinned toolchain**" is still unmet, and the environment needs setup
before any evidence can be captured. The briefing has been corrected.

## 2. Toolchain: Homebrew `rust` ignores the pin

ADR 0076 pins Rust `1.91.0` and states that MSRV is a floor, not a licence to float. Verified upstream
at tag `v0.9.2`: the OpenMLS workspace root declares `rust-version = "1.91.0"` and `resolver = "2"`.

The trap: **`rust-toolchain.toml` is a rustup feature.** rustup ships `cargo`/`rustc` as proxies that
read the file and dispatch to the selected toolchain. Homebrew's **`rust` formula** installs real
binaries, not proxies, so it ignores both `rust-toolchain.toml` and `RUSTUP_TOOLCHAIN`. Adding a pin
file alone would therefore change nothing on this machine, and the build would keep reporting 1.99.1
while appearing pinned.

The `(Homebrew)` build marker in the owner's output identifies the `rust` formula. A rustup-managed
toolchain reports a plain version string with no vendor marker.

Note the distinction: Homebrew's **`rustup` formula** (keg-only, `/opt/homebrew/opt/rustup/bin`) *does*
honour the pin, because those binaries are rustup's own proxies. Either install route below is fine;
what matters is which `cargo` wins on `PATH`.

**Option 1** is the rustup.rs installer, which puts its proxies in `~/.cargo/bin`; **option 2** is
Homebrew's `rustup` formula (keg-only — *not* the `rust` formula). Run one option, not both. The blocks in
this runbook have **no comments on purpose**: interactive zsh treats a pasted `#` as an argument, so the
command aborts instead of running (see AUDIT-080).

Option 1:

```bash
curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh
```

Option 2:

```bash
brew install rustup
rustup-init -y --default-toolchain 1.91.0 --profile minimal
```

Then make sure the proxy wins, and **verify rather than assume**:

Put the proxy directory first on `PATH`. Which line that is depends on the install route you chose:
`export PATH="$HOME/.cargo/bin:$PATH"` for the rustup.rs layout, or
`export PATH="/opt/homebrew/opt/rustup/bin:$PATH"` for the Homebrew `rustup` layout.

Then install the pinned toolchain and check the result. `which cargo` must print a **rustup proxy path, not
`/opt/homebrew/bin/cargo`**, and `cargo --version` must print **1.91.0** with **no `(Homebrew)`** in it:

```bash
export PATH="$HOME/.cargo/bin:$PATH"
rustup toolchain install 1.91.0 --profile minimal
which cargo
cargo --version
```

If `cargo --version` still prints `(Homebrew)`, stop: the pin is not in effect and any build result
would be evidence about the wrong toolchain. Leave Homebrew's `rust` installed if other work needs it;
only the `PATH` order matters.

## 3. The spike

Create a throwaway directory **outside** the repository:

```bash
mkdir -p ~/MetoChatEvidence/spikes/openmls-host-0.9.2
cd ~/MetoChatEvidence/spikes/openmls-host-0.9.2
```

`rust-toolchain.toml`:

```toml
[toolchain]
channel = "1.91.0"
profile = "minimal"
```

`Cargo.toml` — exact pins, no caret ranges, matching the ADR 0064 allowlist:

```toml
[package]
name = "metochat-mls-spike"
version = "0.0.0"
edition = "2021"
publish = false

[dependencies]
openmls = { version = "=0.9.2", default-features = false, features = ["fork-resolution"] }
openmls_traits = "=0.6.0"
openmls_rust_crypto = "=0.6.0"
openmls_basic_credential = { version = "=0.6.0", default-features = false }
```

Two notes on this manifest, both verified against the `v0.9.2` manifests:

- `openmls` declares **no `default` feature** at that tag, so `default-features = false` is explicit
  rather than load-bearing. It is kept so the intent survives an upstream change.
- `openmls_basic_credential` must be requested **without** `clonable`. §4 explains why this specific
  feature needs its own assertion.

A `src/main.rs` is enough to force a real build of the dependency graph:

```rust
fn main() {
    println!("openmls host spike");
}
```

Build and capture:

`cargo --version` is expected to print **1.91.0** with no `(Homebrew)`; the rest is recorded as-is:

```bash
cargo --version
rustc --version
cargo build
cargo tree -e features --depth 1
grep -A 2 '^name = "openmls"' Cargo.lock
```

`cargo build` failing is a legitimate result — record the error and stop. Do not relax a pin or enable
a feature to make it compile; that would produce evidence about a configuration MetoChat will not ship.

## 4. Feature allowlist assertion

ADR 0064 requires the allowlist to be asserted against the **resolved graph**, because Cargo features
are additive across the graph. Capture the full feature set:

```bash
cargo tree -e features --prefix none | sort -u > features.txt
```

Then assert that none of the forbidden features appears. The pattern is anchored to the
`feature "<name>"` form that `cargo tree -e features` emits, **not** to a bare word:

```bash
if grep -nE 'feature "(crypto-debug|content-debug|unchecked-conversions|test-utils|all-ciphersuites|generate-kats|backtrace|draft-ietf-mls-pq-ciphersuites|extensions-draft|extensions-draft-test-dependencies|virtual-clients-draft|virtual-clients-draft-test-dependencies|targeted-messages-draft|targeted-messages-draft-test-dependencies|sqlite-provider|libcrux-provider|0-8-1-storage-format|migration-import|js|js-test|clonable)"' features.txt; then
  echo "FAIL: forbidden feature present in the resolved graph"
else
  echo "OK: no forbidden feature in the resolved graph"
fi
```

**Why the anchor matters.** A bare-word grep would match crate lines as well as feature lines. Several
forbidden feature names are also legitimate crate names — `backtrace` is an ordinary transitive
dependency of error-handling crates, and `rand`/`serde_json` arrive the same way. Matching
`feature "backtrace"` asks whether the *feature* is enabled; matching `backtrace` would report a false
violation on a clean graph and train the reader to ignore the check. The quoted form also makes `js`
safe to include, since it can no longer match an unrelated substring.

Sanity-check the assertion before trusting it — append a known-bad line and confirm it fires:

```bash
cp features.txt /tmp/features-probe.txt
echo 'openmls_basic_credential feature "clonable"' >> /tmp/features-probe.txt
grep -cE 'feature "(clonable|crypto-debug|test-utils)"' /tmp/features-probe.txt
```

A check that cannot fail is not evidence. If the probe returns `0`, the pattern is wrong.

### Why `clonable` gets its own check

ADR 0076 requires `openmls_basic_credential`'s `clonable` feature to stay disabled so credential key
material is not casually duplicated. Verified in the `v0.9.2` source, this is not hypothetical:

- `basic_credential/src/lib.rs` gates `Clone` on the feature:
  `#[cfg_attr(feature = "clonable", derive(Clone))]` on `SignatureKeyPair`, whose first field is the
  **private** key (`private: SecretVLBytes`). Enabling `clonable` makes the private signing key `Clone`.
- `openmls/Cargo.toml` declares its optional dependency as
  `openmls_basic_credential = { workspace = true, optional = true, features = ["clonable", "test-utils"] }`.
  So **openmls itself force-enables `clonable`** whenever that optional dependency is activated.
- The only feature that activates it is `openmls/test-utils` (via `dep:openmls_basic_credential`).

The consequence: `clonable` is off in the intended configuration, but enabling `openmls/test-utils`
anywhere in the graph — including from a dev-dependency or a transitive crate — unified onto the same
`openmls_basic_credential` would silently make private keys clonable. Checking `openmls`'s own feature
list is **not sufficient**; the assertion must look at `openmls_basic_credential` in the resolved graph:

```bash
cargo tree -e features -i openmls_basic_credential
```

Expected: no `clonable` and no `test-utils` line. This is the concrete instance of the additive-feature
hazard ADR 0064 warned about, and it is the reason the check is written against the graph rather than
against the manifest.

## 5. Advisory check

`cargo-audit` is a separate tool; the 2026-11-09 attempt showed it is not installed.

```bash
cargo install cargo-audit --locked
cargo audit
```

`cargo audit` reads `Cargo.lock`, so it must run in the spike directory after the build resolved the
graph. Record the advisory IDs and affected versions, or record explicitly that none were reported.
"Not installed" is **not** "no advisories" — if the install fails, the advisory half of P00-083 stays
open.

Installing `cargo-audit` puts a binary in the owner's toolchain. It adds no dependency to MetoChat.

## 6. What to report back

| Item | Why it is required |
| --- | --- |
| `cargo --version` / `rustc --version` from the spike dir | Proves the **pinned** toolchain was used; must show `1.91.0` without `(Homebrew)` |
| `cargo build` result | Success, or the exact failure |
| `grep -A 2 '^name = "openmls"' Cargo.lock` | Proves the resolved version is exactly `0.9.2` |
| `cargo tree -e features --depth 1` | The resolved direct graph |
| §4 assertion output | Proves the allowlist holds in the **resolved** graph, including `clonable` |
| `cargo audit` output | The advisory half of the acceptance |

Store the artefacts under `~/MetoChatEvidence/` per `docs/qa/manual-evidence-workflow.md`, assign
`EV-<date>-P00-083-macos`, and report the identifier plus `PASS` / `FAIL` / `BLOCKED`. Only the
identifier and the result enter this repository.

**What this closes, and what it does not.** A clean run satisfies P00-083 for the **host** only. It does
not establish Android cross-compilation (**P00-040**), the iOS XCFramework (**P00-041**), the desktop
native library per OS/architecture (**P00-085**), or the FFI secret/panic boundary (**P00-084**). Those
remain separate owner procedures, and **P00-047** (the MLS feasibility GO) needs the whole chain.

## 7. Boundary

This runbook is a procedure, not a result. Nothing in it has been executed by the agent: the sandbox
has no Rust toolchain, and builds are owner-run by the standing delivery rule. The upstream facts in
§2 and §4 were read from the `v0.9.2` manifests and source, which is static reading — not a build, not
a resolved lockfile, and not owner acceptance.
