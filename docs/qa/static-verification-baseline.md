# Static verification baseline — what runs, what passes, and why one check is red

**Measured:** 2026-11-09, repository root, sandbox toolchain (Python 3.11; no JDK/Gradle/Xcode run).
**Task:** P00-105.
**Scope:** the repository's toolchain-free verifiers. **None of this is a build, a device test, a
cryptographic test, or a deployment.** Owner-run Gradle/Xcode/device procedures are separate and
remain open.

---

## 1. Why this document exists

The repository has **54 separate verifier entry points** and no aggregate runner — 48 `tools/verify-*.py`,
5 `scripts/verify-*`, and `tools/design-system-reuse-check.py`, counted on 2026-11-17 rather than copied
forward (nine at the time of the original P00-105 sweep; `verify-migration-schemas.py` was added under
P00-109; `verify-mls-revoke-claims.py` under P03-098; `verify-realtime-hints-only.py` and
`verify-cursor-derived-not-stored.py` under P03-050/P03-051; `verify-send-receive-invariants.py` under P03-056;
`verify-signout-separation.py` under P02-029; `verify-key-history-adr.py` under P02-052; `verify-push-cleanup-retry.py` under P02-032; `verify-session-device-copy.py` under P02-054; `verify-directory-trust-doc.py` under P02-040; `verify-registration-quota.py` under P02-036; `verify-key-update-quota.py` under P02-037; `verify-revocation-audit.py` under P02-039; `verify-revocation-latency-doc.py` under P02-035; `verify-push-cleanup-scoping.py` under P02-028; `verify-directory-fetch-bound.py` under P02-038; `verify-witness-hygiene.py` under the P02-063 scouting pass (AUDIT-375), which counts the PGlite witnesses rather than the SQL they read; `verify-rollback-limits-doc.py` under P09-013, which reads the rollback procedure against the migration tree it describes; `verify-deploy-order-doc.py` under P09-012, which reads the deployment order against the functions and the migrations it depends on; `verify-operator-boundary-doc.py` under P09-024, which reads the README's operator section against both the migrations and the numbers a live read produced; `verify-incident-rollback-note.py` under P09-030, which reads the incident note against the migration chain (every action it offers must be a function that exists) and against its own wording rules; `verify-catchup-epoch-ceiling.py` under P04-032, which compares one epoch ceiling across Rust, Kotlin and ADR 0078; `verify-admin-sql-authority.py` under P04-012, which reads who may submit a commit out of the definer function body that decides it; `verify-leaf-ceiling-and-size-bounds.py` under P04-030, which pins the leaf ceiling across layers and the order the refusal has to arrive in; `verify-rpc-parameter-contract.py` under AUDIT-383, which reads every `.rpc(` call site against the winning migration signature rather than against the DTO that only carries the values — the sentence exists because a green Kotlin test once asserted a JSON body that production never sends; `verify-group-fs-pcs-limits.py` under P04-039, which reads one set of group secrets against the two trees that bound them and fails when a page lets an enrollment, a device removal or a recovery reach a former member; and `verify-realtime-authz-cache-limits-doc.py` under P04-020, which re-derives the two halves of the realtime authorization story from the migration tree — policy per read, membership per join — rather than trusting a page that describes them; and `verify-group-lifecycle-adr.py` under P04-001, which regenerates ADR 0068's lifecycle table from the migrations and refuses a sentence that hands MLS a metadata promise the Delivery Service cannot keep; and `verify-mls-group-identity-mapping.py` under P04-002, which counts the row shapes, the ciphersuite literals and the envelope's two field lists instead of trusting the page that describes them; and `verify-mls-group-creation-config.py` under P04-003, which reads the create path's config, staging and identity-binding out of `native/mls-core/src/` — merging wrapped comment lines first, because every contract sentence in that crate lives inside a comment; and `verify-mls-membership-policy-carriers.py` under P04-004, which is the one gate written to keep a box *open* and therefore has to fail in the other direction too; and `verify-mls-commit-binding-context.py` under P04-005, its mirror image — a gate written while the box it guards was already closed, so it challenges the tick as readily as the prose, and re-derives all seven figures on the page instead of quoting them; and `verify-mls-add-proposal-keypackage-consumption.py` under P04-006, its near-neighbour, which counts three **absences** as figures (0 lifecycle predicate in the claim RPC, 0 conversation column on the mailbox, 0 standalone proposal sites) because a page about an implemented box goes stale in the quiet direction — the code changes, the sentence stays, and nothing about the box looks wrong. The two numbers in this sentence are now checked against the tree by `scripts/verify-rich-push.sh`, because every closed box adds a gate and a census that lives only in prose drifts silently. Nothing recorded
which of them actually pass, so a red check could sit unnoticed — or worse, be assumed broken and
ignored. Two problems were found by running all of them and reading the failures:

1. `scripts/verify-chat-encryption-ui.sh` was **failing on stale assertions**, not on a security
   regression (§3).
2. `tools/verify-room-schemas.py` fails **correctly** and must not be "fixed" (§4).

## 2. Measured baseline

Exit codes measured directly, not through a pipe (see §5 on that measurement trap).

| Command | Exit | Meaning |
| --- | --- | --- |
| `python3 scripts/verify-app-icons.py` | 0 | Android/iOS/desktop/Play icon structure OK |
| `python3 scripts/verify-compose-resources.py` | 0 | 1451 XML values (measured 2026-11-16; the row said 1379); no iOS bundle checked |
| `python3 tools/design-system-reuse-check.py` | 0 | No new Material widgets; 25 files of known debt |
| `python3 tools/verify-storage-erasure.py` | 0 | Ratchet holds: 3 known-unsafe baselined, no new offender |
| `python3 tools/verify-product-claims.py` | 0 | **23 rules** (P06-018 added four, P02-053 added `key-transparency`, P04-039 added `group-pcs`, which refuses group copy promising post-compromise recovery while no self-update round trip exists and accepts the negated form), 12 string files + README, §6a disclosure present |
| `python3 tools/verify-manifest-limits.py` | 0 | **P06-012/P06-021**: spec limit table recomputed from the Kotlin constants; `MAX_CHUNK_COUNT` = 800 **in the spec and in `AttachmentManifestLimits`**, and the manifest must *enforce* the bound it declares |
| `python3 tools/verify-kotlin-io-imports.py` | 0 | **AUDIT-171**: every ambiguous kotlinx-io extension call (`buffered`, `readByteArray`, `readString`, `writeString`) has its import, in files that already use kotlinx-io. Exists because a missing one is reported by the compiler as a candidate mismatch against `java.io`, which points at the wrong thing. |
| `python3 tools/verify-migration-schemas.py` | 0 | **P00-109**: 13 migrations / 29 columns agree; **8** rebuilds skipped, 2 blocked (§4a) |
| `python3 tools/verify-mls-revoke-claims.py` | 0 | **P03-098**: the device-revoke path is wired RPC→dialog, its copy states the limit it respects, and `canBeRevoked` equals the lifecycle predicate as read from the winning definition of `revoke_mls_device` — comments stripped first (a rule that reads a body with regexes must not be movable by prose; 16 mutation cases, one of which asserts exactly that) |
| `python3 tools/verify-realtime-hints-only.py` | 0 | **P03-050**: every Realtime consumer answers `Flow<Unit>` (typing/presence waived, named, payload shape checked), the peer envelope stays in one file, the six survivability lines are in place, the MLS commit path has no notification input; 19 mutation cases |
| `python3 tools/verify-cursor-derived-not-stored.py` | 0 | **P03-051**: both sync streams derive their read position from committed state (Room rows / the vault epoch), the page lands in the transaction that follows the fetch, no storage schema element holds a sync position; 12 mutation cases |
| `python3 tools/verify-send-receive-invariants.py` | 0 | **P03-056**: ADR 0048 §2.3.2 keeps every send/receive invariant and its line citations, `submit(...)` cannot produce ciphertext (no `prepare`/`commit`/`SealedContent` in its body, comments stripped so the documented recovery route does not fire), ≥10 rejection paths revoke the fenced capability, the timeout stays `DeliveryUnknownException`, and the catch-up loop still refuses a page that cannot advance its derived cursor |
| `python3 tools/verify-signout-separation.py` | 0 | **P02-029 + P02-031**: logout names `SignOutScope.LOCAL`, keeps its local clear on the failure path, keeps three operations on three owners, and no sign-out string in any locale claims an erasure |
| `bash scripts/verify-chat-encryption-ui.sh` | 0 | **Repaired under P00-105** (§3) |
| `python3 tools/verify-key-history-adr.py` | 0 | **P02-052**: ADR 0075's 25 line anchors land inside the ranges the document cites, its 26 quoted sentences still exist in their sources *and* are still quoted in the document, and the draft still disclaims decision authority while `P02-053` is open; the guard fails rather than passing if the roadmap line it couples to cannot be located |
| `bash scripts/verify-rich-push.sh` | 0 | **Repaired under P07-047** (§3a): **132 checks** (measured 2026-11-16; 125 at the repair, 127 after it, 132 after the P02-038 and P09-013 census rows were added); the two relocated clauses are now bound to the files that own them |
| `python3 tools/verify-push-cleanup-retry.py` | 0 | **P02-032**: the owed push cleanup is persisted, the retry is derived and stays silent while signed out, and `unregister_device_token` scopes the delete to `auth.uid()` — so no retry can reach another account, and the guard's P2 slices a brace-matched function body rather than the rest of the file |
| `bash scripts/verify-widgets.sh` | 0 | ADR 0049 structure |
| `python3 tools/verify-session-device-copy.py` | 0 | **P02-054**: the key-revocation copy never says "session", the sign-out copy never says "key", deletion verbs survive only inside a negation, ADR 0038 keeps the four-row table, and the two RPC families stay in disjoint files |
| `python3 tools/verify-revocation-latency-doc.py` | 0 | **P02-035**: `docs/security/revocation-latency.md` carries the three live auth-config values with the date, the project ref and a re-check route; §3.2's contrast is compared against the chain through a machine-readable `> session-checks:` declaration (measured: `require_auth_session()` is called by the five device-session RPCs and by no function on the MLS device path, read from bodies so a `revoke execute` line is not a call) — a declaration, not prose-matching, because two drafts went green on unrelated mentions of the same names; and no shipped revoke/logout string promises instant invalidation. The drift marker is line-anchored, so describing it cannot declare it; `--report` prints the three counts |
| `python3 tools/verify-push-cleanup-scoping.py` | 0 | **P02-028**: `device_tokens.session_id` is written from the access token and never from an argument, both sides of the registration's upsert carry it, the two session-revocation RPCs delete the departing device's registration scoped to the caller's account, the counts are real (`get diagnostics`, no bare `RETURN`), `revoke_other_device_sessions`' integer still means *sessions ended* because the app decodes it, the column is nullable with no foreign key and no index for the reasons in the migration header — and every line the delta added to or dropped from those four borrowed functions is explainable by this box, compared line-by-line rather than by hunk |
| `python3 -m unittest discover -s tools -p 'test_*.py'` | 0 | **907 tests** (measured 2026-11-17; 861, 820, 817, 793, 766, 743 and 740 earlier the same day; 715 after P04-020; 700 after AUDIT-384; 685 after AUDIT-383, 672 after P04-030, 655 after P04-012, 639 after P04-032, 624 after P09-030, 607 after P09-024, 590 after P09-012, 572 after P09-013, 554 after the witness-hygiene gate, 535 after P02-038, 497 after P02-028, 465 after P02-035, 443 after P02-039, 418 after P02-037, 402 after P02-036, 331 at the row's previous recount, 76 at the P00-105 baseline). 17 cases for `tools/verify-leaf-ceiling-and-size-bounds.py` were added first, then 16 for `tools/verify-admin-sql-authority.py`, and the 85 before those are the four P09 documentation gates (`tools/verify-rollback-limits-doc.py` 18, `tools/verify-deploy-order-doc.py` 18, `tools/verify-operator-boundary-doc.py` 17, `tools/verify-incident-rollback-note.py` 17) plus the 15 for `tools/verify-catchup-epoch-ceiling.py`; the 19 `verify-witness-hygiene.py` cases sit alongside them — two of which exist because the gate as first drafted was itself wrong, once by being too strict (it demanded a `close()` from files that legitimately exit via `process.exit`) and once by being too weak (an early `return` swallowed the diagnosis a missing manifest needed). The 38 before them were 35 mutation cases for the P02-038 gate plus the three D3 cases that narrowed the completeness gate's allowance — an allowance that lets anything through is not an exception, it is a hole. The newest 46 belong to `tools/verify-mls-add-proposal-keypackage-consumption.py`, the P04-006 gate, whose cases are mostly about absences going stale rather than numbers going wrong: three of its eight figures count things that must *stay* missing, so a case inserts a `lifecycle` predicate into the winning `claim_mls_key_package`, adds a `conversation_id` column to the mailbox, and writes a `create_add_proposals` call into the crate, and each time the page has to be the thing that gets blamed. One case exists only because the tree is duplicated: `parse_device_binding(basic.identity())` appears twice in `lifecycle.rs` — once inside `decode_key_packages`, once in the leaf-set projection — so a line-level mutation had to be re-pinned onto a needle with exactly one match or it would have been grading a function the page never cites; the `replace_line` helper asserts that uniqueness instead of trusting it. F6 is the same lesson from the SQL side: the consumption `WHERE` carries eight `and` keywords and five predicates, because two of them are `exists ( … and … )`, so the counter walks parenthesis depth. The 41 before them belong to `tools/verify-mls-commit-binding-context.py`, the P04-005 gate, which was also wrong twice before it was trusted: resolving the *winning* migration by searching for `function public.accept_mls_group_commit` matched the file's own `grant execute` line, so the body slice started after `$$;`, held no guards at all, and a tree with every guard in place read as "the hardening disappeared" — a false finding its F3 would have "fixed" by demanding the box reopen; and the wrapped MEASURED block is one statement across three physical lines, so parsing it line by line returned three figures, and splitting the chunks on `;` without stripping them produced keys that began with `"; "`, which blamed the page for a line the gate could not read. Both are now the behaviour of cases: `accept_body` matches `create or replace function`, and `parse_measured` returns `None` — a finding — on any chunk that is not `key=<int>`, because dropping the odd one out is how a gate ends up agreeing with a page that says something else. The 27 before them belong to `tools/verify-mls-membership-policy-carriers.py`, the P04-004 gate, which found three bugs of its own before it was trusted: counting commas in the Rust AAD list read 7 fields for a 6-field projection because the list carries a trailing comma; reading only `create table` statements hid a column a later `alter table … add column` would add — the exact shape the box's precondition needs, so an invisible carrier would have kept the box shut for the wrong reason; and a check added after the owner's build read the Kotlin envelope inside copies of the tree that only carried `native/mls-core`, where the file is absent, so three honest cases went red until the gate answered `None` for a layer a copy does not have instead of grading `0` arms. The 27 before them belong to `tools/verify-mls-group-creation-config.py`, whose quote matcher had to be rebuilt before it meant anything — matching a source comment line by line splits every sentence that wraps, and stripping comments deletes the quoted sentences entirely, so C4 would have failed on the real tree and passed on a tree with the contract deleted; the 23 before them belong to `tools/verify-mls-group-identity-mapping.py`, whose gate was wrong before the page was: an identifier class of `[a-z_]+` truncates `set_group_e2ee_enabled` at the first digit and a scanner keyed on `create or replace function` misses the rollout's bare `create function`, so the first version reported "no mutator of the encryption flag exists" — a green in the safe-but-false direction, now a comment in `FN_DEF` and two cases; a second bug of the same family was found while writing them, because `fields = listOf(` matches the authenticated-data projection *before* the wire list in the same file, so the field count measured the wrong list until the pattern was anchored on its `val`. The 28 before them belong to `tools/verify-group-lifecycle-adr.py`, whose first finding was against its own record: the writer census named an eighth definition — a `before delete` trigger that rewrites `created_by` — and the ADR grew a row instead of the rule growing an exception; two of its cases then caught the *gate* being wrong (a `\bproposal\b` needle that cannot see `p_proposal`, because the underscore is a word character, and a `MEASURED:` value that will not parse reporting six "dropped key" findings instead of one bad-line finding); the 15 before them belong to `tools/verify-realtime-authz-cache-limits-doc.py`, which must fail in both directions — it fails if the page claims a policy prevents a future read, and it fails if the page stops reporting the count that proves it does not — so 12 of its cases are tree mutations and three are the measurements themselves; the 15 before them belong to `tools/verify-group-fs-pcs-limits.py`, the 13 before those to `tools/verify-rpc-parameter-contract.py`, and two of them had to be re-pinned before they meant anything: both needles existed in `PresenceRpcDtos.kt` — `@SerialName("visibility")` once, `    val visibility: String,` twice — but on a *response* DTO, not on the `SetPresenceVisibilityParams` the RPC call actually passes, so each mutation edited the wrong class and the finding list stayed empty. The helper's "needle occurs at least once" guard cannot see that failure; the two cases now pin the `@SerialName`+property pair with a `count == 1` assertion |
| `python3 tools/verify-directory-fetch-bound.py` | 0 | **P02-038**: `mls_directory_row_limit()` is the only copy of the number and its body is one literal; the size probe runs before `return query` and is bounded by `limit ceiling + 1`; the probe's `from/join/where` is *anchored* to the answer's (a probe narrowed by one clause counts a different set than the one it guards, and only the boundary check catches that); the six returned columns, their order and the function attributes are byte-comparable to `20270118124700` and the redefinition is additive line by line; `EE035` belongs to no other migration; the `MC015` 100-participant cap and the 150-leaf CHECK that the ceiling is derived from still exist; and no Kotlin file may name the bound — that clause is also what keeps "no Gradle result is claimed" honest rather than optimistic |
| `python3 tools/verify-witness-hygiene.py` | 0 | **AUDIT-375 (P02-063 scouting)**: every `tools/*-tests` witness settles its own exit status (handle closed after its last query, or a top-level `process.exit` — `process.exitCode = 1` is not that), every `*.test.mjs` in the directory is named by `scripts.test`, every directory has a manifest at all, and every migration a witness replays is named with its full timestamp in that directory's README. Written because three witnesses printed `PASS — n/n checks` while returning 99/100, three were never wired into `npm test`, and three directories had no manifest, so no clone could run them; 19 mutation cases, including the two ways a gate like this goes useless — a rule that reads only one spelling of a migration chain, and an early `return` that replaces the diagnosis with a generic complaint |
| `python3 tools/verify-rollback-limits-doc.py` | 0 | **P09-013**: `docs/qa/p09-013-rollback-limits.md` carries the census the migration tree actually gives (`CENSUS:` key by key, so a drifted number is a finding), its per-migration rollback-class table is *generated* between markers and compared line by line rather than typed, the acceptance sentence ("no procedure drops the migration ledger or conversation history to simulate rollback") is present verbatim, the live read-back lines are still in the file, no runbook in `docs/qa/` tells an operator to empty a ledger or reset a linked project, the tree's single sanctioned ledger edit (`20270118120000_restore_qr_e2ee.sql`) is named and scoped instead of quietly tolerated, and the paragraph that says every history delete in the window hides inside a body or a dynamic `execute` still says so — that last rule exists because the top-level scan that produces `applydml=8` cannot see 11 real deletes, and a document whose author never learned that is one refactor away from a false claim; 18 mutation cases in `tools/test_verify_rollback_limits_doc.py`, each staging a real copy of the 145 migrations rather than a fixture that would let the counts agree about a repository nobody has |
| `python3 tools/verify-deploy-order-doc.py` | 0 | **P09-012**: `docs/qa/p09-012-deployment-order.md` names all four Edge Functions and its per-function dependency table (which migration must be applied before a function can work, and which env name is required vs. silently optional) is *generated* between markers from `supabase/functions/` and `supabase/migrations/`; every numbered step carries a runnable owner verification point and the step numbering is a contiguous run from 1; the sentence `git push deploys nothing` is present with its measured backing (`workflow_files = 0`, `app_version_floors = 0` against `app_version_checks = 1`, `vault_secret_names = 6`, `ledger_head` equal to the tree's last file); no row may claim a CI or a merge deploys anything; and the README's own *Migrations before functions* rule must still exist in both files, because the document cites it rather than restating it. 18 mutation cases in `tools/test_verify_deploy_order_doc.py`, two of which exist because the *test* was wrong first: a mutation that edited a quoted table name nobody quotes, and an expectation that a document still quoting a rule should fail when only its source changed |
| `python3 tools/verify-operator-boundary-doc.py` | 0 | **P09-024**: the README's operator section carries a *generated* declared-vs-live table (RLS enables, revokes/grants, definer bodies, `search_path` pins, the `*_no_truncate` set — all recounted from `supabase/migrations/`), pins the live read-back as numbers with a route (`rls_on = 48` of `tables_total = 48`, `rls_forced = 0`, `policies_live = 45`, `functions_locked_from_clients = 103`, `svc_truncate_refused = 3`), keeps a content-boundary claim beside at least four named metadata surfaces, requires the `service_role` BYPASSRLS sentence and refuses any sentence that hands RLS the job of defending against it, requires the `is_encrypted`-is-a-flag sentence to cite both live counts, and checks that its own re-check queries are still `select`-only. The policy row is the interesting one: 68 `create policy` minus 9 drops in the files against 45 live policies, and the section *says* they do not agree, because a text scan cannot attribute a policy created inside dynamic SQL — the gate would rather carry a visible disagreement than a tidy false equality; 17 mutation cases, three of which caught the *test* being wrong (a needle that matched a different query in the same README, a `update \w+ set` pattern that cannot see a schema-qualified table, and a proximity regex that counted `service_role` as a protected table) |
| `python3 tools/verify-incident-rollback-note.py` | 0 | **P09-030**: `docs/qa/p09-030-incident-rollback-note.md` gives all four named scenarios a `**First step (read-only):**` marker (a convention, checked as one — an earlier looser test passed on a scenario whose first step had been rewritten to revoke immediately, with the read left as a later sentence), keeps every fenced block SELECT-only and refuses a destructive command in a backticked span before the rollback decision, requires the `cannot be recalled` limit while allowing the negated form a word-ban would have refused, resolves every `.md` link it uses, defers the schema question to P09-013 rather than re-deciding it, and generates an action table from `winning_functions()` — a single textual pass over the chain, because a two-pass version (all creates, then all drops) deleted `unregister_device_token` from the results and reported a live function as one "no migration defines"; 17 mutation cases, and the gate's first false positive (a split on `**Rollback decision**` that never matched the note's `**Rollback decision:**`) is the reason the marker strings are quoted from the file |
| `python3 tools/verify-admin-sql-authority.py` | 0 | **P04-012**: the authority chain is read from `accept_mls_group_commit`'s **own body** (six checks: `auth.uid()`, payload shapes, the `6000000` size bound, the `conversation_participants` + `c.group_e2ee_enabled` membership test, the caller's own `lifecycle = 'active'` device, `sha256` binding, `max(e.epoch) + 1`, `> 150`) — not from the migration file, because three of those six needles sit in *other* functions of the same files; no sentence may name `users.role`/`is_admin` as an authority source unless that same sentence denies it (a document-wide "is there a `no` anywhere" escape hatch stayed green on a doc that claimed a role check); the effective `(anon, authenticated)` grants are **derived by replaying every revoke/grant in chain order**, which is what reproduces the pinned live read-back and what survives a redefinition that legitimately re-grants nothing; the two commit-event tables must still have no policy of their own or "the RPC is the only write path" is false; the client's 14-row `(function, code)` table is generated and must equal `MlsRemoteRejection.kt`; 16 mutation cases |
| `python3 tools/verify-leaf-ceiling-and-size-bounds.py` | 0 | **P04-030**: `leaf_ceiling = 150` must be the same number in `operational_policy.rs`, the ADR §4 sentence, the DS predicate and the document; all four `max_group_leaves()` call sites in `lifecycle.rs` must be present and the `apply_existing_group_commit` arm must still sit **after** `merge_staged_commit` (a pre-merge count describes the group as it was, not as the merge leaves it); the DS's `mls_group_leaf_limit` raise must precede the KeyPackage claim loop — ADR 0078 §1 makes a claim irrevocable — and its *own* `if` condition, isolated by splitting the body at `end if;`, must sum `current_leaf_count` with `array_length`; the 6 size caps are derived from the two function bodies and the document's table must equal that derivation; the rate half stays cited to `tools/verify-mls-write-budget.py` with its `after insert on public.mls_messages` scope named, and no sentence may credit `accept_mls_group_commit` with a quota the trigger does not give it; the scope admission is a `**Layer status.**` bullet whose `gradle`/`cargo`/`device`/`probe` verdicts are each classified — a dated run with counts passes, an undated boast and an unnamed layer fail, and the old word-grep had to go because a real 2026-11-17 `cargo` run made its wording false without removing a word of it; 17 mutation cases |
| `python3 tools/verify-rpc-parameter-contract.py` | 0 | **AUDIT-383**: every `.rpc("name")` string in `core/network` must resolve to exactly one *winning* `create or replace function public.name(` in `supabase/migrations/` (the last definition, so a `drop` + recreate cannot be satisfied by an earlier signature); every literal `put("p_…")` key that call site writes must be a declared parameter (`p_x` or `x`); every parameter that has **no** SQL default must be put — a missing one is a runtime 404 from PostgREST, not a compile error; a body that is not literal (`putAll(`, a computed key) must be enumerated in `DYNAMIC` with a reason, and a stale `DYNAMIC` entry is itself a finding; and where the call site hands a `@Serializable` carrier instead of literal keys, the carrier's own `@SerialName`s are the wire, so a carrier property that defaults to the very word the SQL default holds is a finding **only** while `SupabaseJson` omits defaults — the gate reads `encodeDefaults` from `SupabaseJson.kt` and releases R6 the moment it is enabled, because the day that flag flips is the day the collision stops being theoretical; R5 pins the retargeted `SendGroupEncryptedMessageRequestDtoTest` to the carrier assertion so it cannot drift back into asserting a serialized DTO shape production never sends; `--report` gives 83 sites in 12 files, 81/81 functions, 215 literal keys, 0 dynamic, 0 unresolved; 13 mutation cases, two of which had to be re-pinned after the carrier rule was measured to be reading the right class all along and the *test* was hitting a same-named property on a response DTO in the same file — which is why `mutate_carrier` takes the class name and asserts the needle is inside that constructor's parentheses |
| `python3 tools/verify-catchup-epoch-ceiling.py` | 0 | **P04-032**: `epoch_ceiling` is the *same number* in `native/mls-core` (`const MAX_PAST_EPOCHS: usize = 5`), in the Kotlin helper the catch-up path consults (`MAX_RETAINED_PAST_EPOCHS: Long = 5L`) and in ADR 0078 §2's **decision row** — anchored to the row, because the first draft read §Context's `MaxEpochs(0)`, which is OpenMLS' upstream default the ADR quotes in order to reject it, and compared the client to the wrong thing; no second catch-up-shaped ceiling may appear in the four files on the path (two numbers for one policy is the defect the box names); `OutsideRetainedEpochs` still routes to `MlsLeafRefusalReason`/`GroupEpochAccess` instead of being collapsed into `GroupStateUnavailable`; the enum's own `"no server answer may be read as one of these values"` must still be there; the resync wording rule is negation-aware (the honest sentence and the false one share their verbs) and the document must name P04-048/P04-049 and carry a `**Layer status.**` bullet for `gradle`/`build`/`device`/`unit-test` — the same structural admission as P04-030's, so “the Kotlin test ran on 2026-11-17, `BUILD SUCCESSFUL in 1m 9s`, 30 tasks” is accepted and “verified end to end” is not; 15 mutation cases |
| `python3 tools/verify-group-fs-pcs-limits.py` | 0 | **P04-039**: `docs/security/group-fs-pcs-limits.md` must carry the three acceptance clauses as headings, and every number on its `MEASURED:` line is re-derived — the three constants from `operational_policy.rs` (`MAX_PAST_EPOCHS`, `SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE`, `PAST_EPOCH_CLEANUP_AGE`) and four counts from the tree (call sites that could stage a self-update, `SelfUpdate` references, native `propose`, native `self_update`/`remove_member`) — so the page expires when the code moves in *either* direction; the wrapper `SerializedMlsConversationAdapter` is excluded from the call-site count because it forwards rather than calls; the prose figures are anchored to their own sentences (`wall-clock pass of **7 days**`), because "the number appears somewhere in the document" is not a check; a sentence naming post-compromise security must qualify it with a round trip, a negation or the open box, read from prose with code spans removed (the gate's own filename contains "pcs" and once tripped it); ADR 0078's cadence row must survive until the code does, and the roadmap must keep P04-039 checked and P04-068 open — a checked P04-068 with zero call sites is itself a finding; `**Layer status.**` verdicts per layer as in the two ceiling gates; the same box also wired the shipped-copy half, by adding the 23rd rule `group-pcs` to `tools/verify-product-claims.py`; 15 mutation cases |
| `python3 tools/verify-realtime-authz-cache-limits-doc.py` | 0 | **P04-020**: `docs/security/realtime-authorization-cache-limits.md` must state the three facts in order — a hint is authorized at join, a row is authorized per read, and no policy on either table closes the gap between them — and every number on its `MEASURED:` line is **re-derived by replaying `supabase/migrations/` in filename order** (a `drop policy` from a later migration is subtracted, so a `count = 1` means one policy remains *and* the dropped name is absent; the same replay counts membership `insert`/`delete` statements inside the winning definition of `accept_mls_group_commit` and `remove_group_member`, dollar-quote aware so a comment in one function body cannot move the number), which is what lets the page expire when the tree moves in *either* direction; the hint-carries-no-payload and past-epoch-retention invariants may be **cited, not restated** — the gate owns the first, `tools/verify-realtime-hints-only.py` the second, and a page that quietly re-proves a borrowed invariant in its own words is a second authority on it; the trade's authority (ADR 0002's per-subscriber-per-change RLS check) is required, because a limit without the reason it was chosen reads like an oversight; no sentence may hand the policy the job of preventing a *future* read, in prose with code spans and the data line stripped so a count cannot be mistaken for a claim; the roadmap must keep P04-020 checked with the census equal and fail if P04-068 is checked while the tree still has zero leaf-evicting client paths; `**Layer status.**` verdicts dated with run counts, `probe` admitted not run; 15 mutation cases, two of which were re-pinned after they were found to be passing on a *missing document* — the helpers returned the doc's own directory to a guard that reports "the page is missing" as its pass path, which is how a test for D1 and D4 went green for the wrong reason |
| `python3 tools/verify-group-lifecycle-adr.py` | 0 | **P04-001**: ADR 0068's lifecycle table is **regenerated** from `supabase/migrations/` between markers (one row per stage: the file holding the winning definition, the `public` tables its body writes, the `errcode`s it raises), so the record cannot be a summary of a tree that moved; the writer census of the three MLS directory tables must equal the listed rows, which is a completeness rule that fires on a new writer *and* on a track label that stops meaning anything (a membership row writing an MLS table collapses the two tracks §4 separates); the one read-only stage is whitelisted **and checked**, because an exemption nobody re-verifies is how a rule becomes a hole; every `MEASURED:` figure is re-derived (0 role/admin needles in the four MLS-track bodies, 3 membership bodies testing `role = 'admin'`, 0 migrations containing the substring `proposal`, 0 `leaf_count` decrements, 0 client-callable group ownership-transfer RPCs, 3 tables written inside `accept_mls_group_commit`) and a value that is not an integer is one finding about the line, not one per key; the acceptance is enforced in both directions — the sentence *MLS hides nothing about group membership or delivery timing from the Delivery Service* is required, and a sentence that asserts the opposite is caught by a four-part, negation-aware matcher reading prose with code spans and the data line stripped; §5's Welcome-redaction sentence is bound to the predicate `e.recipient_device_ids && my_devices` in the winning `get_mls_group_commit_events`, so the claim dies with the code it describes; 25 mutation cases, one of which is the record growing a row (`test_a_new_writer_of_the_mls_tables_is_a_finding` is the case the ADR was edited for); A8 admits a live catalog read only in a dated, `select`-only, project-named shape that quotes numbers, refuses a record that neither reports such a read nor admits there was none, and treats a record carrying both at once as stale |
| `python3 tools/verify-mls-membership-policy-carriers.py` | 0 | **P04-004 (open)**: `docs/security/mls-membership-policy-carriers.md` records where the box's three payloads actually live, and the gate re-derives the absence: **0** group context extension carriers in production native, **0** `policy`/`roster` columns anywhere in the migration tree (create-table *and* alter-add), **1** roster-shaped column on the three lifecycle tables (`leaf_count`), the AAD projection's **6** entries, the **64**-leaf projection cap against the **150** ceiling, and the **2** functions raising `device_not_active`. It refuses the checkbox while those hold, and fails the page if the tree satisfies §6 first; the four structural facts (set_aad call, the `extensions-draft` guard, `MAX_LEAVES`, the Kotlin epoch check) are re-read so prose cannot outlive them, joined by the pair the owner's 2026-11-17 build exposed: **0** production call sites of the authenticated `release_application_plaintext` path (so §2.1 must say the guard has no caller) and the **2** Kotlin route-refusal arms (`WrongConversation`/`WrongEpoch`) that stand in for it — the gate drops the admission requirement the moment the first count stops being 0, and fails the page if either Kotlin arm disappears while §2.1 still points at it; no gate pins the build outcome itself, which is recorded per layer on the page (11 Kotlin failures across 6 modules, `36 passed; 0 failed` in `validate.sh`) |
| `python3 tools/verify-mls-commit-binding-context.py` | 0 | **P04-005 (closed by measurement)**: `docs/security/mls-commit-binding-and-replay-context.md` keeps the tick tied to the guards that earned it. All **7** figures on its `MEASURED:` line are re-derived from files on every run — **6** native commit boundaries comparing the exact MLS group id, **7** prior-epoch adjacency sites, **1** site binding the accepted commit to the pending record by hash, **6** fields the data plane compares byte-for-byte at an occupied cursor, **10** distinct MLS error codes in the winning `accept_mls_group_commit`, **0** roster digest columns the store keeps, **2** Kotlin envelope route-refusal arms — read from the migration that defines the function *last*, with the `#[cfg(test)]` block stripped from the Rust source so a test-only mirror cannot satisfy a count. F3 runs in both directions: the tick is refused while a guard is missing, and the page is refused while an open box stands in front of complete guards. Six structural facts the prose leans on are re-read (`committed_leaf_set.is_empty()`, `max_group_leaves()`, the 36-byte-UUID fallback refusal, `max(e.epoch) + 1`, the **2** `for update` locks, `it.epoch == nativeLifecycle.epoch`), three negation-aware overreach patterns are linted — chief among them that the store *counts* leaves and cannot verify a roster it does not store — and the page must carry a dated `select`-only read-back naming its project and relation, plus a verdict per layer. No gate here asserts a build outcome |
| `python3 tools/verify-mls-add-proposal-keypackage-consumption.py` | 0 | **P04-006 (closed by measurement)**: `docs/security/mls-add-proposals-and-claimed-keypackages.md` keeps the tick tied to the guards that earned it, and all **8** figures on its `MEASURED:` line are re-derived from files — **1** production native `add_members` site (counted with `#[cfg(test)]` modules stripped, so the crate's own test cannot be the evidence), **5** credential steps inside `decode_key_packages`, **9** refusal branches behind them, **5** top-level predicates the store applies per package at consumption (parenthesis-depth counted, not `and`-keyword counted), **2** client rows typing the store's EE024, **2** SQL predicates gating a KeyPackage on an `active` device row, and the absences: **0** `lifecycle` predicate in the winning `claim_mls_key_package`, **0** conversation or group columns on `mls_key_packages` (create-table *plus* every later ALTER, and §6's quoted column list must equal that merged list), **0** production sites that originate an MLS proposal. F3 runs in both directions; F4 also fails the page the moment one of the three absences becomes a presence, because that is when the page's §3 sentence stops being true; the winner for each of the three RPCs is the migration that *defines* it last, never one that only GRANTs it; no gate here asserts a build outcome |
| `python3 tools/verify-mls-group-creation-config.py` | 0 | **P04-003**: `docs/security/mls-group-creation-config-and-binding.md` may describe group creation only as the tree does it — **1** production `MlsGroup::new*` call site, taking its config from `MlsOperationalConfig::approved()`, **0** MLS group configs built outside `operational_policy.rs`, **0** staged flushes outside `prepare_group`'s no-add branch, `identity.binding` + `SigningKeyMissing` + the exact epoch-and-hash receipt guard still in place, `EE025`'s `active`-device predicate in the *winning* `accept_mls_group_commit`, and **0** leaf capability declarations, which the page must record as an admission rather than as a design choice |
| `python3 tools/verify-mls-group-identity-mapping.py` | 0 | **P04-002**: `docs/security/mls-group-identity-and-suite-mapping.md` keeps the two ciphertexts apart **at the row** — its six clauses, its borrowed authority (ADR 0068, `verify-admin-sql-authority.py`, the two KeyPackage gates) and all six `MEASURED:` figures are re-derived from `supabase/migrations/`, `native/mls-core/src/` and the envelope source: the attempt-binding CHECK must define exactly 3 row shapes, the migration tree must name exactly 1 ciphersuite and native's `SUPPORTED_CIPHERSUITE` and the envelope's `[2, 0, 1]` prefix must equal it, the wire field list and the AAD field list must be the same length, no client-callable function may flip `group_e2ee_enabled`, no statement may clear a bound `mls_transport` without tombstoning, and the two refusal sentences the acceptance lives in must stay quoted rather than paraphrased (a gate that passes when both a live read-back and its opposite are present was the point of B7) |
| `python3 tools/verify-directory-trust-doc.py` | 0 | **P02-040**: `supabase/README.md` carries the MLS directory boundary, its table and lists are generated from `supabase/migrations/` rather than typed, no sentence hands the database a credential check it does not perform, the quoted migration sentences still exist, and the re-check query stays SELECT-only |
| `python3 tools/verify-registration-quota.py` | 0 | **P02-036**: the enrollment ceiling is in the *winning* definition of `register_mls_device` and ahead of both the challenge lock and the insert; deleting the marked clause reproduces the previous body byte for byte, so the file cannot quietly change more than the quota; `EE032` still means exactly one thing across the whole migration history; the client maps it to a local token with `retryable = false`; and the PGlite witness in `tools/p02-036-tests/` still asserts both halves of the acceptance and is still wired to `npm test` |
| `python3 tools/verify-key-update-quota.py` | 0 | **P02-037**: the per-device key-update ceiling is in the winning definition *and* in the file that owns the claim, sits after P02-036's clause and ahead of the challenge lock and the insert; stripping both marked clauses walks the chain back to `130400`; a call whose `(device, key_version)` row already exists is exempt so `EE021` keeps its meaning; `EE033` carries one message, is mapped to a local token with `retryable = false`, and its reported ceiling is read from the clause rather than from the first number in the body — which is how a neighbour's `8` got printed as this box's `4` in the first draft |
| `python3 tools/verify-revocation-audit.py` | 0 | **P02-039**: `mls_device_revocation_audit`'s column set holds no key material (the only place "no secrets logged" can be checked, since a CHECK runs per row and cannot see a schema), the audit insert sits after the UPDATE *in the definition that wins the chain*, the actor is read from the request rather than from an argument, the table has zero policies, zero client grants, RLS on and both append-only triggers, `channel` admits one value, the eligibility predicate `verify-mls-revoke-claims.py` pins is still in the body, and the RPC's client-visible signature is untouched; 24 mutation cases in `tools/test_verify_revocation_audit.py`. Two of them are the pair the box actually created: since the eligibility set is now stated twice, the *divergence* case requires A5 to fire while `verify-mls-revoke-claims.py` stays silent (its needle is a union over the occurrences, on purpose), and the *narrowed-in-both* case requires that guard to fire too. `--report` reads every fact out of the chain, so a successor that drops the record moves the report and trips A2 at once |
| `python3 -m unittest discover -s scripts/tests -p 'test_*.py'` | 0 | **15 tests** |
| `python3 tools/verify-room-schemas.py --current-only` | 0 | **Owner export landed 2026-11-09** (§4) |
| `python3 tools/verify-room-schemas.py` | 0 | **Green since 2026-11-16**: `15.json` is a named, dated waiver (P00-107 closed as N/A), and the PASS line prints `(1 waived: 15)` (§4) |

Every verifier above is structural. A green row means the static property holds, never that the
feature works on a device.

## 3. The chat-encryption gate was red for the wrong reason — repaired

`scripts/verify-chat-encryption-ui.sh` failed 2 of its 4 tests. Both failures were **stale
assertions left behind by a refactor**, not a weakening of the encryption indicator:

| Assertion expected | Current source | Verdict |
| --- | --- | --- |
| `isEncrypted = state.isEncrypted` | `isEncrypted = securityUi.isEncrypted` | Holder extracted to a collected UI state |
| `else if (!state.isUnavailable)` | `else if (!availabilityUi.isUnavailable)` | Same rename |

`securityUi` and `availabilityUi` are real collected holders (`ChatScreen.kt:980–981`). The security
intent was verified intact before touching the test: the lock is still gated on `isEncrypted` in
`ChatTopBar.kt:412`, the forbidden `isVerified`-driven wiring is absent, `directSecurity?.attention()`
is still present, and `chat_e2ee_unverified` does not appear.

The assertions now accept **any holder name** while still requiring the flag to originate from an
`isEncrypted` property and never from the local verification record.

**Why this mattered:** a security gate that is permanently red trains people to ignore it. That is
worse than no gate, because it also hides the next real failure.

**The repair is not a rubber stamp — proven by mutation.** On a scratch copy of the module:

| Mutation | Result |
| --- | --- |
| `isEncrypted = securityUi.isVerified` (lock driven by the verification record) | **exit 1** |
| `if (securityAttention != null)` → `if (false)` (key-change interrupt removed) | **exit 1** |
| Unmutated control copy | **exit 0** |

Both regressions the tests were written to catch are still caught.

## 3a. The rich-push gate was red at HEAD — repaired by binding, not by deleting (P07-047)

`scripts/verify-rich-push.sh` shipped one failing check: *"the account-bound Keychain publisher must remove
stale keys and private signing material"*. Its scoping was wrong, not the code. The check grepped four
needles inside `IosNotificationSnapshotPublisher.kt`; two still lived there, and two had left the file when
AUDIT-308 pulled the snapshot allow-list into `commonMain` — `sanitizeGroupSession` is applied in
`NotificationSnapshotSelection.kt:33`, and the Swift key name is *composed* in Kotlin
(`IDENTITY_ROW: String = MetadataCryptoKeyStore.PREFIX + IDENTITY_KEY_NAME`) and only spelled as a literal on
the Swift side. Recording it here rather than fixing it silently: the gate was red on a clean worktree at
`5f40e08` (`125 checks, 1 failure(s)`, exit 1) and green after (`127 checks, 0 failure(s)`, exit 0).

The repair must not weaken the gate, so nothing was deleted. Each clause is bound to what now guarantees it,
which makes the check stronger than the version it replaces:

| New clause | What it demands | Proven by mutation | Result |
| --- | --- | --- | --- |
| sanitizer on the used path | the publisher routes its snapshot through `selectNotificationSnapshotSecrets(` **and** that function applies `sanitizeGroupSession(value)` to `GROUP_SENDER_KEY_ROW` | replace the sanitizer call with `name to value`, leaving the words in place | red ✓ |
| same, other half | — | make the publisher pass `entries` straight through, keeping the sanitizer in the selection file | red ✓ |
| cross-language key identity | the Swift literal must equal the Kotlin `PREFIX + IDENTITY_KEY_NAME` construction, computed from the constants at check time | drift the Swift literal alone (both occurrences) | red ✓ |
| same, other half | — | rename the Kotlin constant **and** the Swift literal consistently | green ✓ — the gate tracks the construction, not a magic string |
| old-gate blind spot | — | break the sanitizer *and* re-add both names to the publisher as a comment | old condition satisfied, new gate still red ✓ |

Two of those rows are the point of the box: a check that greps for words can be satisfied by words, and a
check that compares a literal cannot see a rename that keeps both sides in agreement. Binding the clause to
the call site and to the constant's construction removes both escapes. The script's helper `field()` returns
`""` on a missing match so a deleted constant fails its check with a message instead of crashing the gate
with an `AttributeError`.

## 4. Room schemas — partially resolved by the owner on 2026-11-09

**Update.** The owner ran the export and pushed `2b6411e`, adding 21 schema files. Verified here
after fast-forwarding:

- `--current-only` → **exit 0**, reproducing the owner's reported
  `Room schema exports verified for version(s) 21..21.` exactly.
- `21.json`'s 14 tables match the source `@Entity` set exactly; no MLS columns leaked in.
- Integrity sweep over all 21 files at export time (20 after the P00-108 removal): version matches filename, `identityHash` appears in its own
  `room_master_table` INSERT, no duplicate hashes. **No problems.**
- Full history → **exit 1**. At the time of the export this was for two reasons: **`15.json` is
  missing** (a real intermediate version — `MIGRATION_14_15` adds `messages.mentions_json`), and
  **`23.json` was outside `1..21`**. The second was resolved on 2026-11-09 by owner decision P00-108
  (removal, not renumbering); **one reason remains**, and the check is still red.

**The verifier had a blind spot, now closed (P00-106).** It walked only `range(1, VERSION + 1)`,
so an export for a version the source never declared was invisible. `unexpected_exports()` now
reports out-of-range and non-numeric filenames. The full-history run treats them as errors;
`--current-only` prints a **warning** and stays green, because an extra file does not change
whether the current version is exported. Six tests cover this.

> **Superseded on 2026-11-16.** Everything in this section up to this line is accurate for its date, and the
> last sentence is no longer: the owner decided `15.json` would never be produced, and P00-107 was closed on
> that decision by **changing the verifier** — narrowly, as `WAIVED_EXPORTS = {15: "<dated owner decision>"}`.
> The sentence below said "the verifier itself was not changed" as a virtue while the box was open; a waiver
> with its cost named is the honest end state, not a permanently red check. §2 and §4a now carry the real
> numbers. What did *not* change: `exportSchema = true` stays on, the current version can never be waived, and
> the two adjacent cross-checks in §4a are still reported as blocked.

`23.json` was initially left untouched pending the owner's decision, because it is genuinely different
from `21.json` (it adds two `peer_mls_*` delivery-order columns absent from this commit) and so came
from another source state. **The owner decided on 2026-11-09 (P00-108) that it was a leftover from an
earlier experiment and authorised removal.** It was removed via `git rm`, never renumbered, and the
blob identity is recorded in the schemas README for recovery. `--current-only` no longer prints the
out-of-range warning. Recovering `15.json` remained **P00-107** for a year of roadmap time and was closed as
N/A on 2026-11-16 (see the note above).

### The original state, before the owner's export

It reported 21 missing exports (versions 1–21); `--current-only` reported 1 (version 21).
`core/database/schemas/` contained **only `README.md`**, and that README stated plainly:

> **Status: no schema JSON is committed.** This README is not a schema export. Do not create JSON
> or identity hashes by hand: Room uses the generated schema to validate database upgrades.

So exit 1 was the check doing its job — and the owner has now supplied most of it. The exports are
**compiler-produced** and require the owner's JDK/Gradle/Android SDK toolchain:

```bash
./gradlew :core:database:kspKotlinJvm
git add core/database/schemas
python3 tools/verify-room-schemas.py --current-only
```

A current-source build exports **21.json only**; it does not recreate 1–20. The owner nevertheless
supplied 1–14 and 16–20, so those came from trusted artifacts or historical builds — the agent did
not verify that provenance and does not claim to have. The full-history run remains a release gate
until `15.json` is recovered (`23.json` was resolved by removal under P00-108).

**Forbidden shortcuts:** hand-writing JSON, editing `database.version`/`identityHash`, re-running
today's entities under an older version number, or relaxing the check to make CI green. Any of those
would produce invalid migration references while appearing to pass. This is an **owner action**, not
an agent task, and it is not closed by this document.

## 4a. Migration/schema cross-check — new, enabled by the export (P00-109)

With real schemas committed, each migration's declared column delta can be compared against the
compiler's delta between version N and N+1. `MetoDatabaseMigrationTest.kt` does not do this: it
exercises a subset of migration SQL and checks the chain has no gaps.

`tools/verify-migration-schemas.py` compares added `table.column` sets in **both** directions, plus
affinity, `NOT NULL`, and `DEFAULT`. Result on this repository:

| Outcome | Count | Meaning |
| --- | --- | --- |
| **VERIFIED** | 13 migrations, 29 columns | ALTER-only; every column agrees in name, type, nullability, default |
| **SKIPPED** | **8** | Table rebuilds (`3→4`, `5→6`, `8→9`, `10→11`, `13→14`, `21→22`, `22→23`, `23→24`); column arithmetic does not model copy-and-drop |
| **BLOCKED** | 2 | `14→15` and `15→16`, both needing the missing `15.json` — **permanently**, since P00-107 closed as N/A on 2026-11-16 |

The three outcomes are reported separately on purpose. Folding skipped and blocked pairs into a
single "pass" would overstate coverage — **10 of 23** pairs are **not** verified by this tool (5 of 20 when
this table was written; the three newer rebuilds are the MLS-era migrations, which is where the cross-check
matters least and a real toolchain matters most).

**Proven by mutation, not asserted.** Injecting an undeclared column into `21.json` produced
`20->21: schema 21 has new column conversations.ghost_col that the migration never adds` (exit 1);
changing a migration's SQL type produced
`17->18: messages.link_preview_json affinity SQL=INTEGER schema=TEXT` (exit 1); the unmutated control
exited 0.

**Not a migration test.** It opens no database, runs no migration, and cannot validate data
preservation, index/trigger equivalence, or foreign-key behaviour. `MigrationTestHelper` on a real
toolchain remains required, and the skipped rebuilds are exactly where that matters most.

## 5. A measurement trap worth recording

The first sweep printed `exit=0` for the failing Room check. The harness read `$?` **after piping
through `tail`**, so it captured `tail`'s status, not Python's. Capturing output into a variable first
and reading `$?` immediately exposed the real `exit=1`.

If a future audit reports "all checks pass", verify how the exit code was captured before believing
it. The same class of error silently produced a clean bill for the SQL parse harness in an earlier
turn.

**The mirror image of that trap was found on 2026-11-16, in the PGlite witnesses.** There the exit code was
captured honestly and *not looked at*: a `tools/*-tests` witness that leaves its Postgres instance open prints
`PASS — 15/15 checks` and returns **99** (or **100** through `npm test`), because the WASM runtime exits the
process after the last query. Three files under `tools/retention-tests/` were in that state, and all three were
also absent from that directory's `scripts.test` — so they neither ran nor would have reported success had they.
Three further directories (`tools/p03-097-tests`, `p03-098-tests`, `p03-100-tests`) had no `package.json` at
all, which makes them invisible to `npm test` and unrunnable from a fresh clone, since `node_modules/` is
gitignored; they were cited in the roadmap as evidence anyway. Measured before: 3 red statuses among 33
executed witness files. Measured after the fix (manifests added, `await db.close()` appended, the three
unwired files chained in): **17 witness directories, 41 witness files, every one `npm test` exit 0**. The
rut is now greased by a gate — `tools/verify-witness-hygiene.py` — rather than remembered, because the class of
error is "the summary line was believed and the status was not asked", and that class does not announce itself.

## 6. Repository hygiene

`tools/__pycache__/design-system-reuse-check.cpython-311.pyc` was **tracked in Git** despite
`__pycache__/` being listed in `.gitignore` — ignore rules do not apply to already-tracked paths. It
was untracked with `git rm --cached` (file left on disk). No other bytecode or build output is
tracked. `gradle/wrapper/gradle-wrapper.jar` remains tracked deliberately: it is the standard Gradle
wrapper convention, not incidental output.

## 7. Running everything

No aggregate runner or CI job was added; the constraint that the owner runs all builds and tests is
unchanged. To reproduce this baseline:

```bash
for f in scripts/verify-app-icons.py scripts/verify-compose-resources.py \
         tools/design-system-reuse-check.py tools/verify-storage-erasure.py \
         tools/verify-product-claims.py; do
  out=$(python3 "$f" 2>&1); code=$?; printf '%-42s exit=%s\n' "$f" "$code"
done
for f in scripts/verify-chat-encryption-ui.sh scripts/verify-rich-push.sh scripts/verify-widgets.sh; do
  out=$(bash "$f" 2>&1); code=$?; printf '%-42s exit=%s\n' "$f" "$code"
done
python3 -m unittest discover -s tools -p 'test_*.py'
python3 -m unittest discover -s scripts/tests -p 'test_*.py'
python3 tools/verify-room-schemas.py
```

The last line is **expected to fail until the owner exports the Room schemas** described in §4. The block
has no comments on purpose: interactive zsh treats a pasted `#` as an argument, not a comment, so the
command aborts (see AUDIT-080).

`--ios`/`--bundle` variants of the resource check additionally need an Xcode build and are **not**
covered by this baseline.

**What this section cannot run, and what that means for the newest source change.** Kotlin has no toolchain in
this workspace — `docs/adr/0048-e2ee-messaging.md:629` says so of its own verification gate — so a change under
`core/**/src/**/*.kt` is checked by reading and by the owner's run, never by a local build. The 2026-11-17 patch
to `SealedTimelineOpener.openWithFailures` is exactly such a change: the agent could only read it, and the owner's run on 2026-11-17 decided it — `:core:domain:cleanJvmTest :core:domain:jvmTest --no-build-cache` → **BUILD SUCCESSFUL in 30s**, whole module, the previously failing class included (AUDIT-394/AUDIT-395). The command that decides it:

```bash
./gradlew :core:domain:cleanJvmTest :core:domain:jvmTest --no-build-cache
```

`cleanJvmTest` with `--no-build-cache` is the pattern `scripts/selftest` uses for the same reason: a run whose
tasks are all `UP-TO-DATE` must not be readable as a test run at all. AUDIT-394 records the patch, the four
behaviour it had to preserve, and what remains unverified.
