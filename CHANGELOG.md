# Changelog

## [Unreleased]

- Replace the redundant dashboard section title and overflow menu with an active-child selector and one explicit all-account refresh action; keep add/remove account management in Settings.

## [0.1.42] - 2026-12-04

- Reorganize Settings into separate synchronization, appearance, interface-language, and About sections; keep diagnostics distinct and group theme mode with the per-child color palette.
- Bump Android `versionName` to `0.1.42` and `versionCode` to `44`.

## [0.1.41] - 2026-12-04

- Respect Android status-bar insets in the compact dashboard top bar so its title and actions render below the system clock and status icons.
- Bump Android `versionName` to `0.1.41` and `versionCode` to `43`.

## [0.1.40] - 2026-12-04

- Clear the Activity-level label and window title so the inherited application name cannot appear as a large centered heading inside the dashboard; retain the application label for the launcher.
- Bump Android `versionName` to `0.1.40` and `versionCode` to `42`.

## [0.1.39] - 2026-12-04

- Replace the permanent app-name heading with a compact section header showing the active child, a sync shortcut, and an overflow menu for settings/account management.
- Retry the selected timetable-week request once after a transient network failure or HTTP 5xx during synchronization, before falling back to cached data.
- Bump Android `versionName` to `0.1.39` and `versionCode` to `41`.

## [0.1.38] - 2026-12-04

- Make timetable week navigation cache-only; add an explicit download/refresh action for the selected week, show its last successful update time, preserve cached data on failure, and synchronize only that timetable week.
- Bump Android `versionName` to `0.1.38` and `versionCode` to `40`.

## [0.1.37] - 2026-12-04

- Automatically fetch an uncached previous or next timetable week when navigating to it, while keeping cached weeks offline-first and reusing the account-scoped synchronization/session path.
- Bump Android `versionName` to `0.1.37` and `versionCode` to `39`.

## [0.1.36] - 2026-12-04

- Add an independent selectable background/accent color for each child account, with a fixed localized palette and light/dark theme adaptation; store the preference locally and clear it when the account is removed.
- Bump Android `versionName` to `0.1.36` and `versionCode` to `38`.

- Display homework and exam dates with the localized weekday on a separate line below the date to preserve horizontal space for assignment details.

## [0.1.35] - 2026-12-03

- Show the localized weekday alongside the date for homework and exams.
- Show homework and test icons beside matching timetable lessons; tapping any lesson opens its details and the associated assignment/test descriptions, matched by exact date and subject.
- Add account-specific recurring additional activities to the timetable, with weekday, title, teacher, and place; store them encrypted on-device and support adding, editing, and deleting them.
- Add an About section in Settings with the author attribution and a link to the public project page.
- Remove the decorative page-header banners from Grades, Homework, Tests, and Settings while retaining all section content and functionality.
- Bump Android `versionName` to `0.1.35` and `versionCode` to `37`.

## [0.1.34] - 2026-12-03

- Set Polish as the default interface language and retain Ukrainian as a selectable option in Settings.
- Move interface text into Android string resources and localize dashboard dates, weekday names, plurals, synchronization diagnostics, login, account, session, and app-update messages.
- Add locale-selection and translation regression tests.
- Bump Android `versionName` to `0.1.34` and `versionCode` to `36`.

## [0.1.33] - 2026-12-03

- Point the in-app updater to the public `servitantgit/MojaSkola-releases` repository so installed versions can discover future APK releases.
- Keep application source in the private `servitantgit/MojaSzkola` repository and publish signed APKs plus SHA-256 checksums in the public releases repository.
- Bump Android `versionName` to `0.1.33` and `versionCode` to `35`.

## [0.1.32] - 2026-12-03

- Trim insignificant trailing zeroes from numeric grade labels without changing stored values or percentage coloring.
- Bump Android `versionName` to `0.1.32` and `versionCode` to `34`.

## [0.1.27] - 2026-12-03

- Present grades in a bordered subject-by-subject table with individual grade cells, chronological order, horizontal scrolling on narrow screens, and grade detail dialogs.
- Remove count badges from the grades and homework/tests page headers.
- Keep the MojaSzkola update-check button compact and show the installed version beneath it.
- Bump Android `versionName` to `0.1.27` and `versionCode` to `29`.

## [0.1.29] - 2026-12-03

- Color numeric grade percentages consistently across the overview, grades table, and grade details: 0–20 red, 21–40 orange, 41–60 yellow, 61–80 light blue, and 81–100 green; unclassified symbolic/descriptive grades use a neutral surface color, never the green secondary container.
- Bump Android `versionName` to `0.1.29` and `versionCode` to `31`.

## [0.1.31] - 2026-12-03

- Use a neutral gray for grades without a verified point percentage so unclassified grades are not rendered blue.

## [0.1.30] - 2026-12-03

- Calculate point-grade color percentages from Librus `GradeValue` and category `ValueTo` metadata; do not infer percentages from ordinary or descriptive grade labels.

## [0.1.26] - 2026-12-03

- Present grades as a subject-by-subject table with chronological horizontal grade values and a detail dialog for date, category, semester, teacher, and comment.
- Clarify Settings labels for the latest Librus data update and MojaSzkola app update check; remove the repeated child name from the settings summary.
- Remove remaining count badges from the grades and homework/tests page headers.
- Bump Android `versionName` to `0.1.26` and `versionCode` to `28`.

## [0.1.25] - 2026-12-03

- Collapse synchronization freshness into one latest-update timestamp in Settings, with per-section timestamps available on demand.
- Bump Android `versionName` to `0.1.25` and `versionCode` to `27`.

## [0.1.24] - 2026-12-03

- Show one latest synchronization timestamp in settings and move per-section freshness timestamps into expandable details.

- Remove the overview metric cards with lesson, homework, and grade counts to reclaim vertical space.

- Simplify the overview lesson card to one prominent status line, removing the duplicate lesson-count headline.

- Store each successfully authenticated Librus login and password locally as AES-256-GCM ciphertext protected by a dedicated Android Keystore key; credentials never leave the device.
- Automatically reauthenticate a confirmed expired Librus session once using that account's saved credentials, then continue synchronization; retain the manual login fallback for missing, rejected, or unavailable credentials.
- Retain saved credentials on logout and delete them when the account is permanently removed.
- Add account-bound credential encryption and fallback behavior; Android unit tests and release build validation passed in GitHub Actions.
- Bump Android `versionName` to `0.1.24` and `versionCode` to `26`.

## [0.1.23] - 2026-12-03

- Add safe synchronization diagnostics distinguishing an existing login-required flag, missing/corrupt/incomplete session snapshots, and confirmed `/Me` authorization failure after token refresh.
- Include cookie names and remaining TTL only; never expose cookie values, domains, or paths.
- Track session restore outcomes without changing restore, clear, refresh, or authentication behavior.
- This release adds diagnostics only; the Librus session lifecycle is unchanged and behavior against a live Librus account has not been tested.
- Bump Android `versionName` to `0.1.23` and `versionCode` to `25`.

## [0.1.22] - 2026-12-03

- Move the “Мій простір” header above the child/account selector in Settings.
- Compact update controls and move update results, version, and APK size into a dialog; launch Android installer automatically after verified download.
- Bump Android `versionName` to `0.1.22` and `versionCode` to `24`.

## [0.1.21] - 2026-12-03

- Simplify the timetable view by removing the duplicate page title and lesson counts while keeping week and day dates.
- Move synchronization diagnostics exclusively to Settings and collapse the details until the user expands the card; top-align the dashboard/settings content.
- Bump Android `versionName` to `0.1.21` and `versionCode` to `23`.

## [0.1.20] - 2026-12-03

- Renew idle Librus Synergia sessions through the `/refreshToken` flow before foreground sync; verify the returned `oauth_token`, persist rotated auth cookies, discard expired cookies individually during restore, and retry one mid-sync 401 without immediately forcing password login.
- Add structured synchronization diagnostics with stable three-digit codes, account/module context, user-facing explanations, and safe technical details. Show detected problems in the dashboard without exposing credentials, cookies, URLs, or response bodies.
- Compact the timetable header: remove duplicate headings, combine the lesson count with the page title, and place week dates and navigation controls in one row to leave more screen space.
- Bump Android `versionName` to `0.1.20` and `versionCode` to `22`.

## [0.1.18] - 2026-12-02

- Remove the automatic Librus refresh interval control from Settings and disable periodic background synchronization until reliable long-lived Librus sessions are supported.
- Cancel previously scheduled periodic Librus refresh work on application startup so older settings cannot continue triggering background requests.
- After manual sync, prompt sequentially for each Librus account requiring reauthentication; verify the entered login belongs to the selected child, sync each successful login once, and allow skipping to the next account without removing cached data.
- Preserve other registered accounts and their login state when reauthenticating one account.
- Bump Android `versionName` to `0.1.18` and `versionCode` to `20`.

## [0.1.17] - 2026-12-02

- Confirm Librus session expiry through the protected `/Me` endpoint before marking an account as requiring login; a single data-feed HTTP 401 no longer invalidates a still-valid session.
- Add regression coverage for preserving the encrypted session when `/Me` confirms that it remains valid.
- Bump Android `versionName` to `0.1.17` and `versionCode` to `19`.

## [0.1.16] - 2026-12-02

- Restore the compact horizontal Monday-to-Sunday day selector in the timetable; show lessons only for the selected day.
- Replace the non-obvious theme switch with a full-width, clearly labeled light/dark theme toggle button.
- Bump Android `versionName` to `0.1.16` and `versionCode` to `18`.

## [0.1.15] - 2026-12-02

- Complete the child-friendly visual styling across dashboard sections.
- Add a persistent light/dark appearance setting in the account/settings tab, with matching Material color schemes and theme-aware surfaces.
- Bump Android `versionName` to `0.1.15` and `versionCode` to `17`.
