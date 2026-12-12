# Architecture notes

## Tasks category diagnostic and release 0.1.120 (2026-12-12)

- Added a user-triggered diagnostic copy action to the Kartkówki filter. The original report included cached task totals, normalized kind counts, resolved category label counts, and unresolved/empty category count.
- The diagnostic excludes task text, subjects, teacher names, dates, and Librus task record IDs.
- Production target at the time of the first diagnostic: `0.1.120`, versionCode `125`, tag `v0.1.120`. The previous stable release was `v0.1.119`.
- The initial diagnostic did not expose raw `/HomeWorks` or `/HomeWorks/Categories` payloads and could not distinguish a missing upstream category reference from a resolver failure.

## Expanded task category reference diagnostic (2026-12-12)

- `LibrusHomework` now retains category-only metadata: reference ID, JSON reference shape, resolution source, and matched category-directory label.
- The report groups records by category reference metadata and counts references that are resolved, unresolved, or missing. This makes it possible to distinguish missing references from IDs that do not match the fetched category directory.
- The report still excludes raw responses, task text, subjects, teacher names, dates, Librus task record IDs, and account/student identifiers.
- Added fields have defaults, so older serialized cache entries remain readable.
- Classification behavior is unchanged. Do not adjust classification based only on the diagnostic; first inspect output from the user's live Librus account.
- Implementation commits: `b36ee75f80f494f2073d4a4635944b155bfa6794` (category metadata), `4054b02a783337fcacc10da9ff025119f7667f51` (diagnostic output), `d1d12f4f3a2c12b07678aaa3bcebd67a6528d12f` (privacy and metadata test), `26494ddd658a58ccfc8085ba60c0ec620d567911` (AGENTS rules).
- CI and live-device verification are pending.
