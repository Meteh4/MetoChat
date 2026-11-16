# P02-039 revocation audit record tests

Replays `20270118123800` → `123900` → `124000` → `130400` → **`20270118131400`** into **PGlite**, sets
`role authenticated` with `auth.uid()`/`auth.role()`/`auth.jwt()` shims and the shipped
`public.current_auth_session_id()` + `public.device_sessions` sliced verbatim out of `20261101120000`, and drives
`revoke_mls_device` the way the app does. What it pins is that one retirement writes exactly one audit record
naming the account, the role, the session and the installation — and that nothing else about the retirement moved:
same row, same `lifecycle = 'revoked'`, same `retired_at`, one `revoked` ledger append.

Alongside that headline:

- a refusal writes **nothing**. `EE401` (no `auth.uid()`), `EE022` (unknown key version, already-revoked row) and
  the cross-account attempt each leave the table untouched; the closing line compares the record count with the
  number of *successful* revocations the file actually performed, so a record for a refusal cannot hide there;
- the copy of the installation id is a copy: `device_sessions` is deleted underneath the record and the record
  still names the device, which is the whole argument for storing it instead of joining it at read time;
- a caller whose token carries no session claim revokes fine and is recorded with `NULL`, not with a guess —
  the shape rule that keeps an audit column from breaking the operation it audits;
- `prior_lifecycle` distinguishes `active` from `pending_approval` because it is read from the locked row;
- no client role can read or write the table (`42501` for `anon`, `authenticated` **and** `service_role`), while
  its owner can, and it carries no RLS policy at all — the zero is the design, not an omission;
- `UPDATE` and `TRUNCATE` are refused by trigger with `EE034`, `DELETE` is not refused, and the record outlives the
  `mls_devices` row but not `delete from profiles` — the retention limit, measured instead of promised;
- `service_role` cannot call `revoke_mls_device` at all (`42501`), which is why `actor_role` reads
  `authenticated` on every row today and why `channel` has a single allowed value.

```
npm install
npm test
```

`node_modules/` is gitignored and is not kept between sessions, so `npm install` is part of the run, not an
optional step. Device ids are real lowercase UUID v4s (P02-002's shape rule fires first and would otherwise test
nothing), and the *installation* id is deliberately a different string from the MLS device id so a record that
confused the two namespaces could not pass.

**What this is not.** A green run says the SQL behaves on a fresh database. It does not say the migration is
deployed — `20270118131400` is unapplied on `wflcfgmqwymgqnuuxwqc` as this was written, and the read-back that says
otherwise belongs to the owner's next `supabase db push`. It does not exercise a real PostgREST request, so the
values it reads for role and session come from GUCs the harness sets, which is the same mechanism the platform
uses and not a proof that a given token configuration supplies them. And it does not decide *retention*: the
cascade behaviour it measures is the limit the ledger already has, inherited, not chosen here.
