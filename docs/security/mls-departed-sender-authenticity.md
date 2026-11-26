# P04-035 — a departed sender is authenticated only while the tree still remembers them

**Box:** P04-035 — left OPEN on purpose. The acceptance forbids exactly one
shortcut, and the code takes that shortcut.

**Acceptance (verbatim):** *a current-roster-only shortcut cannot authenticate a
departed historical sender.*

---

## What the code does

There are two different questions and only one is answered:

1. **Was this Commit signed by the leaf it claims to come from?** Yes. OpenMLS
   answers it. `process_message` verifies the Commit signature against the
   current tree and hands back a `StagedCommit`; if the signature does not
   check out, the call fails and nothing is staged.
2. **Does that leaf belong to the account/device the DS says sent it?** Also
   yes, but circularly — the expected identity *is the DS row*.

The second one is where the acceptance bites. Trace it:

```
mls_group_commit_events.sender_user_id          (DS row, attacker-controlled if DS is)
  -> MlsDeviceDirectorySource.kt:578  senderAccountId = row.senderUserId
  -> MlsDeviceLifecycleCoordinator.kt:685 expectedSenderAccountId = event.senderAccountId
  -> lifecycle.rs:1043 binding_matches_sender(binding, expected_sender_account_id, ...)
```

The value being "verified" is the value the DS supplied. A DS that wants to
attribute a Commit to account A writes `sender_user_id = A` and the check passes
as long as the *leaf* at that index carries A's binding. **8** call sites resolve a sender
credential from the current tree (`group.members()` or `processed.credential()`); **2** pass
`expectedSenderAccountId = event.sender*` in Kotlin, and the binding comparison
appears **9** times in `lifecycle.rs` — every one of them compares against the
caller's expectation, never against an independent record of who sent what.

## Why this is a roster shortcut

The leaf credential compared at `lifecycle.rs:856` comes from
`processed.credential()` — the credential attached to the sender's leaf **in the
current tree**. That is the definition of a current-roster lookup. It answers
"is this leaf in today's tree, and does it carry this identity?" It cannot answer
"did this account send this Commit in epoch N, when it was still a member?"

A structure that could answer the second question would have to remember leaves
that have left. There is none. A grep for `pastMember`, `historicalLeaf`,
`formerMember`, `departedSender`, `senderHistory`, `commitHistory` across
`core/data/.../e2ee/` and `native/mls-core/src/` returns **0** matches. Nothing
in this tree keeps a departed member's leaf, its index, or the epoch span it was
valid in.

So for a sender who has left:

| question | answerable today |
|---|---|
| is the Commit signature valid *now* | yes, if the leaf is still present |
| was this leaf a member at the epoch the Commit claims | **no record exists** |
| did account A send this historical Commit | **no — only "is A in the tree now"** |

The consequence is precise: a historical Commit replayed after its sender left
has no independent evidence. It either fails because the leaf is gone (fail
closed, but for the wrong reason — the *signature* path fails, not an
authenticity check), or it passes because the DS relabelled it. Neither outcome
is the acceptance. The acceptance wants *authenticated* history; what exists is
*present membership*.

## Why the box is not closed by editing this page

Closing it needs a durable record of leaf history that survives removal:

- every accepted Commit stores `(epoch, leaf_index, account_id, device_id,
  credential_fingerprint)` in an authenticatable form;
- the record is written from the authenticated tree transition, not from the DS
  row — otherwise it inherits the same circularity;
- verification reads that record for a sender no longer in the tree, and its
  absence is a refusal rather than a silent pass.

That is a new native table plus a new verification path in
`apply_existing_group_commit`. It is Rust that cannot be compiled here, and its
correctness depends on OpenMLS's staging semantics in ways only a build and a
test can settle. Writing it uncompiled would be a fourth unreachable artifact in
a roadmap that already documents three (P04-007's batch, P04-021's adapter
surface, P04-022's `Refused` reason).

**What would close it:** a leaf-history record written from the authenticated
transition, a verification path that consults it for departed senders, and a
test where a sender is removed, their old Commit is replayed, and the result is a
typed refusal that does not depend on the DS row.

## What this page is not

It is not a claim that the current check is useless. Signature verification
against the current tree stops a forged Commit from an *unknown* key, and that is
real. What it does not do — and what the acceptance asks for — is authenticate a
sender using evidence independent of both the present roster and the DS's
labelling of the row.

## Layer status

| layer | state |
|---|---|
| Kotlin source | read and measured |
| Rust source | read and measured |
| Rust build | **not run** — no cargo here |
| Kotlin build | **not run** — no JVM here |
| device | not exercised |

Figures here are source measurements. "Verifies" describes the code path, not an
observed run.
