# OpenMLS compatibility experiment (not shipped)

These tests compile against MIT-licensed [OpenMLS 0.9.0](https://github.com/openmls/openmls/tree/openmls-v0.9.0).
The first exercises a device key package, asynchronous welcome, serialized application
message and group-state load with the **in-memory** Rust provider. The second models
two installations of one account using separate providers, signing keys and key packages:
both open a pre-removal message, a remove commit advances the epoch, the remaining
installation can receive and reply, and the removed installation can neither open
a new message nor send one. A third, **not yet verified on Rust**, uses the matching
MIT-licensed OpenMLS SQLite provider to reopen a device's group and signer from a
disposable test database, receive a delayed message and send a reply. All three use
public protocol APIs, not OpenMLS's `test-utils` convenience methods.

The SQLite test's temporary file stores test secrets **without at-rest encryption** and is
deleted when the test finishes. It must never be used as app storage. A graceful
restart does not prove crash consistency, rollback protection, or an atomic ratchet/outbox
transaction. These tests do **not** authenticate the account-to-device directory, prove
delivery ordering, implement the MetoChat protocol, or create a Kotlin/iOS binding.
No OpenMLS artifact is linked into `core:crypto` or any app target.

On a machine with Rust 1.91+ and access to crates.io:

```bash
cargo test --manifest-path tools/openmls-feasibility/Cargo.toml
```

Manual macOS result reported for `bca8803`: the first two Rust tests compiled and passed
(2 passed, 0 failed). The new SQLite restart test has not been run or built in this
workspace; please share its full manual output before counting it as passed.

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
