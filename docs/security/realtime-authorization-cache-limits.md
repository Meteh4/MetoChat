# Realtime authorization cache, membership removal, and what each layer actually gates

> **Historical record (ADR 0087, 2026-12-27).** End-to-end encryption/MLS was removed: messages are stored plaintext server-side and locally (database v25; migration `20270119120000_plaintext_messaging.sql`). This dated record is retained as evidence of the removed design and no longer describes current behaviour; its measurements were made against the pre-removal tree/project.


**Box:** P04-020. **Written:** 2026-11-17. **Owned by:** `tools/verify-realtime-hints-only.py` (P03-050, the
hint-carries-no-data invariant) and `tools/verify-realtime-authz-cache-limits-doc.py` (this page's numbers, re-derived
from `supabase/migrations/` and from the tree). The three sections below exist because the acceptance names three
different kinds of access, and one sentence about "removing a member" habitually collapses them.

MEASURED: membership-gated SELECT policies on realtime.messages = 1; membership-gated SELECT policies on
public.messages = 1; membership writes inside accept_mls_group_commit = 0; membership deletes inside
remove_group_member = 1; client paths that can produce a leaf-evicting commit = 0

The counts above are re-derived from `supabase/migrations/`. They were also read back from the deployed project on
2026-11-17 (`select`-only, against `pg_policies`): `realtime.messages` carries **5** policies there and exactly **1**
of them names `is_conversation_participant` in its `USING` clause — that one is *Participants can receive conversation
broadcasts*, the SELECT policy §1 is about; the other four are the two presence policies, the broadcast send policy
and the inbox receive policy, none of which carries a chat hint to anybody — and `public.messages` carries **1**,
that one. The two
reads agree, and the migration tree remains what this page is written against.

## 1. Hints: authorized once, when the channel is joined

The chat hint is a **private Broadcast** on `conversation:<id>`, sent from the database with `realtime.send`
(`20261008200000_messaging.sql:79`), and delivery to a subscriber is gated by a policy on
`realtime.messages for select` whose whole predicate is
`public.is_conversation_participant(public.conversation_topic_id((select realtime.topic())))`.

That predicate is evaluated when the client joins the topic, not per message — and that is a *decision*, recorded in
ADR 0002 §"Deviations" against PROJECT_RULES §8.5: Postgres Changes "runs an RLS check per subscriber per change", and
Broadcast was chosen because it does not. The consequence, stated plainly: **a member who is removed while their
channel is joined can keep receiving hints for as long as that channel lives.** `SharedRealtimeChannels` holds a
topic while at least one collector is active and for `DEFAULT_LINGER = 15.seconds` after the last one stops, and the
supervisor replaces a channel only when it stops being joined — nothing in that lifecycle watches membership.

This is a limit, not a leak, for exactly one reason: the consumer type. `messagesChanged(...)` returns `Flow<Unit>`
(`SharedRealtimeChannels.kt:98`) — a signal with no payload — so the most a stale hint can cause is one authenticated
refetch, and that refetch is authorized *again*, per query, by the policies in §2. ADR 0002 puts the same point as
"payloads are only refresh signals … a forged signal can at most cause one extra fetch". The invariant that makes
this true is not this document's to claim: it is owned by `tools/verify-realtime-hints-only.py` (H1/H2/H3), which
fails the tree if any table-backed hint starts carrying a record, or if a payload reader appears outside its two
waived ephemeral consumers. If that gate ever goes red, **this section becomes a vulnerability description rather than
a limit**, and re-reading it is part of fixing that gate.

`docs/security/revocation-latency.md` (P02-035) describes the same event from the other side: it names the access
token the socket was opened with, records that nothing in this repository closes a socket, and measured the token's
lifetime live on 2026-11-16 (`jwt_exp` of one hour, rotation enabled). Those are one mechanism, not two gates — the
predicate quoted above is what that subscribe-time check evaluates — and the token half stays owned by that page, so
it is not restated here. Its §3 also asks for the same missing number this page's **Layer status** asks for, and
points at `P04-054` for it.

What a hint does reveal, and what no policy here hides: that *something changed* in a conversation the subscriber was
in when they joined, for the lifetime of the join. Timing of message delivery is already outside MLS's protection
here (ADR 0078 and the threat model's residual-metadata non-goals), and `realtime.messages` retains broadcasts for
3 days (ADR 0002) — retention of the *signal*, not of content.

## 2. Old ciphertext: authorized per read

Reading message rows goes through `public.messages for select to authenticated using
(public.is_conversation_participant(conversation_id))` — the same predicate as §1, but evaluated by PostgREST on
every request. So membership removal cuts this off at the next read, with no cache to invalidate: the deleted row is
`delete from public.conversation_participants where conversation_id = … and user_id = …`
(`remove_group_member`, `20261015120800_group_photos_and_membership_events.sql:503`, measured to be the only
membership write that act performs besides the audit event insert).

Two limits survive the cut:

* **What the device already has.** Rows persisted before the removal stay on that device with their sealed bodies, and
  the recent past stays decryptable there because ADR 0078 §2 retains up to 5 epochs / 7 days of past-epoch secrets.
  That is a disclosed availability trade (`docs/security/group-fs-pcs-limits.md`), and remote erasure of a
  recipient's copy is explicitly not promised (`docs/security/e2ee-threat-model.md` §5).
* **What the device can still be told.** The MLS protocol path has no Realtime input at all (H5), and the paged
  `get_mls_group_commit_events` refuses a caller with no membership row (`EE007`), so a removed device cannot advance
  its own cursor — the client maps that to a typed refusal (`MlsRemoteRejection.kt:141`/`:194`), not to an empty
  page. Removal is *visible* to the removed device as "conversation gone", which is the honest outcome; it is not
  silence.

## 3. Future epoch secrets: not a Realtime or an RLS matter

Nothing in §1 or §2 changes what a former member's *leaf* can derive. MLS secrecy follows the ratchet tree, and the
tree changes only when a commit that removes the leaf is merged. Measured, the commit path is not where membership
lives at all: `accept_mls_group_commit` writes `mls_group_commit_events`, `mls_conversation_groups` and
`mls_key_packages` state and touches `conversation_participants` only to *read* it — **0** membership writes — while
`remove_group_member` performs **1** membership delete and produces no MLS commit. The two acts are separate, in
both directions, and neither one implies the other.

So the accurate sentence about a removed group member is: *the server stops serving them, and the group's key
schedule does not yet leave them behind.* Leaf eviction requires a Remove proposal bound into a commit, and the tree
carries no path that produces one — `MlsProposalIntent.RemoveDevice` exists as a declaration
(`MlsConversationAdapter.kt:139`) with **0** producers, and `native/mls-core/src/` contains no `remove_member`.
That member-eviction gap remains **P04-010**; P04-068's self-update work is closed but does not implement a Remove.
The rule remains: transport revocation is real and cryptographic eviction is not. P04-068's self-update is not peer eviction or a Remove path; no document or marketing line may equate transport revocation with cryptographic eviction.

The same distinction is why `revoke_mls_device` cannot be borrowed as an answer: it is honoured by every reader and
stops new KeyPackages being served, but it does not touch the tree, so the leaf keeps deriving future epochs
(P03-098, recorded there as the reason the action was *not* wired to the "remove device" screen). Session
revocation, membership removal and leaf eviction are three different acts with three different effects, and this
page exists so they stay three.

## What would make this page wrong

| Change in the tree | What this page then says, and must be rewritten to |
| --- | --- |
| A table-backed hint gains a payload (H1/H2 red) | §1's "stale authorization is a limit, not a leak" stops holding; the cache becomes the vulnerability |
| `realtime.messages` or `public.messages` stops using `is_conversation_participant` | the shared-predicate argument in §1/§2 is void; each layer needs its own sentence |
| A membership write appears inside `accept_mls_group_commit` | §3's separation of the two acts is false, and RLS starts meaning something about epochs |
| P04-010 lands a real Remove path | §3's "does not yet leave them behind" must be replaced by the merged-commit behaviour, and the `MEASURED:` count above is no longer 0 |

## Layer status

**Layer status.** `gradle`: none for this box — no code changed, and the `0`s above are tree counts, not test results.
`cargo`: no run backs this page and none was attempted — this environment has no `cargo` on `PATH`, and even a green
Rust suite would say nothing about Realtime or RLS. The `36 passed; 0 failed` figure recorded on 2026-11-17 in
`docs/security/group-fs-pcs-limits.md` is **quoted from that page, not measured here**, so it is not borrowed as
support for any sentence above. `device`: none; how the removal refusal renders in the UI is P04-044/P04-046's observation.
`probe`: **not run**, and it is the check this page would most want — the experiment is: remove a member whose chat
screen is open, then count the hints that still arrive before the socket rejoins, and confirm each triggers a refetch
that returns nothing. That is `P04-054`'s shape (owner-run, token/policy lifetime), and until it is run, §1's cache
lifetime is read from the channel code rather than observed on a wire.

## What is deliberately not claimed

No claim that a removed member's device was locked out in real time; no measurement of how long a joined channel
actually keeps receiving after `remove_group_member`; no assertion about Supabase's own internal cache TTL beyond what
ADR 0002 records as the reason Broadcast was chosen; no claim that any of this was executed — no build, no device,
no live probe. The one contact with the deployed project was a `select`-only read of `pg_policies` on 2026-11-17, recorded above; nothing in this page was measured by writing to anything.
