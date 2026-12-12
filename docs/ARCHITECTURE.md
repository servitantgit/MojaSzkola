# Architecture notes

## Tasks category diagnostic and release 0.1.120 (2026-12-12)

- Added a user-triggered diagnostic copy action to the Kartkówki filter. The original report included cached task totals, normalized kind counts, resolved category label counts, and unresolved/empty category count.
- The diagnostic excludes task text, subjects, teacher names, dates, and Librus task record IDs.
- Production target at the time of the first diagnostic: `0.1.120`, versionCode `125`, tag `v0.1.120`. The previous stable release was `v0.1.119`.
- The initial diagnostic did not expose raw `/HomeWorks` or `/HomeWorks/Categories` payloads and could not distinguish a missing upstream category reference from a resolver failure.

## Expanded task category reference diagnostic (2026-12-12)

- `LibrusHomework` now retains category-only metadata: reference ID, JSON reference shape, resolution source, and matched category-directory label.
- The report groups records by category reference metadata and counts references that are resolved, unresolved, or missing. This makes it possible to distinguish missing references from IDs that do not match the fetched category directory.
- At the user's explicit request, the copied report now includes per-task ID, subject, teacher, date, time, lesson number, kind, category, task text, category reference ID/shape, resolution source, and matched directory label. The report remains user-triggered and the UI warns that it may contain personal information.
- The report never includes credentials, cookies, access/refresh tokens, student/account identifiers, or raw Librus response bodies. Newlines and backslashes in field values are escaped to preserve the report structure.
- Records from the separate `HomeWorkAssignments` feed are explicitly marked as `assignment-feed` / `not-provided-by-assignment-feed`; they are not incorrectly counted as agenda records with a missing category reference.
- Added fields have defaults, so older serialized cache entries remain readable. Pre-diagnostic cached records are explicitly counted as `legacy-cache-metadata-unavailable`, not misreported as Librus records with missing category references. A fresh task sync is required before interpreting category-reference counts.
- Classification behavior is unchanged. Do not adjust classification based only on the diagnostic; first inspect output from the user's live Librus account.
- Implementation commits: `b36ee75f80f494f2073d4a4635944b155bfa6794` (category metadata), `4054b02a783337fcacc10da9ff025119f7667f51` (diagnostic output), `d1d12f4f3a2c12b07678aaa3bcebd67a6528d12f` (initial privacy and metadata test), `6c6c33d21d400764c1a26e54a0da34e6542363e9` (distinguish assignment feed), `ca8c2c626dfd7b2a50ef781753e8b47426f60aa0` (source-specific counts), `96c6ed95958c63cd922e4b4d74bd472c53aa99b5` (assignment-feed regression test), `2f7612d4a1b637a95adf8c5f613ed87a09d7a490` (do not treat literal labels as IDs), `ddf46cf2c2b3673e0446b105e00996c5cbe13b32` (legacy cache defaults), `19722de186645c46a30f72f561475687cf725b0a` (legacy cache count), `1c5a49e3eeb99db3167cbe0d4334fbcb484a19bf` (legacy cache regression test), `26494ddd658a58ccfc8085ba60c0ec620d567911` (AGENTS rules).
- Detailed diagnostic implementation commits: `5cc9c56c6e1a1542882be5cb12fdadcce7473d0d` (include task details), `6a6e04592b7957d556897283999aa0e3101b9925` (escape multiline values), `95d77665857f44a1d13df7d5cb1b7b49026d38c1` and `e174cbe9105ad30599c3b034da1822472d871fe3` (detail and escaping tests), `1c1f862cd320e4356dfe40898fc4a769b9326812` and `83e680e57131e4cbad78d0d1164f8c0370372a4d` (Polish/Ukrainian disclosure), `59d5866d8b72ffa68a917c2c3fe4c163718e47fb` (AGENTS update).
- CI for the complete expanded diagnostic and documentation state passed in Android workflow #1700 (run ID `49025231693`) on commit `d07ce08e0f3a8965133e7f0e1ab5661aaf64bb13`; the build and unit-test job completed successfully.
- The expanded diagnostic has not yet been verified against the user's live Librus account on a device. CI verifies synthetic tests only.
- Stable release preparation target: `0.1.121`, versionCode `126`, tag `v0.1.121`; previous public stable release verified: `v0.1.120`.
