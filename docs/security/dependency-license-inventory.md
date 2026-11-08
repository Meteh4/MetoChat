# E2EE dependency and license inventory

- **Roadmap task:** P00-019
- **Date:** 2026-11-08
- **Status:** Candidate inventory for owner decision; no dependency has been added or upgraded by this document.
- **Decision gates:** P00-009, P00-010, P00-011, P00-051, P00-053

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
| `signalapp/libsignal` | `v0.106.2` | https://github.com/signalapp/libsignal/releases/tag/v0.106.2 | AGPL-3.0 | Release 2026-11-05; repository pushed 2026-11-05 | Rust core with Java, Swift, TypeScript bindings; Android/iOS used by Signal clients | AGPL/distribution decision P00-009 is a blocker. Upstream states use outside Signal is unsupported and APIs/bridges may change. Owner must approve obligations and manual mobile feasibility. |
| `openmls/openmls` | `openmls-v0.9.0` | https://github.com/openmls/openmls/releases/tag/openmls-v0.9.0 | MIT | Release 2026-08-25; repository pushed 2026-11-05 | Rust MLS implementation; mobile binding path requires project-specific validation | MLS is Option C, not the default Option B group path. Mobile support, audit scope, and AS/DS design need owner decision. |
| `awslabs/mls-rs` | tag `0.57.0` (no GitHub latest-release object returned) | https://github.com/awslabs/mls-rs/tags | Apache-2.0 | Repository pushed 2026-11-08 | Rust MLS implementation; mobile FFI/binding path requires validation | Option C candidate. Do not treat absence of a latest-release object as absence of tags. Audit/mobile readiness must be verified. |
| `wireapp/core-crypto` | `v11.0.0` | https://github.com/wireapp/core-crypto/releases/tag/v11.0.0 | GPL-3.0 | Release 2026-10-30; repository pushed 2026-11-06 | Rust core with mobile-oriented bindings used by Wire | GPL/distribution decision required. Not a drop-in Signal DM replacement; evaluate only if owner changes protocol strategy. |
| `matrix-org/matrix-rust-sdk` | `matrix-sdk-0.19.1` | https://github.com/matrix-org/matrix-rust-sdk/releases/tag/matrix-sdk-0.19.1 | Apache-2.0 | Release 2026-09-18; repository pushed 2026-11-06 | Rust SDK with Kotlin/Swift binding paths in Matrix ecosystem | Matrix SDK is a broader client stack, not a minimal protocol library. Olm/Megolm/cross-signing semantics and maintenance path need separate review. |
| `matrix-org/vodozemac` | `0.11.2` | https://github.com/matrix-org/vodozemac/releases/tag/0.11.2 | Apache-2.0 | Release 2026-11-05; repository pushed 2026-11-05 | Rust cryptographic library used by Matrix | Replacement path for deprecated libolm; still not a complete messaging product. Key forwarding, cross-signing, and server trust remain separate design problems. |

## 3. Vault / local-protection candidate boundaries

The recommended Option B vault direction is platform-protected wrapping keys plus encrypted local records, not a new third-party database dependency by default.

| Candidate | Exact version | Source | License | Maintenance | Targets | Restrictions |
| --- | --- | --- | --- | --- | --- | --- |
| Android Keystore wrapping key | Platform API, minSdk 24 | Android platform | Platform SDK terms | Platform-maintained | Android | Must fail closed when unavailable; no plaintext fallback. Device-specific hardware behavior is a manual gate. |
| iOS Keychain protected secret | Platform API, iOS 18.2 target | Apple Security framework | Apple SDK terms | Platform-maintained | iOS app; extension access only if explicitly designed | `ThisDeviceOnly` and accessibility must match background/first-unlock requirements. NSE must not receive copied ratchet state. |
| Encrypted record envelope using existing cryptography provider | `cryptography-kotlin 0.6.0` | Current version catalog | Apache-2.0 | See above | KMP | AEAD context binding and nonce management must be designed; primitive availability is not protocol security. |
| SQLCipher or other encrypted SQLite engine | Not selected | Not selected | Not selected | Not selected | Not selected | Do not add silently. If proposed later, create a new owner decision and inventory entry. |

## 4. Owner decisions still required

- P00-009: AGPL/libsignal go/no-go for the intended distribution.
- P00-010: exact DM protocol library/version.
- P00-011/P00-012: project license and root `LICENSE`.
- P00-051/P00-052: classical X3DH vs library-supported PQXDH vs explicit deferral; no SPQR assumption.
- P00-053: exact group sender-chain implementation/library and license.
- P00-040…P00-047: owner manual mobile/vault feasibility before large-scale integration.

## 5. Rules for future dependency changes

1. Add or update this inventory before adding a protocol/vault dependency.
2. Record exact version, source URL, license, maintenance observation, supported targets, and unresolved restrictions.
3. Do not infer legal compatibility from a license name alone.
4. Do not claim mobile support from a Rust crate without owner manual binding/build evidence.
5. Do not add CI/CD or automated dependency bots as part of this roadmap.
