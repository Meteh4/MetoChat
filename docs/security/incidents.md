<!--suppress SpellCheckingInspection -->
# Storage incidents — distilled record

Distilled 2026-12-27 from the two full incident records (removed in the documentation
cleanup; full texts in git history). The standing caveats below are the part a reader
today must not lose. Neither incident may be described as recovered or closed beyond
what is written here.

## INC-001: retention sweep deletes live media (2026-11-09)

The retention sweep deleted catalog rows (`storage.objects`) for **live, referenced
media** — deleting the row orphans the physical bytes and destroys the path index that
makes them findable or downloadable. The sweep's run log recorded 16 completed runs with
no errors; **72 objects** were deleted before containment. Which objects they were is
unrecoverable from the log (counts only, no paths).

- **Containment:** deployed and verified 2026-11-09 (retention guard + configuration
  brake). The sweep no longer deletes in this pattern.
- **Recovery of the 72 objects: still Unknown.** The bytes plausibly survive in the
  bucket (orphaned, not erased), but no documented independent physical inventory method
  has been established for the managed project (see INC-002 method correction), and the
  exact object identities are lost. Do not claim recovery.
- **Replacement mechanism:** the attachment registry (`2027011812xx` migrations,
  [ADR 0070](../adr/0070-attachment-registry-and-storage-lifecycle.md)) registers every
  object so retention decisions are made against catalogued attachments, not by scanning
  the bucket catalog. Under the former E2EE design, media never registered attachment
  rows, which is how live objects fell into the sweep; that design was removed by
  [ADR 0087](../adr/0087-remove-e2ee-plaintext-messaging.md).
- **Regression gate:** `tools/verify-storage-erasure.py` (the direct-SQL deletion
  anti-pattern is a ratcheted failure, known-unsafe set empty at writing).

## INC-002: erasure deletes catalog rows, not physical bytes

Supabase's own documentation states that deleting rows from `storage.objects` with SQL
does not remove the object from the bucket — the physical file is orphaned. Account
erasure paths used exactly that pattern, so "delete my data" deleted the catalog while
leaving the bytes: the opposite failure to INC-001 (there, live media destroyed; here,
erasure that did not erase).

- **Status at observation (2026-11-09):** four deletion paths used the pattern; the
  retention path was contained the same day; the remaining erasure paths were still
  unsafe. Later migrations gave those paths registry/journal-backed successors
  (`2027011812xx` — `storage_deletion_journal` and friends).
- **Standing caveat:** whether physical erasure is now complete end-to-end must be
  **re-verified live** before it is claimed. This record does not claim it closed.
- **Method correction (2026-11-09, applies to both incidents):** the project
  S3-compatible listing is not an established independent inventory of underlying blob
  storage — upstream Storage routes S3 listing through the database catalog, and the
  deployed version is not established. Catalog-vs-S3 diffs therefore cannot prove
  physical absence or recoverability (previous empty-diff verdicts are invalid). Physical
  status remains **Unknown** until Supabase documents an independent inventory or
  reconciliation method. See the retention/stop rules in [docs/qa.md](../qa.md#retention-and-storage-safety).

## The standing rule

One anti-pattern caused both incidents: **never delete from `storage.objects` directly in
SQL.** Physical deletion goes through the registry/journal-backed worker paths, is
rehearsed in the isolated environment first ([docs/qa.md](../qa.md#isolated-test-environment)),
and is guarded by `tools/verify-storage-erasure.py`.
