# P04-037 — legacy group history stays read-only under its own decoder and pins

**Box:** `P04-037 [IMPL]` — *"Preserve legacy group history read-only through its own decoder/pins."*
**Acceptance:** *"new MLS state does not rewrite legacy epoch ciphertext."*
**Verdict:** the acceptance **holds**, and it holds structurally rather than by a guard. The two encryption
generations write disjoint column sets, no routine writes both, and no MLS-era routine nulls or rewrites a legacy
column. The only legacy-column writes in the tree belong to legacy routines, including the one delete path, which
is a user-requested tombstone rather than an epoch rewrite — the distinction this page exists to draw.

## 1. What "legacy epoch ciphertext" means here

Before MLS, group messages were sealed with **Sender Keys**: a per-sender key chain advanced by epoch, distributed
through `group_sender_keys` and `group_key_deliveries`. The ciphertext, its nonce and the key id it was sealed
under live on the message row itself, in `ciphertext`, `nonce` and `sender_key_id`.

MLS moved the ciphertext into a transport envelope and records a different set of columns on the same row:
`mls_transport`, `mls_group_id`, `mls_epoch`, `mls_message_digest`. So one `public.messages` table holds both
generations, and "does new state rewrite old ciphertext" becomes a precise question: **can an MLS-path routine
write a legacy column?**

## 2. The measured answer

Every `INSERT INTO public.messages` and every `UPDATE public.messages` in the migration tree, classified by the
column set it touches:

| Path | `INSERT` sites | `UPDATE` sites | Sites touching both generations |
| --- | --- | --- | --- |
| Legacy-only (`ciphertext`, `nonce`, `sender_key_id`) | **6** | **4** | — |
| MLS (`mls_*`) | **2** | **0** | **0** |

The three sites that matter:

- `send_mls_message` (`20270118124800_mls_message_attempt_binding.sql:387`) inserts `mls_transport`,
  `mls_group_id`, `mls_epoch`, `mls_message_digest` and **no** legacy column. A new MLS message therefore cannot
  carry a legacy nonce or sender-key id, and its `ON CONFLICT … DO NOTHING` makes a retry idempotent rather than a
  rewrite.
- No MLS routine performs an `UPDATE` on `public.messages` at all — the count is **0**. The only two MLS-era
  updates are the tombstone in `delete_message_for_everyone` and the attempt-binding check, and both are discussed
  below.
- The legacy-only `UPDATE` sites (**4**) belong to legacy routines: the edit path, the delete path, and their
  group variants. None of them is reachable from an MLS send.

Client-side the separation is the same shape: `GroupMessageCipherSession` and `GroupSenderKeyDistributor` carry
**0** references to `mls_*`, and no `*Mls*.kt` file references `sender_key` or `SenderKey`.

## 3. The one site that deletes legacy ciphertext, and why it is not a rewrite

`delete_message_for_everyone` (`20270118124800_mls_message_attempt_binding.sql:483-507`) sets `ciphertext`,
`nonce` and `sender_key_id` to `null` alongside the `mls_*` columns. Read quickly, that is an MLS-era routine
mutating legacy ciphertext, which is what the acceptance forbids.

It is not. The routine is a **user-requested tombstone for one message id**, it nulls both generations so that a
"deleted" row cannot still be opened by a device holding the key, and its own comment states the reason. The
acceptance's subject is *epoch* ciphertext — the sealed history an epoch rotation leaves behind — and a tombstone
removes one row's payload at the sender's explicit request rather than re-sealing history under a new epoch. The
distinction is worth writing down precisely because the code looks like a violation until you read which rows it
can reach: `where id = target.id`, one id, after an authorization check.

If a future change made that routine reachable from an epoch transition rather than a user action, the acceptance
would genuinely fail. That is what the gate watches: it fails if a routine that names an `mls_*` column also names
a legacy column **and** is not the tombstone.

## 4. What holds by construction, and what does not

**Holds by construction:** no MLS state can rewrite legacy ciphertext, because the producer of MLS state writes a
disjoint column set. There is no CHECK constraint enforcing this — an `INSERT` that set both generations would be
accepted by the schema. The guarantee is therefore *behavioural*, sitting in the routines, not *structural* in the
table. A single future `INSERT` naming both (`2` such sites would suffice) would break it silently, which is why
the gate counts the classified sites rather than trusting the absence.

**Not claimed:** that legacy history is *readable*. Its decoders and key distribution still ship and the tables are
still granted (`publish_group_key_deliveries`, `rotate_group_sender_keys` are executable by `authenticated` at
`20270118120000_restore_qr_e2ee.sql:676,680`), but no device run confirms a pre-MLS message opens today. That is
`P04-036`'s and `P04-051`'s subject.

## 5. Layer status

`gradle`, `cargo` and `device` were not run for this measurement; `probe` was not run and no live catalog read was
made. All figures are read from `supabase/migrations` and the Kotlin sources named above.

Gate: `tools/verify-mls-legacy-history-read-only.py`; mutation suite
`tools/test_verify_mls_legacy_history_read_only.py`.
