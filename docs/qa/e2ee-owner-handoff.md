# E2EE atomic-task owner handoff log

This log preserves the project owner's delivery instructions and the local validation handoff for each implementation task. Repository text is English under R-LANG-6; the agent may explain the handoff in Turkish in chat.

## Standing delivery contract

- No CI/CD. The owner performs builds, tests, and device/backend acceptance manually on their own devices and tools.
- After each newly completed atomic implementation task, the agent commits only that task's files and immediately pushes the fixed Arena session branch before starting the next task.
- Every task handoff states the exact local commands, working directory, platform/tool prerequisites, expected result, and output to report. If no runtime command is needed, it says so explicitly.
- The agent does not run owner builds/tests. A commit or push is not a passed test, a merge, or a deployment.
- OWNER decision/manual-acceptance checkboxes stay open until the owner explicitly reports the result. A failed check produces an atomic fix task, not a checked acceptance box.
- If push fails, stop new task work and report the failure; do not switch branches, force-push, or push `main`.

Replace `<repo>` with the local checkout path. Run commands from the repository root unless stated otherwise. Do not paste secrets, access tokens, private keys, plaintext personal messages, or unredacted personal data into feedback.

## Checkpoint — pre-rule P00 batch

- **Branch:** `arena/5c0fb8bf-metochat`
- **Commit:** `2d4601b` (`chore(security): checkpoint P00 planning and retention containment`)
- **Push:** succeeded to `origin/arena/5c0fb8bf-metochat`.
- **Scope:** roadmap/rules, P00 decision/security documents, retention containment migration, client containment gate, and retention wording. This checkpoint predates the one-task/one-push instruction; new tasks follow the atomic rule.
- **Not performed:** builds, automated tests, manual device acceptance, Supabase deployment, protocol dependency integration.

### Local sync and inspection

Prerequisites: Git and access to the GitHub repository. From `<repo>`:

```bash
git status --short --branch
git fetch origin arena/5c0fb8bf-metochat
git log -1 --oneline origin/arena/5c0fb8bf-metochat
```

Expected: the remote branch exists and contains the checkpoint. If the local checkout has uncommitted work, preserve it before checking out or integrating the remote branch; do not discard local changes merely to sync.

### Retention candidate build

Prerequisites: the repository's normal Android JDK/SDK/local configuration. This is an owner-run build, not an acceptance result. From `<repo>`:

```bash
./gradlew :androidApp:assembleDebug
```

Expected: the candidate builds, or the owner reports the first concrete compilation/configuration error. A successful build does not deploy the SQL guard or prove live retention safety.

### Backend containment remains owner-gated

Do not apply `20270118120300_retention_storage_safety_guard.sql` to production merely because it is pushed. First record the approved test environment and live migration/function inventory (P00-B), then perform the separate P00-033/P00-034 test deployment/preservation procedures. No deployment command is requested until that environment/approval is explicit.

## Task handoffs

New entries are appended one at a time. An entry records implementation publication separately from owner validation status.
