# The E2EE measurement series — handover for the next agent

**Purpose:** everything needed to close the next roadmap box in this series without re-deriving the method. The work
itself is measured from the tree; this file is about *how the work is shaped, registered and verified*, and about the
mistakes this series has already paid for once.

Read `docs/qa/e2ee-owner-handoff.md` for the owner-facing narrative (its AUDIT entries are Turkish by the owner's
request), `PROJECT_RULES.md` §0 for the repo's English-only policy, and `MetoChat_E2EE_Remediation_Roadmap.md` §1.2
for what a checkbox is allowed to mean. This file does not restate those; it assumes them.

---

## 1. The standing task

One box at a time from the roadmap's phase list. A box produces **five artefacts**, in this order:

1. a security page under `docs/security/`;
2. a gate under `tools/verify-<box>.py` that re-derives every number on that page from files;
3. a mutation suite under `tools/test_verify_<box>.py` that proves the gate can fail;
4. three registrations: the roadmap box line + census rows, `docs/qa/static-verification-baseline.md`, and an AUDIT
   entry appended to `docs/qa/e2ee-owner-handoff.md`;
5. a commit pushed to the session branch.

Nothing in step 1 may depend on step 2's opinion, and step 2 must not quote step 1. The page states what the tree
does; the gate recomputes it from the same files. When they disagree, the *tree* wins and both artefacts move.

**The honesty rule, stated once:** never invent a quote, a number, or a result. If a layer was not run, the page says
so and the box's verdict stays what it honestly is — including "open", including "measured and it is zero". No silent
"assume green", and no "the owner probably ran it". A dated quote you did not re-read is an invention.

---

## 2. Environment: what you can and cannot do here

| thing | reality |
| --- | --- |
| Working dir | `/home/user/MetoChat` — a real checkout; relative paths resolve here |
| Gradle / NDK / `cargo` / devices | **not runnable here.** The owner runs them and pastes output. Until output is pasted, say "not run" |
| Python | `python3` (3.11). `unittest` only; no pytest, no pyflakes |
| Supabase | the `supabase` connector is on, and `execute_query` is **select-only**. Project ref used by this series: `wflcfgmqwymgqnuuxwqc` |
| Long commands | a `bash` call is killed at its timeout (default 30s). Run `python3 -m unittest discover …`, `scripts/verify-rich-push.sh` and the 54-gate sweep via `nohup bash -c '… > /tmp/X.log 2>&1'` and read the log in a later call |
| Git | `git` and `gh` are authenticated. Push only to the session branch. Do not merge, close, or rebase anything |
| Snapshots | only files under the repo root persist; `/tmp` is scratch. Cap ~128 MB / 10 000 files per turn — do not generate big artefacts |

**Git history can be behind the remote and the working tree can be ahead of both.** This has already happened in this
series: the sandbox came up with `HEAD` at the branch base while the files on disk were the tip's. Do not "fix" that
by committing 229 files. Reconcile first:

```bash
git ls-remote origin | grep <branch-slug>     # the real tip
git fetch origin <session branch>
git reset --mixed FETCH_HEAD                  # moves HEAD/index, never touches files
git status --short                            # must now show only this box's files
```

`--mixed` (never `--hard`) because the work you are about to commit lives in the working tree.

---

## 3. Where everything is

| path | what lives there |
| --- | --- |
| `MetoChat_E2EE_Remediation_Roadmap.md` | the roadmap, **at the repo root**. There is no `docs/plans/roadmap.md` |
| `MetoChat_E2EE_Remediation_Roadmap.md:84` / `:93` | the §1.3 census rows — P04 reads `67 / 13 / 54` and Total reads `**819** / 300 / 518` (columns: total, done, remaining) |
| `MetoChat_E2EE_Remediation_Roadmap.md:1446` | the current next open box: P04-015; P04-014 was measured and deliberately left open at `:1444` with its own evidence page and gate. P04-011 closed at `:1439`, P04-012 at `:1441`, and P04-013 remains open at `:1442`; P04-A ends at `:1434`, and the phase continues through P04-068 at `:1509` |
| `docs/security/mls-*.md` | the series' pages. Newest first: `mls-group-commit-sequence-and-prior-epoch-ordering.md` (P04-014, deliberately open), `mls-staged-commit-credential-and-roster-verification.md` (P04-013, open on purpose), `mls-group-commit-log-and-welcome-tables.md` (P04-011), `mls-rotation-on-removal-revocation-and-compromise.md` (P04-010, open on purpose), `mls-duplicate-delivery-before-second-mutation.md` (P04-009), `mls-group-epoch-sender-authentication.md` (P04-008, the **template**), `mls-group-state-persistence-and-staged-flush.md` (P04-007), `mls-add-proposals-and-claimed-keypackages.md` (P04-006), `mls-commit-binding-and-replay-context.md` (P04-005), `mls-group-creation-config-and-binding.md` (P04-003) |
| `tools/verify-*.py` | the gates (**55** now). Template: `verify-mls-group-epoch-sender-authentication.py`; newest closed-box gate: `verify-mls-group-commit-log-and-welcome-tables.py`; newest open-box gate: `verify-mls-group-commit-sequence-and-prior-epoch-ordering.py` |
| `tools/test_verify_*.py` | mutation suites. Template: `test_verify_mls_group_epoch_sender_authentication.py` (53 cases); newest: `test_verify_mls_group_commit_sequence_and_prior_epoch_ordering.py` (64), preceded by `test_verify_mls_staged_commit_credential_and_roster_verification.py` (64), after `test_verify_mls_group_commit_log_and_welcome_tables.py` (64), `test_verify_mls_rotation_on_removal_revocation_and_compromise.py` (64) and `test_verify_mls_duplicate_delivery_idempotency.py` (61) |
| `docs/qa/static-verification-baseline.md` | the registration table: §1's entry-point sentence (65 total / 59 `tools/verify-*.py`), one row per gate in §2, and the `discover -s tools` row (`1514` newest: 1253 prior + 64 P04-014 + 49 P04-015 + 48 P04-016 + 48 P04-017 + 46 P04-018 cases) whose count every page pegs to |
| `docs/qa/e2ee-owner-handoff.md` | AUDIT ledger (Turkish), appended at the end; newest is `AUDIT-409` |
| `tools/count-roadmap-census.py` | recomputes §1.3 from the task lines and refuses a table that does not reproduce |
| `scripts/verify-rich-push.sh` | the aggregate sweep (132 checks), and the script that compares the baseline's two entry-point numbers against the filesystem |
| `docs/qa/p06-011-client-idempotency-measured.md` | the prose precedent for idempotency/dedup language — read it before writing a dedup page |
| `docs/adr/0067-…`, `0078-…`, `0068-…` | ADRs several gates pin. Editing a page often requires editing its ADR row |

**Code roots — get these wrong and an absence grep looks like a finding.**

- Kotlin data layer: `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/` (there is **no** `com/oly/`).
  The MLS machinery is in `e2ee/` (`MlsAtomicCommit.kt`, `RoomMlsAtomicCommitStore.kt`, `MlsCommitJournal.kt`,
  `RoomMlsCommitJournalStore.kt`, `MlsReceiveRecoveryStartup.kt`, `MlsDeviceLifecycleCoordinator.kt`,
  `MlsWelcomeAcknowledgementStore.kt`, `MlsLeafProcessingStore.kt`, `MlsOutgoingMessageSender.kt`,
  `MlsRemoteRejection.kt`), the message path in `message/` (`MlsIncomingMessageProcessor.kt`,
  `OfflineFirstMessageRepository.kt`), DI in `di/DataModule.kt`.
- Crypto ports: `core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/` (`MlsConversationAdapter.kt`,
  `SerializedMlsConversationAdapter.kt`, `MlsTransportEnvelope.kt`).
- Room entities: `core/database/src/commonMain/kotlin/com/metoly/metochat/core/database/entity/`. MLS Room tables
  are **4**: `mls_commit_journal`, `mls_dedupe_markers`, `mls_incoming_events`, `mls_storage_records`.
- Native crate: `native/mls-core/src/` — `lib.rs`, `lifecycle.rs`, `operational_policy.rs`, `receive.rs`,
  `recovery_state.rs`, `send.rs`, `storage.rs`, `transport_aad.rs`.
- SQL: `supabase/migrations/*.sql` (**145** files at the time of writing). The **winning** definition of a function
  is the migration that
  `create or replace function`s it *last*; a `grant execute` line is not a definition.

---

## 4. The page: shape the gate will demand

Six-to-seven `##` sections is the house shape: §1 the classes/mechanisms table, §2 the hop-by-hop chain, §3 the
second half of the title, §4 the class or half that is absent, §5 what is measured absent, §6 the deployed read,
§7 layer verdicts + the not-claimed block. Then these **literal** strings, because gates grep for them:

- `**Box:** P04-0NN — **closed by measurement on YYYY-MM-DD for its acceptance text, with … written down.**` — one
  line, then the roadmap's demand sentence and `**Acceptance:**` sentence **verbatim**. Paraphrasing either is
  `F1`. An open box reads `left OPEN on purpose` instead, and must not also claim to be closed.
- a `MEASURED:` block, wrapped at **104 columns**, `key=int` pairs separated by `;`, one paragraph, no blank line
  inside. Every key must be a phrase the gate can re-derive, and the gate's `MEASURED_KEYS` order must equal the
  page's order — a renamed key is a finding, and so is a value that does not parse.
- `**Layer status.**` followed by `` `gradle`:`` … `` `probe`:`` — one verdict per layer. Either it admits there is
  no result ("not run", "none", with the reason) or it quotes a **dated** run **and** its count
  (`TOTAL 584 tests`, `36 passed, 2026-11-17`, `Ran 1061 tests`). A gate may peg a figure to a census it can recompute
  (`cargo` → the crate's `#[test]` count; `unit-test` → the baseline's discover row: **any number that row records is
  honest**, not only its newest).
- `**What is deliberately not claimed.**` as its own block, and for any deployed-schema claim a
  `` `select`-only read of project `<ref>` on YYYY-MM-DD`` marker naming what it read (`pg_get_constraintdef`,
  `pg_proc.prosrc`, the views/relations it matched). A read-back that neither reports such a read nor admits there
  was none is stale.

**Layout rules, all of them earned by a broken page:**

- wrap prose at ≤**118** columns, **never** wrap a table row, and keep blockquotes allowed to run longer;
- a continuation line inside a bullet is indented **two spaces**;
- no *line* may begin with a backtick — a line-leading code span breaks the per-line backtick-parity audit. Rewrite
  the sentence, do not add a leading word like "the";
- when re-flowing, wrap **per list item** (`initial_indent`/`subsequent_indent`), never a whole paragraph: a naive
  `textwrap` pass merges bullets and silently rewrites structure;
- re-grep **every** cite in the same turn that writes it, *after* the last reflow: page line numbers drift by 1–5
  with every edit, and a stale `:220` is exactly the kind of invented fact this series forbids.

---

## 5. The gate: API and contract

Copy the newest gate rather than writing one from scratch; the plumbing is the part that is easy to get wrong. The
useful seams, in `tools/verify-mls-duplicate-delivery-idempotency.py`:

| name | what it is for |
| --- | --- |
| `read`, `_test_spans`, `masked_lines` | a tolerant file read; brace-matched spans of `#[cfg(test)] mod tests { … }`; and the file's lines with test modules and comments **blanked, not deleted**, so a line number in the page stays a line number in the file |
| `prod_code`, `flat_prod`, `prod_line_hits` | production-only source, whitespace-flattened production-only text, and line numbers of hits |
| `measured(root)` | the dict behind the page's `MEASURED:` line — one derived int per key |
| `parse_measured(raw)` | the page's block; returns `None` (→ a finding) if any chunk is not `key=<int>` |
| `HOPS` | §2's rows as `("<n>", ((FILE, pattern-regex), …), (token, …))` — each row is checked against the code it cites and against the outcome tokens its own text promises |
| `PINS` | `{(rel, a, b): needle-regex}`: every cite the gate refuses to let drift. A pin must be *carried by the page*: if the page drops the cite, that is a finding even when the code still exists |
| `QUOTES` | quoted comment sentences `(file, sentence, where, in_comment)` — pin the **copied** text, and grep the line first |
| `CLAUSES`, `BORROWED` | clauses the page must carry so numbers cannot be quoted without their meaning, and the files it must name because that is where the gate reads from |
| `OVERREACH` + `NEGATOR` | lint the sentences the tree cannot support; split on `[.!?]` **and** `\n\n`, and skip a sentence that negates |
| `cite_findings` | resolve every `file.ext:12-15`; a bare `:12-15` inherits the last file named on that line, or on the nearest earlier line that names one. Out of bounds, backwards, landing on blank lines, or no longer holding its pinned needle → finding |
| `deployed_findings` | cross-check the deployed-schema claims back into the migrations that install them |
| `prose` | the page with code spans, table rows and the `MEASURED:` line removed — so an identifier inside a cell is not linted as a sentence, and a quote of the tree is not read as a product claim |
| `status_findings` | the §7 layer verdicts: each of `LAYERS` must be either an admission (`_UNRUN` before any run verb) or a dated run with a reported count |
| `findings(root)`, `check(root)`, `--report` | the seams the mutation suite asserts on; `--report` prints the measured dict |

Contract, in the series' numbering: `F1` shape/clauses/box line · `F2` the `MEASURED:` line agrees with the tree ·
`F3` the tick and the guards move together (**both directions**: a tick while a guard is gone, and an open box while
the guards stand) · `F4` the hop table · `F5` the cites · `F6` overreach · `F7` registrations, the deployed read, the
layer pegs. A gate that only fails in one direction is a gate that will agree with a stale page.

Two decisions to make before you write: does the box **hold** (gate keeps the tick, e.g. P04-008/009) or is it
deliberately **open** (gate refuses the tick, e.g. P04-004/007 — its F3 fires the moment the zeroes flip)? Write the
other direction on purpose; both were bug-found this way.

---

## 6. The mutation suite

Same staging pattern as the templates: `stage()` copies a list of repo files into a temp root (plus every `*.rs` in
the crate dir, because absence counts read the whole directory), `edit()`/`doc_edit()` mutate one file, `fnd(root)`
returns the gate's findings. Conventions that matter:

- `doc_edit` matches **whitespace-flexible words**, not physical lines — the page reflows, the cases must not.
- a red case names the *finding it expects* (`self.has(root, "F3: the roadmap ticks", …)`), so a gate that changes
  wording cannot quietly stop testing the thing;
- **witnesses are mandatory**, and they are the cases reviewers read first: an honest re-wording, a bare cite that
  inherits its file, a re-citation after a line insertion, and a count the peg row already records must all stay
  **green**. A suite with only reds is a suite that grades the page's history;
- include the renumber pair: page-only renumbering is *still* a finding, and green only after the gate's own `PINS`
  are shifted in memory (`guard.PINS = moved; try: … finally: restore`). Re-citing is not re-anchoring;
- for a box whose argument is an absence, install the presence in a case (a new `Proposal` arm, a `lifecycle`
  predicate, a `conversation_id` column). An absence nobody can break is not measured;
- and write the case that catches the *gate*: four of the P04-009 cases exist because the gate's first run printed 19
  findings that were its own bugs (`fun` vs Rust `fn`; cite inheritance; paraphrased quotes; a `TODO|TBD|placeholder`
  rule that tripped on the page's own word "placeholder").

Run it alone and in combination:
`python3 -m unittest tools.test_verify_<box>` → then the neighbours that read the same registrations.

---

## 7. Registration mechanics

1. **Roadmap box line:** `- [ ] **P04-0NN …**` → `- [x]`, plus one `  * **MEASURED YYYY-MM-DD — …**` sub-bullet that
   states the figures and the limit, in the neighbours' voice (single long line, no wrap).
2. **Census:** the phase row and the Total row move **together** — `67 / 13 / 54` and Total `**819** / 300 / 518`.
   Then `python3 tools/count-roadmap-census.py` must print
   `PASS: … §1.3 reproduced exactly`. The tool grades Total against the phase rows, so ticking one box means editing
   two table lines; nothing else in the file moves.
3. **Baseline:** (a) each gate row is keyed on its own command, so the anchor to search for is the string
   `python3 tools/verify-<box>.py` as the first cell — that is how the row is found again later;
   (b) add that row, opening its verdict cell with `**P04-0NN (closed by measurement)**` (or
   `**P04-0NN (open on purpose)**`), and name in it the page, every figure, and each direction the gate fails in;
   (c) bump **both** numbers in §1's entry-point sentence — the total and the `tools/verify-*.py` count — because
   `scripts/verify-rich-push.sh` compares them to the filesystem, where the total is
   `tools/verify-*.py` + `scripts/verify-*` + `tools/design-system-reuse-check.py`; (d) once the suite exists,
   raise the `discover -s tools` row's count and keep the older numbers in its newest-first chain, because pages
   peg their dated `unit-test` quote to a number that row records — any of them, not only its newest.
4. **Handoff:** append `### AUDIT-NNN — <one-line verdict> (YYYY-MM-DD)` in Turkish, with bullets: `Kutu` (tick +
   census + numbers), the figures, the argument's hinge, the deployed read, `Kapı tekniği`, `Yeşiller` (exact run
   results), `Koşulmayanlar` (what was not run and why), `Kalan` (what the next box inherits). Re-wrap to ≤126
   columns and keep code spans whole — a path split inside backticks renders as a broken claim.
5. If the new page closes something an older page deferred to, re-read that older page (e.g. P04-005 §5 defers to
   P04-009) — but do not rewrite a neighbour's page to satisfy your gate. Fix your page; and when a *shared* row
   (the discover count) breaks a neighbour's case, fix the case's assumption, not the neighbour's quote. That was
   done for two P04-008 cases and it is the only kind of neighbour edit this series makes.

---

## 8. The battery, in order

```bash
python3 tools/verify-<box>.py                      # must print PASS and the MEASURED echo
python3 tools/verify-<box>.py --report             # the dict; paste these numbers, never the page's
python3 -m unittest tools.test_verify_<box> 2>&1 | tail -3
python3 -m unittest tools.test_verify_<box> tools.test_verify_mls_group_epoch_sender_authentication 2>&1 | tail -3
for f in tools/verify-*.py; do python3 "$f" >/dev/null 2>&1 || echo "FAIL $f"; done   # expect silence
python3 tools/count-roadmap-census.py | tail -2
bash scripts/verify-rich-push.sh | tail -2          # expect "N checks, 0 failure(s)"
python3 -m unittest discover -s tools -p 'test_*.py'   # long: run in background, read /tmp/X.log
```

Formatting audit on the page you wrote:

```bash
awk 'length($0)>118 && !/^\|/ {print FILENAME":"NR" len="length($0)}' docs/security/<page>.md
awk '/^MEASURED:/,/^$/{ if (length($0)>104) print "wide:",$0 }' docs/security/<page>.md
grep -n "^ `" docs/security/<page>.md              # line-leading code span: rewrite the sentence
grep -c "^- " docs/security/<page>.md               # bullet count, for the handoff's own sentence
```

A green gate is **not** compile-proof: it grades text. Say "the gate passes", never "the build passes".

---

## 9. Failure modes this series has already paid for

1. **Invented symbols.** Several were written into drafts and do not exist: `SelfProposalAlreadyPending`,
   `should_process_external_proposal`, `external_commit_processed`, `MlsGroupStateProjector.kt`,
   `dataSource/RealtimeDeliveryDedup.kt`, `docs/plans/roadmap.md`, a `verify-mls-commit-binding-and-replay-context.py`
   (the sibling page names a gate that was never written). Grep before you name, and if a name is absent, say
   "absent" rather than describing it.
2. **Wrong package root** → every absence grep "finds" something. The root is §3's, not `app/src/main/…`.
3. **Cite drift after reflow** (220 → 225, 281-287 → 287-288, 887 → 888 in the last box alone). Re-grep per turn.
4. **Quoting a comment from memory.** Copy the line with `grep -n` in the same turn, and note that kdoc wraps with a
   leading ` * ` — a whitespace-collapse alone leaves the bar inside the sentence.
5. **`fn` vs `fun`.** Kotlin says `fun`, Rust says `fn`; a body extractor matching one of them silently counts 0 in
   the other language. Match `fn|fun` (or scope the regex per file).
6. **Counting commas/proxies where structure matters.** AAD field lists carry a trailing comma; a `WHERE` with
   `exists ( … and … )` has more `and` keywords than predicates; a `grant execute` line can out-sort a definition.
   Count by parenthesis depth or by `create or replace function`, and check the count the page claims.
7. **A gate stricter than the tree** (demanding `close()` from files that exit via `process.exit`) or **weaker than
   the page** (an early `return` swallowing a diagnosis). Both were real; the suite is where they get caught.
8. **A negation-blind overreach lint**: "proposals are **not** deduplicated" must stay green while "the proposal
   queue deduplicates each ref" is red. Sentence-split, then consult `NEGATOR`.
9. **`execute_query` is read-only**, and a `select` on `information_schema` is not a claim about the app: report
   what the catalog said, on what date, and let migrations corroborate it.
10. **The gate's own lint on your page's word choice** (its `placeholder` rule fired on the page's legitimate
    "opaque placeholder"). Fix the page's wording; do not weaken the rule to make a run green.

---

## 10. State as of 2026-11-17

- Closed by measurement with a page and a gate: P04-002…P04-006, P04-008, P04-009, P04-011, P04-012, P04-030, P04-032,
  P04-039, P04-020, P09-012/013/024/030, and earlier phases (see the census: **819 / 300 / 518**).
- Deliberately **open**:
  - **P04-014:** measured and deliberately left `[ ]` open. **4** group locks, **1** event insert,
    **0** event-row updates/deletes, **3** epoch-ascending replay clauses, and **2** client catch-up
    entries hold. Separate sequence and claimed-prior-epoch fields remain **0**, DS MLS validators
    remain **0**, epoch hard-gates are **2**, and skip/supersede paths are **0**; its gate has **64**
    mutation cases. The invalid-row deadlock is a liveness finding, not a claim that clients merge an
    unverified commit. Evidence: `docs/security/mls-group-commit-sequence-and-prior-epoch-ordering.md`.
  - **P04-013:** sender signature + 4 `(account_id, device_id)` checks + 3 recipient
    `encode_committed_leaf_set` gates hold, but 0 pre-merge `StagedCommit` inspections, 0 peer
    `signature_key`-to-fingerprint checks, 0 inbound `committedLeafSet` or directory/`keyHistory` reads,
    and 0 recipient commit/Welcome tests — its gate refuses the tick.
  - **P04-010:** the second acceptance half holds, but all three rotation triggers measure 0, there are
    3 server Add-only blockers, and `deleteConversationGroup` has the 36-byte vs 16-byte key mismatch —
    its gate refuses the tick.
  - **P04-007:** 0 transactions around a flush and 0 savepoints — its gate refuses the tick.
  - **P04-004:** 0 carriers; the 64 vs 150 pair remains unreconciled.
- **Next box:** P04-019 (`MetoChat_E2EE_Remediation_Roadmap.md:1456`) — invalidate cached leaf sets on membership/credential changes; subsequent sends must use the newly committed epoch rather than a stale snapshot. Its P04-018 neighbour is now documented in `docs/security/mls-admin-role-authority.md`, which measured that the admin role lives only in `conversation_participants` and that `accept_mls_group_commit` applies no role filter — the first box in this series whose acceptance the shipped code denies rather than merely leaves unbuilt.

  commit-hardening and replay migrations, ADR 0077, plus the Kotlin catch-up coordinator.
- **Current static-verification state:** 61 total verifier entry points, 55 `tools/verify-*.py`, and
  1317 tools tests (1253 prior plus the new 64-case P04-014 suite); the full suite was rerun after the
  AUDIT-408 sender edit and passed under AUDIT-409. AUDIT-407 remains the P04-014 evidence record; AUDIT-408
  records the sender-warning cleanup and pending owner Gradle rerun; AUDIT-409 records this full suite and the
  open-box triage, with no checkboxes closed. Roadmap census remains **819 / 300 / 518**.
- **Owner layers still missing (do not fill them in):** `scripts/selftest` output and `native/mls-core/validate.sh`
  after P04-008's tree; pages keep quoting the dated AUDIT-398 (`TOTAL 584 tests … 76 classes`) and `36 passed`
  figures instead.
- **Parked by the owner:** no device is attachable (`adb: no devices/emulators found`, Gradle
  `DeviceException: No connected devices!`). Keep `device`/`probe` verdicts honestly un-run; do not re-offer the
  device commands or new instrumentation cases unless asked. `MlsReceiveProcessDeathTest` measures staged journal
  recovery across a second recovery — it is **not** duplicate-delivery coverage, and no page may imply it is.

## 11. Commit and push

```bash
git add -A && git commit -q -F - <<'MSG' … MSG   # English, box-first subject;
#   body = figures + what moved + what was not run
git push origin <session branch>
```

The subject line style of the series, verbatim from the last one:

```text
P04-009 closed by measurement: two classes meet a gate, the third meets no path
```

The body must name the counts a reviewer cannot recompute from the diff (gate lines, case count, run results)
and must repeat the un-run layers, so a reader of `git log` alone learns the limit. Open a PR **only** on request:
`gh pr create --base main --head <session branch> --fill`. Never merge or close one; the branch is tracked by the
session and renaming it breaks that tracking.

Keep the session memory (the `<arena-system-message>` block) current at the end of every turn: what shipped, the
exact next-step fix list, the file map for the *next* page's pins, and the failures worth not repeating. This series
has been continued across many resets; the memory and these artefacts are the only continuity.

## 12. Keeping this file as true as the pages it describes

Every count in here is the kind that drifts: the gate total (§2, §3), the census row (header of §7), the newest AUDIT
number (§3), the next open box (§10), and each line number quoted anywhere. They are **greppable facts**, so update
them in the same commit as the box that moves them, with the same rule as everywhere else in this series — re-read
the line in the turn that writes it:

```bash
ls tools/verify-*.py | wc -l                                # the gate total
grep -n "^| P04 \|^| \*\*Total" MetoChat_E2EE_Remediation_Roadmap.md
grep -n "^- \[ \] \*\*P04-0" MetoChat_E2EE_Remediation_Roadmap.md | head -2
grep -n "^### AUDIT-" docs/qa/e2ee-owner-handoff.md | tail -1
```

The open-box grep will list P04-004 and P04-007 first: those two are open *by measurement*, not waiting for an
agent, and a handover that puts them at the head of the queue will get the next one to re-litigate a flush that
still has no transaction around it. Work the first box in §10's order instead.

If a paragraph here turns out to be wrong, fix the paragraph and say so in the box's AUDIT entry — a method document
that quietly keeps a stale instruction is how the next agent re-pays for a mistake this one already made.
