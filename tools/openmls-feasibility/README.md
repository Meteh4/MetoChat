# OpenMLS compatibility experiment (not shipped)

This test compiles against MIT-licensed [OpenMLS 0.9.0](https://github.com/openmls/openmls/tree/openmls-v0.9.0)
and exercises a device key package, asynchronous welcome, serialized application
message and group-state load with the **in-memory** Rust provider. A second test models
two installations of one account using separate providers, signing keys and key packages:
both open a pre-removal message, a remove commit advances the epoch, the remaining
installation can receive and reply, and the removed installation can neither open
a new message nor send one. It uses the public
serialized-message parser, not OpenMLS's `test-utils` convenience methods.

These tests do **not** authenticate the account-to-device directory, prove delivery
ordering or crash-safe state, implement the MetoChat protocol, or create a Kotlin/iOS
binding. No OpenMLS artifact is linked into `core:crypto` or any app target.

On a machine with Rust 1.91+ and access to crates.io:

```bash
cargo test --manifest-path tools/openmls-feasibility/Cargo.toml
```

**Not a release gate pass:** next we must prove Android/iOS/Desktop FFI and packaging,
a persistent encrypted/authenticated storage provider with crash-safe atomic
outbox/state commits, per-device identity validation, group membership and
concurrent commit ordering, and recovery on physical devices. OpenMLS states
that previously used key material must be securely deleted for forward secrecy,
and that it trusts stored state. It also discards an author's send key immediately:
retrieving one's own message from ciphertext requires a separate, protected
local-history/recovery design. These requirements cannot be bypassed by keeping
all old chain keys or claiming that the static identity opens the history.

The test adapts the API sequence shown in the upstream MIT-licensed
[`book_code.rs`](https://github.com/openmls/openmls/blob/openmls-v0.9.0/openmls/tests/book_code.rs).
