# Security policy

## Reporting a vulnerability

Please do not open a public issue, pull request, or commit to report a security problem.

Use GitHub Private Vulnerability Reporting instead: open this repository, go to
**Security → Advisories → Report a vulnerability**, and describe the issue there.
If that option is unavailable, contact the maintainer through their
[GitHub profile](https://github.com/Meteh4) and ask for a private reporting channel —
do not include exploit details in the public request.

What helps: the affected component and commit, reproduction steps, the impact you
observed, and a suggested fix if you have one. This is a solo-maintained pre-release
project with no bug-bounty program; reports are handled on a best-effort basis and
acknowledged when the maintainer is able. Coordinated disclosure is appreciated.

## Supported versions

There are no releases yet. Security fixes land on `main`; please report against the
current `main` (or say which commit you tested).

## Know before you report

MetoChat is a **plaintext messenger by design**: message content is stored on the
server and readable by whoever operates the Supabase project. This is documented in
the [README's Security status section](README.md#security-status) and in
[ADR 0087](docs/adr/0087-remove-e2ee-plaintext-messaging.md); "the server can read the
messages" is therefore a known property, not a vulnerability. Likewise, mistakes in
your own deployment (your instance's keys, Vault values, or Row Level Security
configuration) are operator issues, not reports against this codebase — the operator
boundary is documented in [supabase/operations.md](supabase/operations.md).
