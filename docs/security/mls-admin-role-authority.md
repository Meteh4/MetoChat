# P04-018 — admin-role authority and the commit it does not control

**Box:** P04-018 — left OPEN on purpose (the role-change RPC is coherent; the MLS path it is
supposed to authorize never consults it)
**Demand:** Implement admin-role changes as authenticated group-context/policy updates.
**Acceptance:** a demoted device cannot authorize a later membership change under the recorded
policy.
**Gate:** `tools/verify-mls-admin-role-authority.py`
**Suite:** `tools/test_verify_mls_admin_role_authority.py`
**Measured:** 2026-11-17

MEASURED: admin-policy group-context extensions written at group creation = 0;
group-context extensions read back by any native path = 0;
server commit-acceptance paths filtering callers by admin role = 0;
server commit-acceptance paths admitting any participant = 2;
role-column update sites = 1;
last-administrator guards on a demotion = 1;
MLS writes inside the role-change RPC = 0;
client role-change entry points that reach the MLS layer = 0;
native predicates that consult a role or policy identifier = 0

## 1. This page reports a violation, not a gap

The previous boxes in this series measured things that had not been built yet. This one measures
something that is built and does not do what the acceptance says.

"**A demoted device cannot authorize a later membership change under the recorded policy**" is
false in the shipped tree, and §3 shows the two lines that make it false. The gate is therefore
written so that the page and the code cannot drift apart in the quiet direction — the direction
where the server grows the missing check and the page keeps explaining a hole that has closed.

## 2. The role lives in exactly one place, and it is not MLS

`conversation_participants.role` is a `text not null default 'member'` column
(`20261015120400_group_conversations.sql`), and the migration that adds it also promotes the
existing creator to `'admin'`. That is the whole carrier: **0** admin-policy group-context
extensions are written when a group is created, and **0** native paths read a group-context
extension back.

The consequence is structural rather than textual. An MLS group context is the thing every member
can verify locally, because it is signed into the epoch. A column in a Postgres table is the thing
the Delivery Service enforces and no client can verify. This tree keeps the authority in the second
and validates the first, so the roster a client trusts and the roles the server enforces are two
separate books with no shared entry.

The creation path confirms it: `lifecycle.rs:264-276` builds the group with
`MlsGroup::new_with_group_id` and no extensions, and **0** native predicates anywhere in the crate
consult a role or a policy identifier. There is nothing for a client to check even if it wanted to.

## 3. The demotion guard stops at the table it lives in

`set_group_member_role` (`20261015120400_group_conversations.sql:430-480`) is well built for what it
covers. It validates the role string, takes a row lock on the conversation, requires the caller to be
an admin at `20261015120400_group_conversations.sql:455-462`, and refuses to remove the last
administrator with `group_last_administrator` (`20261015120400_group_conversations.sql:470-474`)
before writing the new value at `20261015120400_group_conversations.sql:476-478`. **1** role-column update site, **1**
last-administrator guard.

What it never does is reach the MLS side: **0** writes to `mls_devices`,
`mls_conversation_groups` or `mls_group_commit_events` appear in its body, and **0** client
role-change entry points reach the MLS layer. A demotion is a row update. The leaf stays where it
was.

Then the sending side. `accept_mls_group_commit` (`20270118131700_mls_group_commit_sequence.sql:133-151`)
admits the caller on two conditions: they have a `conversation_participants` row for a group
conversation with E2EE enabled, and the sending device has `mls_devices.lifecycle = 'active'`. Both
are participation and device-liveness checks. Neither is a role check: the winning body mentions
`role` **0** times and `admin` **0** times while referencing `conversation_participants` **2** times.

So a device whose account has just been demoted from admin — and which still holds a leaf, because
nothing removed it — can submit a commit, and the Delivery Service will order it. The acceptance's
second clause is not a configurable policy that happens to be off. It is absent.

## 4. What this does and does not mean

**Does mean:** the only thing standing between a demoted admin and a membership change is that the
client does not offer the UI. That is not an authorization boundary; it is a shipped behaviour that
one modified client removes.

**Does not mean** the role guard is wrong. `set_group_member_role` is a careful function and its
last-administrator rule is the kind of invariant that is easy to forget. The defect is that it
guards the wrong object — the table rather than the epoch.

**Does not mean** a demotion can be completed safely today. Because **0** production paths build a
Remove commit (P04-016) and **0** build a Leave commit (P04-017), "demote and evict" cannot be
performed at all. The three findings share one root: the client has no path from an authority
decision to a roster change.

## 5. What would close this box

The gate is written to be satisfied, not merely to complain. It refuses a tick while
`accept_mls_group_commit` filters **0** callers by admin role, and it fires in the opposite direction
— demanding the page move — the moment that filter appears or a native path starts reading
group-context extensions.

A check in the right place answers the acceptance: before ordering a commit, ask whether the
submitting device's account may still authorize a membership change under the policy the group
recorded. Doing it in the Delivery Service alone would close the *ordering* half; carrying the
policy into the group context is what would let a client verify it, and that is why the demand says
"group-context/policy updates" rather than "a role column".

## 6. What ran

**Layer status.** Every verdict below is dated 2026-11-17 and describes what was executed.

- `gradle`: not run — no JDK; the client entry-point count is read from source, not exercised.
- `cargo`: not run — no Rust toolchain; the absence of a native role predicate is read, not built.
- `unit-test`: this gate's own suite runs under `unittest`; nothing tests a demoted-leaf commit
  because no code path constructs one.
- `device`: not attempted — proving the violation needs a demoted device actually submitting a
  commit, which is exactly what the tree cannot do from the client today.
- `probe`: no live read; every figure here is re-derived from checked-in sources by the gate.

## 7. References

- `supabase/migrations/20261015120400_group_conversations.sql:430-480`
- `supabase/migrations/20270118131700_mls_group_commit_sequence.sql:133-143`
- `supabase/migrations/20270118131700_mls_group_commit_sequence.sql:144-151`
- `native/mls-core/src/lifecycle.rs:264-276`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/group/OfflineFirstGroupRepository.kt:401-405`
- `MetoChat_E2EE_Remediation_Roadmap.md` — P04-018 and the MEASURED note beneath it
- `docs/security/mls-cached-leaf-set-invalidation.md` — P04-019 (closed by measurement): the send path that
  this page's missing role gate would have to feed rebuilds its checkpoint every time, so a demotion still
  cannot ride a cached authorization
