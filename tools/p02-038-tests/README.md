# P02-038 directory-fetch bound tests

Replays `20270118123800` (the directory table, constraints included) → `20270118124700` (the read as it shipped
before this box) → `20270118131600` (the read with the bound) into **PGlite**, then re-creates the pre-bound body
under the name `unbounded_directory` so the two definitions can be *compared* instead of described.

```
npm install
npm test
```

## What it pins

11 groups, in order:

1. **The redefinition is additive.** At 400 rows the bounded read returns exactly the same rows, in the same order,
   with the same column names — compared by `assert.deepEqual` on the two result arrays, so a reordering or a
   renamed column fails here rather than in a client's DTO.
2. **The boundary is inclusive.** 10 000 rows is *answered*: 10 000 objects out, no refusal. This is what the
   probe's `+ 1` and the comparison's `>` are for, and a `>=` off-by-one is caught by this group, not by reading.
3. **One row over refuses and answers nothing.** `EE035`, and the same refusal survives being wrapped
   (`select count(*) from get_mls_conversation_devices(...)`) — the failure happens before a row exists, so there
   is no prefix to consume.
4. **The refusal hides nothing.** The pre-bound read still returns all 10 001 rows from the same data: "too large"
   is a different statement from "empty", which is the distinction the client's `AppResult.Failure` branch depends on.
5. **Detecting the overflow costs the ceiling, not the history.** A single-participant conversation is filled with
   30 001 rows (4× over), and the probe — the shipped text with only its plpgsql assignment removed, because
   `explain` cannot take `select count(*) into x` — plans to a `Limit` node whose `Actual Rows` is 10 001. The
   claim is read off the plan, not off a stopwatch.
6. **The bound is not an oracle.** No claim → `EE401`; a signed-in caller outside the oversized conversation →
   `EE007`, never `EE035`; a group with `group_e2ee_enabled` off → `EE007`. The pre-existing refusals all run
   first, so the ceiling cannot be used to measure the size of somebody else's group.
7. **The ceiling is not a client knob.** As `authenticated`, `select public.mls_directory_row_limit()` is
   `42501`, while the read — `security definer`, and the owner of that function — still uses it. A revoke that
   broke the definer path would fail this whole file, not just this group.
8. **One oversized conversation does not starve its neighbours.** The three-account sibling is answered in full
   while the 10 001-row one refuses, which is the `cp.conversation_id = p_conversation_id` in the probe being real.
9. **The deployed number is the derived number.** The catalog's function returns 10 000 = 100 × 100, its comment
   still says P02-038, and the read is still `security definer` with a pinned `search_path`.
10. **The bound is a size limit, not only a count.** The projection serialises to 250 bytes per row *in this
    harness*, so the ceiling is a maximal answer near 2.4 MB. Group 10 asserts the width stays inside the band the
    prose quotes, so the sentence rots loudly instead of silently.
11. **The refusal says nothing it should not.** `mls_directory_too_large` and nothing else in the message: no row
    count, no ceiling, no account id, no ciphersuite.

## What it concedes

- **The rows are generated, not earned.** 10 001 directory rows are fabricated as `revoked` generations in bulk.
  Nothing here says reaching the ceiling is *likely* — it says the ceiling binds at the row it names. The
  P02-036/P02-037 quotas are what make honest growth slow, and they are measured in their own harnesses.
- **The `MC015` group cap is not exercised.** `add_group_members` needs `friendships`, `profiles` columns and the
  membership-event chain; staging that chain here would make this file a group-conversations test with a bound
  attached. The 100-participant factor of the derivation is pinned statically instead, by
  `tools/verify-directory-fetch-bound.py` rule B6 — which fails the day the cap moves without the ceiling being
  re-derived.
- **Nothing is written through the app's RPCs.** Rows go in as the owner because the subject is the read's bound;
  `register_mls_device`'s path is `tools/p02-036-tests/`'s subject.
- **The chain is three files, not six.** This fixture applies `20270118123800` → `124700` → `131600`, so
  `mls_devices` here carries **no** user trigger — while the deployed table carries one, the `mls_devices_key_history`
  recorder from `20270118124000`. That asymmetry is not a bug in the bound; it is a bug in a *read-back expectation*
  this file helped produce: the SQL in `docs/qa/e2ee-owner-handoff.md` was executed against exactly these three files
  and reported `0` triggers, and the owner's live database correctly answered `1`. Measuring a number is not the
  same as measuring it on the tree the reader will run it on. So: nothing in this directory measures the trigger
  census, the ledger appends, or the enrollment path — say so in prose rather than quietly generalising a fixture.
- **The stub tables are the stub tables.** `profiles`, `conversations`, `conversation_participants` and
  `device_keys` (the last only so `20270118123800`'s own additive-migration guard finds its legacy directory) are
  minimal; only the predicates this read uses are real.
- **`Actual Rows` is a plan measurement.** Group 5 shows the probe stops early by the shape Postgres reports, not
  by elapsed time. A plan that reads 10 001 rows in a colder cache is still 10 001 rows, and that is the property.
- **A green run is not a deployment.** An unapplied migration is a hypothesis; this makes it a hypothesis that has
  been executed on a fresh database. The live read-back lives in `docs/qa/e2ee-owner-handoff.md` (AUDIT-374).

`node_modules/` is gitignored, so the checkout carries `package.json` + the lockfile and nothing else.
