# P04-063 — bind a Welcome to the winning Commit, not only a caller-supplied hash

**Box:** `P04-063 [IMPL]` — *Bind each Welcome to the exact winning commit hash rather than only an epoch number.*

**Status: OPEN.** Source guards and mutation tests pass; the owner-reported filtered Kotlin JVM run selecting both superseded-Welcome guard tests completed successfully (no test count was printed). The approved migration is applied to project `wflcfgmqwymgqnuuxwqc`, migration history records version `20270118131700`, and live read-back confirms `superseded_by_seq`. The owner-reported pinned native validator passed on the prior source (37 Rust tests, formatting, build, feature audit, and binding generation). I have now added a native regression test pairing a Commit with a different same-group/same-epoch Welcome; it has not yet been compiled or run. Integrated runtime/device evidence and review remain outstanding; this is not a device-level proof.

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
- The owner ran `rustup toolchain install 1.91.0 --component rustfmt` and `./native/mls-core/validate.sh` locally on Apple Silicon. Reported result: formatting passed; **37/37 Rust tests passed**; default-feature build passed with four `dead_code` warnings; default and bindgen feature audits passed; UniFFI Kotlin binding generation completed. The optional ktlint auto-format step warned that ktlint was not installed; the validation script still finished with PASS. This validated the source before the new native regression test below, so the validator must be rerun. `adb` is unavailable here, and the previously accepted P04-068 two-device proof must not be rerun.
- Added `join_group_rejects_a_welcome_from_a_different_commit_without_flushing` in `native/mls-core/src/send.rs`: two independent Add commits share GroupId, prior epoch and target epoch; the test supplies Commit A with Welcome B and expects `WrongGroup` with no joined group flushed. The owner's first rerun stopped at `cargo fmt -- --check` because the nested `MlsStorageProvider` expression needed to be on one line. I applied that formatting correction; the Rust test/build rerun is still pending because the sandbox has no Rust toolchain.
- Supabase project `wflcfgmqwymgqnuuxwqc` was healthy. Following the already-authorized migration-history repair for remote-only `20261122222850`, I applied the reviewed sequence migration with the Supabase connector. Two attempts rolled back: the first exposed the live supersedes-FK dependency on the sequence unique constraint; after reordering the drops, the second exposed the existing four-argument reader's changed return type. The migration was corrected to drop the FK before its referenced unique constraint and drop the existing four-argument overload before recreation. The successful connector migration initially recorded its own generated version (`20261123124048`); I corrected that single row to the repository's exact version `20270118131700` and canonical name `mls_group_commit_sequence`. Read-back confirms the migration history contains `20270118131700` and no longer lists `20261122222850`; the four-argument `get_mls_group_commit_events` returns `superseded_by_seq`, and the live welcome bound, sequence unique constraint, and same-group supersedes foreign key have their intended definitions. No history repair was repeated for `20261122222850`.
- Added focused Kotlin coverage for both a marked Welcome that must not initialize a leaf and an already-staged stale receipt that must be deleted without native join/commit attempts. The first owner run exposed unrelated `MlsSelfUpdateCadenceTest.kt` fixture compile errors (`ownerId` lambda binding and missing `MutableStateFlow` import); these were fixed and pushed. The owner reran the full coordinator test class with `./gradlew :core:data:jvmTest --tests 'com.metoly.metochat.core.data.e2ee.MlsDeviceLifecycleCoordinatorCatchUpTest' --no-daemon`: **BUILD SUCCESSFUL in 38s**, 30 actionable tasks (9 executed, 21 up-to-date). The pasted output printed no test count, so no count is claimed. The owner later reported the complete native validator result above.
- The owner then reran just `supersededWelcomeIsSkippedBeforeCommitOrWelcomeDecoding` and `supersededStagedWelcomeReceiptIsDiscardedBeforeCatchUpRetries` via two exact `--tests` filters with `--rerun-tasks --no-daemon --console=plain`. Reported **BUILD SUCCESSFUL in 1m 18s**, 30 actionable tasks executed. Gradle printed no per-test count; this is recorded as a successful filtered invocation, not an independently confirmed count.
- No device/runtime test of a superseded Welcome was performed. Live Supabase migration/read-back was performed separately; neither it nor the native crate validation alone proves the integrated client path.

These are owner-supplied results for filtered coordinator test commands. Neither printed a test count, so this record does not infer one.

## Acceptance matrix

| Acceptance | Current evidence | Remaining |
|---|---|---|
| Superseded server event is marked from a later event's pointer | SQL source gate, paging mutations, isolated lifecycle test; applied migration history and live four-argument function read-back expose `superseded_by_seq` | Native/runtime verification remains; no device-level test is claimed |
| Marked Welcome cannot reach decoding/native initialization | Kotlin source gate; owner-reported exact filtered test succeeded; no test count printed | Native/runtime path validation remains |
| Staged stale receipt is cleaned up and not retried | Kotlin source gate; owner-reported exact filtered test succeeded; no test count printed | Native/runtime path validation remains |
| Accepted Commit and Welcome are cryptographically bound | Native source inspection and mutation-gated check; added a Rust mismatched Commit/Welcome regression test that asserts refusal before flush | Rerun pinned native validator on the new test; integrated runtime/device validation and review |
| User-approved recovery initiator exists | Not in scope; assigned to P04-064 | Track and implement separately under P04-064 |

**Decision:** P04-063 remains open pending build/runtime evidence and review. Do not mark closed based on source inspection or mutation tests alone.
