# QA records — historical status (ADR 0087)

Most files in this directory are dated manual-verification runbooks and evidence from the
end-to-end-encryption programme (P00–P09 boxes, MLS/OpenMLS spikes, sealed-message checks).
End-to-end encryption was removed from the app (ADR 0087, 2026-12-27; plaintext messaging,
local database v25, Supabase migration `20270119120000_plaintext_messaging.sql`), so those
runbooks no longer describe current behaviour and must not be followed as procedures for the
plaintext app. They are retained, unedited, as the evidence record of the removed design —
the same status as the superseded ADRs in `docs/adr/` and the immutable migrations in
`supabase/migrations/`.

For current behaviour read ADR 0087 first, then the living documents it names:
`README.md` (Security status), `PROJECT_RULES.md`, `supabase/README.md` (whose MLS/sealed
sections carry their own historical banners), and `docs/security/product-claims-policy.md`.
New QA evidence for the plaintext app belongs in this directory under its own dated file,
without editing the historical records.
