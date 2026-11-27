# P04-031 — ordered commit catch-up from the last locally merged epoch

**Box:** `P04-031 [IMPL]` — *"Implement ordered commit catch-up from the last locally merged epoch."*
**Acceptance:** *"gaps produce a blocked state rather than trusting an arbitrary latest roster."*
**Verdict:** the **ordering half holds**, and it holds more carefully than most code in this series: the page is
ordered by the Delivery Service's `commit_seq`, the cursor is independent of the MLS epoch, a rejected candidate
cannot advance state, and a page that fails to move the cursor is refused with a named diagnostic rather than
re-read forever. The **gap half does not hold**. An event whose `claimed_prior_epoch` is *ahead* of the local epoch
is not detected as a gap at all — there is no comparison, no code, and no state for it.

## 1. The measured figures

| Figure | Value |
| --- | --- |
| `claimedPriorEpoch` comparisons in the coordinator | **19** |
| of which `<` — a stale candidate, skipped by advancing the in-call cursor | **3** |
| of which `==` — the internal consistency check `epoch == claimedPriorEpoch + 1` | **4** |
| of which `>` — **a gap ahead of the local epoch** | **0** |
| `GroupCommitCatchUpStalled` raise sites | **3** |
| gap-specific failure codes in `MlsFailureCode` | **0** (of **52** codes) |

The server side matches. `get_mls_group_commit_events` filters `claimed_prior_epoch >=
greatest(coalesce(p_after_epoch, 0), 0)`, so a page selected with `afterEpoch = localEpoch` returns every later
candidate — including ones several epochs ahead. Nothing in the predicate requires adjacency.

## 2. What the ordering half gets right

This is worth stating precisely, because the acceptance fails for a subtler reason than "catch-up is unimplemented".

- **The page is ordered by `commit_seq`, not by epoch.** `order by o.commit_seq asc`, with the byte budget applied
  as a running sum over that same order (`20270118131700_mls_group_commit_sequence.sql:347-361`).
- **The cursor is deliberately not MLS state.** The comment states it: a rejected event advances "only this
  in-call DS sequence cursor … it never changes native state or becomes a persistent skip." A rejection therefore
  cannot silently swallow a commit.
- **The page's epoch is pinned at request time.** Later events in the same page that claim the old prior epoch are
  skipped by cursor advance rather than by a second native merge attempt (`:920-924`), which prevents a same-page
  candidate from being applied on top of an epoch it never saw.
- **A stalled cursor is refused, not looped.** Three call sites raise `GroupCommitCatchUpStalled`, including the
  non-advancing-sequence case and the stalled-page-cursor case. That is exactly the "blocked rather than
  arbitrary" shape the acceptance asks for — applied to *sequence*, not to *epoch*.

## 3. What the gap half does not do

At `MlsDeviceLifecycleCoordinator.kt:945-991` the loop reads a page, skips candidates with
`claimedPriorEpoch < localEpoch`, and otherwise hands the event to `joinAcceptedEventInternal`. That function
(`:537-...`) validates shape, computes the local epoch, and either joins or refuses — but it never asks whether
`event.claimedPriorEpoch == localEpoch`.

The consequences, in the order they matter:

1. **A gap is not a blocked state; it is an OpenMLS attempt.** If this device merged epoch *n* and the next
   available candidate claims prior epoch *n+2*, the commit is offered to native code that has no state for
   *n+1*. OpenMLS refuses (it cannot advance across a missing epoch), so the honest outcome — a refusal — does
   happen. But it happens *downstream*, as a generic `Rejected`, not as a distinguishable gap.
2. **The refusal is then retried indefinitely.** On `Rejected` the loop sets `hasUnresolvedRejectedCandidate` and
   advances the cursor to look for a replacement at the same epoch. If none is found the page empties and the
   function returns `false` — so the caller sees a bare failure with no reason. The same event is surfaced again on
   the next synchronise. That is the P04-026 shape one layer up: a permanent condition rendered as a retryable one.
3. **Nobody can tell a gap from a corrupt commit.** `GroupCommitCatchUpStalled` is raised only when a *cursor*
   fails to advance. A gap produces `Rejected`, which is also what a malformed byte string produces. The operator
   sees the same signal for "this device missed two epochs" and "this commit is garbage".

## 4. Why the box stays open

The acceptance has two clauses and only the first is implemented. The second is not a missing guard on an
existing path — the path exists, and what is missing is the *comparison*: `0` sites check for a positive epoch
gap, and `0` of 52 failure codes can name one.

Closing it means adding the check the list above makes obvious: before offering an event to native code, compare
`event.claimedPriorEpoch` with the local epoch and, when it is greater, refuse with a distinct code and surface a
blocked state that a caller can render. That is a small change with a large consequence — the difference between
"catch-up failed" and "you are missing an epoch, here is which one".

The gate refuses the tick while the positive-gap comparison count is `0`.

## 5. Layer status

`gradle`, `cargo`, `device` and `probe` were not run. Every figure is read from
`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt`,
`MlsFailureDiagnostics.kt`, and `supabase/migrations/20270118131700_mls_group_commit_sequence.sql`. No live
catalog read was made.

Gate: `tools/verify-mls-ordered-commit-catch-up.py`; mutation suite
`tools/test_verify_mls_ordered_commit_catch_up.py`.
