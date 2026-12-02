# Changelog

## [Unreleased]

- Sort the dashboard's latest-grade preview and each subject's grade list newest-first, placing records without a usable date last.

## [0.1.9] - 2026-12-02

- Point the launcher and round launcher icons directly to the original supplied WebP artwork so Android uses the complete icon image instead of the adaptive foreground wrapper.
- Keep the original artwork file unchanged; only the manifest icon resource references are updated.


## [0.1.8] - 2026-12-02

- Publish the stable signed APK and SHA-256 checksum through GitHub Releases.

- Add launch-time in-app update prompts and automatic handoff to Android's package installer after APK download.
- Keep startup, account switching, and timetable navigation local-first; unify manual and scheduled sync across registered accounts.


- Check GitHub Releases automatically on app launch, show an update prompt, download the APK after confirmation, and automatically open Android's installer when the download finishes. Resume installation after granting Android's install-from-this-source permission.

- Make the encrypted Room cache the only source used by startup, account switching, and timetable navigation; none of these actions contacts Librus.
- Unify manual and scheduled synchronization so both refresh every registered account through one per-account-locked coordinator.
- Remove the separate startup/session-probe request. Detect expired sessions only during a real data sync, preserve cached data, and persist a per-account reauthentication-required flag to suppress repeated unauthorized requests until login.

## [0.1.8-rc.1] - 2026-12-02

- Add in-app update checks against GitHub Releases, APK downloads through Android DownloadManager, optional SHA-256 verification, and explicit installation through the Android package installer.
- Publish signed APKs from a marked commit on `main`; no Android Studio installation is required for CI builds.
- Bundle the validated Librus protocol catalog in the APK and remove the runtime dependency on a separate catalog service.
- Bump Android `versionName` to `0.1.8-rc.1` and `versionCode` to `9`.

- Add an in-app GitHub Releases updater with version-aware release discovery, APK download through Android DownloadManager, optional SHA-256 verification, and the standard Android package installer.

- Bundle the validated Librus protocol catalog in the APK and remove the runtime network dependency on a separate catalog service.

- Make account switching local and cache-first. Manual and periodic refresh share one synchronization flow.

- Prevent orientation and screen-size changes from recreating the launcher Activity and resetting the authenticated Compose state; recover a missing encrypted snapshot from that account's still-valid in-memory cookies; surface session snapshot write failures instead of silently ignoring them.

- Expose Librus login and password fields to Android Autofill and commit the form after successful authentication so the configured password manager can offer to save and later fill credentials.

- When a saved account has no usable session, open its reauthentication form instead of leaving the account switch appearing unresponsive; preserve the previous account and its dashboard.
- Preserve the saved child display name when reauthenticating with the same login, and log safe categories for missing, incomplete, or unreadable encrypted session snapshots.

- Allow switching to an account even without a saved session, retaining access to its local cache.
- Show distinct account-switch messages for missing sessions, expired sessions, and unavailable protocol catalogs; log only the non-sensitive restore result category.

- Display the complete Monday–Sunday timetable as expandable day sections, with today expanded by default for the current week; retain previous/next/current-week navigation and keep the remaining days available for future clubs and activities.

- Show the active replacement lesson (subject, teacher, and classroom) directly in the timetable; open the lesson to view the original and replacement details without duplicating them in every row.

- Persist account-scoped Librus session-cookie rotations after each HTTP response so the encrypted snapshot does not remain stuck on the login-time cookies.
- Load Librus `/Subjects`, `/Users`, and `/Classrooms` directories when parsing timetable and substitution IDs.
- Resolve timetable resource references through a fallback scan of resource buckets by `Url` type, including classrooms, subjects, and teachers.
- Fix substitution resolution when the substitution response contains only partial resources by merging timetable and substitution resource indexes and trying alternative fields after unresolved references.
- Add regression coverage for original/replacement subject, teacher, and classroom resolution with partial resource payloads.

## [0.1.7-rc.1] - 2026-12-01

- Introduce the signed Android release build configuration and GitHub Release Candidate publishing workflow.
- Move CI validation from debug to the release variant.
- Bump Android `versionName` to `0.1.7-rc.1` and `versionCode` to `8`.
- Sort tests and exams by nearest upcoming date first; keep homework ordering unchanged.

## [0.1.6] - 2026-12-01

- Keep the homework/tests selector fixed above the bottom navigation while scrolling the combined list.
- Preserve the selected list when navigating within the dashboard.

## [0.1.5] - 2026-12-01

- Reuse the existing MojaSzkola WebP artwork as the legacy launcher image and adaptive-icon foreground, with a monochrome vector layer.
- Register the adaptive round icon in the Android manifest.
- Bump Android `versionName` to `0.1.5` and `versionCode` to `6`.

## [0.1.4] - 2026-12-01

- Combine homework and tests in one dashboard destination with an internal switcher; read test/exam entries from the Librus general agenda using category and title filtering.
- Show current and future homework/tests first, sorted newest-date-first, with past items collapsed and expandable.
- Bump Android `versionName` to `0.1.4` and `versionCode` to `5`.

## [0.1.3] - 2026-12-01

- Use the supplied open-book, checkmark, and yellow-bookmark artwork as the Android launcher icon.
- Bump Android `versionName` to `0.1.3` and `versionCode` to `4`.
- Derive the CI APK filename and artifact name from the Gradle app version instead of hardcoding a release number.

## [0.1.2] - 2026-12-01

- Fix homework subject inference by building teacher-to-subject mappings from both the current and next timetable weeks, using the timetable data from both the current and next weeks.
- Move the child-specific school-day summary, data freshness, manual refresh, automatic refresh settings, account switching, and add-child action into the dedicated Settings tab.
- Show the active child's display name in the school-day settings section.
- Bump Android `versionName` to `0.1.2` and `versionCode` to `3`; name the CI APK artifact with the version.

## [0.1.1] - 2026-12-01

- Bump Android `versionName` to `0.1.1` and `versionCode` to `2` for the next installable build.

## [Unreleased]

- Fix homework subject resolution by loading the global Librus `/Users` directory, including assignments whose teacher is represented only by an ID.
