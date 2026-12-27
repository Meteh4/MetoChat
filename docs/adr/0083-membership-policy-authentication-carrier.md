# ADR 0083: Where the membership policy is authenticated

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.

- **Status:** **Accepted** — option A, decided 2026-11-24. Nothing in this ADR has
  been implemented yet; the decision picks the carrier, and P04-004 stays open until
  the code exists. It exists because P04-004 was recorded as waiting on
  ADR 0078, and ADR 0078 does not decide it.
- **Date:** 2026-11-17
- **Owners:** protocol-engineer, security-architect, backend-lead
- **Roadmap tasks:** P04-004 (this decision), P04-018 (the admin-role authority it
  would carry)
- **Depends on:** ADR 0064 (OpenMLS 0.9.2, pure-ciphertext wire format, feature set),
  ADR 0077 (DS orders but does not adjudicate), ADR 0078 (operational policy — the
  ADR this one was mistaken for)
- **Related requirements:** SR-40 (server cannot rewrite group policy)
- **Primary source:** RFC 9750 §7.1 (group context), OpenMLS `Extensions` feature surface

## Why this ADR exists

The roadmap tracked P04-004 as blocked by `ADR 0078`. It is not. ADR 0078 decides
four things — KeyPackage lifecycle, epoch retention and fork recovery, attachment
key derivation, and the conversation ceiling — and none of them is where the
membership policy lives. Grep `P04-004` in ADR 0078 and there is no hit.

The box stayed open for a real reason; the *reason it was waiting* was wrong. This
ADR replaces that pointer with the actual decision.

## The measured starting point

From `docs/security/mls-membership-policy-carriers.md`, re-derived on every gate run:

| payload the box names | where the tree carries it | authenticated by group state? | server-rewritable? |
|---|---|---|---|
| conversation ID | transport AAD projection, **6** fields | no — it is AAD, not group context | yes |
| admin policy version | Postgres role tables (ADR 0068) | no | yes |
| roster digest | the committed leaf-set checkpoint (P03-035) | **partly** — compared against the native tree | no, but not carried in MLS |

**0** MLS group context extensions are carried anywhere in production native. The
only extension-shaped token in the tree is `use_ratchet_tree_extension(true)`, a
configuration flag.

So the acceptance — *"policy data is authenticated by the MLS group state and
cannot be rewritten by the server"* — is met for the roster only, and by a
comparison rather than by a carrier. For the conversation ID and the policy
version it is not met at all.

## The two options

### Option A — carry the policy in a group context extension

`GroupContextExtensions` is the MLS-native place for exactly this. It is
authenticated by the group state by construction: the context is part of the
GroupContext hash, every Commit commits to it, and a DS that alters it breaks
every member's epoch.

The cost is concrete and already measured in this tree:

- It requires the `extensions-draft` feature. `native/mls-core/validate.sh:59`
  **forbids** that feature, and the ban is deliberate: it is one of the FORBIDDEN
  features in the audit that guards the proposal/extension surface.
- Lifting the ban is a supply-chain decision, not a local one. It widens what a
  dependency may send to the parser, and that is the class of change an ADR exists
  to record.
- A draft feature can change shape between OpenMLS releases. Everything built on
  it inherits that instability.

### Option B — sign an app-level policy structure inside the group's messages

Keep the policy out of the MLS context and instead sign a canonical
`(conversationId, policyVersion, rosterDigest)` structure with the group's own
membership keys, carried as an application message that every member verifies
against the committed leaf set.

The cost is different in kind:

- It is **not** authenticated by the group state; it is authenticated by a
  signature the application defines, verifies, and must version.
- Every new device has to receive it before it can trust a roster — a bootstrap
  ordering problem the MLS context does not have.
- **The DS can neither interpret nor veto it.** That is the one clear advantage:
  the policy becomes opaque to the server, where Option A still lets the server
  see it (though not alter it).

### What does not differ

Both options satisfy "the server cannot rewrite it". Option A makes it
structurally impossible; Option B makes it detectable. The box's acceptance says
"cannot be rewritten", which Option A meets more literally.

## Recommendation

The measurements point one way and the risk points the other.

**Option A is the correct long-term shape** — the policy belongs in the group
context, the mechanism exists for it, and "authenticated by the group state" is
achieved by placing it there rather than by approximating it. **But lifting the
`extensions-draft` ban is the larger decision**, and it should not be made as a
side effect of closing a P04 box.

**Option B is available today** with no new dependency, at the price of an
app-level signature scheme that this roadmap would then own and have to version.

I do not have the standing to pick between them: Option A changes the dependency
surface, Option B adds a protocol the project maintains. Both are the owner's.

## What happens either way

Whichever is chosen, P04-004 cannot close from here. Option A needs
`extensions-draft` enabled, which means a `cargo` build to prove the feature graph
and a `validate.sh` change to un-forbid it. Option B needs new native signing code
and a verification path — Rust this environment cannot compile.

This ADR therefore does one thing: it replaces a dangling pointer to ADR 0078 with
the actual question, so the next session does not re-derive why the box is open.

## Decision

**Option A — taken 2026-11-24.** The membership policy (conversation ID, admin policy
version, roster digest) rides a group context extension, because that is the only
placement where "authenticated by the MLS group state" is true by construction: the
context is part of the GroupContext hash, every Commit commits to it, and a DS edit
breaks every member's epoch. Option B was not taken: it would add a signature scheme
this project owns and must version, and its one advantage — opacity to the DS — does
not buy the acceptance, which asks for authentication, not hiding.

**Recorded with the decision, as this ADR required:** lifting the `extensions-draft`
ban at `native/mls-core/validate.sh:59` is part of this decision, not a side effect of
closing a box — it widens what a dependency may send the parser, and a draft feature
can change shape between OpenMLS releases. The ban change therefore needs its own
section here (§ "What happens either way" still holds: P04-004 cannot close from this
page). What this decision costs in practice: a `cargo` build to prove the feature
graph before the tree may carry the policy, all of which this environment cannot run,
so P04-004 stays `[ ]` until the carrier exists — measured today at **0** group
context extensions in production native.
