# What a revocation ends, and how long the old credential stays useful

**Roadmap:** P02-035 (JWT-expiry and Realtime-authorization limits after revocation) · companion P04-020 (same
question during membership removal) · **measured** 2026-11-16 against `wflcfgmqwymgqnuuxwqc`

P02-039 answers *who retired a device key*, in a table no client can read. This document answers the next question a
support ticket asks: **how long does the thing that device already holds still work?** It is a boundary document,
not an incident report, and every number in it was read from an artifact rather than reasoned about.

## 1. The values that set the bound, read from the live project

Auth-config values, read 2026-11-16 from project `wflcfgmqwymgqnuuxwqc` (Management API `GET
/v1/projects/{ref}/config/auth`, or Dashboard → Authentication → URL configuration / Sessions):

| Setting | Live value | What it bounds |
| --- | --- | --- |
| `jwt_exp` | **3600 s** | the lifetime of an already-issued access token — the window in which a retired device can still present a token that GoTrue will accept |
| `sessions_timebox` | **0** (off) | no absolute cap on a session's total life; nothing shortens that hour |
| `sessions_inactivity_timeout` | **0** (off) | no idle timeout either, so the bound is the token's own `exp`, not usage |
| `refresh_token_rotation_enabled` | **true** | a refresh replay rotates the chain, so the retired device's next refresh gets a *new* chain only if it still has a valid refresh token and the account is unchanged — this project's server-side guard is what stops it, not this setting |
| `security_refresh_token_reuse_interval` | **10 s** | how quickly a reused refresh token is treated as replay |

Two things about that row set matter more than the numbers:

- **These are project configuration, not schema.** No migration file in `supabase/migrations/` contains them, so no
  verify script can pin them and this document cannot make them true. A reader who needs the current value re-reads
  it from the dashboard; the values here are dated on purpose, and `tools/verify-revocation-latency-doc.py` checks
  that this file says where they came from rather than that they still hold.
- **A bound the product quotes has to be the deployed one.** This document follows the rule the closest sibling
  already states — `docs/qa/p06-020-signed-url-lifetime.md` on issued signed URLs, whose header reads "Every number
  below was read out of the code that uses it, and each is named with its file." P06-020 and P02-035 are the same
  shape of boundary (an issued credential is not individually revocable; a row change does not reach it) and they
  should be read together: one is about a link, this one is about a token. A document that reasoned about token
  lifetime from defaults instead would be exactly the unverified promise this box exists to remove.

## 2. What a revocation does change, statement by statement

From the migration chain, in the order the database runs them (`revoke_mls_device`, as amended by
`20270118131400_mls_revocation_audit.sql`):

1. the device row is retired — `lifecycle_state` → `revoked`, `revoked_at` set, epoch bumped;
2. **after** that UPDATE, the append-only audit record is inserted (`P02-039`), so the record cannot describe a
   retirement that did not happen;
3. the notification hub is called for the other devices of the account;
4. and since `P02-028`, the departing device's row in `device_tokens` is deleted by the same statements that end its
   session — `revoke_device_session()` and `revoke_other_device_sessions()` remove the registrations bound to the
   sessions they end, scoped by `user_id = auth.uid()`, and the first answers with how many went. Measured before
   that file existed: `device_tokens` is mentioned by six migrations and not one of them was a per-device path, so
   the only things that ever removed a push row were that device agreeing to remove it and the account's deletion.

What that buys on the **data plane** is immediate, and it is immediate because of policies, not because of anything
the RPC does to the caller:

- `mls_devices` eligibility is re-derived on every access. `get_mls_conversation_devices` (`20270118123800`) reads
  the same table through the same policy the client does, and the policy — `mls_devices_owner_device_policy`, defined
  in `20261113150000_mls_core.sql` — admits an access only while `auth.uid()` is the row's owner **and**
  `public.device_sessions` still carries the session id claimed by the token:
  `exists (select 1 from public.device_sessions s where s.user_id = u.id and s.id = (nullif(current_setting('request.jwt.claims', true)::json ->> 'sid'))::uuid and s.user_id = auth.uid())`.
  Retiring the device key does not touch that, but revoking the *device* and the session book that goes with it does:
  from the next statement on, the retired installation's rows stop being visible.
- the outbox is **not** re-checked. `P02-005` recorded this in the roadmap as a residual, in its own words: a
  notification queued for a device immediately before its revocation can still be delivered. Retirement stops the
  next read; it does not recall a write that was already handed to the transport.

## 3. What a revocation does not change, and this project does not pretend to change

Read this section as the list of promises the app must not make.

1. **A signed access token is not revoked.** Nothing in this repository puts a token on a revocation list or bumps a
   token version. A retired device that still holds a valid JWT — up to `jwt_exp` after it was issued — presents a
   credential that authenticates. What stops it is row-level policy and the RPCs' own predicates, evaluated per
   statement; the credential itself remains acceptable for the rest of its hour. `auth.uid()` keeps resolving to the
   same account until then, which is why the audit record of `P02-039` can name a revoked device's owner as the
   actor and be *right about the account* while being unable to say anything about the transport.
2. **The MLS path does not check whether the caller's session still exists; the device-session path does.** This is
   measured at body level, not inferred from which file mentions the helper: the session check
   `public.require_auth_session()` is called by the five device-session RPCs — `register_device_session`,
   `touch_device_session`, `list_device_sessions`, `revoke_device_session`, `revoke_other_device_sessions` — and by
   **none** of the functions on the MLS device path (`register_mls_device`, `revoke_mls_device`,
   `get_mls_conversation_devices`). The split is visible in the two files' own prose: `device_sessions` wants a
   statement to fail when its session book is gone, while the MLS RPCs gate on row state and on ownership.
   So the answer to "does a revoked device get an error the moment it calls an MLS RPC?" is *no, and not because of
   a cache*: it gets an empty result set, or a refusal only where the statement's own predicate bites — `EE401` when
   the token carries no account, `EE022` when the row is gone or already retired.
   `tools/verify-revocation-latency-doc.py` re-measures both halves of that sentence on every run and fails red if
   the MLS path starts calling the helper, because then §4's copy rule is forbidding a promise the backend could
   suddenly keep. The half it compares is the declaration below, not this paragraph's wording — the prose may be
   rewritten freely, the set may not disagree with the schema.
3. **A push preview is not a message, and a database cannot reach either one twice.** `P02-028` closed the way a
   retired installation could keep *learning* about an account — its OS notification, previews included — by
   deleting its registration from the server. What it cannot retract is whatever that device already stored, or a
   push already handed to FCM: `P02-005`'s outbox sentence above still bounds that, and it is the reason this
   section lists residues instead of declaring the window shut.

4. **A Realtime socket keeps its subscription until something ends it.** Realtime authorizes a channel at subscribe
   time, from the access token the socket was opened with; it does not re-ask the database whether that device should
   still be connected. So a client that was subscribed when it was retired stays subscribed until the client
   re-authenticates, reconnects, or closes. This project documents the *consequence*, not a platform number: we have
   not measured a Realtime-side cache lifetime and this document will not invent one. The exposure inside that window
   is bounded by what a hint carries — `docs/security/supabase-trust-boundary-matrix.md` §4 records the exposure of those channels as "Hints only; no
   plaintext content", and `P03-050` decided the hint is never authority; hint-triggered reads
   go through the policies of §2, which *do* stop at the next statement. A revoked device can therefore still see a
   hint for a channel it was on; it cannot use that hint to read private state it has lost.
5. **The self-revocation path has one structural exception, and it is not a cache.** `mls_devices`'s policy ORs in
   `lifecycle_state in ('pending_approval','active') and user_id = auth.uid()` — self-view, deliberately, so a user
   can see and revoke their own device. Revoking *the only session you are currently connecting with* therefore
   leaves that session able to read its own device rows until the session book itself is gone. That is one device and
   one account, and it is the reason the app must not describe logout as "bu cihazı oturumdan çıkardı".
6. **The account's other plane is a different question.** Session *termination* is `P02-030`, and the observed
   restart behaviour behind it is AUDIT-319 in `docs/qa/e2ee-owner-handoff.md`. Nothing here closes it; §1's
   `sessions_*` zeros are the config-side half of that box, listed here so the two are not conflated.

> session-checks: register_device_session, touch_device_session, list_device_sessions, revoke_device_session, revoke_other_device_sessions
>
> *Declared, not narrated: the gate compares this line against the chain. If a function starts or stops calling `require_auth_session()`, this line is the thing that has to change — and §4's copy rule with it.*

## 4. Copy the product may and may not use

The acceptance of this box is a phrasing rule, so it is written as one. `tools/verify-revocation-latency-doc.py`
rejects these words in the shipped strings' revocation/logout copy and in this file's own summary.

| Do not write | Why the backend cannot support it | Write instead |
| --- | --- | --- |
| "anlık olarak tüm oturumlar kapatıldı" · "sessions revoked instantly everywhere" | no token revocation list; the access token lives out `jwt_exp` | "bu cihazın anahtarı iptal edildi; cihazın oturumu artık veri okuyamıyor" |
| "gerçek zamanlı bağlantısı kesildi" · "its Realtime connection was cut" | nothing in this repository closes a socket, and §3's Realtime item has no measured number for it | "kanal bildirimleri, cihazın bağlantısı kapanana ya da yeniden kimlik doğrulayana kadar sürebilir" |
| "hesap artık hiçbir yere erişemiyor" | §2's outbox residual and §3's self-revocation exception | say what the audit record says: the retirement happened, by whom, of which device (`P02-039`) |

The English/Turkish strings themselves are owned by `MetoChat_E2EE_Roadmap.md`'s disclosure rules and checked by
`tools/verify-product-claims.py`; this table is the boundary those strings may not cross, with the measurement that
justifies each line.

## 5. Maintenance: what has to move if this stops being true

`tools/verify-revocation-latency-doc.py` re-measures §2/§3 against the migration chain on every run and quotes this
file's own sentences back at it. Two things in here are machine-readable on purpose — the `> session-checks:` line in
§3 and the drift marker below — because a rule that looks for a *name* in prose is satisfied by any sentence that
happens to contain it, which is how the first two drafts of that check went quietly green. It cannot re-read the project's auth configuration — no repository file contains it
— so the config table in §1 goes stale silently unless someone looks. That asymmetry is handled with one convention:
if the chain ever starts checking the caller's session on the MLS device path (which would make §3.2 wrong and §4's
copy rule obsolete), the gate demands that this file declare its drift marker. The marker means nothing unless the measurement disagrees, and the gate also
fails if a marker is declared while nothing moved — so it cannot rot into boilerplate in either direction. The
marker is one line, alone, exactly as the gate spells it; naming it inside a sentence (as this one does) is
deliberately not a declaration, which is the first bug this convention had to be rewritten around.
`tools/test_verify_revocation_latency_doc.py` proves all four of those cases, including the reason the marker is a
token rather than a keyword: the first draft of this gate accepted any occurrence of the word "update", and §2's
"after that UPDATE" silenced it.

## 6. What this document is not

- **Not a claim that the config is right.** `jwt_exp = 3600` is reported, not recommended; shortening it is an owner
  action on the live project (`PATCH config/auth`) with a sign-in-friction cost this document does not price.
  Nothing in P02-035 changes any project setting.
- **Not a measurement of Realtime internals.** No socket was opened, dropped or timed here, so §3.3 states what the
  repository guarantees and names the platform number it does *not* know. An owner-side experiment for that number is
  `P04-054`'s kind of work.
- **Not a second audit trail.** "Who retired this key" belongs to `public.mls_device_revocation_audit` (`P02-039`);
  this document deliberately stores nothing and defines no policy.
- **Not applied anywhere yet.** It changes docs and adds one check script; no Kotlin, no migration, therefore no
  Gradle result to report and none claimed.
