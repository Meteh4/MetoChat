<!-- Keep every sentence in English (R-LANG-*). Tick what applies; strike through nothing. -->

## What and why

<!-- One paragraph: the problem, and the change that answers it. Link the issue if there is one. -->

## How

<!-- The decisions a reviewer cannot read off the diff: the seam, the trade-off, the ADR. -->

## Checklist (PROJECT_RULES.md §18)

**Language**
- [ ] Code, comments, strings, logs, tests, commits and this description are English (R-LANG-*).

**Architecture**
- [ ] Module dependency rules hold (R-MOD-*); feature `impl` modules do not depend on each other.
- [ ] Supabase stays in `core:network`/`core:data`; Room stays in `core:database`/`core:data`.
- [ ] New dependencies come through `libs.versions.toml` and are KMP-compatible.

**Data and navigation**
- [ ] New models are `@Serializable`, immutable, and separated DTO / domain / UI.
- [ ] New routes are `@Serializable` `NavKey`s in the `:api` module, registered in the serializers module.

**UI and performance**
- [ ] No hard-coded text, colour or dimension: Compose Resources and theme tokens only.
- [ ] Lazy lists carry `key` and `contentType`; state is collected with `collectAsStateWithLifecycle`.
- [ ] New user-facing strings exist in `composeResources/values/strings.xml` (English only, R-LANG-3).

**Verification**
- [ ] `docs/adr/` has the decision, and `PROJECT_RULES.md` the rule it introduces.
- [ ] New behaviour has a test in `commonTest` (or the reason it cannot have one).
- [ ] The structural checks pass locally (`docs/ci.md` lists them).
- [ ] Android and iOS were built, and the platform-specific behaviour was checked on a device
      (say which, or say what is still unverified).
