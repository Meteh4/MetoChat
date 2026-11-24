# P04-016 — the member-remove transition and its epoch rotation

**Box:** P04-016 — left OPEN on purpose (the rotation is a property of the key schedule and needs no
check; the transition that would trigger it does not exist in this codebase)
**Demand:** Implement member-remove transition with the resulting epoch rotation.
**Acceptance:** the removed account/device cannot derive the next epoch's secrets.
**Gate:** `tools/verify-mls-member-remove-and-epoch-rotation.py`
**Suite:** `tools/test_verify_mls_member_remove_and_epoch_rotation.py`
**Measured:** 2026-11-17

MEASURED: production native Remove proposals constructed = 0;
server remove RPCs that touch mls_devices or mls_conversation_groups = 1;
server revocation RPCs that also evict the device from its groups = 0;
server remove RPCs that write a membership event = 2;
commit-log readers filtering mls_devices by lifecycle = 0;
commit-log readers admitting any conversation participant = 1;
past MLS epochs retained for delayed application messages = 5;
client refusal codes that name a removed or non-member leaf = 0;
client remove entry points that reach the MLS layer = 0;
native group-deletion tombstones checked on every entry path = 3;
server functions that advance an MLS epoch without a client commit = 0

## 1. The acceptance names a cryptographic fact, not a check

"The removed account/device cannot derive the next epoch's secrets" is true of MLS by construction.
An epoch secret comes out of the commit that produced the epoch, and the commit is encrypted to the
roster that commit establishes. A leaf absent from that roster has no ciphertext addressed to it and
no path to the derived secret — there is nothing for the Delivery Service to enforce and nothing for
this codebase to add.

Which is why the measured zeroes in §2 are the real finding. Rotation is not something P04-016 has to
arrange; it is something a Remove commit *does*. The codebase never constructs one.

## 2. What is missing is the transition, not the rotation

**0** production paths construct a Remove proposal. The Rust crate has no `remove_members` call and no
`propose_remove`; `native/mls-core` can create a group, add members, commit, join with a Welcome, and
delete a group, and it cannot evict a leaf.

The server side does not fill the gap, and the way it fails is worth stating precisely because the
surface looks like it works. `remove_group_member` does exist and is coherent on its own terms —
`20261015120800_group_photos_and_membership_events.sql:460-465` is the winning definition, and
`20261015120800_group_photos_and_membership_events.sql:501-505` is where it deletes the row from
`conversation_participants`.
remove/leave paths that do. What it never touches is `mls_devices` or `mls_conversation_groups`.

So the removal is a projection change. The participant row disappears, the conversation stops being
visible to that account, and the MLS group in the delivery log keeps the leaf exactly where it was.

Device revocation has the same shape one level down. `revoke_mls_device` marks the row in
`mls_devices` and writes an audit record; **0** revocation paths also evict that device from the groups
it still belongs to. Revoking a device and removing it from a conversation are two separate books with
no entry that closes both.

**0** server functions advance an MLS epoch without a client commit, which is the correct half of the
same coin: the Delivery Service cannot rotate anything on its own. The epoch only moves when a client
wins a commit at `20270118131700_mls_group_commit_sequence.sql` — and no client submits a Remove.

## 3. The consequence: a removed device can still read the commit log

This is the part the acceptance does not say and the tree makes visible. The commit-log reader gates
on participation alone — `20270118131700_mls_group_commit_sequence.sql:318-327` admits any caller with a
`conversation_participants` row and a group conversation with E2EE enabled — and then reads the
caller's devices without ever asking what lifecycle they are in,
`20270118131700_mls_group_commit_sequence.sql:329-334`, which is a plain
`select … from public.mls_devices d where d.user_id = me`.

**0** commit-log readers filter `mls_devices` by lifecycle. The comment above that select is careful
about the `coalesce` and about why an empty array matters; it does not consider a revoked device, and
nothing in the clause excludes one.

The ordering matters here and it is the reason this page exists rather than being folded into P04-010.
Once `remove_group_member` deletes the participant row, the reader in §3 stops answering for that
account — so *removal from a conversation* does close the log for that account. But **revocation on its
own does not**, because revoking a device leaves the participant row in place: a revoked device of a
still-participating account keeps reading committed epochs, including the commit that just rotated away
from it.

What it reads is ciphertext it cannot open — the leaves it no longer holds are not in the new roster —
so the acceptance still holds. What it gains is metadata: which epochs exist, how many commits arrived,
who sent them, and when.

## 4. The client cannot yet name the refusal either

Two adjacent zeroes sharpen the same gap.

**0** client refusal codes name a removed or non-member leaf. `MlsFailureDiagnostics.kt` has a
`StaleEpoch` and a `GroupDeleted`, and no `NotMember`, no `SenderNotMember`, no `RemovedFromGroup`. A
client handed a message it cannot decrypt in a group it has been evicted from has no typed outcome to
map that to; it will land on something generic. P04-021 asks for exactly that preservation, and this
box cannot close ahead of it.

**0** client remove entry points reach the MLS layer. `OfflineFirstGroupRepository.kt:401-405` overrides
`removeMember` and calls the remote RPC directly; the file contains no `native.` call at all, so the
repository's removal never passes through the crate that would have to build the commit.

What does hold on the client is narrower and still worth pinning: **3** group-deletion tombstone checks,
`group_is_deleted(` guarded on every entry path, so a deleted group cannot be re-entered even if a
stale row survives.

## 5. What is deliberately not claimed

The rotation itself is not in doubt — **5** past epochs are retained for delayed application messages
(`operational_policy.rs:15-16`, applied as `PastEpochDeletionPolicy::MaxEpochs(MAX_PAST_EPOCHS)` at
`operational_policy.rs:62-68`), a bounded window that makes "old secrets are not reused for new
messages" checkable rather than assumed.
than assumed. That bound belongs to P04-010's page, which measures it from the same constant.

What this page does not claim:

- That a removed leaf loses its ability to *page* the log. It does not, on the revocation path, and
  §3 shows why.
- That the server enforces the eviction. It deletes a participant row; the MLS roster is untouched.
- That the box is closeable by documentation. It closes when a client submits a Remove commit that the
  Delivery Service orders, and not before.

## 6. What ran

**Layer status.** Every verdict below is dated 2026-11-17 and describes what was executed.

- `gradle`: not run — no JDK, so the repository and refusal-code findings are read from source only.
- `cargo`: not run — no Rust toolchain, so the absence of a Remove path is read, not proved by a build.
- `unit-test`: this gate's own suite runs under `unittest`; nothing exercises an eviction because
  nothing performs one.
- `device`: not attempted — an evicted device reading the log needs two live devices and a real
  revocation.
- `probe`: no live read; every figure here is re-derived from checked-in sources by the gate.

## 7. References

- `supabase/migrations/20261015120800_group_photos_and_membership_events.sql:460-465`, `:501-505`
- `supabase/migrations/20270118131700_mls_group_commit_sequence.sql:318-327`, `:329-334`
- `supabase/migrations/20270118131400_mls_revocation_audit.sql:207-281`
- `native/mls-core/src/operational_policy.rs:15-16`, `:62-68`
- `native/mls-core/src/lifecycle.rs:424-431`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/group/OfflineFirstGroupRepository.kt:401-405`
- `MetoChat_E2EE_Remediation_Roadmap.md` — P04-016 and the MEASURED note beneath it
- `docs/security/mls-cached-leaf-set-invalidation.md` — P04-019 (closed by measurement): the rotation this
  page leaves to the key schedule is picked up because no sender caches the epoch it would rotate past
