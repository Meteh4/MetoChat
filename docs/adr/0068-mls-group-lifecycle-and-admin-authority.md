# ADR 0068: MLS group lifecycle, commit semantics, and where authority actually sits

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.

- **Status:** Accepted under owner delegation, 2026-11-17 (roadmap P04-001). This record writes down decisions the
  shipped tree already implements and draws the boundary the box asked to have drawn. It adds no code, no schema, no
  dependency, and re-decides nothing ADR 0064, ADR 0077 or ADR 0078 owns.
- **Date:** 2026-11-17
- **Owners:** backend-lead, protocol-engineer, mobile-lead
- **Roadmap tasks:** P04-001 (this record) · P04-011…P04-015, P04-029…P04-032 (implemented, and measured here) ·
  P04-020, P04-030, P04-039 (limits this record cites instead of restating) · P04-044, P04-068 (the observation and
  the gap §2 leaves open)
- **Depends on:** ADR 0064 (OpenMLS 0.9.2, the ciphersuite and wire format) · ADR 0077 (the DS orders but does not
  adjudicate; the DS sequence number is not the MLS epoch) · ADR 0078 (operational policy: ceilings, retention,
  cadence) · ADR 0036 as amended by `20261114173908` (account erasure crossing the MLS boundary)
- **Guarded by:** `tools/verify-group-lifecycle-adr.py`, which regenerates the §1 table from `supabase/migrations/`
  and re-derives every count in this file. What `accept_mls_group_commit` accepts as authority is owned by
  `tools/verify-admin-sql-authority.py`; the equality of the leaf ceiling across four layers is owned by
  `tools/verify-leaf-ceiling-and-size-bounds.py`; this record cites both and states no number either one owns.

MEASURED: MLS-track lifecycle functions naming an admin role in their body = 0; membership-track functions whose
body tests an admin role = 3; migrations defining a proposal lane = 0; leaf_count decrements in the migration
tree = 0; client-callable group ownership-transfer RPCs = 0; tables written inside accept_mls_group_commit = 3

**Live read-back (2026-11-17, `select`-only, project `your-project-ref`):** every count above agrees with the
deployed database. `pg_proc` holds all eight definitions, each `prosecdef = true`; the four MLS-track bodies test no
admin role and the three membership-track bodies do; `handoff_mls_group_creator_before_profile_delete` has
`has_function_privilege('authenticated', …, 'execute') = false` and one non-internal trigger on `profiles`, so §4's
"no client-callable ownership transfer" is true of the live schema, not just of the files. `pg_policies` counts
**5** policies on `realtime.messages` of which exactly **1** is membership-gated, **1** on `public.messages`
(membership-gated), and **0** on each of `mls_conversation_groups`, `mls_group_commit_events` and
`mls_group_commit_acknowledgements` with `relrowsecurity = true` on all three — which is the precondition §1's
"the RPC is the only write path" and `tools/verify-admin-sql-authority.py` both rely on. The read proves no *runtime*
behaviour: it says nothing about what a row-level check does with a joined channel, and §2's race and §5's exposure
still wait on the probe below.

## Decision authority

Owner delegation to continue ("benim yapmam gereken bir şey yoksa devam edebilirsin", 2026-11-17) covered writing
this record from the tree rather than proposing a change. Reversibility is asymmetric, and deliberately so: the
description can be corrected any time, but §4's second half — that the DS admits a commit from *any* member rather
than from an administrator — cannot be undone once groups exist without a protocol migration. ADR 0077 says the same
thing about the ordering model, and this record does not reopen it.

## 1. The lifecycle, as the tree implements it

Eight definitions, three tracks, three tables the Delivery Service is allowed to touch on the group's behalf. The
table below is not prose: the gate rebuilds it from `supabase/migrations/`, so a redefinition that changes what a
stage writes or refuses changes this page or fails. The tracks are also checked against it — a row labelled MLS or
erasure must really write one of the three tables, and a membership row must not, because §4's whole argument is that
the two halves do not touch the same rows.

<!-- BEGIN GENERATED: group lifecycle (tools/verify-group-lifecycle-adr.py) -->
| track | function | defined by | writes | refuses |
| --- | --- | --- | --- | --- |
| MLS | `get_or_create_mls_group` | `20261114143610_mls_group_lifecycle.sql` | `mls_conversation_groups` | `EE007`, `EE401` |
| MLS | `accept_mls_group_commit` | `20270118131700_mls_group_commit_sequence.sql` | `mls_conversation_groups`, `mls_group_commit_events`, `mls_key_packages` | `EE007`, `EE024`, `EE025`, `EE401`, `EM016`, `EM017`, `EM018`, `EM019`, `EM024` |
| MLS | `get_mls_group_commit_events` | `20270118131700_mls_group_commit_sequence.sql` | — | `EE007`, `EE029`, `EE401` |
| MLS | `acknowledge_mls_group_commit` | `20261114143626_mls_group_welcome_acknowledgements.sql` | `mls_group_commit_acknowledgements` | `EE007`, `EE025`, `EE401`, `EM021`, `EM022`, `EM023`, `EM026` |
| membership | `add_group_members` | `20261015120800_group_photos_and_membership_events.sql` | `conversation_participants` | `MC006`, `MC007`, `MC013`, `MC015`, `MC401` |
| membership | `remove_group_member` | `20261015120800_group_photos_and_membership_events.sql` | `conversation_participants` | `MC007`, `MC013`, `MC401` |
| membership | `leave_group_conversation` | `20261015120800_group_photos_and_membership_events.sql` | `conversation_participants`, `conversations` | `MC007`, `MC401` |
| erasure | `handoff_mls_group_creator_before_profile_delete` | `20261114173908_mls_account_deletion_handoff.sql` | `mls_conversation_groups` | — |
<!-- END GENERATED -->

Reading of the four MLS-track rows:

* **bind** — `get_or_create_mls_group` returns the one opaque GroupId for a conversation, generated as
  `encode(uuid_send(gen_random_uuid()), 'base64')` and *not* derived from the conversation UUID, so the directory row
  cannot be used to guess a GroupId or the reverse. It locks the binding row (`for update`) and requires the caller to
  be a participant of a `kind = 'group'` conversation with `group_e2ee_enabled`.
* **admit** — `accept_mls_group_commit` is the only cryptographic write path in the project. It recomputes
  `sha256(decoded commit)` rather than trusting a caller-supplied digest, replays an identical request instead of
  conflicting, consumes the exact KeyPackages in the same transaction, and moves the group's leaf counter. Its
  authority chain is read out of this same body by `tools/verify-admin-sql-authority.py` (P04-012) — seven checks, no
  role among them — and is not restated here.
* **catch up** — `get_mls_group_commit_events` is the paged replay a device uses after being offline; the page bound
  is `EE029`, and `welcome` is redacted per *device*, not per account. The paging arithmetic and the redaction's byte
  budget are owned by P03-096 and `tools/verify-mls-group-commit-paging.py`; only the fact that redaction exists at
  all matters to §5 below.
* **confirm** — `acknowledge_mls_group_commit` records a device-scoped receipt that a Welcome was actually merged.
  A DS acceptance is not a join: the client acknowledges only entries it joined (`filter { it.joined }` in
  `MlsDeviceLifecycleCoordinator.acknowledgeWelcome`'s caller), and the DS refuses a receipt from a device the event
  did not name (`EM026`). This table is also, unavoidably, a *read receipt for key material* — see §5.

The three membership-track rows are the group's ordinary app semantics: they move `conversation_participants`, they
speak `MC*` codes rather than `EE*`/`EM*`, and **none of them touches the MLS group.**

The eighth row is in this table for a reason and is not an RPC: `handoff_mls_group_creator_before_profile_delete` is
a `before delete` trigger function, it raises nothing (no `errcode` to list), and it writes `mls_conversation_groups`
for exactly one purpose — to move `created_by` off a profile that is being erased. It is listed rather than footnoted
because a completeness rule that quietly tolerates "one more writer" is a rule that will stop being complete the day
someone adds a second one.

## 2. Proposals: the Delivery Service has no proposal lane

Measured across every migration file, comment-stripped: **0** define a proposal parameter, a proposal table, or a
proposal RPC. The DS never sees an MLS Welcome-and-proposal intermediate; it sees opaque Commit candidates, ordered
by its own sequence and not adjudicated as valid MLS epochs. On the client the vocabulary exists — `MlsProposalIntent` declares
`AddDevice`, `RemoveDevice` and `SelfUpdate` (`core/crypto/…/MlsConversationAdapter.kt:130-142`) — but how many of
those a caller can actually act on is a measurement this record does not own: `docs/security/realtime-authorization-cache-limits.md`
and `docs/security/group-fs-pcs-limits.md` count the producers, and both count zero for the leaf-evicting and
leaf-eviction half remains P04-010; the self-update half is now implemented and closed as **P04-068**.

Consequences the project has accepted, stated plainly:

1. Multi-party proposal aggregation is not a semantic the server provides. Members cannot co-author one epoch through
   this DS, because there is nothing to co-author into; each member's commit must be submitted as its own epoch.
2. The native side compensates by refusing to make un-accepted state durable: `prepare_group` in
   `native/mls-core/src/lifecycle.rs` persists an epoch-0 bootstrap but "never flush a group that contains an
   unaccepted Add commit", and keeps the staged provider until the DS receipt is checked. The absence of a proposal
   lane is therefore *not* an absence of pending-state discipline — it is discipline pushed entirely into the client.
3. The DS appends each candidate in `commit_seq` order but cannot decide which same-prior-epoch candidate is valid.
   A hash/idempotency conflict is a hard error (`EM019`), not a merge; recipient OpenMLS state decides which candidate
   it can apply. Recovery by a later same-prior candidate requires the explicit P04-064 policy and remains open.

## 3. Epoch management: the DS sequence and the sender's MLS epoch claim are separate

- MLS epoch **0** is local. The native `prepare_group` result discriminates `kind = 1` for `epoch == 0`, with empty
  commit, hash and welcomes: a fresh owner-only group "has no DS membership mutation to authorize". Nothing at epoch 0
  is ever admitted.
- The DS order starts at `commit_seq = 1` and increments under the owning `mls_conversation_groups` row lock. The
  committer supplies `claimed_prior_epoch`; SQL checks only nonnegative/overflow/shape constraints and that the target
  `epoch` is one greater than that claim. It does not compare the claim with the maximum event epoch or decide that
  the Commit is valid. This is ADR 0077 §Decision 4 in the schema: `commit_seq` is DS order, `prior_epoch` is an
  untrusted claim.
- Event uniqueness is by `unique (conversation_id, group_id, commit_seq)` and the existing unique commit hash, not
  by target epoch. Multiple candidates may therefore carry the same claimed prior epoch. An optional
  `supersedes_seq` points to an earlier same-group candidate with the same claim; it does not prove that candidate
  was invalid or authorize a client recovery by itself. The page is ordered by `commit_seq`, while native OpenMLS
  state decides which candidate a device applies.
- The group's `leaf_count` is **increment-only**. Measured: the migration tree contains 0 decrements and 3 increments
  (`leaf_count + coalesce(array_length(p_key_packages, 1), 0)`), one in each definition of the accept RPC. So the
  column is a high-water mark of *admissions*, not the current size of the tree, and the ceiling that
  `tools/verify-leaf-ceiling-and-size-bounds.py` pins across four layers is compared against that counter. When
  P04-010 lands a real Remove path, that counter has to start decrementing in the same commit, or a group that once
  reached the ceiling can never admit an Add again no matter how many members it lost. This record states the
  direction, not the number, because the number has an owner.
- Retention and catch-up ceilings (how many past epochs stay decryptable) are **ADR 0078 §2**, pinned by
  `tools/verify-catchup-epoch-ceiling.py`. This record states no number for them, and a reader who wants the cadence
  and its consequences should read `docs/security/group-fs-pcs-limits.md` instead of inferring one here.

## 4. Admin authority: two tracks, and only one of them has ever heard of an admin

The membership track is admin-gated and the gate is a row, not a role in the protocol sense:

* `add_group_members` and `remove_group_member` both require the caller's
  `conversation_participants.role = 'admin'`, and refuse with `MC013 group_permission_denied` otherwise. (The count
  in the MEASURED line is *bodies that test an admin role*, which includes `leave_group_conversation`'s administrator
  count below — it is not a claim that all three gate a caller.)
* An admin may not remove themselves, and may not remove **another admin** — `remove_group_member` reads the target's
  role first and raises `MC013` if it is `admin`. Admins are removed only by their own leaving.
* Leaving as the group's last admin promotes a successor deterministically
  (`order by participant.joined_at, participant.user_id limit 1`) before the row is deleted, so the group can never
  be left with no one able to manage membership.

The MLS track, measured, names no role at all: 0 of its four winning function bodies contain `role` or `admin`. Any
participant in good standing whose own device row is `lifecycle = 'active'` may submit the next epoch, including one
that adds or removes leaves. That is the design ADR 0077 chose, and this record is where it is written down: **the DS
is not the authority on who belongs in the tree; the tree's own signatures are.** Admin checks guard the directory
that feeds the group; they do not guard the group.

Two things follow that a reader will otherwise get wrong:

1. `mls_conversation_groups.created_by` is provenance, not authority. It is written by the bind stage and rewritten
   only by the `before delete` trigger on profile erasure — a function no client may execute, measured as 0
   client-callable group ownership-transfer RPCs, and there is no transfer RPC to add one to. The distinction is
   `20261114173908`'s own, which records that `sender_user_id` is *not* rewriteable for the same reason: rewriting it
   would make a stored commit claim a false sender.
2. A UI that presents "admin" as the thing that removes a member **from the group** is describing P04-010. Admin
   status moves rows; only a merged Remove commit moves the key schedule, and today nothing produces one.

## 5. Membership authenticity is not metadata confidentiality

**MLS hides nothing about group membership or delivery timing from the Delivery Service.** The Delivery Service in
this project is Postgres, and the group's directory is Postgres tables, so everything the DS stores about a group is
in the clear by construction:

| What the DS holds | Where | What it reveals |
| --- | --- | --- |
| `conversation_participants` rows | membership track | who is in which group, and since when |
| `mls_group_commit_events.sender_user_id`, `.sender_device_id` | admit stage | which account and which installation advanced the epoch |
| `mls_group_commit_events.commit_seq`, `.claimed_prior_epoch`, `.accepted_at` | admit stage | DS append order, the sender-claimed prior epoch, and when the candidate was stored |
| `mls_group_commit_events.key_packages`, `.recipient_device_ids` | admit stage | which devices were invited into which epoch |
| `mls_group_commit_acknowledgements (receipt_id, user_id, device_id)` | confirm stage | which device actually merged which epoch — a read receipt for key material |
| `commit`, `welcome` bytes | admit stage | ciphertext, plus exact lengths and hashes |

What MLS gives the DS relationship is **cryptographic authenticity at the clients**, not secrecy: the DS cannot
forge a membership transition that a client will accept, because clients verify the exact Commit bytes against their
OpenMLS state. The DS-assigned sequence records append order; it neither validates the Commit nor proves that every
member applied the same candidate. That is why the table above is described as stored metadata, not harmless or
impossible to lie about.

The one place the project deliberately narrows what the DS hands out is the Welcome column: `get_mls_group_commit_events`
returns it redacted unless the caller sent the event, the event names no recipients, or one of the caller's own
devices is named (`e.recipient_device_ids && my_devices`, added under P03-049). That is a server-side visibility rule
written in SQL — nothing in MLS provides it, and §1's note about it is the reason this record re-checks it exists
rather than trusting the sentence.

Nothing in this section is a promise about timing: the hint path's authorization lifetime, the linger window and the
refetch semantics are documented and measured in `docs/security/realtime-authorization-cache-limits.md`, and the
residual-metadata non-goals belong to the threat model and `docs/security/supabase-trust-boundary-matrix.md`. This
record exists so the *protocol* claim is never used to imply a *metadata* claim, in either direction.

## 6. What would falsify this record

| Change in the tree | What this record must then say |
| --- | --- |
| A fifth function starts writing the MLS directory tables | §1 is incomplete; A3 names it and the row has to be added with its stage |
| A migration defines a proposal parameter or table | §2's "no proposal lane" is dead, and §2's race-and-retry consequence has to be rewritten as aggregation semantics |
| A membership write appears inside `accept_mls_group_commit` | §4's separation of the tracks is false; read P04-020's page too, whose §3 claim dies with it |
| A role or admin check is added to an MLS-track body | §4's second paragraph is wrong, and ADR 0077's "the DS does not adjudicate" needs re-deciding, not editing |
| `leaf_count` gains a decrement | §3's high-water-mark consequence is discharged — land it *with* P04-010, not before |
| The Welcome redaction predicate disappears | §5's last paragraph describes a DS that no longer redacts, and P03-049's page becomes the finding |

## Layer status

**Layer status.** `gradle`: none for this record — no Kotlin or Gradle input changed, and the counts above are
migration-tree counts, not test results. `cargo`: no run; this environment has no `cargo` on `PATH`, so §2's native
sentence is read from `lifecycle.rs` source and its comments, not from an executed suite, and this record refuses to
borrow another box's figure as its own. `unit-test`: the tools suite ran on 2026-11-17 (`Ran 743 tests`, OK) — that
run covers the gates, including this file's, and is therefore evidence that this page stays honest, not evidence that
the lifecycle works. `device`: none; the admin semantics in §4 render in UI owned by P04-044 and P04-046. `probe`:
none; the experiment that would bear on §2 is two devices submitting competing same-prior candidates and recording
DS-assigned sequences plus recipient-side OpenMLS outcomes. Any same-prior replacement must follow the explicit
P04-064 confirmation policy; this is still untested and remains open.

## What is deliberately not claimed

No claim that this record changed behaviour: no migration, no Kotlin, no Rust was written for it. The
figures were read from `supabase/migrations/` and then re-checked against the deployed catalog (the dated read-back
above); the read-back is the only evidence in this record that touches a live project, it is `select`-only, and it
confirms schema facts rather than behaviour — no row was inserted, no commit was submitted, and no runtime window was
measured. Where the two could disagree, the migration tree is the authority this ADR is written against, because the
deployed database can be ahead of it and the files cannot.
No claim about ADR 0077's or 0078's correctness; they are dependencies, cited not reviewed. No claim that a member
removed by an admin has been evicted from a group's key schedule, and no product copy may infer one from §4.
