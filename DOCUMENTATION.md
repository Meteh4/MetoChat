# Documentation — the map

This file is the single entry point to the project's documentation. Every area of the
system has one small, purpose-built document next to the thing it describes; this hub
links to all of them. If a document is not reachable from here, it is either generated,
vendored, or should not exist.

Last reorganised 2026-12-27 (documentation cleanup alongside
[ADR 0087](docs/adr/0087-remove-e2ee-plaintext-messaging.md)).

## How the documentation is organised

- **This hub** (`DOCUMENTATION.md`) — the map. Update it whenever a document is added,
  moved or removed.
- **Binding rules** live in [`PROJECT_RULES.md`](PROJECT_RULES.md) and nowhere else. It is
  deliberately not merged into the topic documents: tools and contributors cite its rule
  IDs (R-…) directly.
- **One mini-document per area**, next to the area it documents (backend, database,
  security, QA, branding, individual test harnesses). Keep them short, current, and
  written for the reader who lands there from code.
- **Decisions** are ADRs in [`docs/adr/`](docs/adr/README.md). An ADR is added when a
  `PROJECT_RULES.md` rule is deviated from or a significant decision is taken — not for
  routine work. Superseded ADRs are removed once their replacement is in force; the index
  keeps their numbers resolvable and the full texts stay in git history.
- **Dated evidence does not live in the tree.** Run logs, review notes and measurement
  snapshots belong to the pull request or git history that produced them. `docs/` holds
  only documents a future contributor must be able to trust today.
- All documentation is English (`PROJECT_RULES.md` R-LANG-6). Applied migrations and Room
  schema exports are immutable history and are never edited.

## Topic index

| Area | Document | What it answers |
|---|---|---|
| Product overview | [README.md](README.md) | What the app is, features, security status |
| Engineering rules (binding) | [PROJECT_RULES.md](PROJECT_RULES.md) | Module boundaries, stack, UI/UX rules, testing, security rules |
| Architecture decisions | [docs/adr/README.md](docs/adr/README.md) | Index of living ADRs and removed superseded ones |
| Backend (Supabase) — entry | [supabase/README.md](supabase/README.md) | Connect the app, apply the configuration, troubleshooting; links to the sub-documents below |
| Backend schema & storage | [supabase/schema.md](supabase/schema.md), [supabase/storage.md](supabase/storage.md) | Tables/RPCs/error codes; retention, attachment registry, deletion journal |
| Backend operations, auth & push | [supabase/operations.md](supabase/operations.md), [supabase/auth.md](supabase/auth.md), [supabase/push.md](supabase/push.md) | Operator boundary (guarded), Google/Apple sign-in, FCM/APNs setup |
| Backend history | [supabase/history.md](supabase/history.md) | Historical: the removed MLS device directory, kept verbatim |
| Backend source | `supabase/migrations/`, `supabase/functions/`, `supabase/config.toml` | The schema and functions themselves (the full migration history) |
| Local database (Room) | [core/database/README.md](core/database/README.md) | Schema v25 (plaintext), entities, migration checklist |
| Room schema exports | [core/database/schemas/README.md](core/database/schemas/README.md) | Committed schema JSON history and its known gaps |
| Security & privacy claims | [docs/security/product-claims-policy.md](docs/security/product-claims-policy.md) | What may be claimed publicly, mandatory disclosures, enforcement |
| Trust boundary | [docs/security/supabase-trust-boundary-matrix.md](docs/security/supabase-trust-boundary-matrix.md) | What the server is trusted with, per component |
| Message cache policy | [docs/security/message-cache-policy.md](docs/security/message-cache-policy.md) | What the device cache may hold and for how long |
| Secret inventory | [docs/security/p01-secret-inventory.md](docs/security/p01-secret-inventory.md) | Where secrets live and where they must never live |
| Dependency licences | [docs/security/dependency-license-inventory.md](docs/security/dependency-license-inventory.md) | Licence inventory of the dependency graph |
| Storage incidents | [docs/security/incidents.md](docs/security/incidents.md) | INC-001 / INC-002 distilled records and their standing caveats |
| QA & verification | [docs/qa.md](docs/qa.md) | Checks to run, isolated rehearsals, deployment order, rollback limits, release checklists |
| Branding | [docs/branding/README.md](docs/branding/README.md) | Icons and store assets |
| Licence, notices & security policy | `LICENSE`, `NOTICE`, [SECURITY.md](SECURITY.md) | Licence text, third-party notices, and how to report a vulnerability |
| Share targets | [docs/share-targets.md](docs/share-targets.md) | OS share-target contracts |
| Upstream patch | `docs/upstream/` | The carried ComposeMediaPlayer macOS patch |
| Design system | [core/designsystem/COMPONENT_RULES.md](core/designsystem/COMPONENT_RULES.md) | Component catalogue rules for `core:designsystem` |
| Retention rehearsals | [tools/retention-tests/README.md](tools/retention-tests/README.md) | PGlite replay chains for retention/erasure SQL |
| Push/session rehearsals | [tools/p02-028-tests/README.md](tools/p02-028-tests/README.md) | PGlite replay chains for push-cleanup SQL |
| Icons (Phosphor) | [tools/phosphor/README.md](tools/phosphor/README.md) | Icon vendoring and glyph checks |

## Verification tooling

Machine checks that guard the documents and the tree. Run them from the repository root;
there is no CI — the owner runs these before accepting a change.

| Check | Command | Guards |
|---|---|---|
| Product-claims lint | `python3 tools/verify-product-claims.py` | Public E2EE/privacy claims in README and UI strings |
| README ↔ migrations | `python3 tools/verify-readme-functions.py` | Every function named in README exists in the migration chain |
| Operator boundary | `python3 tools/verify-operator-boundary-doc.py` | The operator table in `supabase/operations.md` matches the tree and the pinned live read-back |
| Witness hygiene | `python3 tools/verify-witness-hygiene.py` | PGlite replay tables in the two test READMEs match the migrations |
| Documentation integrity | `python3 tools/verify-documentation.py` | Markdown links, heading anchors, hub reachability, ADR index completeness |
| Migration schemas | `python3 tools/verify-migration-schemas.py` | Migration chain integrity |
| Room schemas | `python3 tools/verify-room-schemas.py` | Committed Room schema exports |
| Message access gates | `python3 tools/verify-message-access-gates.py` | Client-callable functions touching message tables are gated |
| Ledger truncate guard | `python3 tools/verify-ledger-truncate-guard.py` | Evidence ledgers cannot be emptied with `TRUNCATE` |
| Storage erasure ratchet | `python3 tools/verify-storage-erasure.py` | The direct-SQL Storage deletion anti-pattern (INC-001/002) |
| Retention config privileges | `python3 tools/verify-retention-config-privileges.py` | Retention switches stay read-only for clients |
| Push cleanup | `python3 tools/verify-push-cleanup-scoping.py`, `tools/verify-push-cleanup-retry.py` | Device-token cleanup follows its session, and only that |
| Sign-out separation | `python3 tools/verify-signout-separation.py` | Local logout never becomes global logout or an erasure claim |
| Kotlin IO imports | `python3 tools/verify-kotlin-io-imports.py` | `java.io` stays out of common code |
| Language policy | `python3 tools/verify-language-policy.py` | R-LANG-3: English-only UI strings — no locale directories, no hardcoded UI literals, no locale branching |
| Test-output honesty | `python3 tools/verify-test-output-cannot-masquerade-as-failure.py` | Gate `FAIL:` output cannot masquerade as a test failure |
| Design-system reuse | `python3 tools/design-system-reuse-check.py` | Shared component reuse |
| App icons / resources | `python3 scripts/verify-app-icons.py`, `python3 scripts/verify-compose-resources.py` | Icon assets and Compose Resources |
| Widget contract | `bash scripts/verify-widgets.sh` | The plaintext widget snapshot contract, end to end |
| Gradle self-test | `bash scripts/selftest` | The owner's module test sweep (`cleanJvmTest` pattern) |
| Build stability | `bash tools/verify-build-up-to-date-stability.sh` | Gradle up-to-date/task stability — see [docs/qa.md](docs/qa.md#build-stability) |

Each `tools/verify-*.py` gate has a mutation suite beside it (`tools/test_verify_*.py`);
run the relevant one after touching a gate: `python3 -m unittest tools.test_verify_<gate>`.

Known state: `verify-operator-boundary-doc.py` is green as of the 2026-12-27 backend split
(live values re-read SELECT-only that day; the migration ledger head matches the tree). Several
other tool test suites were already red on the untouched tree before the cleanups — check the
specific gate you are about to rely on.

## What the 2026-12-27 cleanup removed

Plain-language summary; every deleted file remains in git history.

- **32 dated review notes** (`docs/reviews/`) — one-off analyses of past changes.
- **39 dated QA runbooks** (`docs/qa/`) — replaced by the distilled procedures in
  [docs/qa.md](docs/qa.md).
- **23 fully superseded E2EE/MLS ADRs** — replaced by
  [ADR 0087](docs/adr/0087-remove-e2ee-plaintext-messaging.md); numbers/titles kept in the
  [ADR index](docs/adr/README.md).
- **Four historical security documents** — the backend-drift remediation note and the
  realtime authorization-cache limits note (one-off/historical), and the two full incident
  records, distilled into [docs/security/incidents.md](docs/security/incidents.md).
- **63 stale MLS-era gates and mutation suites in `tools/`** — subjects deleted with the
  MLS design (native crate, device directory, key packages, revocation ledgers), gates
  whose subject scripts were never shipped, and doc-guards for the deleted QA pages. Each
  was either already failing against the plaintext tree or verifying only immutable
  migration history. Living gates are listed above.
