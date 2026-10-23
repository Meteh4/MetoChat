<!--suppress SpellCheckingInspection -->
# Analysis — Server-side link previews (ADR 0045): Round-2 perfection audit & verification record

- **Analyzed:** branch `arena/9a18561b-metochat`
- **Date:** 2026-10-23
- **Companion documents:** [ADR 0045](../adr/0045-link-previews.md) ·
  [Senior Design & Engineering Review](2026-10-23-link-previews-review.md)
- **Analyst lens:** threat & privacy boundary model → real-world CDN/SPA/WAF compatibility →
  distributed concurrency & CAS invariants → cross-language URL/IDN parity → adaptive UI/UX, search,
  reply quotes, & screen-reader ergonomics.

---

## 1. End-to-end verification matrix

| Verification suite / live check | Target runtime | Result |
| :--- | :--- | :---: |
| `deno check` (`unfurl-link/index.ts`, `index_test.ts`, `export-user-data/index.ts`) | Deno `2.9.6` | ✅ 0 errors |
| `deno test supabase/functions/unfurl-link/index_test.ts` | Deno `2.9.6` | ✅ **8 / 8 passed** |
| `core:common` + `core:model` + `core:domain` (`-Xexplicit-api=strict -Werror`) + tests | Kotlin `2.4.21` / OpenJDK `25.0.2` | ✅ **49 / 49 passed** |
| `core:database` + `core:network` + `core:data` (`-Werror`) + repository & link-preview tests | Kotlin `2.4.21` / OpenJDK `25.0.2` | ✅ **43 / 43 passed** |
| `core:designsystem` + `core:ui` + `feature:chat:impl` (`compose-compiler-plugin.jar` + `compose-stability.conf` + `-Werror`) + tests | Kotlin `2.4.21` / OpenJDK `25.0.2` | ✅ **107 / 107 passed** |
| Live Supabase migrations (`20261106120000`..`20261106120200`) & `unfurl-link` **v5** | PostgreSQL `17.11` (`wflcfgmqwymgqnuuxwqc`) | ✅ Active & aligned |
| Live general web + CDN unfurl (`developer.mozilla.org` → `#202`), Spotify (`#206`), X (`#208`), YouTube `#fragment` cache (`#t=42s`) | `wflcfgmqwymgqnuuxwqc` | ✅ All rehosted & cached |
| Live `public.search_messages(..., 'Tame Impala')` & `'Mollie Elizabeth'` | `wflcfgmqwymgqnuuxwqc` | ✅ Exact row matches |
| Live SSRF rejections (`169.254.169.254` `#203`, `localtest.me` `#204`, self-host `#205`) | `wflcfgmqwymgqnuuxwqc` | ✅ 100% blocked pre-connect |

---

## 2. Workstation final build & Room KSP schema export checklist

On your local macOS workstation (`/Users/bordo/AndroidStudioProjects/MetoChat`):

```bash
git pull origin arena/9a18561b-metochat
./gradlew :core:database:assembleDebug
./gradlew :androidApp:assembleDebug
```

Commit the KSP-generated Room schema file
`core/database/schemas/com.metoly.metochat.core.database.MetoDatabase/18.json` produced by
`:core:database:assembleDebug` alongside existing schema versions (`core/database/schemas/README.md`).
