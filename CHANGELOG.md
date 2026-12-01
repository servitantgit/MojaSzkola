# Changelog

## [0.1.7] - 2026-12-01

- Fix filtering of past homework and tests for localized date formats; sort upcoming items from nearest to farthest.
- Bump Android `versionName` to `0.1.7` and `versionCode` to `8`.

## [0.1.6] - 2026-12-01

- Keep the homework/tests selector fixed above the bottom navigation while scrolling the combined list.
- Preserve the selected list when navigating within the dashboard.


## [0.1.5] - 2026-12-01

- Reuse the existing MojaSzkola WebP artwork as the legacy launcher image and adaptive-icon foreground, with a monochrome vector layer.
- Register the adaptive round icon in the Android manifest.
- Bump Android `versionName` to `0.1.5` and `versionCode` to `6`.


## [0.1.4] - 2026-12-01

- Combine homework and tests in one dashboard destination with an internal switcher; read test/exam entries from the Librus general agenda using FSC-aligned filtering.
- Show current and future homework/tests first, sorted newest-date-first, with past items collapsed and expandable.
- Bump Android `versionName` to `0.1.4` and `versionCode` to `5`.

## [0.1.3] - 2026-12-01

- Use the supplied open-book, checkmark, and yellow-bookmark artwork as the Android launcher icon.
- Bump Android `versionName` to `0.1.3` and `versionCode` to `4`.
- Derive the CI APK filename and artifact name from the Gradle app version instead of hardcoding a release number.

## [0.1.2] - 2026-12-01

- Fix homework subject inference by building teacher-to-subject mappings from both the current and next timetable weeks, matching FSC and the independent ha-librus-synergia client.
- Move the child-specific school-day summary, data freshness, manual refresh, automatic refresh settings, account switching, and add-child action into the dedicated Settings tab.
- Show the active child's display name in the school-day settings section.
- Bump Android `versionName` to `0.1.2` and `versionCode` to `3`; name the CI APK artifact with the version.

## [0.1.1] - 2026-12-01

- Bump Android `versionName` to `0.1.1` and `versionCode` to `2` for the next installable build.

## [Unreleased]

- Fix homework subject resolution by loading the global Librus `/Users` directory, matching FSC behavior for assignments whose teacher is represented only by an ID.

## Unreleased
- Add opt-in WorkManager refresh for the active account at 6, 12, or 24-hour intervals, constrained to connected network and non-low battery; background refresh validates the saved session and never performs a login.
- Expose per-module cache freshness timestamps in the authenticated dashboard and add a manual Librus refresh action for profile, class, selected timetable week, grades, and homework; preserve last-known-good data on failed module requests.
- Add an optional grades filter for records added in the current Monday–Sunday calendar week, ending on today.
- Resolve homework subjects from embedded resources and the `/Subjects` directory, with a conservative timetable teacher-to-subject fallback when a teacher has exactly one subject; this supplies consistent subject names to both the overview and homework screen.
- Move dashboard navigation to a fixed bottom bar with compact thematic icons and accessibility descriptions.
- Replace the authenticated unstructured data feed with a four-section dashboard for overview, timetable, grades, and homework.
- Group timetable lessons by day, grades by subject in aligned columns, and homework into readable dated cards while retaining source-provided details.
- Add multi-account login and session restoration for up to three independent Librus accounts, with a Compose account selector and add-child flow.
- Route profile, class, timetable, grades, and homework requests through the selected account's isolated cookie jar and encrypted cache namespace.
- Remove one account independently, clearing only its encrypted session and user-specific cache; retain the other accounts.
- Persist account display labels after a successful profile response while storing no raw login or password in the account registry.
- Add account-scoped encrypted cache namespaces and stable SHA-256 account identifiers.
- Clear all user-specific encrypted cache modules together with the active Librus cookie session on logout.
- Persist profile, class, timetable, homework, and grade snapshots in the encrypted Room cache with conservative network-failure fallback.
- Add the Room-backed module cache foundation using a dedicated Android Keystore AES-GCM key.
- Add read-only homework assignments from `/HomeWorkAssignments`; the general `/HomeWorks` agenda is not treated as homework.
- Add standard and optional Librus grade collections, including point, descriptive, free-text, and behaviour grades when available.
- Add timetable substitution enrichment and previous/current/next week navigation.
- Add encrypted session persistence, bounded cookie snapshots, trusted redirect handling, and synthetic authentication tests.
