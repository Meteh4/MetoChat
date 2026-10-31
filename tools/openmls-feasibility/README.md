# OpenMLS compatibility experiment (not shipped)

These tests compile against MIT-licensed [OpenMLS 0.9.0](https://github.com/openmls/openmls/tree/openmls-v0.9.0).
The first exercises a device key package, asynchronous welcome, serialized application
message and group-state load with the **in-memory** Rust provider. The second models
two installations of one account using separate providers, signing keys and key packages:
both open a pre-removal message, a remove commit advances the epoch, the remaining
installation can receive and reply, and the removed installation can neither open
a new message nor send one. Two more checks use the matching MIT-licensed OpenMLS
SQLite provider: one reopens a device's group and signer from a disposable test
database to receive a delayed message and reply; the other, **not yet verified on
Rust**, puts MLS sender-state changes and a ciphertext-only retry outbox on one
connection. It drops an uncommitted transaction without publishing, then commits
a new ciphertext and checks that a restart reads the exact same wire bytes and
can advance the sender ratchet. All tests use public protocol APIs, not OpenMLS's
`test-utils` convenience methods.

The SQLite tests' temporary files store test secrets **without at-rest encryption** and
are deleted when the tests finish. They must never be used as app storage. Dropping a
connection with an open transaction is *not* a power-loss test, and this prototype
has no durable delivery service, rollback protection, encrypted key store, authenticated
device directory, process-level crash injection, or cross-platform binding. A failed
transaction also poisons the in-memory MLS group: the test drops and reloads it before
another send. These tests do not implement the MetoChat protocol. No OpenMLS artifact
is linked into `core:crypto` or any app target.

On a machine with Rust 1.91+ and access to crates.io:

```bash
cargo test --manifest-path tools/openmls-feasibility/Cargo.toml
```

Manual macOS results reported through `45ce81c`: the two in-memory tests and the
SQLite restart test compiled and passed (3 passed, 0 failed). The new transaction
probe has not been run or built in this workspace; please share its full manual
output before counting it as passed.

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
