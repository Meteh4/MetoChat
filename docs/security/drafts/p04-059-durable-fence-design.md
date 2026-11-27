# P04-059: durable uncertain-Commit fence — design boundary, not implemented

The current `MlsUncertainCommitBarrier` lives in one coordinator instance. It is lost
on process death and cannot fence another coordinator, process, old app version or a
request already dispatched. A successful read of no fork incident does not establish
that no ambiguous Commit exists. Do not enable native readd/reboot on this basis.

## Why the existing protected stores are not this fence

`ProtectedSecretVault` exposes read, write and delete, but no atomic conditional
insert/update, version, cross-process lock, transactional durability contract or
atomic relation to native provider storage. The protected fork-suspicion and cadence
stores use a `Mutex` per store instance around a whole-device read/modify/write; two
instances may each read the same row and overwrite the other's updates. Even a
persisted incident or attempt reservation is therefore not a cross-instance CAS or
proof of crash-safe atomicity. A new per-instance mutex, a read-after-write, or a
single Boolean in that same row would not repair that race. Vault exceptions,
cancellation and process death can leave the outcome of a write unknown. The security
consequences also extend to incident warnings and scheduler markers, not just Commit
acceptance. Availability can be lost when the safe answer is unknown.

## Required contract before implementation

1. Define one authoritative local transaction domain per account and installation,
   accessible to every coordinator/process. It must provide crash-durable conditional
   create/update and version checks, owner binding and explicit absent/unavailable/
   corrupt distinction. Verify these guarantees on each supported platform, including
   lock/kill/power-loss behavior; encryption alone is not serialization.
2. Before any ambiguous DS accept/rotation, atomically reserve a conversation fence
   and persist a recoverable operation identity, exact request/candidate binding and
   phase. All relevant sender, receiver, lifecycle, native and diagnostic paths must
   honor it before accessing mutable group state. Define handling for old clients and
   requests already in flight; a preflight alone is not an atomic network fence.
3. The backend must atomically commit a generation transition and durable idempotency
   receipt, with authorized lookup/replay after a lost response. Reconcile the exact
   request, group/generation, epoch, commit hash, roster and Welcome material. A generic
   transport failure is not a server refusal. The currently rejected rotation draft is
   not this protocol and must not be run.
4. Native state must support a crash-recoverable, atomic publish or a documented journal
   that can reconcile partial provider writes. Receipt acceptance, native state and fence
   phases need an explicit crash matrix. Never clear a fence merely because a write,
   native flush or network call returned false, threw or was cancelled. Only a proven
   unstarted operation or verified, durable reconciliation may release it.
5. Specify generation-aware commit/echo pagination, initial generation migration,
   leaf accounting, client compatibility, membership and authorization, retention and
   incident resolution. The current 64-entry best-effort leaf ledger is not a complete
   joined-group roster; define a trustworthy source and its synchronization/failure
   semantics rather than using its absence as proof. Complete the backend design in
   `p04-059-atomic-reboot-design.md`.

## Evidence required

Tests must deliberately interleave two independent store/coordinator instances and
processes; kill at every persisted transition; inject successful writes followed by
lost replies, partial native flush and duplicate/reordered DS calls; and verify that
stale versions cannot clear or overwrite another fence. Include real-platform storage,
backend authorization/concurrency tests, mixed-version behavior and controlled physical
devices. Unit fakes and local SQL witnesses are useful but do not establish these
properties. P04-059 and P04-061 remain open.

## Native same-processor partial-merge guard (AUDIT-478)

`MlsNativeOutgoingProcessor` now retains a process-local started flag with each staged group
Commit. A mismatched epoch/hash is refused before that flag; before invoking the native merge for
an exact receipt, the flag is set. If merge or flush returns an error or panics, subsequent
`commit_group` and `discard_group` calls for that retained candidate are refused, and its group
reservation remains held by the same processor. Successful commits release the reservation as
before. This favors safety over availability: even a failure before any actual provider mutation
may leave the operation blocked until the processor is destroyed. It also does not stop discard of
a prepared candidate before a merge has started; callers must still prove non-acceptance first.

A Rust test source injects a host delete that takes effect before its callback reports failure and
checks refusal of retry, discard, and two same-processor operations. The local sandbox has no Rust
compiler or Cargo, so that test and the native library have **not** been compiled or run here;
rebuilding the native platform binaries and later native/platform validation remain necessary. A
Wasm formatter and source checks are not substitutes. The flag and reservation disappear on
restart/recreation, do not coordinate separate processors, do not fence operations that bypass the
reservation or are already in flight, do not undo partial writes, and do not reconcile DS receipts
or authenticate device identities. This guard is not the durable fence above, and neither fork
readd nor reboot may be enabled on its basis.

## Unwired protected conditional-row prerequisite (AUDIT-480)

`MlsProtectedFenceStore` is an experimental local byte-row primitive, not the operation fence
above. It has no DI binding or recovery/coordinator/native callers. Its rows use the existing
`mls_storage_records` table under a colon-prefixed label, outside the lowercase-hex namespace of
native primitive addresses. Device and conversation components are length-prefixed and bounded;
the current owner and address are authenticated as protected-record context. It provides only a
point-in-time read, create-if-no-logical-key-rows in a writer transaction, and conditional replacement
against the authenticated previous ciphertext. Multiple rows, an unexpected schema, unreadable
ciphertext or a locked vault when opening an existing row do not become a clean record; invalid
input is refused. A missing row is **not**
proof of non-acceptance or permission to proceed. No operation phase, token ownership or safe
release condition is implemented; there is intentionally no delete operation.

The replacement token changes with the envelope's random IV; an immediate identical envelope is
refused. This is not a monotonic counter and does not prevent replay of an older authentic envelope,
rollback/restore, deletion, sign-out racing a write, IV collision across history, other applications
or old clients. Owner changes are checked but not serialized with account lifecycle. A result of
`Unavailable` or cancellation can follow a committed replacement (including checkpoint failure), so
it is not proof of rollback. The namespace is only separated from this repository's canonical native
primitive addresses; arbitrary direct table writers and database tampering can still affect it.

Five checked-in test bodies were run in a temporary Kotlin/JVM harness against the actual store with
fake vault/sealing, DAO and transaction code; they are not full Gradle tests or cryptographic proof.
A separate SQLite witness executes the DAO's extracted conditional UPDATE, including two independent
connections competing for it; the create race models `BEGIN IMMEDIATE` rather than Room. Neither
establishes Room-generated DAO correctness, Room cross-process scheduling, real vault behavior,
platform fsync/power-loss semantics, process death or native interaction. The new DAO is exposed on
`MetoDatabase` but is not injected into the app and no migration or Supabase change was made. Room
KSP/Gradle and real-device integration must be validated before any production wiring. In particular,
a durable candidate, exact DS receipt reconciliation, every relevant operation gate, in-flight RPC
rules and mixed-version behavior remain required. P04-059 stays open and recovery stays disabled.
