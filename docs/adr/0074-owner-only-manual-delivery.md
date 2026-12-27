# ADR 0074: Owner-only manual delivery and no CI/CD

> **Partially superseded (ADR 0087, 2026-12-27) — E2EE/MLS parts removed.** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). The parts of this ADR that describe sealed/encrypted content, keys, or MLS no longer describe current behaviour; the remaining decisions stand.


- **Status:** Accepted 2026-11-08 (P00-060). This ratifies the owner's own standing instruction rather than recording a delegated choice: the owner has repeatedly and explicitly directed that the project adds no CI/CD and that all builds, tests, and validation are performed manually on their own devices and tools. No new option was selected here.
- **Date:** 2026-11-08
- **Owners:** project-owner, security-architect, qa-lead, release-owner
- **Related:** `MetoChat_E2EE_Remediation_Roadmap.md`, `PROJECT_RULES.md` §§14/16/18

## Problem

Older repository process text prescribed GitHub Actions, automated coverage gates, CI-based version increments, and dependency-bot pull requests. The project owner explicitly directed that MetoChat will not add CI/CD and that all testing will be performed manually by the owner on their own devices and development tools.

The delivery model must remain professional without pretending that a nonexistent pipeline provides assurance.

## Alternatives

1. **Keep the old CI/CD prescription.** Rejected because it contradicts the owner's explicit decision and would create false merge/release gates.
2. **Add a minimal local automation pipeline.** Rejected for this roadmap because the owner asked for manual testing and no CI/CD; hidden automation would violate the delivery contract.
3. **Owner-only manual validation with atomic evidence.** Selected. Implementation tasks and owner acceptance are separate checkboxes, and release decisions require recorded manual results.

## Decision

- Do not add CI/CD workflows, hosted runners, continuous deployment, automated test/coverage gates, fuzz harnesses, or agent-run validation as required delivery work.
- The project owner performs builds, installation, functional checks, security-negative checks, backend checks, regression checks, and release checks manually.
- Existing test files/tools are not deleted merely because they are outside the required process. Their presence is not evidence that they ran or passed.
- A commit, push, source inspection, or existing test file is not a passed manual check and does not deploy a Supabase migration or Edge Function.
- Backend deployment, production containment, cohort enablement, and general availability are separate owner actions.
- Static-analysis/style rules remain code standards. Any local tool invocation is owner-directed and must not be described as a CI gate.

## Security consequences

Manual validation can provide declared-scope evidence, but it is not an independent audit. The owner must record:

- exact commit/build and signing/provisioning context;
- platform, OS, and device alias;
- Supabase environment and deployed function/migration identity;
- procedure ID, expected result, actual result, and pass/fail/blocked state;
- redacted evidence reference where useful, using the identifier scheme and local-storage workflow approved under P00-064 (`docs/qa/manual-evidence-workflow.md`, removed in the 2026-12-27 cleanup; see git history).

Unavailable devices/platforms are blocked, not passed. Android results do not pass iOS checks. A failed manual check stays unchecked and links to an atomic fix task.

## Performance and operational consequences

- Release speed depends on owner validation capacity.
- Non-functional checks (startup/unlock, weak network, group scale, media memory, background/battery, accessibility) are manual observations, not automated benchmark gates.
- Rollback and kill-switch behavior must be rehearsed manually before release.

## KMP and Supabase impact

No module or backend architecture change is made by this ADR. It changes the assurance process only. Supabase migrations/functions still require reviewed artifacts and explicit owner deployment evidence.

## Cost

The cost shifts from hosted automation to owner time and disciplined evidence recording. Independent external review remains a separate owner decision (P00-018) and must not be misrepresented as manual self-testing.

## Approval record (P00-060, 2026-11-08)

The roadmap and `PROJECT_RULES.md` §§14/16.1 have followed the owner's explicit no-CI/CD instruction since it was given. P00-060 closes the gap between that practice and this ADR's status; it does not introduce a requirement the owner has not already stated.

**What approval does not mean.** Accepting manual evidence as the delivery gate is not a claim that any manual evidence exists. As of this date **no M-gate has passed** and no build, device check, backend check, or deployment has been performed by the agent. The assurance limit in "Security consequences" stands: manual owner testing is declared-scope evidence, **not an independent audit**, and P00-018 remains open.

**Standing consequence for public wording.** Because assurance rests on owner evidence, `product-claims-policy.md` (P00-017) gates every published security claim on that evidence existing. Approving this process ADR therefore does not unlock any claim.

## Why not the alternatives?

The old CI prescription would be fictional. Hidden local automation would violate the owner's instruction. Manual atomic evidence is the only model that matches the requested delivery process while preserving honest release gates.
