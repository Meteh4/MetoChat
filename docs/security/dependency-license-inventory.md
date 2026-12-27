# E2EE dependency and license inventory

> **Superseded in part (ADR 0087, 2026-12-27).** The MLS/OpenMLS stack inventoried in §2 was never integrated into the shipped client and was removed as a plan: **no cryptographic protocol dependency (OpenMLS, libsignal, matrix-sdk-crypto, cryptography-kotlin) is used by this repository today.** §1's platform rows (Keystore/Keychain work only for session-token storage now) and §2/§2.1a/§2.1b remain as the dated record of the selection that was abandoned; do not treat any candidate below as a current dependency or license obligation of shipped artifacts.


- **Roadmap task:** P00-019
- **Date:** 2026-11-08
- **Status:** Selection recorded — the owner selected MLS via **OpenMLS 0.9.2** on 2026-11-08 (P00-010). libsignal remains owner NO-GO. No dependency has been added or upgraded by this document.
- **Decision gates:** P00-009 (NO-GO recorded), P00-010 (decided), P00-011/P00-012 (project license, open), P00-051 (PQ posture, open), P00-053 (decided), P00-075/P00-078/P00-079 (parameters, storage, FFI, open)

This inventory records exact candidate versions observed from upstream GitHub metadata on 2026-11-08. It is not a legal opinion, not a build result, and not evidence that a candidate works on MetoChat's Android/iOS targets. The owner must approve license/distribution posture before any protocol dependency is integrated.

## 1. Current cryptographic/persistence components already in the repository

| Component | Exact version | Source | License | Maintenance observation | Supported targets in this repo | Unresolved restrictions |
| --- | --- | --- | --- | --- | --- | --- |
| `dev.whyoleg.cryptography:cryptography-*` | `0.6.0` | https://github.com/whyoleg/cryptography-kotlin/releases/tag/0.6.0 | Apache-2.0 | Upstream release 2026-04-02; repository pushed 2026-10-31 | KMP; current ADR 0048 uses JDK/Conscrypt on Android and CryptoKit on iOS | Primitives only. It is not Signal Protocol, MLS, or a complete secure-messaging protocol. |
| Android Keystore / Android platform security APIs | Platform API; repo `android-minSdk = 24`, `android-targetSdk = 37` | https://developer.android.com/privacy-and-security/keystore | Platform SDK terms | Maintained by Android platform | Android | Hardware-backed/non-exportable behavior varies by device and must be manually verified. |
| iOS Keychain / Security framework / Secure Enclave where available | Platform API; repo iOS deployment target `18.2` | https://developer.apple.com/documentation/security | Apple SDK terms | Maintained by Apple platform | iOS app/extensions | Accessibility, Keychain sharing groups, extension access, and first-unlock behavior must be manually verified. |
| AndroidX Room 3 | `3.0.3` | `gradle/libs.versions.toml` | Apache-2.0 (AndroidX) | Version catalog current entry | KMP Room 3 with bundled SQLite driver | Room is not encrypted merely because keys are in Keystore/Keychain. |
| AndroidX SQLite bundled driver | `2.7.1` | `gradle/libs.versions.toml` | Apache-2.0 (AndroidX); SQLite itself public domain | Version catalog current entry | KMP bundled SQLite | Local database encryption requires a separate explicit design. |
| supabase-kt | `3.8.0` | `gradle/libs.versions.toml`; https://github.com/supabase-community/supabase-kt | Apache-2.0 (verify at exact release before distribution) | Version catalog current entry | Android/iOS/JVM clients | Backend client only; does not provide E2EE protocol security. |

## 2. Selected protocol stack and rejected alternatives

| Candidate | Exact version observed | Source | License | Maintenance observation | Supported targets claimed by upstream | Unresolved restrictions / decision needed |
| --- | --- | --- | --- | --- | --- | --- |
| `signalapp/libsignal` | `v0.106.2` | https://github.com/signalapp/libsignal/releases/tag/v0.106.2 | AGPL-3.0 | Release 2026-11-05; repository pushed 2026-11-05 | Rust core with Java, Swift, TypeScript bindings; Android/iOS used by Signal clients | **OWNER NO-GO 2026-11-08.** Do not add. AGPL/distribution obligations and upstream unsupported-external-use posture were rejected as project risk. This is not a legal opinion. |
| `openmls/openmls` | crate/tag `0.9.2` (`v0.9.2`; GitHub latest-release object still showed `openmls-v0.9.0`) | https://github.com/openmls/openmls/tree/v0.9.2 | MIT | Repository pushed 2026-11-05; tag `v0.9.2` observed; known advisories patched by 0.9.2 | Rust MLS implementation; upstream README says Android/iOS targets are built on CI but not tested; project-owned FFI/binding validation required | **SELECTED by the owner on 2026-11-08 (P00-010).** RFC 9420; independent SRLabs audit of the library only. Still open: ciphersuite/credential (P00-075), storage provider (P00-078), FFI toolchain (P00-079), owner mobile feasibility (P00-040/P00-041/P00-083). Not integrated. |
| `awslabs/mls-rs` | tag `0.57.0` (no GitHub latest-release object returned) | https://github.com/awslabs/mls-rs/tags | Apache-2.0 OR MIT | Repository pushed 2026-11-08 | Rust MLS implementation; mobile FFI/binding path requires validation | Alternative MLS candidate. Upstream does not claim a full third-party security audit; assurance is lower unless separately reviewed. Do not treat absence of a latest-release object as absence of tags. |
| `wireapp/core-crypto` | `v11.0.0` | https://github.com/wireapp/core-crypto/releases/tag/v11.0.0 | GPL-3.0 | Release 2026-10-30; repository pushed 2026-11-06 | Rust core with mobile-oriented bindings used by Wire | Not recommended under the owner's current copyleft-avoidance direction. GPL/distribution decision would be required; not a drop-in Signal DM replacement. |
| `matrix-org/matrix-rust-sdk` / `matrix-sdk-crypto` | `matrix-sdk-0.19.1`; `matrix-sdk-crypto` crate version `0.19.1` observed | https://github.com/matrix-org/matrix-rust-sdk/releases/tag/matrix-sdk-0.19.1 | Apache-2.0 | Release 2026-09-18; repository pushed 2026-11-06 | Rust SDK with Kotlin/Swift binding paths; upstream says production-ready and used by Element X iOS/Android | **Secondary candidate.** `matrix-sdk-crypto` is a no-network-IO encryption state machine, but Matrix-shaped event/device semantics, Olm/Megolm limits, and recent advisories require explicit review. |
| `matrix-org/vodozemac` | `0.11.2` | https://github.com/matrix-org/vodozemac/releases/tag/0.11.2 | Apache-2.0 | Release 2026-11-05; repository pushed 2026-11-05 | Rust Olm/Megolm ratchets used by Matrix; old official `vodozemac-bindings` repository is marked unmaintained | Lower-level candidate, not a complete messaging product. Least Authority audit exists, but Megolm by itself lacks post-compromise security and requires application-level rotation/session limits. |

### 2.1. Exact OpenMLS crate set observed at tag `v0.9.2`

Versions below were read from the crate manifests in the `v0.9.2` tag on 2026-11-08. They are the intended pin set, not a resolved lockfile; the owner must record the actual resolved graph after P00-083.

| Crate | Version | License | Role in MetoChat | Status |
| --- | --- | --- | --- | --- |
| `openmls` | `0.9.2` | MIT | MLS protocol core | Selected; pin exactly (`=0.9.2`) |
| `openmls_traits` | `0.6.0` | MIT | Crypto/storage provider traits | Required |
| `openmls_rust_crypto` | `0.6.0` | MIT | Default RustCrypto provider | Candidate provider; P00-075 |
| `openmls_basic_credential` | `0.6.0` | MIT | Basic credential type | Candidate credential; P00-075 |
| `openmls_memory_storage` | `0.6.0` | MIT | Reference storage | **Not** production persistence; volatile |
| `openmls_sqlite_storage` | `0.3.0` | MIT | SQLite storage provider | **Not a production dependency** (P00-078 decided). Disposable feasibility spike only. |
| `openmls_libcrux_crypto` | `0.4.0` | MIT (verify at pin) | Alternative provider | Not selected by default |

Workspace metadata at that tag declares `rust-version = "1.91.0"`. Notable transitive dependencies of the RustCrypto provider include `hpke-rs`, `sha2`, `aes-gcm`, `chacha20poly1305`, `hmac`, `hkdf`, `ed25519-dalek`, `p256`/`p384`, `rand_core`/`rand_chacha`, and `ml-dsa`; `openmls_sqlite_storage` adds `rusqlite` (bundled SQLite) and `refinery`. Each transitive license must be verified at the pinned lockfile, not assumed from this list.

### 2.1a. Non-optional dependencies of the OpenMLS core (added 2026-11-09, P00-114)

§2.1 lists the `openmls_*` workspace crates and names some transitive dependencies of the *RustCrypto
provider*. It did not list the core crate's own **non-optional** dependencies — the ones compiled in
regardless of which provider or features are selected. Reading `openmls/Cargo.toml` at tag `v0.9.2`
with a TOML parser gives nine non-optional direct dependencies; only `openmls_traits` appeared in this
inventory. The other eight are recorded here.

| Crate | Requirement declared by `openmls` 0.9.2 | License observed | Linkage | Notes |
| --- | --- | --- | --- | --- |
| `openmls_traits` | `0.6.0` (workspace) | MIT | Runtime | Already in §2.1 |
| `openmls_serialization_helpers` | `0.1.0` (workspace) | MIT | **Build-time only** | `[lib] proc-macro = true`; pulls `syn` 2.0, `quote` 1.0, `proc-macro2` 1.0.10 |
| `tls_codec` | `0.5` (features `derive`, `serde`, `mls`) | Apache-2.0 OR MIT | Runtime | Source is `RustCrypto/formats`; the old `openmls/tls-codec` repo is archived and points there |
| `zeroize` | `1.9.0` | Apache-2.0 OR MIT | Runtime | **Security-relevant:** ADR 0076's secret-clearing rule depends on this crate |
| `rayon` | `^1.12.0` | MIT OR Apache-2.0 | Runtime | License is inherited from the workspace root manifest, not declared in the crate |
| `serde` | `^1.0` (feature `derive`) | MIT OR Apache-2.0 | Runtime | Also pulls `serde_derive` (build-time) |
| `serde_bytes` | `0.11.19` | MIT OR Apache-2.0 | Runtime | |
| `thiserror` | `^2.0` | MIT OR Apache-2.0 | Runtime | Pulls `thiserror-impl` (build-time) |
| `log` | `0.4` (feature `std`) | MIT OR Apache-2.0 | Runtime | |

**Provenance and limits of this table.** The requirement column is read from the pinned tag `v0.9.2`
and is exact. The license column was read from each upstream project's **default branch**, not from the
version Cargo will resolve — the observed versions were `zeroize` 1.9.1, `thiserror` 2.0.21, `serde`
1.0.229, `log` 0.4.35, `rayon` 1.12.0, `tls_codec` 0.5.0. Per §5 rule 3 and the closing note of §2.1,
**every license must be re-verified at the resolved lockfile**. **That lockfile now exists:** P00-083 closed 2026-11-09 with `EV-2026-11-09-P00-083-macos` (owner-held), so this verification is unblocked and tracked as **P00-116**. This table
establishes which crates are in scope and that none observed so far is copyleft; it is not a
substitute for that verification, and no compatibility conclusion is drawn from a license name alone.

**Why the build-time distinction matters.** `openmls_serialization_helpers` is a proc-macro crate: it
executes on the build host and its code is not linked into the shipped binary. Its obligations under
the AGPL-3.0 distribution model (P00-011) are therefore not the same as a runtime dependency's, and the
same applies to its own `syn`/`quote`/`proc-macro2` chain and to `serde_derive`/`thiserror-impl`. Recording
it as an ordinary runtime dependency would overstate the distribution surface; omitting it entirely,
as this inventory previously did, would understate the build-tooling surface. P00-012's notice
obligations should be assessed against the runtime set, with the build-time set listed separately.

**Two smaller gaps found in the same pass.** `openmls_test` 0.3.0 is an optional workspace crate absent
from §2.1; it is test-only and must never be enabled in a shipped build, so it is noted rather than
added as a candidate. `openmls_libcrux_crypto` appears in §2.1 but not in the ADR 0064 crate table —
consistent, since ADR 0064 lists the selected path and this inventory also lists rejected alternatives.

**A parser note worth keeping.** The first probe of this manifest used a line-oriented regex and
mis-reported `openmls_memory_storage` as non-optional, because its `optional = true` sits on a later
line inside a multi-line table value. `tomllib` gives the correct answer. Dependency classification
here must be parsed, not grepped — the same class of error that made a bare-word feature check
false-positive in the host-spike runbook.

### 2.1b. Owner-reported host lockfile: exact-version manifest review (2026-11-09)

The owner supplied an `awk` extract of package names and versions from the P00-083 host-spike
`Cargo.lock`. The agent compared the following against the upstream **tagged Cargo manifests**;
this is not verification of downloaded crate bytes, lockfile checksums, source fields, build features,
or a license-compatibility opinion. The lockfile can list optional, target-specific or otherwise
inactive packages: presence alone does **not** prove a crate was compiled, shipped, or enabled.
The actual feature graph remains the owner-held P00-083 evidence.

**Owner verification, 2026-11-09 (P00-116):** the owner ran locked `cargo metadata` for the host
spike and shared name/version/license/source classification for every package in the tables below.
The 19 resolved package-version rows (including both `syn` versions) all report crates.io, and
all license declarations match the exact upstream tagged manifests; the owner accepted this
bounded comparison. `openmls_sqlite_storage` and `openmls_libcrux_crypto` did not appear in the
resolved metadata and therefore have no pinned host-spike version to compare. This does not
independently verify crate bytes or checksums, actual product linkage, all transitive licenses,
distribution notices or legal compatibility. The Android spike feature-graph observation below
is separate from this host metadata listing.

| Crates / resolved versions reported | Manifest license | Exact tagged source inspected |
| --- | --- | --- |
| `openmls` 0.9.2; `openmls_traits`, `openmls_rust_crypto`, `openmls_basic_credential`, `openmls_memory_storage` 0.6.0; `openmls_serialization_helpers` 0.1.0 | MIT | [OpenMLS v0.9.2](https://github.com/openmls/openmls/tree/v0.9.2) — each crate manifest |
| `tls_codec` 0.5.0 | Apache-2.0 OR MIT | [tls_codec/v0.5.0](https://github.com/RustCrypto/formats/blob/tls_codec/v0.5.0/tls_codec/Cargo.toml) |
| `zeroize` 1.9.1 | Apache-2.0 OR MIT | [zeroize-v1.9.1](https://github.com/RustCrypto/utils/blob/zeroize-v1.9.1/zeroize/Cargo.toml) |
| `rayon` 1.12.0 | MIT OR Apache-2.0 | [v1.12.0 workspace](https://github.com/rayon-rs/rayon/blob/v1.12.0/Cargo.toml) (`license.workspace = true`) |
| `serde` 1.0.229 | MIT OR Apache-2.0 | [v1.0.229](https://github.com/serde-rs/serde/blob/v1.0.229/serde/Cargo.toml) |
| `serde_bytes` 0.11.19 | MIT OR Apache-2.0 | [0.11.19](https://github.com/serde-rs/bytes/blob/0.11.19/Cargo.toml) |
| `thiserror` 2.0.21 | MIT OR Apache-2.0 | [2.0.21](https://github.com/dtolnay/thiserror/blob/2.0.21/Cargo.toml) |
| `log` 0.4.35 | MIT OR Apache-2.0 | [v0.4.35](https://github.com/rust-lang/log/blob/v0.4.35/Cargo.toml) |

#### Android spike feature-graph observation (owner output, 2026-11-09)

The owner ran `cargo tree --locked --target aarch64-linux-android -e features -i` for
`ml-kem` and `ml-dsa` in the host spike. Unlike name-only lockfile presence, this is evidence
of paths in the **resolved Android spike feature graph**; the Android build log also reports
compiling both. It is not proof that the trivial final binary retains or executes these crates,
that a PQ ciphersuite is enabled/selected, or that the eventual product uses this graph.

- `ml-kem` 0.3.4 is reached through `hpke-rs-rust-crypto` 0.7.0, whose `default` and
  `experimental` features are requested by `openmls_rust_crypto` 0.6.0. Its `hazmat` feature
  is reached via `x-wing` 0.1.1 and the same HPKE provider.
- `ml-dsa` 0.1.2 with its default features is reached through both `openmls_basic_credential`
  0.6.0 and `openmls_rust_crypto` 0.6.0. The owner output shows `alloc`, `getrandom`, `pkcs8`
  and `rand_core` on that package.

The agent checked the [OpenMLS v0.9.2 provider manifest](https://github.com/openmls/openmls/blob/v0.9.2/openmls_rust_crypto/Cargo.toml)
and [credential manifest](https://github.com/openmls/openmls/blob/v0.9.2/basic_credential/Cargo.toml):
they declare these dependencies, and the provider explicitly enables HPKE `experimental`.
That dependency feature must not be confused with an OpenMLS feature or with a negotiated
ciphersuite. The classical-only owner decision remains unchanged; dependency license
and any future distribution review must account for the actual graph rather than assume its absence.

#### Build-host support crates in the reported lockfile

The following exact-version manifest declarations were additionally read from upstream tags.
`serde_derive` and `thiserror-impl` declare `proc-macro = true`; `syn`, `quote` and `proc-macro2`
are support libraries, not themselves asserted to be proc-macro crates. The lockfile extract does
not show which feature graph actually activates each package or which `syn` version belongs to
which macro; that attribution must come from the owner-held feature graph.

| Package and reported version | Declared license | Exact source inspected |
| --- | --- | --- |
| `serde_derive` 1.0.229 | MIT OR Apache-2.0 | [v1.0.229](https://github.com/serde-rs/serde/blob/v1.0.229/serde_derive/Cargo.toml) |
| `thiserror-impl` 2.0.21 | MIT OR Apache-2.0 | [2.0.21](https://github.com/dtolnay/thiserror/blob/2.0.21/impl/Cargo.toml) |
| `syn` 2.0.119 and 3.0.10 | MIT OR Apache-2.0 | [2.0.119](https://github.com/dtolnay/syn/blob/2.0.119/Cargo.toml), [3.0.10](https://github.com/dtolnay/syn/blob/3.0.10/Cargo.toml) |
| `quote` 1.0.47 | MIT OR Apache-2.0 | [1.0.47](https://github.com/dtolnay/quote/blob/1.0.47/Cargo.toml) |
| `proc-macro2` 1.0.107 | MIT OR Apache-2.0 | [1.0.107](https://github.com/dtolnay/proc-macro2/blob/1.0.107/Cargo.toml) |

These are manifest declarations, not independently verified package checksums, distribution
notices, legal compatibility findings or proof of actual linkage. The full transitive dependency
review remains open; P00-116 is complete only for its specified resolved-version scope.

`openmls_sqlite_storage` and `openmls_libcrux_crypto` are **not listed** in the supplied name/version
extract; their exact candidate manifests at the [OpenMLS v0.9.2 tag](https://github.com/openmls/openmls/tree/v0.9.2)
declare MIT, but that does not establish their use in the spike or the product. The extract contains
other `libcrux-*`, ML-KEM and ML-DSA package names; because a lockfile is not an active-feature graph,
this is **not** evidence of a selected provider, enabled post-quantum suite, or shipped dependency.
Likewise `syn` appears at both 2.0.119 and 3.0.10; the extract alone cannot identify which version is
used by each proc macro. Build-host versus runtime attribution and all transitive licenses remain
separate work for the actual selected build and distribution notice. The owner subsequently supplied and accepted the bounded exact-version metadata comparison above;
P00-116 does not close those remaining distribution and transitive-license questions.

### 2.2. Binding and build tooling (not yet added)

| Tool | License observed | Source | Notes |
| --- | --- | --- | --- |
| `mozilla/uniffi-rs` | MPL-2.0 | https://github.com/mozilla/uniffi-rs | **Selected** (P00-079), newest tag observed `v0.32.2`; no GitHub latest-release object, so tags are the source. File-level copyleft; notice obligations still depend on P00-011/P00-012. |
| `java-native-access/jna` | `Apache-2.0 OR LGPL-2.1-or-later` (LICENSE header; Apache-2.0 elected) | https://github.com/java-native-access/jna/blob/5.19.1/LICENSE | UniFFI-generated Android Kotlin binding; pin `5.19.1` and consume the Android AAR so AGP packages JNA's Android `jnidispatch` binaries. Apache-2.0 elected per ADR 0076. Android runtime/ABI packaging still requires owner validation. |
| `bbqsrc/cargo-ndk` | Apache-2.0 | https://github.com/bbqsrc/cargo-ndk | **Selected** (P00-079), `v4.1.2` released 2025-08-09. Owner-run cross-compilation only; no CI (P00-056/P00-057). |
| Rust toolchain / Apple targets | Per-component; verify at pin | Upstream project pages | Rust `1.91.0` pinned from the OpenMLS `v0.9.2` workspace MSRV; Xcode/Apple SDK terms apply. |

### Assurance and mobile-binding notes

- **OpenMLS 0.9.2:** upstream crate metadata declares MIT. GitHub security advisories observed on 2026-11-08 include GHSA-gc79-23g3-8g52 (patched 0.9.1 for the 0.9 line), GHSA-94v4-rg25-x625 and GHSA-p276-g3f3-wwgh (patched 0.9.2 for the 0.9 line), plus earlier 0.9.0 fixes. Upstream README lists Android/iOS targets as built on CI but not tested; this is not mobile acceptance. A project-owned UniFFI/FFI layer, panic policy, zeroization review, and storage provider choice are required. Sources: https://github.com/openmls/openmls, https://github.com/openmls/openmls/security/advisories, https://github.com/openmls/openmls/blob/v0.9.2/openmls/Cargo.toml.
- **Matrix `matrix-sdk-crypto` 0.19.1:** Apache-2.0; upstream describes it as a standalone no-network-IO encryption state machine and the SDK as production-ready/used by Element X mobile. It still expects Matrix-shaped sync/to-device/key-request semantics. Recent upstream advisories include sender-binding and custom to-device issues; exact patched-version mapping must be rechecked before selection. Sources: https://github.com/matrix-org/matrix-rust-sdk, https://github.com/matrix-org/matrix-rust-sdk/security/advisories.
- **vodozemac 0.11.2:** Apache-2.0; Least Authority audit exists, but bindings and high-level application usage were out of scope. The old official `vodozemac-bindings` repository is marked unmaintained. Megolm provides forward secrecy only with explicit ratchet/history limits and lacks post-compromise security by itself; application rotation is mandatory. Sources: https://github.com/matrix-org/vodozemac, https://github.com/matrix-org/vodozemac-bindings, https://spec.matrix.org/unstable/olm-megolm/megolm/.
- **mls-rs 0.57.0:** crate metadata declares Apache-2.0 OR MIT. Upstream claims RFC 9420 conformance validation but no full third-party security audit. Mobile FFI/storage/panic behavior remains a project validation cost. Source: https://github.com/awslabs/mls-rs.
- **Rejected for the current direction:** `signalapp/libsignal` (owner NO-GO), archived `libsignal-protocol-java`/`libsignal-protocol-c` (unmaintained/GPL), deprecated `libolm`, Wire `core-crypto` under the current copyleft-avoidance direction (GPL-3.0), and primitive-only libraries such as `cryptography-kotlin`/Tink as complete messaging protocols.

## 3. Vault / local-protection candidate boundaries

The owner selected platform-vault protection: platform-protected wrapping keys plus encrypted local records. This now also constrains the MLS storage provider, because OpenMLS treats its `StorageProvider` as trusted and does not re-authenticate loaded state (P00-078, SR-38).

| Candidate | Exact version | Source | License | Maintenance | Targets | Restrictions |
| --- | --- | --- | --- | --- | --- | --- |
| Android Keystore wrapping key | Platform API, minSdk 24 | Android platform | Platform SDK terms | Platform-maintained | Android | Must fail closed when unavailable; no plaintext fallback. Device-specific hardware behavior is a manual gate. |
| iOS Keychain protected secret | Platform API, iOS 18.2 target | Apple Security framework | Apple SDK terms | Platform-maintained | iOS app; extension access only if explicitly designed | `ThisDeviceOnly` and accessibility must match background/first-unlock requirements. NSE must not receive copied MLS group state or leaf/KeyPackage private keys. |
| Encrypted record envelope using existing cryptography provider | `cryptography-kotlin 0.6.0` | Current version catalog | Apache-2.0 | See above | KMP | AEAD context binding and nonce management must be designed; primitive availability is not protocol security. |
| SQLCipher or other encrypted SQLite engine | Not selected | Not selected | Not selected | Not selected | Not selected | Do not add silently. If proposed later, create a new owner decision and inventory entry. |

## 4. Owner decisions still required

- P00-009: **NO-GO recorded** for libsignal on 2026-11-08; do not integrate it or archived Signal protocol libraries.
- P00-010: **decided 2026-11-08** — MLS (RFC 9420) via OpenMLS 0.9.2. Recorded in ADR 0064. Fallback if mobile feasibility fails: `mls-rs` 0.57.0, then Matrix `matrix-sdk-crypto` 0.19.1; either would require a new recorded decision.
- P00-011/P00-012: **decided and applied 2026-11-08** — AGPL-3.0, copyright holder `Meteh4`, recorded as `AGPL-3.0-or-later`. Root `LICENSE` holds the verbatim license; `NOTICE` holds the holder, SPDX id, network-clause note, and compatibility analysis. A complete distribution notice/SBOM is still owed (P09-025/P09-046/P09-054).
- P00-051/P00-052: **decided 2026-11-08** — classical-only first release; `draft-ietf-mls-pq-ciphersuites` disabled and no PQ claim. ADR 0064 records the separated establishment/authentication/key-schedule analysis and the P11-003 re-evaluation trigger.
- P00-053: **decided 2026-11-08** — OpenMLS 0.9.2 (MIT) for groups and DMs; the sender-chain Option B scope was retired by roadmap task P00-070.
- P00-075: **decided 2026-11-08** under owner delegation — MTI ciphersuite `MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519` (`0x0001`), `BasicCredential` + Ed25519, `PURE_CIPHERTEXT_WIRE_FORMAT_POLICY`, 256-byte padding buckets. Only `fork-resolution` is enabled; `crypto-debug`, `content-debug`, `unchecked-conversions`, `test-utils`, and all draft features are excluded. Because Cargo features are additive across the graph, the allowlist must be re-asserted against the resolved lockfile at P00-083.
- P00-078: **decided 2026-11-08** under owner delegation — a project-owned `StorageProvider<1>` over the P01 vault-backed store, sharing the Room transaction domain. `openmls_sqlite_storage` 0.3.0 is **not** a production dependency (plaintext values, `rusqlite` `bundled`, second transaction domain); its custom-`Codec` path was also rejected because the codec is static/global and is applied to SQL key columns. It may be used only in the owner's disposable feasibility spike.
- P00-079: **decided 2026-11-08** under owner delegation — UniFFI `v0.32.2` (MPL-2.0), JNA with **Apache-2.0 elected**, `cargo-ndk` `v4.1.2` (Apache-2.0), Rust `1.91.0` pinned. Boundary rules and rejected alternatives are in ADR 0076. The Android source set in `core:crypto:mls-bindings` declares JNA 5.19.1's AAR for the generated UniFFI binding; this is an unvalidated isolation/integration change, not evidence of a successful Android build or native load.
- P00-011/P00-012 are decided (AGPL-3.0-or-later, holder `Meteh4`), but the complete distribution notice/SBOM for shipped artifacts is still outstanding.
- P00-040…P00-047 and P00-083/P00-084: owner manual mobile/vault/FFI feasibility before integration. The candidate is now known (OpenMLS 0.9.2), but no build has been performed by the agent.

### 4.1. Effect of the AGPL-3.0 project license on candidate compatibility

The project is now AGPL-3.0-or-later, which changes the compatibility landscape recorded earlier in this inventory:

| Dependency license | Position under an AGPL-3.0 project |
| --- | --- |
| MIT (OpenMLS and companions) | Compatible; attribution retained. |
| Apache-2.0 (JNA election, cargo-ndk, AndroidX, supabase-kt, cryptography-kotlin) | Compatible one-way into an AGPL work. |
| MPL-2.0 (UniFFI) | Compatible via the Secondary License mechanism; covered files stay MPL-2.0 and modifications to them must be published under MPL-2.0. |
| GPL-3.0 (Wire `core-crypto`) | **No longer automatically disqualifying on license grounds.** GPL-3.0 and AGPL-3.0 are designed to interoperate. |
| AGPL-3.0 with an unsupported-external-use posture (`signalapp/libsignal`) | **Still NO-GO.** The owner's rejection was about that upstream's distribution/support posture and project risk, not about copyleft as such. |

**Correction to an earlier rationale:** the Wire `core-crypto` entry above says it is "not recommended under the owner's current copyleft-avoidance direction". That wording is now outdated, because the owner has chosen a copyleft license for the project itself. The rejection can still stand on engineering grounds — it is a full Wire stack rather than a drop-in MLS core, and OpenMLS is already selected and validated by the owner's host build — but it must not continue to be justified by a license posture the project no longer holds. No selection is reopened by this note.

### 4.2. Desktop credential store (selected by P01-056, not yet added)

| Crate | Version observed | License | MSRV | Role | Notes |
| --- | --- | --- | --- | --- | --- |
| `keyring` (`open-source-cooperative/keyring-rs`) | tag `v4.2.0` | **MIT OR Apache-2.0** | `1.88.0` | Desktop L1 root: Windows Credential Manager, macOS Keychain, Linux/BSD Secret Service | Repository pushed 2026-11-06, not archived. Default `v1` feature is target-gated per platform. Linux uses **zbus** (pure Rust), so no system `libdbus` is required. |

Both license options are permissive and compatible with the project's AGPL-3.0-or-later. The MSRV is below the project's pinned Rust 1.91.0, so it introduces no toolchain conflict. Transitive crates (`apple-native-keyring-store`, `windows-native-keyring-store`, `zbus-secret-service-keyring-store`, `keyring-core`) must have their licenses and advisories verified at the resolved lockfile, not assumed from this row. D-Bus transport confidentiality for the Secret Service path is an explicit verification item, since older crate documentation states that traffic is unencrypted by default.

**Nothing has been added to the build.** This entry records the selection so the dependency is not introduced silently later.

## 5. Rules for future dependency changes

1. Add or update this inventory before adding a protocol/vault dependency.
2. Record exact version, source URL, license, maintenance observation, supported targets, and unresolved restrictions.
3. Do not infer legal compatibility from a license name alone.
4. Do not claim mobile support from a Rust crate without owner manual binding/build evidence.
5. Do not add CI/CD or automated dependency bots as part of this roadmap.
