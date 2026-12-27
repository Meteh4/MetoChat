# ADR 0076: Rust MLS core and mobile FFI boundary

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.

- **Status:** Accepted under owner delegation, 2026-11-08 (roadmap P00-079). No code, crate, binding, or build has been produced by this record.
- **Date:** 2026-11-08
- **Owners:** mobile-lead, protocol-engineer, security-architect
- **Roadmap tasks:** P00-079 (this decision), P00-056/P00-057 (owner toolchains), P00-083/P00-040/P00-041/P00-084 (owner feasibility), P03-002…P03-006, P03-086…P03-088
- **Depends on:** ADR 0064 (OpenMLS 0.9.2 selected; ciphersuite/credential/wire-format and storage provider decided)
- **Related requirements:** SR-32 (dependency licensing), SR-41 (FFI memory safety and zeroization)

## Decision authority

The owner delegated this choice in chat on 2026-11-08 ("en uygun yolu seç ve başla"). This is the agent's engineering recommendation adopted under that delegation. It is reversible before integration; after bindings ship it becomes a cross-platform migration.

## Context

MetoChat is Kotlin Multiplatform: Android/JVM consume Kotlin directly, iOS consumes Kotlin/Native output from Swift. OpenMLS is a Rust library, and **no official maintained Kotlin or Swift OpenMLS binding exists**. Upstream states its Android/iOS targets are built but not tested. A project-owned boundary is therefore unavoidable, and it is new attack surface that the library's own audit does not cover.

The boundary must let the UI obtain plaintext while keeping key material and mutable group state out of managed memory as far as the platforms allow.

## Options considered

### F1 — UniFFI-generated bindings (**selected**)

`mozilla/uniffi-rs`, MPL-2.0, newest tag observed `v0.32.2` (2026-11-08; the repository has no GitHub "latest release" object, so tags are the source).

- **Technical:** one interface definition generates both Kotlin and Swift marshalling. Removes most hand-written unsafe conversion code, which is precisely the error-prone part.
- **Security:** smaller hand-written unsafe surface; generated code is upstream-maintained and widely deployed. Still requires our own panic containment and secret-handling rules.
- **Performance:** extra marshalling layer and buffer copies at the boundary; acceptable for chat-sized payloads, must be measured for media.
- **KMP:** Kotlin path uses JNA on Android/JVM; Swift path uses a C ABI wrapped by generated Swift.
- **Supabase:** no impact; the core performs no network I/O.
- **Cost:** MPL-2.0 file-level copyleft obligations, JNA license election, generator/toolchain maintenance, larger binary.

### F2 — Hand-written C ABI (`extern "C"` + cbindgen), JNI/JNA and Swift C interop

- **Technical:** maximum control, no generator dependency.
- **Security:** **all** marshalling, lifetime, and error handling becomes our unsafe code. This maximizes exactly the risk SR-41 exists to control.
- **Cost:** two hand-maintained boundaries, more review burden, no upstream maintenance.
- **Verdict:** rejected. The control gained does not offset writing our own unsafe layer for 70+ protocol operations.

### F3 — Kotlin/Native cinterop directly to a Rust static library

Solves iOS but leaves Android/JVM needing a separate JNI layer, so it produces two boundaries instead of one. Rejected.

### F4 — WASM (`openmls-wasm`)

Not a MetoChat target; adds a runtime rather than removing one. Rejected.

### F5 — Adopt a community Android/iOS UniFFI spike

Useful as feasibility examples only. These are not maintained protocol dependencies and must not be vendored as one. Rejected as a dependency; permitted as reading material during P00-040/P00-041.

## Selected toolchain (to be pinned and verified at integration)

| Component | Version observed | License | Role |
| --- | --- | --- | --- |
| Rust toolchain | `1.91.0` (OpenMLS workspace `rust-version` at `v0.9.2`) | Per-component | Pinned via `rust-toolchain.toml`; MSRV is a floor, not a recommendation to float |
| `mozilla/uniffi-rs` | tag `v0.32.2` | MPL-2.0 | Binding generator |
| `java-native-access/jna` | `5.19.1` (tag/release observed 2026-06-12) | `Apache-2.0 OR LGPL-2.1-or-later` | Kotlin/JVM native loading; Android consumes the AAR to package `jnidispatch`; **Apache-2.0 elected** |
| `bbqsrc/cargo-ndk` | `v4.1.2` (2025-08-09) | Apache-2.0 | Owner-run Android cross-compilation |
| Apple targets + Xcode | Owner's installed toolchain | Apple SDK terms | iOS device/simulator XCFramework |

Repository context: `android-minSdk = 24`, `android-targetSdk = 37`, Kotlin `2.4.21`. Android ABI set, iOS minimum version, and desktop scope are fixed by P00-015/P00-040/P00-041, not assumed here.

## Boundary rules (normative)

These are the substance of the decision. UniFFI generates marshalling; it does not enforce any of the following.

1. **Secrets stay behind opaque handles.** Group state, leaf signature keys, HPKE init keys, KeyPackage private material, and epoch secrets live in Rust and are referenced by opaque UniFFI objects. They are never returned to Kotlin/Swift as bytes or strings.
2. **Minimize what crosses.** The crossing set is: ciphertext byte arrays, plaintext byte arrays for display, public directory material, identifiers, configuration values, and typed error enums. Anything else needs an explicit justification.
3. **Plaintext lifetime is bounded and honestly described.** The UI must receive plaintext, so it cannot be fully contained. Prefer mutable byte arrays that the caller clears over immutable strings. **Residual:** JVM/GC and Swift copies are not reliably zeroizable; this is a documented limit, not a solved problem.
4. **Zeroize in Rust.** Secret buffers use `zeroize` on drop. The `openmls_basic_credential` `clonable` feature (verified present at `v0.9.2`) **must stay disabled** so credential key material is not casually duplicated. **Mechanism verified 2026-11-09 (P00-113):** this is not a hypothetical switch the project controls directly. At `v0.9.2`, `openmls/Cargo.toml` declares its *optional* `openmls_basic_credential` dependency with `features = ["clonable", "test-utils"]`, and `basic_credential/src/lib.rs` gates `derive(Clone)` on `clonable` over `SignatureKeyPair`, whose first field is the **private** key (`private: SecretVLBytes`). The only feature that activates that optional dependency is `openmls/test-utils`. Because Cargo features are additive and unified per crate, enabling `openmls/test-utils` anywhere in the graph — including via a dev-dependency or a transitive crate — would silently make private signing keys `Clone`. Inspecting `openmls`'s own feature list is therefore insufficient; the assertion must inspect `openmls_basic_credential` in the **resolved** graph. Procedure and a mutation-proven check: `docs/qa/openmls-host-spike-runbook.md` §4.
5. **Contain panics.** Build with `panic = "unwind"` and wrap every exported entry point in `catch_unwind`, mapping a panic to a typed error. Unwinding across the FFI boundary is undefined behavior, and `panic = "abort"` would terminate the host app.
6. **Bound untrusted input before decoding.** Length and structure limits are applied before TLS-codec deserialization, and decoding happens inside the panic guard (P03-008).
7. **Serialize per group.** All operations on one group are serialized across app workers (P03-026); the handle model must not permit concurrent mutation of one group snapshot.
8. **No secret logging.** No plaintext, key bytes, or group-state bytes in logs; `crypto-debug` and `content-debug` remain disabled per ADR 0064.
9. **Extensions get nothing.** No handle, key, or group state is exposed to an iOS NSE, widget, or share extension (SR-24).

## Build and delivery

All builds are **owner-run**. No CI/CD, no hosted runner, no automated release gate is introduced.

- Android: UniFFI-generated Kotlin/JNA code is isolated in `core:crypto:mls-bindings` so upstream helper declarations do not weaken `core:crypto`'s strict `explicitApi()` checks. `cargo-ndk` produces per-ABI libraries; the ABI list and Android 16 KB page-size compatibility must be recorded by the owner rather than assumed.
- iOS: device and simulator slices combined into an XCFramework on the owner's Mac.
- **Desktop: full MLS participation** (owner selection, 2026-11-08, P00-015). A desktop installation is a leaf like any mobile device and can read and write MLS messages. This requires a JVM-loadable native build of the same Rust core per host OS/architecture, packaged with the application and loaded through the JNA path. The owner builds these manually (P00-085); packaging/loading is P03-089.
- The resolved Cargo lockfile and the enabled-feature graph are recorded at P00-083, because Cargo features are additive and a transitive crate could otherwise re-enable a debug or draft feature.

## Desktop scope (P00-015, decided 2026-11-08)

**Decision authority:** explicit owner selection in chat on 2026-11-08 — **full MLS participation**, not read-only and not excluded.

### What this adds

| Area | Consequence |
| --- | --- |
| Native targets | A cdylib per host OS/architecture the desktop app ships for, built from the same pinned core and feature allowlist as mobile |
| Loading | JNA resolves the host library at runtime; a missing or mismatched library must fail closed, never fall back to legacy writes |
| Identity | A desktop installation is a **leaf** with its own credential and must appear in the member list and verification UI like a phone |
| Revocation | Removing a desktop device triggers the same conversation-wide Remove commits as any other device (P02-027) |
| Validation | Desktop needs its own owner manual acceptance; passing on Android/iOS says nothing about the JVM path |

### The gap this creates — desktop has no platform vault

ADR 0066 builds its L1 root on Android Keystore and iOS Keychain. **Neither exists on a JVM desktop host.** Full participation means desktop must store an owner RMK and MLS group state, so it needs an equivalent L1 protection, and that choice is not yet made.

This was recorded as **P01-056** and decided on 2026-11-08 after research: the OS credential store is reached through the Rust `keyring` crate **inside this core**, so the desktop root key never crosses the FFI boundary either. See ADR 0066 §8a for the backends, the no-plaintext-fallback rule, and the residual risks.

**Desktop MLS writes stay disabled until P01-057…P01-059 are implemented and manually validated.** Full participation is the approved target; it is not a licence to store desktop secrets unprotected in the meantime.

### Rejected alternatives

- **Legacy read-only desktop:** less work and no desktop vault problem, but the owner explicitly chose participation.
- **Excluding desktop:** smallest surface, also rejected by the owner's selection.

## Licensing consequences

MPL-2.0 is file-level copyleft: UniFFI source files and generated-output obligations must be handled in the distribution notices. JNA is dual-licensed and Apache-2.0 is elected here. Neither is a legal opinion, and both remain subordinate to the still-open project license decision (P00-011/P00-012). The dependency inventory carries the exact entries.

## Security properties and limits

- This boundary **adds** attack surface. An independent audit of OpenMLS has been performed; **no audit of MetoChat's boundary exists**.
- Panic containment prevents undefined behavior; it does not make a panicking operation safe to retry blindly. A panic must leave group state either unchanged or recoverable, which P03-030/P03-031 must guarantee.
- Zeroization in Rust does not extend to managed-runtime copies.
- Generating bindings does not validate mobile behavior. Upstream builds Android/iOS but does not test them.

## Manual acceptance

P00-083 (host build and resolved versions), P00-040 (Android candidate), P00-041 (iOS XCFramework), P00-084 (secret-handling and panic inspection with synthetic keys). All remain open owner procedures; this ADR checks none of them.
