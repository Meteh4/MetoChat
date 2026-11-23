# P04-063 — bind a Welcome to the winning Commit, not only a caller-supplied hash

**Box:** `P04-063 [IMPL]` — *Bind each Welcome to the exact winning commit hash rather than only an epoch number.*

**Status: OPEN.** Source guards and mutation tests pass, and the owner-run focused Kotlin Gradle invocation succeeded; the output did not print a test count. Native build/runtime evidence remains outstanding. This is not a device-level proof or a live Supabase validation.

## Result under review

A Commit event can lose a race to a later Commit that explicitly supersedes it. A Welcome receipt staged for the losing event must not initialize this device. The current tree has complementary source-level defenses:

1. The SQL event reader derives `superseded_by_seq` from a later event's supersede pointer.
2. The Kotlin catch-up path skips a marked event before decoding either the Commit or Welcome bytes.
3. A staged Welcome receipt is also looked up against its exact event; if that row is now marked superseded, the coordinator deletes the stale, unjoined receipt and continues catch-up rather than retrying it indefinitely. This staged receipt cleanup removes stale work only; it does not select a winning commit.
4. If a Commit/Welcome pair reaches native join, `join_group` validates Commit framing, group, epoch and sender; validates Welcome context; and compares the accepted Commit's confirmation tag with the staged Welcome-derived group before flushing staged state.

The coordinator passes the accepted Commit and hash to native. The receipt/hash association is a checksum. It cannot detect a substitution by itself: it provides integrity and lookup, not authority to decide which concurrent Commit won. SQL's derived supersede marker and the client's pre-decode skip are the read-side authority in this path.

Measured source figures remain pinned by the verifier: **13** `supersedes_seq` occurrences in the sequence migration, **4** within the reader, **1** supersede predicate/marker check, and **17** production Kotlin field references. The focused defenses each measure **1** client pre-decode guard, **1** native confirmation-tag comparison, and **1** stale staged-receipt cleanup. The native binding is a second defense for a mismatched pair, not a substitute for the server ordering decision.

The user-confirmed recovery initiator belongs to **P04-064** and is not implemented here. This work does not establish a production recovery initiator, peer eviction, post-compromise security, or automatic compromise detection.

## Evidence and validation

- `python3 tools/verify-mls-welcome-bound-to-winning-commit.py` — PASS. Measures one self-check over caller-supplied bytes, four supersede references and one server marker, one client pre-decode guard, one native confirmation-tag check, one stale staged-receipt cleanup, and one receipt binding.
- `python3 -m unittest tools.test_verify_mls_welcome_bound_to_winning_commit` — **13 tests passed**, including mutation checks for native binding and staged-receipt cleanup.
- `python3 tools/verify-mls-group-commit-paging.py` and `python3 tools/test_verify_mls_group_commit_paging.py` — PASS; all **28** paging mutation cases passed.
- `python3 tools/verify-mls-group-commit-sequence-and-prior-epoch-ordering.py` — PASS. `python3 -m unittest tools.test_verify_mls_group_commit_sequence_and_prior_epoch_ordering` — **64 tests passed**.
- `node tools/mls-group-lifecycle-tests/mls-group-lifecycle.test.mjs` — isolated PostgreSQL lifecycle test passed, including the supersede marker behavior. It did not connect to the live Supabase project.
- Roadmap open-box tracking, P04 section progress, product-claim lint, Python compilation, roadmap census, and `git diff --check` passed.
- Native validation first stopped in the sandbox because `rustup` is absent. The owner then ran `./native/mls-core/validate.sh` locally with pinned Rust 1.91.0; `cargo fmt -- --check` failed at `native/mls-core/src/send.rs:1621` on one `assert_ne!` wrapping difference. I applied the reported formatting adjustment; the owner must rerun before Rust tests/build or binding generation can be claimed. `adb` is unavailable here, and the previously accepted P04-068 two-device proof must not be rerun.
- Read-only Supabase inspection on 2026-11-17 found project `wflcfgmqwymgqnuuxwqc` healthy. Its migration history includes an extra remote-only version `20261122222850` named `mls_group_commit_sequence`; local migration `20270118131700_mls_group_commit_sequence.sql` is pending. The live four-argument `get_mls_group_commit_events` uses `commit_seq` and `supersedes_seq` but does not expose `superseded_by_seq`. Owner-authorized `supabase db push --linked` was attempted locally but refused before applying anything because the remote-only version is missing from the local migrations directory. No database writes occurred; the live schema still lacks the read-side marker. The owner explicitly authorized the CLI recovery path: mark remote-only `20261122222850` reverted in migration history, then immediately apply local `20270118131700` and read back the function. This repair changes migration metadata only; it does not roll back the existing SQL schema. The repair/push has not yet been run.
- Added focused Kotlin coverage for both a marked Welcome that must not initialize a leaf and an already-staged stale receipt that must be deleted without native join/commit attempts. The first owner run exposed unrelated `MlsSelfUpdateCadenceTest.kt` fixture compile errors (`ownerId` lambda binding and missing `MutableStateFlow` import); these were fixed and pushed. The owner reran `./gradlew :core:data:jvmTest --tests 'com.metoly.metochat.core.data.e2ee.MlsDeviceLifecycleCoordinatorCatchUpTest' --no-daemon`: **BUILD SUCCESSFUL in 38s**, 30 actionable tasks (9 executed, 21 up-to-date). The pasted output printed no test count, so no count is claimed. No Rust build/test, device test, live Postgres/Supabase validation, or deployment was performed.

This is the owner-supplied result for the filtered coordinator test command. Since no test count was printed, this record does not infer one.

## Acceptance matrix

| Acceptance | Current evidence | Remaining |
|---|---|---|
| Superseded server event is marked from a later event's pointer | SQL source gate, paging mutations, isolated lifecycle test; live read-only inspection confirms the current project has no `superseded_by_seq` output | Owner-authorized CLI repair of the remote-only history row, immediately followed by applying `20270118131700` and read-back/testing the function |
| Marked Welcome cannot reach decoding/native initialization | Kotlin source gate; owner-run filtered Gradle invocation succeeded (no test count printed) | Native/runtime path validation remains |
| Staged stale receipt is cleaned up and not retried | Kotlin source gate; owner-run filtered Gradle invocation succeeded (no test count printed) | Native/runtime path validation remains |
| Accepted Commit and Welcome are cryptographically bound | Native source inspection and mutation-gated check | Rust build/native test and integrated runtime validation |
| User-approved recovery initiator exists | Not in scope; assigned to P04-064 | Track and implement separately under P04-064 |

**Decision:** P04-063 remains open pending build/runtime evidence and review. Do not mark closed based on source inspection or mutation tests alone.
