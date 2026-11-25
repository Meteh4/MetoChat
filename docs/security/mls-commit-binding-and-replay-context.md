# Binding a commit to its group, its prior epoch, and its resulting roster

**Box:** P04-005 — **closed by measurement on 2026-11-17 for its acceptance text.** The roster half of the box's
wording is bound in the client and *unverifiable by the store*; that limit is not this box's acceptance and it is
written down in §5 rather than absorbed into a tick. **Owned by:** client MLS (`native/mls-core`, `core/data`) and
the membership track (`supabase/migrations`). **Guarded by:** `tools/verify-mls-commit-binding-context.py`, over the winning migration as `tools/latest-migrations.py` resolves it.

MEASURED: native commit boundaries comparing the exact MLS group id=6; native sites enforcing prior-epoch
adjacency=7; native sites binding the accepted commit to the pending record by hash=1; fields the DS compares
byte-for-byte at an occupied cursor=8; distinct MLS error codes raised by the winning accept_mls_group_commit=9;
roster digest columns the DS stores=0; Kotlin envelope arms refusing a foreign route=2

## 1. The three payloads, and what each of them is actually caught by

The box names three things a commit must be bound to. Each has a different owner, and the asymmetry is the point of
this page: two of the three are enforced twice (client *and* store), and one is enforced once.

| the bind | where it is enforced | the refusal it produces |
| --- | --- | --- |
| exact group ID | `native/mls-core/src/lifecycle.rs:460, 535, 676, 819, 845, 875` and `supabase/migrations/20270118131700_mls_group_commit_sequence.sql:152-158` | `MlsNativeOutgoingError::WrongGroup` / `raise exception 'wrong_mls_group'` **EM017** |
| prior epoch | `lifecycle.rs:461, 482, 677, 690, 809, 826, 846` and the DS cursor at `:115-119` | `WrongGroup` / `raise exception 'mls_epoch_conflict'` **EM020** |
| resulting roster | `lifecycle.rs:1259` (the projection may not be empty), `:535-541` (its size against the policy ceiling), and the DS counter at `:121-122` | `InvalidInput` / `WrongGroup` / `raise exception 'mls_group_leaf_limit'` **EM024** — and *nothing* compares the roster's contents at the store, because the store keeps no roster to compare (§5) |

The transport adds a fourth, independent catch: `MlsTransportEnvelope.kt:170-171` throws `WrongConversation` and
`:183-184` throws `WrongEpoch` while the envelope is being *decoded*, before any MLS state is touched.

## 2. The group ID is the MLS group ID, and the fallback that would break this is refused in code

`p_group_id` is compared against `mls_conversation_groups.group_id` for the conversation row the caller claims, under
`for update` — so a commit sealed for group A cannot be accepted into group B's cursor even if the caller names B's
conversation and B is otherwise healthy. The comparison is byte-for-byte on the text the client holds, and the
client is explicitly forbidden from substituting the cheaper identifier: `MlsOutgoingMessageSender.kt:354-357`
carries the rule in a comment and the code next to it, *"never fall back to the 36-byte conversation UUID
representation"*. That is why this box's first word ("exact") is measurable at all: had the client been allowed to
present the conversation UUID as the group ID, the DS's equality check would have been a check on the routing key,
not on the MLS identity.

## 3. Replay and retry are different questions, and the store separates them by field

The DS takes three row locks before it appends: the owning `mls_conversation_groups` row (`152-155`), an existing
event matched by `conversation_id`, `group_id` **and** `commit_hash` (`171-176`), and — when the caller supplies one
— the `supersedes_seq` target (`199-205`). If that row exists, eight fields of the incoming request must match it exactly:

```sql
if existing.epoch <> p_epoch
   or existing.claimed_prior_epoch <> p_claimed_prior_epoch
   or existing.supersedes_seq is distinct from p_supersedes_seq
   or existing.commit_hash <> lower(p_commit_hash)
   or existing.commit <> p_commit
   or existing.welcome <> p_welcome
   or existing.sender_user_id <> me
   or existing.sender_device_id <> p_sender_device_id
   or existing.key_packages <> coalesce(p_key_packages, '{}')
then
    raise exception 'mls_commit_conflict' using errcode = 'EM019';
```

Identical in all eight → the existing receipt is returned (`190-193`) and the caller's retry is satisfied without a
second state mutation. Different in any one → **EM019**. So the *same* commit bytes arriving twice are a retry; the
same bytes with any different claim, supersede pointer, or sender binding are a conflict, and either way nothing is
overwritten.

The ordering cursor is **not** the epoch. `p_epoch` and `p_claimed_prior_epoch` are sender claims: SQL rejects a
negative or overflowed claim and a target that is not exactly one greater than it (`124-131`), then allocates
`coalesce(max(e.commit_seq), 0) + 1` under the already-held group row (`212-216`). That sequence, not an epoch
maximum, is what "occupied" now means, so a second candidate for the same claimed prior epoch is a distinct row at
a later sequence rather than a conflict on an epoch slot. What binds a accepted commit to a *prior epoch context* at
the store is therefore a shape check, not a decision about MLS validity: only the recipient's OpenMLS state (and
`epoch + 1 == accepted_epoch` above it) can decide that. The DS no longer raises `mls_epoch_conflict`/`EM020` in
this body, and no transaction here may be read as one that advances a server-side epoch cursor.

Above the store, the client holds the mirror of this: an accepted commit must carry `epoch + 1 == accepted_epoch`
(seven sites), and the DS's answer must match what the client staged — `accepted_epoch != pending.epoch ||
accepted_commit_hash != pending.commit_hash.as_slice()` at `391` — or the staged commit is discarded rather than
adopted. That last one is the direction a replay would prefer: it refuses an *acknowledgement*, which is the piece
an attacker cannot reproduce without the digest the store recomputes at `97-98`
(`encode(sha256(decoded_commit), 'hex') <> lower(p_commit_hash)` → **EM018**, with the digest computed from the
bytes the store decoded, not from anything the caller hashed).

## 4. The roster: produced, sized, consumed — and not compared

`encode_committed_leaf_set` (`lifecycle.rs:1169`) builds the projection from the post-commit group state, and
`encode_group_result` requires it: the projection **may not be empty** (`:1259`, and an empty one is
`InvalidInput`). The staged state is then checked against the *policy* ceiling before it is kept:
`:535-541` requires the group id, the accepted epoch, the welcome sender index, **and**
`staged.members().count() <= MlsOperationalConfig::max_group_leaves()`. The store's contribution is a number, not a
projection: `current_leaf_count + array_length(p_key_packages, 1) > 150` → **EM024**, and the accepted row advances
`leaf_count` by the same addition (`:165-166`).

That is the honest edge of "bound to the resulting roster": the client's roster projection travels with the commit
and the client refuses to build a commit without one, while the store validates only the *count* and its own
ceiling. The consequence for anyone reading this page as a security property: a commit whose claimed roster differs
from the one the group actually has is a question OpenMLS answers when the commit is *applied by a member*, not a
question the data plane can ask, because the data plane never stores an answer to compare against. The column that
would let it ask does not exist (`roster digest columns the DS stores=0`), and adding it is P04-004's open carrier
question, not a clause of this box. See `docs/security/mls-membership-policy-carriers.md` §4 and §6.

## 5. What this box's tick does not cover

* `mls_messages`-level replay of *application* messages, and deduplication of proposals/commits before a second
  state mutation, are P04-008 and P04-009; this page measures commits only.
* The 64/150 pair — the projection's own cap versus the policy ceiling — is unresolved and stays with P04-004;
  nothing here reconciles it.
* No claim that a member's client rejects a bad roster because the *store* said so: the store cannot see a roster.
* `already_applied_group_commit` (`:809, 819`) and `apply_existing_group_commit` (`:826, 845, 846, 875`) carry the
  same shape of checks; they are counted in the numbers above rather than described a second time.

## 6. Read-back, and what a file can get wrong that a deployed function cannot

**Live read-back**, `select`-only against project `wflcfgmqwymgqnuuxwqc` on 2026-11-17, reading
`pg_get_functiondef` for the deployed `public.accept_mls_group_commit` (and the column census of
`public.mls_group_commit_events`): **1** definition, body **6289** characters, **137** lines, **13**
`raise exception` statements, **13** `errcode =` clauses, **10** distinct MLS error codes, **2** `for update`
locks, and the presence flags `wrong_mls_group=true`, `mls_epoch_conflict=true`, `mls_commit_hash_mismatch=true`,
`mls_group_leaf_limit=true`, `device_not_active=true`, `sha256=true`, literal `150=true`. The same measurements
taken on the winning migration file's function region: 13 raises, 13 errcodes, 10 codes, 2 locks — so the deployed
substance matches the tree. The one textual difference is comment prose: the deployed body reports **0** `--`
markers, while the file carries the block quoted in §3 inside its comments; and `roster`/`digest` words appear in
the deployed body **0** times, which is the §4 finding restated from the server's side — the words are not there
because the concept is not stored.

## Layer status

**Layer status.** `gradle`: ran on 2026-11-17 on the owner's machine; `bash scripts/selftest` → **BUILD SUCCESSFUL** at every step and
`TOTAL 584 tests, 0 failed, 0 errors, 0 skipped (76 classes)`, read from JUnit XML by the script itself rather than
from Gradle's log. The classes this box leans on, from that same output: `MlsAtomicCommitTest 30 tests`,
`MlsCommittedLeafSetTest 6`, `MlsGroupStateDeletionTest 11`, `MlsLeafProcessingStoreTest 10`,
`RoomMlsAtomicCommitStoreTest 5`, `RoomMlsCommitJournalStoreTest 4`, `MlsDeviceLifecycleCoordinatorCatchUpTest 3`,
`MlsRemoteRejectionTest 5` — each `0 failed`. `cargo`: ran on 2026-11-17 — `native/mls-core` → `./validate.sh`:
`test result: ok. 36 passed; 0 failed` with `PASS: forbidden-feature scan and clonable detection probe`. That is the
crate's whole default-feature suite; **no test in it was written for this box's guards**, so `36 passed` does not
certify §2/§3 and is recorded as the compile-and-unit result it is. `unit-test`: ran on 2026-11-17 — `python3 -m
unittest discover -s tools -p 'test_*.py'` → `Ran 861 tests`, OK, which counts this gate's 41 cases inside the run
that shows them passing rather than asserting them beside it. `device`: none — the replay question this box answers
about a *live* group (kill the app between
`prepare` and `commit`, replay the staged commit from a second device, and watch the DS answer EM019/EM020) needs a
provisioned device and is unobserved here. `probe`: not run; the experiment that would bear on §4 is to accept a
commit whose claimed leaf set differs from the group's real membership and record whether any other member's client
refuses it — which needs the roster to exist somewhere to compare against, i.e. P04-004.

## What is deliberately not claimed

No claim that the data plane authenticates a commit's roster: it counts leaves and enforces its own ceiling
(`:121-122`), and `roster digest columns the DS stores=0` is the whole of its knowledge. No claim that the six
group-id comparisons and seven epoch comparisons are *tested* by anything — they are read from source, and the crate
suite that ran says nothing about them. No claim that a commit cannot be *delivered* twice: delivery-level
idempotency is P04-009. No build outcome is pinned by the gate: it re-derives counts from files and from no
compiler, so a `PASS` here is a statement about the tree, not about a test run.
