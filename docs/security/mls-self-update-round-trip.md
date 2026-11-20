# P04-068 — the self-update round trip is not built, and building it means solving a feature gate first

**Box:** `P04-068 [IMPL]` — *Implement the self-update round trip that ADR 0078 §3 promises.*
**Acceptance:** *a group whose member rotates its leaf ends up in an epoch that member's previous key
material cannot derive, verified by two devices observing the same `epoch_authenticator` change;
`MlsProposalIntent.SelfUpdate` gains a real caller on both the native and the Kotlin side.*

Measured 2026-11-17 against the shipped tree, **no build**. Every figure below is pinned by
`tools/verify-mls-self-update-round-trip.py`.

## The short answer

Nothing is built. `native/mls-core/src/` contains no `self_update`, no `propose`, no
`remove_members`, and no cadence state. `MlsProposalIntent.SelfUpdate` is declared and never
constructed. `epoch_authenticator` appears once in the tree, in a manual spike, never in `src/`.

The interesting part is **why it is not a small addition**, and it is not the API — it is a feature
flag the crate does not enable.

## What OpenMLS 0.9.2 actually offers

The crate pins `openmls = "=0.9.2"` with `default-features = false, features = ["fork-resolution"]`
(`Cargo.toml:19`). `test-utils` is **not** enabled, and there are no `dev-dependencies`.

Reading the 0.9.2 API docs, three facts matter and one of them is uncomfortable:

| API | feature gate | usable here |
|---|---|---|
| `MlsGroup::self_update` | `test-utils` **or** `virtual-clients-draft` | **no** |
| `MlsGroup::propose_self_update` | `test-utils` **or** `virtual-clients-draft` | **no** |
| `MlsGroup::add_members` | `test-utils` **or** `virtual-clients-draft` | **no** |
| `MlsGroup::remove_members` | `test-utils` **or** `virtual-clients-draft` | **no** |
| `MlsGroup::leave_group` | *(no gate)* | yes |
| `Propose::Update(LeafNodeParameters)` | *(no gate)* | yes |
| `MlsGroup::commit_builder` | *(no gate)* | yes |

### The uncomfortable row

`lifecycle.rs:337` calls `add_members` **in production code**, and `:392` calls
`merge_pending_commit`:

```rust
let (commit, welcome, _group_info) = group
    .add_members(&staged_provider, &signing_key, &new_packages)
```

`add_members` sits inside `prepare_group`, above the `#[cfg(test)]` boundary at `:1318`. It is not a
test helper call. Measured: **1** production `add_members`, **1** production `merge_pending_commit`,
and the only other `add_members` in the crate is inside `send.rs`'s `mod tests` at `:1145`.

On the 0.9.2 docs, that call should not compile without `test-utils`. Either the docs.rs feature
annotation is inaccurate for this release, or the crate is currently relying on something the
manifest does not name.

**This page does not resolve that, because it cannot.** The resolution is one command, and it is
listed at the end. Until it runs, any statement about "what OpenMLS will let this crate do" is a
reading of documentation, not a measurement of a build.

## What is missing, measured

| acceptance term | state |
|---|---|
| native `self_update` | **0** |
| native `propose` (any intent) | **0** |
| native `remove_members` | **0** |
| cadence state (7-day timer, last-update timestamp) | **0** |
| `MlsProposalIntent.SelfUpdate` constructed | **0** — declared at `MlsConversationAdapter.kt:141` |
| `epoch_authenticator` in `src/` | **0** (1 hit total, in `docs/qa/manual-spikes/`) |

`MlsProposalIntent` is a well-shaped port — `AddDevice`, `RemoveDevice`, `SelfUpdate`, and it says
in its own doc comment that *"no OpenMLS proposal or credential type crosses the port"*. `SelfUpdate`
is a `data object`, which makes it the cheapest of the three to wire and the one with no producer.

## Why the acceptance is not closable by adding a method

The acceptance's verification clause is the part that decides this, and it is unusually strict:

> *verified by two devices observing the same `epoch_authenticator` change*

That needs (1) a self-update that lands, (2) both devices able to export an authenticator, and (3) a
run on two devices. `epoch_authenticator` is exported by OpenMLS (`&EpochAuthenticator`, no feature
gate) but this crate does not expose it and no test harness here can run two MLS clients against a
shared DS. So even with `self_update` written, the box stays open until a device run happens — which
is what `P04-061` records for the fork case.

## What would be written, and what it depends on

The shape is already fixed by `prepare_group`:

1. `propose_self_update_commit(backend, bound_device_id, account_id, device_id, group_id)` in
   `lifecycle.rs`, returning `PreparedGroupLifecycle` with `kind: 3`, an empty `welcomes`
   vector, and a `PendingGroupCommit` — the same staged-storage discipline, so an unaccepted
   self-update never reaches the protected store.
2. `MlsProposalIntent.SelfUpdate` → that function, in the Kotlin adapter.
3. Cadence state: a timestamp per `(group, leaf)` and a due predicate. Nothing like it exists.

Step 1 needs `Propose::Update` + `commit_builder` (no feature gate), **not** `self_update`
(`test-utils`). Writing it against `self_update` would be the version that looks right and cannot
build — which is exactly what this page is recording rather than shipping.

## What must not be recorded

- **Not** "self-update is a small addition." It is three pieces, and the first one has to pick the
  ungated API path rather than the obvious method name.
- **Not** "the crate builds today." Unverified in both directions — see the feature-gate row above.
- **Not** "PCS is achieved." `docs/security/group-fs-pcs-limits.md`'s `MEASURED:` line (update call
  sites = 0) is still 0, and the box says it must be re-derived before any PCS claim.

## The one command that settles the open question

```
cd native/mls-core && cargo check --all-targets 2>&1 | tail -40
```

If it **passes**, the docs.rs feature annotation does not match this release, the `add_members` call
is fine, and item 1 above can be written against `Propose::Update` with no manifest change.

If it **fails** on `add_members` being behind `test-utils`, then the production Add path has never
compiled, every "measured" figure in the MLS series that assumes a built crate is suspect, and the
fix is a manifest decision — enable `test-utils` (a test-only feature in production is its own
problem) or move the Add path onto `commit_builder`.

Either answer changes what several pages may claim. That is why this box stopped here rather than
guessing.

## Layer status

| layer | state |
|---|---|
| Rust source | read and measured |
| Kotlin source | read and measured |
| Rust build | **not run** |
| Kotlin build | **not run** |
| device | not exercised |

## Related

- `P04-039` — the FS/PCS limits page whose `MEASURED:` line this box must move.
- `P04-021` — the adapter surface a Kotlin caller would attach to.
- `P04-061` — the two-device fork run that the same harness problem blocks.
- ADR 0078 §3 — the promise this box exists to keep.
