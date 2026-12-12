# Changelog

## [Unreleased]

## [0.1.121] - 2026-12-12

- Expand the user-triggered Kartkówki diagnostic to include individual task IDs, subjects, teachers, dates, times, lesson numbers, task text, category references, and resolution metadata; disclose that the copied report may contain personal information.
- Escape line breaks and backslashes in task fields, and keep credentials, cookies, tokens, student/account identifiers, and raw Librus response bodies excluded.
- Add regression coverage for detailed diagnostic fields and multiline escaping.
- Bump Android versionName to 0.1.121 and versionCode to 126.

## [0.1.120] - 2026-12-12

- Add a privacy-safe, user-triggered diagnostic report to the Kartkówki tab, with cached task totals, normalized kinds, resolved category counts, and unresolved-category count.
- Exclude task text, subjects, teacher names, dates, and Librus record IDs from the copied report.
- Bump Android versionName to 0.1.120 and versionCode to 125.

## [0.1.119] - 2026-12-12

- Split the Tasks destination into separate Sprawdziany and Kartkówki tabs, alongside Homework and Notices.
- Classify agenda items using the Librus category name resolved from HomeWorks/Categories rather than guessing from assignment text; preserve legacy cached exam items under Sprawdziany.
- Keep both assessment tabs in the shared compact bottom filter bar and update daily summary counts, timetable indicators, and task labels for both assessment types.
- Add Polish and Ukrainian labels and regression tests for category parsing, tab separation, and legacy cache compatibility.
- Bump Android versionName to 0.1.119 and versionCode to 124.

## [0.1.118] - 2026-12-12

- Move the Frekwencja tabs from the scrolling page content into a compact filter bar pinned above the primary bottom navigation.
- Use the same shared compact filter bar for Tasks (homework, tests, notices) and Frekwencja (all, absences, late, justifications), with reduced horizontal padding, tighter spacing, and smaller labels.
- Keep attendance filtering state account-scoped and preserve the existing filter behavior and summary-card navigation.
- Bump Android versionName to 0.1.118 and versionCode to 123.

## [0.1.117] - 2026-12-12

- Rework the Frekwencja destination into four internal tabs: all attendance, absences, late marks, and justification requests; show only the selected dataset at a time.
- Make the attendance total, absence, and late summary cards navigate to their matching tabs. Keep the four summary cards equal in height.
- Show individual lesson dates/numbers on justification records when Librus provides them; explicitly state when Librus omits lesson details. Do not infer lesson coverage from a date range or expose the unreliable `justifiedAbsences` value as a user-facing count.
- Keep the user-triggered, privacy-limited justification diagnostic copy action inside the Justifications tab.
- Update the six-item bottom navigation to keep all icons visible and show a text label only for the active destination.
- Bump Android `versionName` to `0.1.117` and `versionCode` to `122`.


## [0.1.116] - 2026-12-12

- Hide network/HTTP request diagnostics and synchronization diagnostic panels from the normal Settings interface.
- Retain the diagnostic ring buffer, collection logic, models, and rendering component in source for possible future reactivation.
- Keep the separate Frekwencja justification diagnostic copy action available.
- Publish as a normal signed production update through the in-app updater after the release workflow's build and test gates pass.

## [0.1.115] - 2026-12-12

- Add an explicit copyable Frekwencja diagnostic comparing raw Librus Justifications item/lesson counts with parsed records.
- Include endpoint status, date ranges, status values, `justifiedAbsences`, and sanitized date/lesson-number entries so missing records can be localized to the server response or parser.
- Keep diagnostics user-triggered and local; exclude names, school/account/record identifiers, credentials, cookies, and parent text.
- Add a regression test proving malformed lesson entries remain visible in raw counts even when the parser rejects them.
- Bump Android `versionName` to `0.1.115` and `versionCode` to `120`.
- Publish this as a normal signed production update through the in-app updater after CI passes; no candidate APK workflow or manual installation.

## [0.1.115-rc.1] - 2026-12-12

- Add an automatic freshness check whenever the user switches dashboard tabs, including when only one Librus account is configured.
- Reuse the existing account-scoped 30-minute sync coordinator; switching tabs does not force a network refresh when data is still fresh.
- Keep cache-first rendering and preserve cached data if synchronization fails.
- Bump Android `versionName` to `0.1.115-rc.1` and `versionCode` to `119`.


## [0.1.114] - 2026-12-12

- Add independent tap-to-filter behavior for absences and lateness; tapping the active counter restores the full history.
- Group full and filtered attendance records by date and show a dedicated empty state when no matching records exist.
- Add regression tests for all, absence-only, and lateness-only filters, including accented and unaccented Polish lateness labels.
- Keep attendance type IDs school-defined and avoid hard-coded IDs.
- Bump Android `versionName` to `0.1.114` and `versionCode` to `118`.

## [0.1.114-rc.2] - 2026-12-12

- Add a tap-to-filter action on the absence counter; filtered absence records are grouped under their dates.
- Group the full attendance history by date and keep the original Librus status text.
- Separate late marks from the generic presence-kind count using the Librus Polish status label, without hard-coding school-specific type IDs.
- Bump Android `versionName` to `0.1.114-rc.2` and `versionCode` to `117`.

## [0.1.114-rc.1] - 2026-12-12

- Add read-only attendance history from Librus, including school-defined attendance types and lesson-to-subject resolution.
- Add parent-submitted justification status when the separate Justifications endpoint is available.
- Include attendance in the shared account sync and encrypted account-scoped cache; reuse type metadata for 24 hours and retain resolved lesson/subject mappings.
- Do not calculate attendance percentages or guess the meaning of unknown school-specific types.
- Signed candidate #1583 passed Android apksigner v2 verification and an enforced signer-fingerprint comparison against the latest public production APK. It is for real-account validation only; no production release has been published.
- Bump Android `versionName` to `0.1.114-rc.1` and `versionCode` to `116`.

## [0.1.113] - 2026-12-12

- Replace the bottom navigation's More destination with Frekwencja and move Settings to the top-bar gear beside the language selector.
- Preserve the existing account/settings functionality and add the Polish/Ukrainian Frekwencja destination screen.
- Attendance data retrieval, history, summaries, cache, and synchronization are not included yet; the Frekwencja screen is an explicit placeholder pending live Librus endpoint verification.
- Bump Android `versionName` to `0.1.113` and `versionCode` to `115`.

## [Unreleased]

## [0.1.109] - 2026-12-11

- Recover the Synergia session once when the primary Inbox HTML page is denied, then retry `/wiadomosci/5` once before using the existing `/wiadomosci` fallback.
- Keep recovery bounded and preserve the Inbox API 401 policy, Sent, message details, bootstrap, cookie handoff, and redirects.
- Add regression tests for successful recovery and repeated denial followed by the secondary HTML fallback.
- Bump Android `versionName` to `0.1.109` and `versionCode` to `111`.

## [0.1.108] - 2026-12-11

- Avoid an unnecessary saved-credential reauthentication when the Synergia Inbox-list fallback endpoint returns HTTP 401; continue to the existing HTML Inbox fallback instead.
- Keep the change scoped to the Inbox list request. Other API requests, Sent, message details, mailbox bootstrap, and session recovery retain their existing behavior.
- Add a regression test for the NO_MODULE -> Inbox API 401 -> successful HTML Inbox fallback path, confirming that no password login is attempted.
- Bump Android `versionName` to `0.1.108` and `versionCode` to `110`.

## [Unreleased]

## [0.1.104] - 2026-12-11

- Add endpoint-level HTTP status breakdown by Dashboard and Mailbox traffic source to identify which flow triggers Librus authorization failures.
- Classify OAuth authorization and known Librus host roots separately; group remaining unrecognized paths by host without logging full URLs or sensitive values.
- Add regression tests for source-specific endpoint status metrics and privacy-safe endpoint labels.
- Bump Android `versionName` to `0.1.104` and `versionCode` to `106`.

## [0.1.103] - 2026-12-11

- Reduce redundant Librus substitution traffic: after an unfiltered Substitutions request returns HTTP 403, skip the redundant weekly retry while preserving the distinct calendar fallback.
- Reuse successful Categories responses within a single account-scoped sync operation when the exact query-free endpoint matches.
- Improve privacy-safe network diagnostics by separating dashboard and mailbox request counts/statuses and identifying nested Librus endpoint paths.
- Add regression coverage for the substitution fallback optimization, request-cache behavior, and endpoint classification.
- Bump Android `versionName` to `0.1.103` and `versionCode` to `105`.

## [0.1.98] - 2026-12-09

- Restore copyable synchronization diagnostics in More: show the latest sanitized network/HTTP ring-buffer entries alongside structured sync errors.
- Keep diagnostics collapsed by default; expose a single copy action that includes both error details and network traces.
- Bump Android `versionName` to `0.1.98` and `versionCode` to `100`.

## [0.1.89] - 2026-12-08

- Add three Grades viewing modes: subject grouping, newest-first chronology, and semester periods, with shared grade details and Polish/Ukrainian localization.
- Align the three Home daily-summary metric tiles to a consistent height for Polish and Ukrainian plural labels.
- Refine the subject-grouped Grades table with compact metadata, percentage-color legend, and preserved grade details/current-week filter.
- Bump Android `versionName` to `0.1.89` and `versionCode` to `91`.

## [0.1.87] - 2026-12-08

- Redesign the selected-day timetable as a vertical timeline with a live current-lesson highlight, localized day summary, and preserved substitution/homework indicators.
- Replace redundant Home shortcut tiles with a cached daily summary showing lesson, homework, and test counts; keep current and upcoming lessons below it.
- Bump Android `versionName` to `0.1.87` and `versionCode` to `89`.

## [0.1.86] - 2026-12-08

- Refine the Home dashboard: highlight the lesson in progress separately from the next two upcoming lessons, with localized Polish and Ukrainian labels.
- Bump Android `versionName` to `0.1.86` and `versionCode` to `88`.

## [0.1.85] - 2026-12-08

- Fix substitution lesson details so the original and replacement subject, teacher, and room are shown in the correct “Was” and “Now” sections.
- Resolve standard and additional grade author/teacher IDs through Librus user resources, including embedded and directory-based references.
- Resolve primitive subject, teacher, and classroom IDs in timetable substitution records.
- Bump Android `versionName` to `0.1.85` and `versionCode` to `87`.

- Fix substitution details so the “Now” section explicitly displays the replacement subject, teacher, and room.
- Resolve grade author/teacher ID references through Librus user resources for standard and optional grades.
- Resolve primitive subject, teacher, and classroom IDs in timetable substitution records.

- Fix the missing Compose `stringResource` import in MainActivity so localized account, diagnostics, and update UI compiles.

- Localize account management, login/reauthentication, diagnostics, and app-update dialogs in Polish and Ukrainian.

- Localize timetable, additional-lesson, lesson/substitution details, Grades, and homework/test UI; add plural-aware past-task labels and localized accessibility descriptions.

- Define shared elevation and vector-icon size tokens; use the existing 1 dp card elevation explicitly in the reusable empty-state component.

- Extract the authenticated top app bar into the shared design package while keeping account/session and locale state in MainActivity.

- Extract shared Compose section-heading, empty-state, and primary navigation components; localize navigation and selected Grades/Tasks labels; centralize the existing Material 3 typography defaults.

- Extract the existing Compose light/dark palettes, child-specific accent tinting, Material shapes, and initial spacing/shape tokens into a shared design theme. No screen behavior or data flows changed.

## [0.1.83] - 2026-12-08

- Add encrypted, account-scoped mailbox cache for Inbox, Sent, and opened message details. Display cached content immediately, skip automatic network requests while the cache is fresh for five minutes, and preserve cached content when refresh fails. Manual refresh always contacts Librus.
- Bump Android `versionName` to `0.1.83` and `versionCode` to `85`.

## [0.1.82] - 2026-12-07

- Restore the Wiadomości mailbox session handoff removed during the authentication refactor: best-effort Synergia activation, AutoLoginToken, `/loguj/{token}`, cookie transfer to the messages host, `/nowy/inbox`, and a retry against the actual Inbox/Sent API.
- Restore support for a valid `oauth_token` returned in the `/refreshToken` response body, while retaining Set-Cookie handling and bounded recovery.
- Add regression tests for initial mailbox preparation, unauthorized Inbox handoff and retry, and bounded fallback behavior. Pre-release CI passed on source commit `67f5cef6b40b4d286391479af82d65e7e0d0e4e8` (run `47889822186`). Real-device verification is still required.
- Bump Android `versionName` to `0.1.82` and `versionCode` to `84`.

## [Unreleased]
- Fix the sent-message detail handoff regression test so it recognizes `AutoLoginToken` regardless of which Synergia API root was selected.

- Strengthen mailbox authentication regression coverage: verify that a successful OAuth refresh forces a fresh messages-domain bootstrap, and that unauthorized Sent message-detail requests use the full AutoLoginToken/cookie-handoff/retry chain. Document the required mailbox auth contract for future changes. User device check confirms Inbox, Sent, and message details work with the current session; expired-session recovery remains unverified.

- Restored Librus OAuth refresh handling when `/refreshToken` returns `oauth_token` in its response body instead of a Set-Cookie header; validate and store it as a host-only Synergia cookie, with regression coverage.
- Restored the removed Wiadomości session handoff: AutoLoginToken, `/loguj/{token}`, Synergia-to-messages cookie transfer, `/nowy/inbox`, and `/wiadomosci2`/`wiadomosci3` warm-up before retrying the real mailbox API.
- Fixed mailbox detail loading: a successful JSON response containing only message metadata no longer blocks fallback retrieval of the actual message body from the legacy Librus page. Added regression tests for Inbox and Sent.

## [0.1.81] - 2026-12-07

- Preserve the selected module during automatic reauthentication retries in individual refresh actions, preventing an unintended full synchronization.
- Bump Android `versionName` to `0.1.81` and `versionCode` to `83`.

## [0.1.80] - 2026-12-07

- Fix individual profile, class, timetable, grades, and homework refresh actions to restore and refresh the selected account's Librus session before requesting the chosen module. Keep each action limited to that one data module and preserve the mailbox client/session isolation.
- Bump Android `versionName` to `0.1.80` and `versionCode` to `82`.

## [0.1.79] - 2026-12-07

- Bump Android `versionName` to `0.1.79` and `versionCode` to `81`.

## [0.1.78] - 2026-12-07

- Add independent icon-only refresh actions for profile, class, timetable, grades, and homework in the expanded synchronization details. Each action refreshes only its own module so mailbox access can be checked between requests.
- Keep the synchronization details expanded during this diagnostic sequence and show a reminder to check the mailbox after each individual refresh.
- Compact the mailbox toolbar into one row with received/sent tabs and icon-only refresh/new-message actions; remove the duplicate folder heading.
- Add the Compose Material core icons dependency for the mailbox toolbar.

## [0.1.77] - 2026-12-07

- Shorten the homework filter tab to “Domowe” / “Домашні”.
- Replace timetable week download/refresh text with state-dependent download/refresh icons and localized accessibility descriptions.
- Bump Android versionName to 0.1.77 and versionCode to 79.

## [0.1.76] - 2026-12-07

- Fix task filter tabs so homework, tests, and school notices always show their complete Polish or Ukrainian labels. Replace count-based labels with localized tab names and allow horizontal scrolling instead of forcing three clipped equal-width chips.
- Bump Android `versionName` to `0.1.76` and `versionCode` to `78`.

## [0.1.61] - 2026-12-05

- Fix mailbox fallback for the Gateway API root: allow `/gateway/api/2.0/Messages` and `/gateway/api/2.0/Messages/{id}` in the mailbox transport allowlist. They were rejected and the failure was silently swallowed, so the Synergia inbox/detail fallback never ran for the default root.
- Surface swallowed inbox request failures as sanitized `exception:<ClassName>` diagnostics.
- Make the Wiadomości hand-off best-effort like WolnaSzkola: a failed AutoLoginToken or `/loguj/{token}` step no longer stops cookie copy, the `/nowy/inbox` visit, or the real API retry. Store `oauth_token` from the `/refreshToken` body in every bootstrap, regardless of status.
- Treat a non-live (fallback) result during recovery as a reason for the saved-credential re-login stage, preserving the previous behavior.
- Remember in memory for 30 minutes that the messages SPA API stayed unauthorized after both recovery stages and use the Synergia fallbacks directly during that window.
- Not verified: Gradle build and unit tests were not run in the authoring environment; no real Librus account was used.

## [0.1.58] - 2026-12-05

- Match the verified WolnaSzkola mailbox login flow when selecting the authenticated Synergia API root: probe `/Me` on Gateway, API v2, then API v3, and request `/Auth/AutoLoginToken` only from the first successful JSON root.
- Add a regression test for Gateway 404 and API v2 401 followed by successful API v3 authentication.
- Bump Android `versionName` to `0.1.58` and `versionCode` to `60`.

## [0.1.57] - 2026-12-05

- Fix mailbox session hand-off: copied Synergia cookies use `Path=/` on `wiadomosci.librus.pl`, ensuring gateway-scoped session cookies reach the `/api/inbox` and sent-message endpoints.
- Proactively copy all applicable Synergia-host cookies after the Wiadomości bootstrap pages and add a regression test for `Path=/gateway` cookies reaching the messages API.
- Bump Android `versionName` to `0.1.57` and `versionCode` to `59`.

## [0.1.56] - 2026-12-05

- Align mailbox recovery with the verified WolnaSzkola sequence: refresh OAuth before AutoLoginToken, accept the refreshed token from Set-Cookie or response body, and copy all Synergia-host cookies to the messages host while preserving cookie paths.
- Retry the actual inbox/sent JSON API after hand-off; run one full saved-credential re-login only if that retry is still unauthorized, then require another live JSON response before reporting recovery success.
- Treat HTTP 403 and HTML responses from the sent API as session failures and add focused tests for refresh ordering, body-token parsing, cookie hand-off, and the second recovery stage.
- Bump Android `versionName` to `0.1.56` and `versionCode` to `58`.

## [0.1.53] - 2026-12-04

- Match the proven WolnaSzkola mailbox session bootstrap by requesting `/refreshToken` before TokenInfo and the remaining Wiadomości handoff.
- Preserve sanitized refresh-step diagnostics when mailbox session bootstrap fails.
- Bump Android `versionName` to `0.1.53` and `versionCode` to `55`.

## [0.1.51] - 2026-12-04

- Add a bounded GET-only fallback for the separate Wiadomości session using the Librus AutoLoginToken handoff, messages-domain login, and inbox page.
- Copy only the allowlisted Librus session cookies to the messages domain when establishing the fallback session; never expose cookie or token values.
- Expand safe handoff diagnostics and tests to redact dynamic redirect paths and prevent AutoLoginToken leakage.
- Bump Android `versionName` to `0.1.51` and `versionCode` to `53`.

## [0.1.50] - 2026-12-04

- Complete the read-only Wiadomości session handoff using the observed TokenInfo, UserInfo, /wiadomosci2, /wiadomosci3, and /api/me sequence.
- Validate the separate messages-domain session through /api/me instead of treating cookie presence or an HTML response as proof of access.
- Match the browser inbox request with its JSON Accept header, inbox Referer, and date-descending sort parameter.
- Keep the messages activation and recovery scoped to the inbox module; leave other Librus modules and authentication behavior unchanged.
- Bump Android `versionName` to `0.1.50` and `versionCode` to `52`.

## [0.1.49] - 2026-12-04

- Resolve relative OAuth `goTo` targets against the scoped authorization URL used by the current Librus reference flow.
- Extend safe inbox bootstrap diagnostics with the presence of the Synergia `oauth_token` and a messages-domain cookie, without exposing cookie values.
- Add unit coverage for query-relative OAuth redirects and the new diagnostic fields.
- Bump Android `versionName` to `0.1.49` and `versionCode` to `51`.

## [0.1.48] - 2026-12-04

- Treat the observed HTTP 200 `Brak dostępu` response from the Wiadomości bootstrap as an expired-session signal; silently reauthenticate once with the account's locally encrypted credentials and retry the bootstrap once.
- Expand safe bootstrap diagnostics with response-body length, denial-marker count, and response cookie names, without logging response content or cookie values.
- Add unit coverage for successful recovery, failed reauthentication, and repeated denial after reauthentication.
- Bump Android `versionName` to `0.1.48` and `versionCode` to `50`.

## [0.1.47] - 2026-12-04

- Add safe inbox diagnostics for the separate Librus Wiadomości bootstrap and inbox response: HTTP status, content type, final endpoint, and cookie availability, without logging response bodies or credentials.
- Preserve cached inbox data while exposing sanitized technical diagnostics directly in the Messages tab, including bootstrap and inbox failures.
- Bump Android `versionName` to `0.1.47` and `versionCode` to `49`.

## [0.1.44] - 2026-12-04

- Localize the dashboard status phrases, settings controls, synchronization diagnostics, and language-selection UI for Polish and Ukrainian.
- Keep the dashboard app bar compact with child selection and one explicit all-account refresh action; move all-account refresh to Settings while retaining current-week refresh in the timetable.
- Bump Android `versionName` to `0.1.44` and `versionCode` to `46`.

## [0.1.43] - 2026-12-04

- Replace the redundant dashboard section title and overflow menu with an active-child selector and one explicit all-account refresh action; keep add/remove account management in Settings.
- Bump Android `versionName` to `0.1.43` and `versionCode` to `45`.

## [0.1.42] - 2026-12-04

- Reorganize Settings into separate synchronization, appearance, interface-language, and About sections; keep diagnostics distinct and group theme mode with the per-child color palette.
- Bump Android `versionName` to `0.1.42` and `versionCode` to `44`.


<!-- Release publication trigger for 0.1.109 -->
