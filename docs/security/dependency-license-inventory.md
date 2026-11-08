# E2EE dependency and license inventory

- **Roadmap task:** P00-019
- **Date:** 2026-11-08
- **Status:** Candidate inventory for owner decision; libsignal path recorded as owner NO-GO on 2026-11-08; no dependency has been added or upgraded by this document.
- **Decision gates:** P00-009 (NO-GO recorded), P00-010, P00-011, P00-051, P00-053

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

## 2. Direct-message / group protocol candidates

| Candidate | Exact version observed | Source | License | Maintenance observation | Supported targets claimed by upstream | Unresolved restrictions / decision needed |
| --- | --- | --- | --- | --- | --- | --- |
| `signalapp/libsignal` | `v0.106.2` | https://github.com/signalapp/libsignal/releases/tag/v0.106.2 | AGPL-3.0 | Release 2026-11-05; repository pushed 2026-11-05 | Rust core with Java, Swift, TypeScript bindings; Android/iOS used by Signal clients | **OWNER NO-GO 2026-11-08.** Do not add. AGPL/distribution obligations and upstream unsupported-external-use posture were rejected as project risk. This is not a legal opinion. |
| `openmls/openmls` | crate/tag `0.9.2` (`v0.9.2`; GitHub latest-release object still showed `openmls-v0.9.0`) | https://github.com/openmls/openmls/tree/v0.9.2 | MIT | Repository pushed 2026-11-05; tag `v0.9.2` observed; recent advisories patched by 0.9.2 | Rust MLS implementation; upstream README says Android/iOS targets are built on CI but not tested; project-owned FFI/binding validation required | **Primary recommended feasibility candidate for P00-010.** RFC 9420; independent SRLabs audit; AS/DS split, mobile binding, storage, and protocol pivot need owner approval. |
| `awslabs/mls-rs` | tag `0.57.0` (no GitHub latest-release object returned) | https://github.com/awslabs/mls-rs/tags | Apache-2.0 OR MIT | Repository pushed 2026-11-08 | Rust MLS implementation; mobile FFI/binding path requires validation | Alternative MLS candidate. Upstream does not claim a full third-party security audit; assurance is lower unless separately reviewed. Do not treat absence of a latest-release object as absence of tags. |
| `wireapp/core-crypto` | `v11.0.0` | https://github.com/wireapp/core-crypto/releases/tag/v11.0.0 | GPL-3.0 | Release 2026-10-30; repository pushed 2026-11-06 | Rust core with mobile-oriented bindings used by Wire | Not recommended under the owner's current copyleft-avoidance direction. GPL/distribution decision would be required; not a drop-in Signal DM replacement. |
| `matrix-org/matrix-rust-sdk` / `matrix-sdk-crypto` | `matrix-sdk-0.19.1`; `matrix-sdk-crypto` crate version `0.19.1` observed | https://github.com/matrix-org/matrix-rust-sdk/releases/tag/matrix-sdk-0.19.1 | Apache-2.0 | Release 2026-09-18; repository pushed 2026-11-06 | Rust SDK with Kotlin/Swift binding paths; upstream says production-ready and used by Element X iOS/Android | **Secondary candidate.** `matrix-sdk-crypto` is a no-network-IO encryption state machine, but Matrix-shaped event/device semantics, Olm/Megolm limits, and recent advisories require explicit review. |
| `matrix-org/vodozemac` | `0.11.2` | https://github.com/matrix-org/vodozemac/releases/tag/0.11.2 | Apache-2.0 | Release 2026-11-05; repository pushed 2026-11-05 | Rust Olm/Megolm ratchets used by Matrix; old official `vodozemac-bindings` repository is marked unmaintained | Lower-level candidate, not a complete messaging product. Least Authority audit exists, but Megolm by itself lacks post-compromise security and requires application-level rotation/session limits. |

### Assurance and mobile-binding notes for the alternative shortlist

- **OpenMLS 0.9.2:** upstream crate metadata declares MIT. GitHub security advisories observed on 2026-11-08 include GHSA-gc79-23g3-8g52 (patched 0.9.1 for the 0.9 line), GHSA-94v4-rg25-x625 and GHSA-p276-g3f3-wwgh (patched 0.9.2 for the 0.9 line), plus earlier 0.9.0 fixes. Upstream README lists Android/iOS targets as built on CI but not tested; this is not mobile acceptance. A project-owned UniFFI/FFI layer, panic policy, zeroization review, and storage provider choice are required. Sources: https://github.com/openmls/openmls, https://github.com/openmls/openmls/security/advisories, https://github.com/openmls/openmls/blob/v0.9.2/openmls/Cargo.toml.
- **Matrix `matrix-sdk-crypto` 0.19.1:** Apache-2.0; upstream describes it as a standalone no-network-IO encryption state machine and the SDK as production-ready/used by Element X mobile. It still expects Matrix-shaped sync/to-device/key-request semantics. Recent upstream advisories include sender-binding and custom to-device issues; exact patched-version mapping must be rechecked before selection. Sources: https://github.com/matrix-org/matrix-rust-sdk, https://github.com/matrix-org/matrix-rust-sdk/security/advisories.
- **vodozemac 0.11.2:** Apache-2.0; Least Authority audit exists, but bindings and high-level application usage were out of scope. The old official `vodozemac-bindings` repository is marked unmaintained. Megolm provides forward secrecy only with explicit ratchet/history limits and lacks post-compromise security by itself; application rotation is mandatory. Sources: https://github.com/matrix-org/vodozemac, https://github.com/matrix-org/vodozemac-bindings, https://spec.matrix.org/unstable/olm-megolm/megolm/.
- **mls-rs 0.57.0:** crate metadata declares Apache-2.0 OR MIT. Upstream claims RFC 9420 conformance validation but no full third-party security audit. Mobile FFI/storage/panic behavior remains a project validation cost. Source: https://github.com/awslabs/mls-rs.
- **Rejected for the current direction:** `signalapp/libsignal` (owner NO-GO), archived `libsignal-protocol-java`/`libsignal-protocol-c` (unmaintained/GPL), deprecated `libolm`, Wire `core-crypto` under the current copyleft-avoidance direction (GPL-3.0), and primitive-only libraries such as `cryptography-kotlin`/Tink as complete messaging protocols.

## 3. Vault / local-protection candidate boundaries

The recommended Option B vault direction is platform-protected wrapping keys plus encrypted local records, not a new third-party database dependency by default.

| Candidate | Exact version | Source | License | Maintenance | Targets | Restrictions |
| --- | --- | --- | --- | --- | --- | --- |
| Android Keystore wrapping key | Platform API, minSdk 24 | Android platform | Platform SDK terms | Platform-maintained | Android | Must fail closed when unavailable; no plaintext fallback. Device-specific hardware behavior is a manual gate. |
| iOS Keychain protected secret | Platform API, iOS 18.2 target | Apple Security framework | Apple SDK terms | Platform-maintained | iOS app; extension access only if explicitly designed | `ThisDeviceOnly` and accessibility must match background/first-unlock requirements. NSE must not receive copied ratchet state. |
| Encrypted record envelope using existing cryptography provider | `cryptography-kotlin 0.6.0` | Current version catalog | Apache-2.0 | See above | KMP | AEAD context binding and nonce management must be designed; primitive availability is not protocol security. |
| SQLCipher or other encrypted SQLite engine | Not selected | Not selected | Not selected | Not selected | Not selected | Do not add silently. If proposed later, create a new owner decision and inventory entry. |

## 4. Owner decisions still required

- P00-009: **NO-GO recorded** for libsignal on 2026-11-08; do not integrate it or archived Signal protocol libraries.
- P00-010: exact alternative protocol library/version. Recommended primary feasibility candidate: OpenMLS 0.9.2; secondary: Matrix `matrix-sdk-crypto` 0.19.1. No candidate is approved by this inventory.
- P00-011/P00-012: project license and root `LICENSE`. The owner previously selected AGPL-3.0 as project direction, but the copyright holder is still unnamed, so no `LICENSE` file has been invented.
- P00-051/P00-052: post-quantum posture must follow the selected protocol. Signal-family X3DH/PQXDH/SPQR assumptions do not automatically transfer to MLS; MLS PQ ciphersuites remain draft/experimental unless explicitly verified.
- P00-053: exact group protocol implementation/library and license. If MLS is selected, sender-chain Option B scope must be explicitly revised rather than silently retained.
- P00-040…P00-047: owner manual mobile/vault feasibility before large-scale integration; candidate builds are blocked until P00-010 selects the alternative.

## 5. Rules for future dependency changes

1. Add or update this inventory before adding a protocol/vault dependency.
2. Record exact version, source URL, license, maintenance observation, supported targets, and unresolved restrictions.
3. Do not infer legal compatibility from a license name alone.
4. Do not claim mobile support from a Rust crate without owner manual binding/build evidence.
5. Do not add CI/CD or automated dependency bots as part of this roadmap.
