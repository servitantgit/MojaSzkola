# Repository instructions

Read this file completely before making changes. Then read `docs/ARCHITECTURE.md` and the relevant implementation notes before touching code.

## Working rules

- Mailbox Inbox, Sent, and opened message details must use the existing encrypted, account-scoped Room cache. On folder open, render cached data first. Skip the automatic network request while the cached snapshot is within its shared 30-minute freshness window; after that, refresh from Librus. Manual refresh bypasses the freshness window. Preserve cached content when refresh fails. Manual refresh must still perform a real network request. Keep mailbox authentication and recovery unchanged when changing cache behavior.
- Add regression tests for mailbox cache serialization, folder separation, and account isolation.

- The current repository state and approved architecture are authoritative.
- Make the smallest targeted change that solves the identified problem.
- Do not replace working behavior or perform broad refactors without an explicit reason.
- Explain the root cause before changing behavior when fixing a defect.
- Keep Android credentials, session cookies, tokens, and personal school data on the device.
- The Android app connects directly to Librus. Its declarative protocol catalog is bundled in the APK; runtime behavior must not depend on another project or hosted catalog service.
- Never execute remote code from the protocol catalog. The catalog is data interpreted by a bounded, built-in Kotlin engine.
- Do not add real credentials, personal records, or identifying school data to source, fixtures, logs, screenshots, or tests.
- Add focused unit tests for domain and protocol behavior, and instrumentation/UI tests where platform behavior is involved.
- Run the relevant tests and build before claiming a change is verified. Report commands and results accurately.
- Update architecture or user-facing documentation when behavior or contracts change.
- Keep TODOs and future ideas separate from implemented behavior.
- Do not introduce external hosted services or paid dependencies without explicit approval.

## Before each task

1. Read this file fully.
2. Read `docs/ARCHITECTURE.md`.
3. Inspect the current implementation and tests.
4. State the smallest safe plan if the task has architectural impact.
5. Implement, test, review the diff, and update docs as needed.


## Current verified Librus mailbox architecture

The current implementation is native Kotlin in `app/src/main/java/pl/mojaszkola/app/protocol/LibrusMessagesClient.kt`, wired per account by `AppContainer`. The user has confirmed on a real device that both received (inbox) and sent (outbox) messages load successfully. This is the verified live scope; do not describe detail, recipient lookup, new-message sending, or reply as device-verified unless the user confirms those separately.

### Session and authentication

- Each Librus account has its own cookie jar, encrypted session snapshot, authentication coordinator, and shared `LibrusSessionRefresher`. Mailbox calls use the same account runtime as the rest of the app.
- The login client follows the current OAuth portal → Authorization warm-up → credential POST → bounded manual redirect chain. The API-side `DeviceCookie`, `DZIENNIKSID`, and `SDZIENNIKSID` cookies are preserved with their original domain/path attributes.
- The mailbox service has a separate messages-host session. Initial preparation performs best-effort Synergia API-root selection and `TokenInfo`/`UserInfo` activation, then warms `/wiadomosci2` and `/wiadomosci3`. If the actual Inbox/Sent API rejects the session, the bounded first recovery stage refreshes the shared account OAuth session, requests `AutoLoginToken`, visits `/loguj/{token}`, transfers applicable Synergia cookies to the messages host, visits `/nowy/inbox`, prepares the mailbox session again, and retries the real API. A single bounded saved-credential login remains the final recovery stage.
- The actual mailbox JSON endpoint response validates mailbox access. `/api/me`, a successful Synergia request, HTTP 200 HTML, or cookie presence alone is not proof.
- Before mailbox API calls, the client consults the account's shared refresh coordinator. If refresh rotates the OAuth session, the mailbox bootstrap is repeated.
- Recovery is bounded: bootstrap and retry once after an authentication-shaped mailbox response; a repeated 401 permits one full saved-credential login and final bootstrap/retry. 404, 429, 5xx, network errors, and timeouts must not cause password-login loops. `Brak dostępu` can indicate that the school has no mailbox module.

### Mailbox requests and fallback behavior

- Inbox primary endpoint: `https://wiadomosci.librus.pl/api/inbox/messages?page=1&limit=10&sort=date:DESC`.
- Inbox fallback: legacy Synergia HTML `/wiadomosci/5`, then `/wiadomosci`. Gateway API 2.0 `/Messages` is not called from the active flow.
- Sent primary endpoint: `/api/outbox/messages?page=1&limit=10&sort=date:DESC`, then `/api/sent/messages?page=1&limit=80&sort=date:DESC`, then legacy Synergia HTML `/wiadomosci/6`.
- Details use the corresponding messages-domain inbox/outbox detail endpoint, then legacy Synergia HTML. Gateway `/Messages/{id}` is not called.
- Recipient discovery uses the Synergia compose form, hidden fields/CSRF token and `POST /getRecipients`.
- Compose/reply uses the Librus form and `POST /wiadomosci/5`; the client first submits `DoKogo[]` and retries an ambiguous success with scalar `DoKogo`. Only a positive Librus success notice confirms sending.
- The Compose UI currently exposes received/sent folders, details, recipient selection, new-message composition, and reply. Inbox, Sent, and opened message details are persisted in the encrypted, account-scoped Room cache through LibrusMessagesCacheCodec and AccountScopedModuleCache. Cached snapshots are rendered first; folder/detail network requests are skipped while their cache entries are fresh. The current freshness window is 30 minutes. Preserve cache serialization, folder separation, account isolation, and stale-cache fallback.

### Security and change rules

- Keep credentials, OAuth tokens, cookies, CSRF values, recipient identifiers, message contents, and raw response bodies out of logs and diagnostics.
- Keep mailbox POSTs isolated to the dedicated mailbox transport boundary. Do not broaden general protocol transport permissions.
- Do not add delete, archive, trash, forwarding, or attachment-download operations without explicit approval.
- Do not reintroduce the removed three-button authentication experiment UI or its runner unless the user explicitly asks.
- The behavioral reference is `https://github.com/adrbogacz/WolnaSzkola`; it is a reference for request order, not code to copy. The current Synergia login/refresh reference is `https://github.com/MichalZaniewicz/librus-synergia`. Both are unofficial references, not official API contracts or runtime dependencies.
- Keep this document and `docs/ARCHITECTURE.md` as the maintained current architecture record. Before changing mailbox authentication, transport, fallback order, or recovery, read `docs/MAILBOX_HISTORY_AND_FAILURES.md`; it records the two implementation cycles, known failed approaches, evidence boundaries, and mandatory diagnostic/change policy. `docs/LIBRUS_API_RESEARCH.md` remains the source-reference notebook, not a current implementation specification. Historical failures must not be reintroduced without new evidence.
- After every implementation stage, update both documents with the actual behavior changed, commit SHA, CI result, and whether a real-device test was performed. Never equate green synthetic tests with live account verification.

### Mailbox localization

Mailbox UI must use the app's localized `Text` wrapper from `AppText.kt`, with Polish base strings in `res/values/strings.xml` and Ukrainian translations in `res/values-uk/strings.xml`. Do not import Material3 `Text` directly in mailbox composables, because that bypasses the app's string mapping. Add translations for every new user-visible mailbox label, action, empty state, and error.


### 2026-12-07 documentation and localization change record

- Mailbox UI now routes visible text through the app-localized `Text` wrapper; direct Material3 `Text` import was removed from `MailboxContent.kt`.
- Added Polish base and Ukrainian translations for mailbox folders, controls, empty states, diagnostics labels, compose/reply fields, and error messages.
- Implementation commits: `564f1f87c2ab1b2c376e1813b55271a12e237d76`, `9f7d7018e9a319debf27583cdf68cc1261fde9e5`, `983be70cf189760cd069b47084db83ec3fc45050`, `f005f064e3990db6ca29133eaf1a000ff9abf81a`, `143ad6ac78e6369814304b3255a09f1441a55078`, `0d81d37300c5991fae9d91df5df2de772819aa2b`.
- Documentation commits: `cd4f731d87d2d1d7b0143c3aca7b6277e751649e` (`AGENTS.md`) and `1052d82a2b3db8a359b6028a9c28d38c71f0c1c2` (`docs/ARCHITECTURE.md`).
- Resource consistency check: every `R.string` referenced by `AppText.kt` exists in both Polish and Ukrainian resource sets. Mailbox UI no longer imports Material3 `Text` directly.
- CI for the localization source and resource commits is recorded below. No new release or device test of the translated UI has been performed.


Mailbox roadmap retirement: `future_mailbox.md` was deleted in commit `ccd4d9652e5332b2091ebfa752b945726c175752`. The verified architecture and ongoing maintenance rules now live in this file and `docs/ARCHITECTURE.md`; do not recreate the roadmap.

Mailbox localization follow-up: commit `050cf3d18d2d4e408ca88ffc562243a134da0193` keeps the event count in the localized diagnostic header while retaining the translated prefix. CI for the localization resource commits passed as recorded below; translated UI has not yet been device-tested.

Mailbox localization was extended to cover the client-side validation and rejected-send messages. Commits: `1553c9f1f764f00d44bedf254c310d08a2e96840` (`AppText.kt`), `8590d0b5cbd557bdffb960c6d7e5e6e30e5d29c3` (Polish strings), `d9708bc18e30ecc55c90594027ff02a1c80b4487` (Ukrainian strings). The Polish and Ukrainian resource commits both passed CI, as recorded below.


### CI clarification for mailbox localization (2026-12-07)

- Workflow #1008 for commit `1553c9f1f764f00d44bedf254c310d08a2e96840` failed at `:app:compileDebugKotlin`: `AppText.kt` referenced three mailbox string resources before their resource-file commits existed. Exact unresolved symbols: `mail_validation_enter_topic_body`, `mail_validation_select_recipient`, `mail_send_rejected`.
- The missing Polish resources were added in commit `8590d0b5cbd557bdffb960c6d7e5e6e30e5d29c3`; workflow #1009 passed (run ID `47784487068`).
- The Ukrainian resources were added in commit `d9708bc18e30ecc55c90594027ff02a1c80b4487`; workflow #1010 passed (run ID `47784493977`).
- Therefore #1008 is the only failed run in this localization sequence; it was a transient commit-order/resource-availability failure, not a remaining source error. The latest resource-bearing commit has a successful CI build.
- No new release was created and the translated UI has not yet been confirmed on a real device.


### 2026-12-07 task filter tab labels

- Fixed the three filters in the Tasks destination: homework and exam chips now use the localized static tab labels (`homework_title`, `exams_title`) instead of long count-based plural strings; the notices chip uses the localized `school_notices` label without appending a count.
- Removed the forced equal-width layout and enabled horizontal scrolling so Polish and Ukrainian labels are not clipped on narrow screens. The existing Polish and Ukrainian resources already contain the correct complete strings; no resource text change was needed.
- Implementation commit: `5e416f97a2740bed3caa807736fafe9a41a0d4c8`. Version bump: `3a5b18f2554bb1f282c6cad60ab8dab121454c7e` (`0.1.76`, versionCode 78). Changelog: `20f458617734aaea5fb2fcee46d87e201a3e2c3c`.
- Android CI #1015 for the UI implementation and #1016 for the version bump both passed, including `assembleDebug` and `testDebugUnitTest`. Runs #1017–#1021 for subsequent changelog/documentation commits were still in progress when the release was triggered. The release workflow independently runs the same build and unit-test gates before creating and publishing the signed APK. The UI change has not been confirmed on a real device yet.


Release result: MojaSzkola `0.1.76` (`versionCode 78`, tag `v0.1.76`) was successfully built and published by workflow #1022, run ID `47788588979`, from trigger commit `afae07ae719298e373d7b2f9480f9049bf929a45`. `assembleDebug`, `testDebugUnitTest`, `assembleRelease`, and `jarsigner -verify` all passed. The public release contains `mojaszkola-0.1.76.apk` and its SHA-256 file: https://github.com/servitantgit/MojaSzkola-releases/releases/tag/v0.1.76. No real-device verification of these tab labels has been performed yet.


### 2026-12-07 compact mailbox toolbar

- Removed the redundant folder heading (`Odebrane wiadomości` / `Wysłane wiadomości`) from the inbox/outbox list screen; the selected folder is already identified by its tab.
- Replaced the text refresh action and text compose action with icon-only Material 3 `IconButton` controls. Toolbar order is received tab, sent tab, spacer, refresh icon, new-message/edit icon. The two folder tabs and two actions now share one row.
- Added `androidx.compose.material:material-icons-core` for `Icons.Filled.Refresh` and `Icons.Filled.Edit`. Accessibility descriptions reuse existing localized `mail_refresh` and `mail_new_message` resources; no new translation strings required.
- Implementation commits: `860fb555e075d200e4ed6fc8d4bfa11413a0219f` (toolbar) and `be9913dccc77f652614344b0ed9cf52f3b051911` (icon dependency). Changelog: `be7c1cac5aca35f9e64176441aeae4f89d0f98a7`.
- Android workflow #1025 for the first UI-only commit failed at Kotlin compilation because the icon imports were pushed before the dependency commit (`material-icons-core` was not yet present). This was a commit-order issue, not a remaining source failure. The dependency was added in `be9913d`; workflows #1026, #1027, #1028, and #1029 all passed `assembleDebug` and `testDebugUnitTest` with the complete source state (run IDs `47790121660`, `47790153195`, `47790179809`, `47790205632`). No version bump or release requested/performed. Real-device verification is still pending.


### 2026-12-07 concise task and timetable controls

- The homework filter tab uses a dedicated short localized label (“Domowe” in Polish, “Домашні” in Ukrainian); the full homework title remains unchanged for headings and explanatory text.
- The timetable week action is now icon-only: download icon when the selected week has no timetable data, refresh icon when data exists. The existing localized download_week / refresh_week strings provide its accessibility description. Action callback, loading/account enablement, and week-selection behavior are unchanged.
- Implementation commits: `31c174cf718cc3495f3b0f39dd78caacff924d03` (initial icon/tab implementation), `1b90f4eaaaaa0eb14942f9ef1d616ade1611d80d` (move localized accessibility description into composition), `7babfb459d4857aaa6c11af9c90ae0951f47f255` (replace unavailable core Download icon with a drawn download glyph), and `3da5bdcdf7757a7ce8a00463e2a89a369466b335` (read icon tint outside the Canvas draw scope). Polish and Ukrainian resource commits: `c517b6b3dd46cb05ed8231694d0521718b9c61f7` and `1fdcd16055f9a92a934e7c9c7ad2681aa6ecbda2`. Changelog commit: `634f5cb5a48eecb16282c9106270c81816b03eae`.
- CI corrections: workflow #1038 failed because `Icons.Filled.Download` is not present in the existing `material-icons-core` dependency; workflow #1039 then failed because `MaterialTheme` was read inside the non-composable Canvas draw lambda. Both were corrected without adding the large extended-icons dependency. Workflow #1040 for final source commit `3da5bdcdf7757a7ce8a00463e2a89a369466b335` passed `Build debug APK and run unit tests` (run ID `47792384793`).
- No release was created and no real-device verification has been performed.


### Release 0.1.77

- Android versionName: `0.1.77`; versionCode: `79`.
- Includes the short homework tab label and icon-only timetable week download/refresh action documented above.
- Source CI #1040 passed build and unit tests; follow-up documentation CI #1041 and #1042 also passed. Release workflow must independently rebuild, run tests, assemble the signed release APK, verify its signature, and publish to `servitantgit/MojaSzkola-releases`.
- No real-device verification has been performed.


## NewUI redesign context

- Before any visual redesign task, read `NewUI.md` in full. It is the canonical, continuously maintained product/design brief and progress log for the MojaSzkola redesign.
- Do not treat cosmetic edits to the existing screens as completion of the redesign. Follow the staged plan and definition of done in `NewUI.md`.
- After every UI implementation stage, update `NewUI.md` with actual screen/file changes, commit SHA, tests/CI, device verification, and remaining work. Keep planned and implemented work clearly distinguished.


### 2026-12-07 isolated synchronization-module refresh controls

- Added icon-only individual refresh actions to the five existing Settings freshness rows: profile, class, timetable, grades, and tasks/homework. The expanded list stays open during the test sequence and includes a localized reminder to check the mailbox after each update before starting the next one.
- Each action calls only its selected module repository using the active account's existing cookie jar. It deliberately bypasses the common full-sync session restore/refresh/validation/re-login preflight and does not invoke the mailbox client, so the selected data request can be tested independently for side effects on the shared session.
- The homework action derives its teacher/subject mapping from the already cached timetable; it does not refresh the timetable as a hidden prerequisite.
- The five controls correspond to the five existing freshness rows. The full-sync implementation also fetches school notices (announcements) separately; that sixth feed is not represented by the existing five-row list and is not included in the independent controls.
- Implementation commits: bcc5d1eca87e9397a99d72ea0a9f6b7e0a818123 (individual refresh controls and result handling), aa08a9edf0871f963254243feffa9682e2bd3e7f (localized, per-row accessibility description), and 712ea63ba245e94fa93c5fa5a4f770c1a67855cf (keep the list expanded and show the mailbox-test reminder).
- CI history: workflow #1066 (run 47831279282) failed at Kotlin compilation because a composable string lookup was placed inside the non-composable semantics lambda. This was corrected in aa08a9e; workflow #1067 (run 47831598571) passed assembleDebug and testDebugUnitTest. Final source commit 712ea63 passed the same gates in workflow #1068 (run 47831973029).
- No mailbox transport/authentication code was changed. No release was created and no real-device test has yet been performed. The user must verify mailbox access on-device after each individual refresh.


### Release 0.1.78 trigger (2026-12-07)

- User approved publishing the isolated synchronization-module refresh controls after successful source CI #1069 for `eb7d86ed141f2d9b00d5fbb2c0662bb711f72c25`.
- Release target: `0.1.78` (`versionCode 80`). The release workflow must independently run debug build/unit tests, assemble the permanently signed release APK, verify its signature, and publish the APK plus SHA-256 to `servitantgit/MojaSzkola-releases`.
- This entry records the release request/trigger only; publication is confirmed only after the GitHub Actions workflow succeeds.



## Mandatory release procedure (MojaSzkola)

This section is binding. Read it before every release-related task. The user requires a normal, permanently signed production release in the public `servitantgit/MojaSzkola-releases` repository so the app's in-app updater can discover it. A debug APK, Actions artifact, ad-hoc APK, source-repository release, or unnumbered build is NOT a release.

### Non-negotiable constraints

- Work only on the existing `main` branch. Do not create, switch to, or publish a release branch. Do not create a PR/merge flow for routine releases.
- Keep source in `servitantgit/MojaSzkola`; publish release tags/releases and production APK assets to `servitantgit/MojaSzkola-releases`.
- Use the existing GitHub Actions workflow `.github/workflows/android.yml` and the permanent signing secrets. Never build/sign an ad-hoc APK locally and never offer the debug APK as an update.
- Every production release must have an explicit semantic version `X.Y.Z`, matching `versionName`, tag `vX.Y.Z`, release title `MojaSzkola X.Y.Z`, and monotonically increasing `versionCode`. Never publish a release without the version in the tag/title/asset filenames.
- Do not reuse a version or versionCode already published. Before bumping, inspect `app/build.gradle.kts`, the latest published release/tag in `servitantgit/MojaSzkola-releases`, and existing source tags. Increment versionName and versionCode from the actual current/published state; do not guess based on memory or a previous chat.
- The production release assets must include exactly the workflow-produced signed APK named `mojaszkola-X.Y.Z.apk` and its matching `mojaszkola-X.Y.Z.apk.sha256`. The workflow may also upload a debug APK as a temporary Actions artifact for diagnostics; that artifact is never the release deliverable.
- Do not claim a release is created, published, available to the updater, or ready to install until the workflow has completed successfully AND the matching tag/release and both assets have been verified in the public releases repository.
- A green source CI run is not a release. The release workflow must independently pass its own debug build/unit tests, release build, signature verification, credential check, and publish step.
- Do not claim that GitHub or the available tools cannot create/trigger releases without first inspecting the current workflow and discovering the available GitHub actions. A routine release trigger is available through a commit to `main` whose message contains the exact marker `[publish-release]`; the workflow parses `versionName` from `app/build.gradle.kts`. A `workflow_dispatch` run on `main` is also supported by the workflow when available. Do not invent unsupported tool limitations.
- Do not trigger publishing on a feature branch or a tag pointing at an unverified version. Do not create a separate branch merely to make the workflow run.

### Required sequence for every user-approved release

1. **Confirm scope and state.** Read this file, `docs/ARCHITECTURE.md`, `.github/workflows/android.yml`, and `app/build.gradle.kts`. Inspect the current `main` SHA and clean/latest source state. Review the intended feature commit and its documentation record.
2. **Check version uniqueness.** Query the public releases repository for its latest releases/tags and inspect source tags. Confirm the next `versionName` and `versionCode` are both new and greater than the last production release. If the feature commit already contains the intended version bump, preserve it; do not bump twice.
3. **Check source CI.** Confirm the exact feature/source commit has a successful Android workflow run with `assembleDebug` and `testDebugUnitTest`. Do not substitute a green run from an earlier/different SHA. If no run exists, investigate the actual workflow state before taking action.
4. **Record the release.** Update this file with the exact target version, versionCode, source SHA, feature commits, and the verified source CI run. Keep the record factual; mark release status as pending until publication is verified.
5. **Trigger on main.** Use the supported `main` workflow trigger. If using the commit marker, make a small, meaningful release-record/documentation commit on `main` with `[publish-release]` in the commit message. Do not create a branch, tag, or manual APK. Confirm that the resulting Actions run's `head_sha` is the trigger commit and that metadata resolves to the intended version.
6. **Wait and inspect the whole release workflow.** Confirm all these steps succeed: `Determine release metadata`, `Prepare release signing key`, `Build debug APK and run unit tests`, `Build signed release APK`, `Verify signed release APK`, `Verify public releases repository credential`, and `Publish GitHub Release`. A queued/in-progress run is not complete. A skipped publish step is a failed release even if the build is green.
7. **Verify public deliverables.** Inspect `servitantgit/MojaSzkola-releases/releases/tag/vX.Y.Z` and confirm the exact release title/tag and both versioned APK and SHA-256 assets. Confirm the asset is the signed release APK produced by `assembleRelease`, not the debug artifact. If the release API or listing endpoint returns an error, use another supported GitHub view/API route to verify; do not infer publication from the workflow's overall success alone.
8. **Close the record.** Update this file with the release workflow number/run ID, trigger SHA, final conclusion, exact public release URL, and verified asset names. Only then tell the user the release is published and available through the in-app updater. If any step fails or remains unverifiable, state exactly what is pending; do not say "done".

### Known failure patterns to prevent

The user has repeatedly had to correct release handling. Specifically, do not repeat these classes of mistakes:
- Creating or proposing a separate branch instead of using `main`.
- Treating a debug APK or temporary Actions artifact as the requested production release.
- Publishing/building without an explicit, incremented version number and matching tag/title/asset filenames.
- Reusing an old version/versionCode, which can prevent the in-app updater from recognizing the update.
- Calling a source-CI success a completed release, or announcing publication while the workflow is queued/running or the public assets have not been checked.
- Claiming GitHub/tool limitations or that GitHub is unavailable without inspecting available actions and the actual workflow first.
- Triggering the wrong workflow/ref or failing to verify that the publish step actually ran.
- Repeating release investigation from memory: always inspect the current repository, workflow, tags, releases, and exact run SHA.

If an earlier assistant message conflicts with this procedure, this procedure and the current repository/workflow state take precedence.

### Release 0.1.78 result (2026-12-07)

- Target: `0.1.78`, `versionCode 80`; source version confirmed in `app/build.gradle.kts`.
- Feature/source commit: `eb7d86ed141f2d9b00d5fbb2c0662bb711f72c25`; source CI #1069 passed.
- Trigger/documentation commit on `main`: `a723378ebfef902af14191223a1818c81864ce59`, message `Trigger signed release 0.1.78 [publish-release]`.
- Release workflow #1070, run ID `47838348573`, completed with conclusion `success`. All release steps passed, including debug build/unit tests, signed release build, signature verification, public-repository credential check, and GitHub Release publish.
- Public release URL: https://github.com/servitantgit/MojaSzkola-releases/releases/tag/v0.1.78
- Workflow #1070 logs explicitly confirmed the existing release was found, both old assets were replaced, and both new assets uploaded successfully: `mojaszkola-0.1.78.apk` and `mojaszkola-0.1.78.apk.sha256`. The action reported `Release ready` at the public URL. A GitHub Fetch API lookup returned 404 despite the successful authenticated publish action/log; the publish log is the evidence for the release and exact asset upload in this run.



### Release 0.1.79 result (2026-12-07)

- Target: `versionName 0.1.79`, `versionCode 81`, tag `v0.1.79`, title `MojaSzkola 0.1.79`.
- Feature commit: `eb7d86ed141f2d9b00d5fbb2c0662bb711f72c25`; version bump commit: `a9e432f6ca66d20b70820eb982609d519c203a09`; changelog commit: `c447f09bd19a2cf7adec1758ff689d22fddcc0d4`.
- Release trigger commit on `main`: `006f0dff03bb8492e304370f48f706ba86bce8ab`, message `Trigger signed release 0.1.79 [publish-release]`.
- Release workflow #1077, run ID `47843801300`, completed with conclusion `success`. Debug build/unit tests, signed release build, signature verification, public-repository credential verification, and publish all passed.
- Workflow logs confirm creation of tag `v0.1.79`, upload of `mojaszkola-0.1.79.apk.sha256` and `mojaszkola-0.1.79.apk`, and report `Release ready` at https://github.com/servitantgit/MojaSzkola-releases/releases/tag/v0.1.79. The direct release API lookup returned 404; the successful authenticated publish-step log is the available evidence for the exact uploaded assets.


### Individual module refresh session-preflight correction (2026-12-07)

- Device report: all five individual refresh actions returned diagnostic code `006`.
- Root cause found in `refreshLibrusModule`: it called the selected data repository directly and explicitly skipped session restore, session refresh, session validation, and bounded recovery, unlike `refreshAccountData` used by full sync.
- Correction: individual refreshes now pass through the same account-scoped restore/refresh/recovery preflight as full sync, then request only the selected module. Unrelated data modules and the mailbox client are not invoked.
- Preserve the existing one-module isolation purpose; do not revert to full data synchronization as a workaround.
- Source fix commits: `49d485d7a6a57ccf4586953d838e8744dd78cd56` (shared preflight) and `9be12e2717fa4b6588e860781dfd44f267605c8b` (remove redundant cache read). CI and on-device verification are pending. Do not claim the reported device error is fixed until a signed build is tested on the user's device.


## Release 0.1.80 preparation and trigger (2026-12-07)

The user approved publication after CI passed for the individual synchronization-module session-preflight correction. Target version: `0.1.80` (`versionCode 82`). The release includes the shared account-scoped session restore, OAuth refresh, authorization validation, and bounded recovery before each individual module request. The selected action remains limited to its one module; no mailbox client or mailbox transport/authentication changes are included. Source CI #1084 (run ID `47848097271`) passed for final fix commit `eaf2ff8341a410b1c594b59dfd609e1a6678ddae`. Version, changelog, and architecture records were updated for 0.1.80. Publication is confirmed only after the release workflow independently passes build/tests, signed release assembly, signature verification, and upload to `servitantgit/MojaSzkola-releases`. Real-device verification remains pending.


## Independent refresh reauthentication correction (2026-12-07)

Device testing showed that tapping Profile refresh could refresh all data modules and restore mailbox access. Root cause: the `markRequiresLogin()` automatic reauthentication retry called `refreshAccountData()` without forwarding `moduleOnly`, so the retry silently fell through to full synchronization. Fixed by preserving `moduleOnly` through that retry, matching the other retry paths. This keeps independent refresh isolated to the selected module even after automatic login recovery. The previously triggered 0.1.80 workflow was started before this correction and must not be treated as containing this fix. Re-run CI and publish a corrected signed release only after CI passes. Device verification of the corrected build is pending.


## Release 0.1.81 preparation (2026-12-07)

- Target Android version: `0.1.81`, `versionCode 83`.
- Includes the isolated-refresh retry correction from source commit `c65f59696d3a1ef840ffcece59d269347e4b9b7c`: the automatic saved-credential reauthentication branch now forwards `moduleOnly` into the retry, so refreshing one module cannot silently become a full synchronization.
- CI for final pre-release source/documentation commit `0f6f2c4241c3e55a92af68971aee51740141bc76` passed workflow #1092 (run ID `47856043664`), including `assembleDebug` and `testDebugUnitTest`.
- Version bump commit: `04f42aae1ef7924d587a292dfdef3a3c08b15298`; changelog commit: `3b29fcfa9aa3eb75aaff3340ff6a23e3c8cc3482`.
- The 0.1.80 release was built before the retry correction and does not contain it. Do not treat 0.1.80 as the corrected build.
- Release workflow for 0.1.81 must independently pass debug build/unit tests, signed release build, signature verification, public-release credential verification, and publication. Real-device verification of this correction remains pending.


## Mailbox detail body fallback correction (2026-12-07)

- Device report: sent-folder message detail displays sender/subject/date but shows `Treść wiadomości niedostępna.` even after refresh and a fresh login.
- Root cause in `LibrusMessagesClient.loadMessageDetail`: a JSON detail response with a valid summary but empty body was treated as success, so the existing Synergia HTML detail fallback was skipped.
- Correction: accept the JSON detail response only when its parsed body is nonblank; otherwise record a sanitized diagnostic event and continue to `/wiadomosci/1/{folder}/{id}` and the API fallback.
- Regression test: `fallsBackToLegacyHtmlWhenSentDetailJsonContainsOnlyMessageHeader` verifies that a metadata-only outbox response falls through to the HTML detail page and displays its message body.
- Implementation commits: `235d1abebfd091ceeef46d1c3429986219f49fe2` (client fallback) and `e5c33b050e509237a0c3e52521bb2175ed1990bf` (regression test). Changelog commit: `d64b6613adeae1181d957e38de40178aedf0e2d2`.
- The 0.1.81 release was already published before this report and does not contain this correction. Do not recommend installing it as a fix for the mailbox issue. Partial module-refresh work is frozen pending mailbox regression verification; this correction does not change module-refresh behavior.
- CI and real-device verification for this mailbox correction are pending. Do not claim the mailbox is fixed until a signed build is tested on-device.


## Mailbox detail fallback covers both folders (2026-12-07)

The metadata-only JSON detail response can affect both Inbox and Sent. The client must accept a JSON detail only when its parsed body is nonblank; otherwise it continues to the matching legacy Synergia detail page (`/wiadomosci/1/5/{id}` for Inbox and `/wiadomosci/1/6/{id}` for Sent). A manual mailbox refresh may reload the list but is not a guaranteed remedy for a detail response that contains only the header. Regression coverage includes both folders. The inbox test addition is pending CI and real-device verification. Partial module-refresh work remains frozen.


## OAuth refresh response-body token regression (2026-12-07)

- Comparing the shared `LibrusSessionRefresher` with the tested WolnaSzkola session flow identified a concrete regression: commit `5742f9eecc22e44247577a7c4e64c6927f0221dc` removed support for Librus returning `oauth_token` in the `/refreshToken` response body and accepted only `Set-Cookie`. WolnaSzkola explicitly extracts the body token and stores it as a host-only `synergia.librus.pl` cookie.
- Restored bounded body-token extraction and cookie insertion while retaining the requirements for HTTP 200, a usable OAuth cookie, and both required Synergia session cookies. The token is never logged.
- Added a regression test that verifies a JSON response-body token is installed and accepted. Source commit: `62f0516901e7ec40c255c26dc151a674b744aa6b`; test commit: `837596422d85ec27ea0d948dff920d553442c678`.
- This is a targeted restoration of the previously supported refresh contract, not a full rollback. It does not change module refresh, cached data, or mailbox detail fallback.
- CI and real-device verification are pending. Do not publish a release or claim the mailbox fixed until both are verified. Continue auditing the mailbox handoff separately; this change does not yet prove the AutoLoginToken/messages-domain handoff is healthy.


## Mailbox handoff regression and restoration (2026-12-07)

- A comparison against the last pre-regression implementation identified commit `bb5a07249e84e8ebb8601f20321d2e0e7f59521e` (`Replace mailbox handoff with current Wiadomosci bootstrap and bounded recovery`) as the concrete regression point. It removed the first-stage `AutoLoginToken` → `/loguj/{token}` → Synergia-cookie handoff to `wiadomosci.librus.pl` → `/nowy/inbox` sequence, plus the initial `TokenInfo`/`UserInfo` activation and `/wiadomosci2` warm-up. It replaced this with `/wiadomosci3` bootstrap and password-login recovery only.
- Restored the bounded first-stage handoff in the current account-scoped `LibrusMessagesClient`, while retaining the shared per-account `LibrusSessionRefresher` rather than reintroducing a second independent OAuth implementation. API `/Me` selection is best-effort, not a mailbox access gate; only the real inbox/sent API response confirms access.
- Recovery order: prepare/select Synergia API root best-effort; shared OAuth refresh; obtain `AutoLoginToken`; visit `/loguj/{token}`; copy unexpired Synergia host cookies to the messages host; visit `/nowy/inbox`; warm `/wiadomosci2` and `/wiadomosci3`; retry the real mailbox API. A bounded full saved-credential login remains the next stage when the handoff is rejected.
- Regression test added for token handoff, cookie transfer and inbox retry. Code commits: `9854860bb509258b23711d20a6f0893f63935a54` plus follow-up compile/recovery corrections through `9c785285fc12e8a2bc60039f5ad5afb1ab868246`; test commits: `a5e72fd6c6c60eac9f000cf5211b2db682cd586d` and `27f1a43144b9b437e1de9f8d85e4fd6c2057e781`.
- CI is still running for the final correction chain. Real-device verification is pending. No release is authorized by this change.


### Mailbox authentication restoration and release 0.1.82 (2026-12-07)

- Root cause: commit `bb5a07249e84e8ebb8601f20321d2e0e7f59521e` removed the working first-stage Wiadomości handoff chain. The implementation restored the Synergia preparation and bounded AutoLoginToken → `/loguj/{token}` → cookie transfer → `/nowy/inbox` → real Inbox/Sent API retry sequence. The shared OAuth refresher also accepts a valid `oauth_token` from the `/refreshToken` response body as well as Set-Cookie.
- Source restoration commits include `62f0516901e7ec40c255c26dc151a674b744aa6b`, `9854860bb509258b23711d20a6f0893f63935a54`, and follow-up corrections through `9c785285fc12e8a2bc60039f5ad5afb1ab868246`. Regression tests were added in `837596422d85ec27ea0d948dff920d553442c678`, `a5e72fd6c6c60eac9f000cf5211b2db682cd586d`, and `27f1a43144b9b437e1de9f8d85e4fd6c2057e781`; the final test expectation correction is `67f5cef6b40b4d286391479af82d65e7e0d0e4e8`.
- CI for final pre-release source commit `67f5cef6b40b4d286391479af82d65e7e0d0e4e8` passed debug assembly and all unit tests in run `47889822186`. This is synthetic verification only; the released app still requires real-device checks with an expired session, Inbox, Sent, message details, and mailbox refresh.
- Release target: `0.1.82`, versionCode `84`. Release publication is confirmed only after the signed release workflow succeeds. No real-device result is claimed here.


### Mailbox authentication regression-test contract (2026-12-07)

The mailbox auth flow is a critical protocol contract, not an implementation detail. Any change to LibrusMessagesClient, LibrusSessionRefresher, LibrusCookieJar, the shared authentication executor, or account session refresh must preserve and run tests for all of the following:

- Match Synergia authentication endpoint assertions by endpoint path/suffix, not a hard-coded host or full URL; the selected API root may be Gateway, API v2, or API v3.
- Initial mailbox preparation order: best-effort API-root selection, TokenInfo/UserInfo activation, /wiadomosci2, /wiadomosci3, then the real Inbox/Sent API. /Me and API-root selection must never become mailbox-access gates.
- Real mailbox API authentication failure must use the complete bounded handoff: forced shared OAuth refresh, AutoLoginToken, /loguj/{token}, correct Synergia-to-messages cookie transfer, /nowy/inbox, mailbox re-preparation, and retry of the exact original API request.
- A successful OAuth refresh of an already-ready mailbox session invalidates that messages readiness and requires a fresh mailbox bootstrap before the next messages API request.
- Inbox list, Sent list, and message-detail requests must all use the same mailbox-session recovery contract. A fallback endpoint must not silently bypass or replace the handoff contract.
- Recovery is bounded: transient network/server/rate-limit failures do not cause login loops; one handoff is attempted before at most one saved-credential login; 403, 404, and no-module responses retain their distinct meanings.
- OAuth refresh accepts a validated oauth_token from either Set-Cookie or the response body and retains required Synergia session cookies. Failed refresh cooldown and idle/forced refresh behavior remain covered.
- Diagnostics must never expose cookie values, OAuth tokens, AutoLoginToken values, or full token-bearing URLs.

Do not split, reorder, or replace these steps without updating the contract tests and documenting why the observed Librus behavior supports the change. The tests use synthetic sessions and do not prove that a real expired session still recovers; that requires a separate device test.


## Compose design-system ownership

- Shared application palettes, child-accent theme derivation, Material shapes, and global spacing/shape tokens belong in app/src/main/java/pl/mojaszkola/app/design/, not in MainActivity.kt or individual screens.
- Preserve the existing Polish default, Ukrainian localization, light/dark selection, and per-child accent preference while migrating UI.
- Record each NewUI stage and its exact verification status in NewUI.md; do not describe an unverified build or device check as passed.


## Shared Compose UI components

- Put reusable presentation-only components in the design package. Keep navigation state and callbacks owned by the existing app layer; design components may render destinations but must not take over state ownership.
- Primary navigation labels and visible user-facing text must use localized resources, not hardcoded Polish or Ukrainian literals.
- Preserve the existing six destination indices and the Tasks sub-filter behavior during navigation refactors.
- Treat the full authenticated app shell/top app bar as a separate migration: preserve child selection, language selection, account actions, updater entry points, and all existing screen callbacks.


- The authenticated top app bar may be extracted as a presentation component, but active account/session state, account switching, and locale persistence must remain owned by the app layer. Keep the system status-bar inset and existing top-bar dimensions unless a separate visual redesign explicitly changes them.

- Use shared spacing, shape, typography, elevation, and icon-size tokens from the design package for new or migrated Compose UI. Do not silently change existing visual values while extracting tokens.


## Localization and accessibility audit

- Do not add user-facing strings directly to Compose UI. Add or reuse matching resources in both values/strings.xml and values-uk/strings.xml.
- Use Android plural resources for count-dependent phrases; do not concatenate translated prefixes/suffixes around counts.
- Accessibility content descriptions must be localized using the active app locale.
- Never derive account/session state by searching a translated display string for one language's phrase. Use typed state, or compare against all relevant localized resource values when a state model cannot yet be passed through.
- Before marking a UI migration stage complete, scan the affected Compose files for hardcoded Polish/Ukrainian copy and verify both locale resource sets have matching keys.


## Librus teacher and substitution data integrity

- Grade authors/teachers may be represented as embedded names or ID references. Resolve ID references against the grade response `Resources.Users` and the validated `users` directory endpoint; keep this lookup optional so a missing directory never discards grades.
- Timetable and substitution resource references may be either objects or primitive IDs. Resolve primitive IDs through the relevant resource map before falling back to the raw value.
- Substitution detail dialogs must show the original lesson under “Was” and the actual replacement subject, teacher, and room under “Now”; do not leave the “Now” heading with only an optional note.
- Add repository tests for both object and primitive ID references, standard and additional grade sources, and the complete original/replacement substitution details.


## Home dashboard daily summary

- Do not duplicate the persistent bottom navigation with a second grid of destination shortcuts on Home.
- The Home header summarizes the current local date and counts today's non-cancelled lessons, homework, and tests from already-loaded cached data. Do not add network requests for dashboard counts.
- Keep the current lesson visually primary below the summary, then upcoming lessons and the existing useful dashboard modules.
- Keep summary labels and count plurals localized in Polish and Ukrainian; count tiles may navigate to their corresponding existing destination.


## Timetable timeline presentation

- Keep week navigation, automatic current-day selection when the current date belongs to the loaded week, and explicit day selection behavior unchanged when redesigning the timetable.
- Render selected-day lessons chronologically as a vertical timeline with time/lesson number, subject, room, teacher, and clear substitution/cancellation state. Keep linked homework/test markers and the existing lesson-detail dialog.
- Highlight a current lesson only when the selected date is today, the lesson is not cancelled, and local time is within the lesson interval (start inclusive, end exclusive). Refresh the displayed current state periodically without any Librus request.
- Preserve the existing additional-lesson loading and add/edit/delete flow. Do not change timetable repositories, cache policy, week loading, mailbox, or synchronization as part of a presentation-only redesign.
- Add focused tests for time interval boundaries and invalid time values; keep Polish and Ukrainian resources aligned.


### 2026-12-08 — Home metric alignment and Grades table refinement

- Home daily-summary metric tiles now share a fixed height to keep the three localized counters aligned.
- Grades uses a subject-grouped chronological table with horizontally scrollable grade cells, consistent row heights, category/date metadata, a percentage-band legend, and the existing grade-detail dialog.
- Percentage colors continue to use only Librus point-grade metadata. Standard numeric, symbolic, text, and behavior marks without percentage metadata remain neutral; never derive a percentage from the displayed grade string.
- Preserved grade sorting, current-work-week filtering, local data/cache, and all sync/protocol behavior.
- Implementation commit: `9c61dbe992e00b12a6f424d361f954164dfc87d9`. CI pending; no device verification yet.


## Grade semester boundary from Librus class metadata

- The authenticated `GET /Classes` response is parsed and encrypted-cached as `LibrusClassMetadata.fields`. The current class object includes the documented `BeginSchoolYear`, `EndFirstSemester`, and `EndSchoolYear` date fields.
- The Grades > Periods view uses `EndFirstSemester` for grades with a valid grade date inside the current school year. The boundary date belongs to the first semester; later dates belong to the second.
- If class metadata, the boundary, or the grade's own date is missing/invalid, or a grade date is outside the current school year, the UI preserves the semester label attached to that grade by Librus. It never substitutes a generic Polish school-calendar date.
- Both Polish and Ukrainian labels are localized. This affects presentation only; no extra Librus requests were introduced because the existing class metadata cache is reused.
- Source evidence (unofficial independent API references, not official Librus contracts): https://github.com/MichalZaniewicz/librus-synergia/blob/main/docs/endpoints.md#identity-and-school documents `Classes` with `EndFirstSemester` and marks it confirmed against a real account; https://github.com/0x113/librus-api-go documents `ClassDetails.EndFirstSemester` in its `GetUserClass()` example.
- Implementation commits: `abebe52c0f70a7b12eefabe9db81022f5c44a354`, `fc4ea860015d9795f44374a997fc1eacf57ebbe3`, `1ac5f4163bfeef738549dc6df7acb952149e446f`, `414c780e7da3ec4ec481d2dad85e9e78b4b561aa`, `ac6970efd4db653ea0896abd9215337abf138a05`, `379af997cff9151f92c1f8b39411e39883b1872c`.
- Test commits: `b9336dcb4745ed11523d2ed99ecd730223d046f9`, `3e47e6140fce9b04dd99466838b5d9d1059f261b`, `97fd704c4bb49b116e74a3265e43d1ce2d1ffc65`.
- CI for the final source state and documentation is pending. No release or real-device verification has been performed.


### 2026-12-09 — Separate point-grade averages in Periods

- Root cause: Grades > Periods calculated only ordinary weighted 1–6 grades, while the grade list also contains point-grade records with Librus-provided percentage metadata. This made a subject with point grades appear to have only its single ordinary grade average.
- The view now displays the ordinary weighted average with a / 6 marker and the arithmetic mean of valid point-grade percentages with a % marker. Their counts remain separate; the scales are never combined. Point values without validated percentage metadata are not inferred from their displayed text.
- Added calculator regression tests for mixed standard/point records, the separate percentage mean, and missing percentage metadata. Updated Polish/Ukrainian labels and grade/architecture documentation.
- Implementation commit: `6dada2ec5039954e639477332a3cdd47a450ecac`. CI status: pending at documentation update. No real-device verification of this change yet.


### 2026-12-09 More screen redesign

- Reworked the `Więcej` / `Ще` destination into a clearer page hierarchy: page heading and description, a prominent synchronization panel with expandable per-module refresh timestamps/actions, separate appearance and language panels, and a compact app-information panel.
- Existing actions and state are preserved: full Librus sync, per-module refresh for Profile/Class/Timetable/Grades/Tasks, diagnostics, dark/light theme, child accent color, Polish/Ukrainian language, and project link. No mailbox/authentication behavior was changed.
- Added localized page description in Polish and Ukrainian.
- UI implementation commit: `1396edc86a670da5c3f7a15b2d0f28b31513738f`; localization commits: `c5e49053f301bd2430eba9abd22bf3413c4dad61`, `7ad37040062e514fa7748006fbf2d279d09427a1`.
- Android CI for the final localization commit: run `48280027066`, pending at the time of this documentation update. No real-device visual test has been performed yet.


### Share app QR code

- The More/Settings page can show a locally generated QR code for the public releases repository's `/releases/latest` URL and share that same URL through Android's system Sharesheet.
- Keep the URL version-independent so existing QR codes continue to lead to the newest published release.
- QR generation is on-device; do not use hosted QR generation services.


## Grade scale and average rules (2026-12-09)

- Ordinary numeric grades are on the 0–100 scale. Current per-subject averages must preserve that scale and be displayed as a value out of 100; do not convert them to 1–6.
- Semester/year grades use the separate 0–6 scale. They are final/report values, not ordinary grades to mix into the current 0–100 average.
- Categories such as `przewidywana śródroczna` and `przewidywana roczna` are teacher forecasts, not final grades. Preserve them in the grade list, but exclude them from current averages.
- A grade contributes to the average only when Librus explicitly marks `CountToTheAverage` / `Licz do średniej` as active. When the flag cannot be established from the grade or category metadata, do not assume that it is active.
- Use Librus-provided per-subject averages when a usable response is available. Otherwise calculate locally using category weights, separately by subject and Librus semester.
- Keep point-grade percentages separate from standard grades. Never invent a conversion between the 0–100 and 0–6 scales. Symbolic, text, descriptive, and behaviour grades are not numeric inputs to the ordinary average.
- These rules are evolving project requirements; incorporate later user clarifications rather than treating this section as immutable.


## AutoSync implementation rules

- AutoSync is timestamp-driven, not timer-driven. Never add periodic WorkManager work, countdown timers, or background polling for Librus.
- Read and render the active account's local cache before any automatic network sync.
- On initial startup, run the due check only after local restore/cache load. Recheck on Activity foreground resume and after switching accounts, once the selected account's cache is loaded.
- Automatic sync and the user-facing «Оновити зараз» command target only the currently active account and use the same full-sync coordinator. Manual refresh must not iterate through all registered accounts.
- «Оновити зараз» is the single user-facing manual refresh action for the whole app. Do not expose separate refresh actions for Mail, Grades, Homework, Timetable, Profile, or Class.
- Existing per-module refresh controls were test-only diagnostics. Do not develop them as product features; after auditing all call sites, remove their UI and callbacks if they have no remaining internal use. Do not delete repository methods until their other consumers have been checked.
- Preserve timetable week navigation. When the selected week is not cached, load it automatically through the account-scoped lock; do not expose a separate timetable refresh button. This is data loading for navigation, not a module refresh action.
- Use one account-scoped coordinator/lock for full automatic and manual refresh and any remaining data-loading entry point that can overlap it. Coalesce overlapping requests and recheck active account/freshness after acquiring the lock.
- The shared freshness threshold is 30 minutes. Store successful full-sync time and retry-attempt time in the encrypted account-scoped cache. Failed/partial sync must not advance the successful timestamp; retry cooldown is timestamp-based and must not schedule work.
- Keep cached UI visible during refresh. Do not clear cache on offline, auth, or partial failures. Do not change mailbox auth/recovery as part of AutoSync orchestration.
- The coordinated refresh cycle updates the six dashboard modules and stale Inbox/Sent summary lists. The persisted `last_full_sync` marker still specifically means the six dashboard modules succeeded; Inbox/Sent retain their own cache timestamps and retry state. Do not conflate these completion markers.

- After the dashboard refresh succeeds, the coordinator refreshes Inbox/Sent lists when their account-scoped cache timestamps are at least 30 minutes old. If the dashboard is still fresh, it may refresh only stale mailbox lists within the same coordinator. Keep message bodies/details and attachments on-demand.
- Use a separate account-scoped mailbox attempt timestamp and retry cooldown; mailbox failures must not invalidate a successful dashboard full-sync timestamp or erase cached messages. The shared operation request tracker must include mailbox transport attempts.
- When a successful full dashboard sync is still fresh, do not repeat the five mailbox module-bootstrap GETs. The actual Inbox/Sent API response remains the proof of mailbox access.

### AutoSync mailbox UI refresh

- After an automatic mailbox Inbox/Sent refresh, the currently open mailbox screen must reload the selected folder from the account-scoped local cache. Do not issue a second network request just to update the visible list.
- MainActivity increments a mailbox cache revision after the active account's AutoSync attempt; SchoolDashboardContent passes it to MailboxContent, which reloads the selected folder cache when the revision changes.
- This UI propagation change passed GitHub Actions run 48356217840 (build + unit tests, commit 7f898487e8a8181a2704baabcf3f86fe19ac38e4). No real-device verification has been performed yet.

### AutoSync network request accounting and directory reuse

- Each `refreshAccountData` operation gets a temporary shared executor for its account. Across the dashboard repositories, successful JSON GET responses for the exact query-free `Subjects` and `Users` URLs are reused within that operation only.
- Never cache directory errors, non-JSON responses, empty bodies, or URLs with query parameters. Never persist these responses or share them across accounts/sync operations.
- The account transport records request attempts, including manually followed redirect hops, plus received HTTP status codes. Metrics are emitted as `sync-network` entries under Android Logcat tag `LibrusSyncNetwork` and the existing diagnostics ring buffer. Endpoint labels are allowlisted to avoid logging arbitrary path identifiers.
- The metric covers account-transport requests made during dashboard refresh, including session transport calls on the same sync thread. The mailbox client's separate transport is not included.
- On a successful full sync, current repository call paths imply up to four duplicate directory requests avoided: two repeated `Subjects` requests and two repeated `Users` requests. This is a code-path expectation, not a measured on-device result; validate using `directoryCacheHits` and `dataHttpRequests`.

### On-device request-cache measurement (2026-12-09)

- A complete device sync reported `dataHttpRequests=26` and `directoryCacheHits=4`. This confirms all four expected repeated directory lookups were served from the per-sync cache: two `Subjects` and two `Users` hits.
- The same run reported `endpoints=Categories:3,Classes:1,Classrooms:1,Grades:1,HomeWorkAssignments:1,HomeWorks:1,Me:2,SchoolNotices:1,Subjects:1,Substitutions:3,Timetables:1,Users:1,other:9` and `responseStatuses=200:24,403:2`.
- The first shorter sample (`dataHttpRequests=10`, `directoryCacheHits=0`) is a separate/incomplete cycle and is not combined with the full-sync sample.
- Endpoint and status counts are aggregated independently, so the two 403 responses cannot be attributed to specific endpoints. No endpoint behavior or substitution fallback was changed based on an unproven attribution.
- The temporary copyable diagnostics card and its UI/state plumbing were removed after collection. The privacy-safe aggregate remains available in Logcat and the existing diagnostics ring buffer for internal troubleshooting.


## AutoSync: timestamp ownership and mailbox-refresh regression guard (2026-12-09)

- The 30-minute AutoSync policy is timestamp-driven. Do not add timers, periodic WorkManager jobs, or background polling.
- Keep timestamp semantics accurate: per-module timestamps advance only when that module's data was actually refreshed successfully; global `last_full_sync` advances only after every required dashboard module succeeds. The entry point that initiated the work does not matter.
- User-reported device observation: dashboard/settings timestamps appeared older than one hour; after manually refreshing the mailbox, the Settings timestamps appeared current. The exact call chain and timestamp writes were not captured, so this is an unresolved observation, not proof that mailbox refresh re-fetched dashboard data.
- Do not impose mailbox/dashboard isolation as an architectural rule. A mailbox-triggered path may legitimately refresh dashboard modules, and a shared minimal request sequence may be more efficient. Investigate actual requests, response reuse, and resulting cached data before choosing orchestration.
- Trace the manual mailbox refresh call chain and all writers/readers of `last_full_sync` and per-module timestamps. Add privacy-safe operation correlation if needed; never log tokens, cookies, message content, or personal data.
- Reproduce with before/after timestamps and verify actual data changes separately for Profile/Class, Timetable, Grades, Tasks, Inbox, and Sent. Preserve mailbox auth/recovery unless a separately demonstrated defect requires changes.
- Acceptance: after a stale interval, the selected automatic/manual path refreshes all required data with the minimum measured requests, avoids duplicate work, preserves cache on failures, and records truthful per-module/global timestamps. Mailbox and dashboard work may be coordinated or separate according to measured efficiency and reliability.


## Shared synchronization coordinator — audit finding (2026-12-09)

- The architecture target is one account-scoped synchronization coordinator for every refresh entry point, not a mailbox-centered design and not artificially isolated module refreshes.
- Current verified entry points are not fully unified: AutoSync uses `refreshActiveAccountIfDue`; manual full sync uses `refreshAllRegisteredAccounts`; one-module and timetable-week refreshes call `refreshAccountData` independently; MailboxContent calls Inbox/Sent loaders directly.
- `withSyncRequestCache` and its request tracker exist only for one `refreshAccountData` invocation. Mailbox transport is outside that scope. Do not claim cross-entry-point response reuse.
- Mailbox client locking serializes mailbox-client calls only; it does not coordinate with the account sync lock. Route mailbox list refresh through the shared account coordinator before changing concurrency behavior.
- The current `last_full_sync` marker means six dashboard modules succeeded (Profile, Class, Timetable, Grades, Homework, School Notices). Inbox/Sent are refreshed afterward by AutoSync and their failures do not invalidate that dashboard marker. Keep this distinction explicit until a tested product-level definition decides whether a separate app-wide completion marker is needed.
- The next refactor must accept requested work/modules from every entry point, coalesce overlapping work for the same account, reuse only verified same-account/same-session responses, and update each module timestamp only after its data is actually refreshed.
- Preserve active-account-only automatic sync, 30-minute timestamp freshness, retry cooldown, cache-first UI, offline cache, and no timer/periodic worker/background polling.
- Before implementation, add characterization tests for all current entry points, lock contention, overlapping requests, response reuse, partial failures, and timestamp ownership. Measure HTTP attempts, useful responses, duplicate requests, and resulting cache completeness.
- Do not use the mailbox as the canonical trigger by default. The best trigger is whichever entry point requests stale data; the shared coordinator decides the minimum reliable work.
- Audit status: source files `AppContainer.kt`, `MainActivity.kt`, `SchoolDashboardContent.kt`, and `MailboxContent.kt` were read on main. This is a documentation-only audit; no application code, build, tests, CI, or device behavior changed/was verified.


## Unified manual refresh policy (2026-12-09)

- «Оновити зараз» remains as an emergency/manual fallback and invokes the exact same full-sync coordinator as AutoSync, for the active account only.
- There are not five independent user-facing refresh functions. Mail, Grades, Homework, Timetable, Profile/Class and other required data belong to one coordinated full refresh.
- Do not use `refreshAllRegisteredAccounts()` for the manual command.
- Per-module refresh controls were test-only. Remove their UI/callbacks after call-site audit when no longer needed; retain low-level repository methods only where internal consumers require them.
- Keep loading a different timetable week for navigation when that week is not cached. This is not a module refresh action.


## Unified synchronization coordinator implementation (2026-12-09)

- `refreshActiveAccountIfDue()` and `refreshActiveAccountNow()` must delegate to the same account-scoped coordinator. The manual command is force-full for the active account only; it must not iterate through registered accounts.
- Hold the per-account lock across dashboard modules and Inbox/Sent list refresh. Recheck that the account is still active after acquiring the lock.
- The outer operation owns one request-cache executor and request tracker across session preparation, all six dashboard modules, and Inbox/Sent lists. Nested `refreshAccountData()` calls must reuse the existing context rather than opening a second tracker/cache.
- Account transport callbacks for mailbox requests must report into the same active operation tracker. Keep message bodies, attachments, recipients, and send/reply actions on-demand rather than loading them during full sync.
- A successful `last_full_sync` still means all six dashboard modules succeeded. Mailbox list timestamps advance only on successful list responses; mailbox failures do not erase cached lists or rewrite the dashboard marker.
- Keep one visible manual action, «Оновити зараз». Do not reintroduce per-module refresh buttons, mailbox-only refresh buttons, or callbacks. Opening a stale Inbox/Sent folder must route through the same coordinator and then render the resulting cache.
- Timetable week navigation is a separate data-demand operation, not a module refresh feature; keep it under the same per-account lock so it cannot overlap a full sync.
- When changing coordinator behavior, add tests for active-account isolation, lock contention/single-flight, forced manual refresh, mailbox success/failure timestamps, and shared request tracking before claiming the full cycle is verified.


## Retained synchronization and network diagnostics

- Network/HTTP and synchronization diagnostics are currently hidden from the Settings UI. Do not render the diagnostics panel or ring-buffer history in the normal interface unless the user explicitly asks to restore it.
- Do not delete the diagnostic collection, `LibrusMailboxRingBuffer`, structured sync diagnostic models, or `SyncDiagnosticsCard`; retain them for possible future investigation/reactivation.
- Keep diagnostic data privacy-safe: never log cookie values, access/refresh tokens, response bodies, message contents, or personal identifiers.
- This UI hiding does not affect the separate user-triggered Frekwencja justification diagnostic copy action.


## Release 0.1.103 preparation (2026-12-11)

- Target production release: `versionName 0.1.103`, `versionCode 105`, tag `v0.1.103`, title `MojaSzkola 0.1.103`.
- Previous public release verified in `servitantgit/MojaSzkola-releases`: `v0.1.102`. The current source version was still `0.1.102` / code `104`; this release increments both.
- Source branch: `main`; feature/source SHA: `796071d2a7ed139274351f329f78ec3e528bd04a`.
- Source CI: Android workflow #1464, run ID `48586335146`, completed successfully for that exact source SHA. It ran the debug build and unit tests.
- Included work since 0.1.102: account-operation Categories response reuse, dashboard/mailbox network metric separation, nested endpoint classification, privacy-safe substitution attempt diagnostics, and skipping the redundant weekly substitutions request after an unfiltered HTTP 403 while retaining calendar fallback.
- Relevant implementation/test commits include `79a5ea5c759fd78d655173870e975cec785b7b24`, `3d483340df21f917d1fe8f9eecfec205b3bbfe10`, and `796071d2a7ed139274351f329f78ec3e528bd04a`.
- Changelog and Gradle version metadata have been updated. Publication status: pending. Do not mark this release published until the release workflow, signature verification, public release record, APK, and SHA-256 asset are all verified.


### 2026-12-11 request diagnostics release record

- Source commit: `7b171a9f591b743889397ded818336c86bb838da` on `main`.
- CI workflow #1472 (run `48787701381`) completed successfully, including the Android debug build and unit tests.
- Network diagnostics now split endpoint HTTP statuses by Dashboard and Mailbox traffic source, classify OAuth authorization and known Librus host roots, and group remaining unknown paths by host without logging full URLs or sensitive values.
- Regression tests cover the source-specific endpoint status maps and safe endpoint labels.
- No real-device verification of this diagnostic format has been performed yet. The next device log is required to attribute the previous `SessionRefresh:401` responses to a traffic source.
- Release preparation: `0.1.104`, versionCode `106`, tag `v0.1.104`; source branch `main`; release publication pending.


### Release 0.1.104 preparation

- Version: `0.1.104`; versionCode: `106`.
- Source branch: `main`; release tag: `v0.1.104`; target repository: `servitantgit/MojaSkola-releases`.
- Diagnostic source commit: `7b171a9f591b743889397ded818336c86bb838da`; CI workflow #1472 / run `48787701381` succeeded.
- Release workflow is responsible for a fresh `assembleDebug testDebugUnitTest`, signed `assembleRelease`, signature verification, SHA-256 generation, and publication to the public releases repository. Publication is not confirmed until that workflow succeeds and the public release assets are verified.


### Release 0.1.108 preparation (2026-12-11)

- Target version: `0.1.108`, `versionCode 110`, tag `v0.1.108`; source branch `main`; target release repository `servitantgit/MojaSzkola-releases`.
- Inbox-list fallback now skips automatic saved-credential reauthentication after `/Messages` returns HTTP 401 and continues to the existing HTML fallback. The behavior is limited to this Inbox-list call; other API calls retain their prior recovery behavior.
- Source implementation commit: `44906e883c73d8830256ef05fe066eb83ab6ced2`. Regression test commit: `59e5d988c8a29da00487470d80b5b9fa22b0aeb1`; test path-matching correction: `8ba786c4f13f71ae85d5d387efc4c572a4596f87`.
- GitHub Actions run `48881769082` completed successfully: debug build and unit tests passed. The test verifies `NO_MODULE -> /Messages 401 -> HTML Inbox success`, with no password reauthentication.
- No real-device verification of this optimization has been performed. Publication is pending until the signed release workflow succeeds and the public release page, APK, and SHA-256 asset are verified.


### Inbox HTML access-denied recovery (2026-12-11)

- If the primary Inbox HTML page /wiadomosci/5 returns HTTP 401/403, login HTML, or access-denied HTML, use the existing bounded recoverSynergiaAccess() flow once and retry that page once.
- If recovery fails or the retry is still denied/empty, continue to the existing /wiadomosci fallback. Never loop recovery.
- Preserve the separate /Messages Inbox API 401 behavior: it must not trigger automatic saved-credential reauthentication; it proceeds to HTML fallback.
- Do not change Sent, message details, SPA mailbox flow, bootstrap, cookie handoff, redirects, or successful-primary HTML optimization as part of this fix.
- Required regression coverage: recovery succeeds; recovery retry remains denied and second HTML page is used; no unbounded retry. Require green Android build/unit-test CI before release.


### Release 0.1.109 preparation (2026-12-11)

- Target version: `0.1.109`, `versionCode 111`, tag `v0.1.109`; source branch `main`; target release repository `servitantgit/MojaSkola-releases`.
- Includes bounded recovery for denied Inbox HTML: one existing Synergia recovery attempt followed by one retry of `/wiadomosci/5`, then the existing `/wiadomosci` fallback if still denied or empty.
- Regression tests cover successful recovery and retry exhaustion with fallback. Android CI run `48885214725` completed successfully for source commit `2a70a5068497b422934bd6d4da37c80dd40411c` before the version-only release preparation commit.
- Release workflow must run a fresh debug build and unit tests, create the signed release APK with the configured permanent signing key, verify the signature, calculate SHA-256, and publish the official release. Publication is not confirmed until the workflow succeeds and the public release assets are verified.
- Real-device verification remains pending; do not infer live Inbox recovery from unit tests.

### Gateway /Messages API — deferred (2026-12-12)

- Gateway API 2.0 /Messages and /Messages/{id} have been removed from the active Inbox/detail request chain after repeated device HTTP 401 responses and unnecessary extra requests.
- Keep the Synergia Gateway API root and its separate authentication/bootstrap endpoints where still used; this removal applies only to mailbox message list/detail routes.
- Retain the request history and external SDK/OpenAPI findings in docs/MAILBOX_HISTORY_AND_FAILURES.md. Do not reintroduce the message routes without a concrete new request/authentication hypothesis and bounded regression tests.
- Do not alter the working messages-domain API, HTML Inbox/Sent fallback, shared OAuth/session handling, or account cache as part of this decision.


## External Librus protocol research

Before changing login, cookie handling, mailbox bootstrap, messages-domain transport, or recovery, read `docs/LIBRUS_PROTOCOL_RESEARCH.md` in addition to `docs/MAILBOX_HISTORY_AND_FAILURES.md`. The research document compares current independent implementations with the actual Kotlin code and defines privacy-safe device diagnostics. Do not copy code from the AGPL-3.0 `librus_pyapi` project into this repository. Preserve the working HTML Inbox/Sent fallback. Gateway API 2.0 `/Messages` and `/Messages/{id}` are retired from active code; any future reintroduction requires new evidence and focused regression tests.


## Mailbox transport decision — HTML-only (2026-12-12)

The current implementation uses the verified Synergia HTML routes only for mailbox list/detail traffic. Read `docs/MAILBOX_HISTORY_AND_FAILURES.md` before any mailbox protocol change.

- Inbox: `/wiadomosci/5` primary; `/wiadomosci` only as fallback.
- Sent list: `/wiadomosci/6`.
- Inbox/Sent details: `/wiadomosci/1/5/{id}` and `/wiadomosci/1/6/{id}`.
- Do not call the separate `wiadomosci.librus.pl/api/...` JSON API, `/wiadomosci2`, `/wiadomosci3`, SPA mailbox path, `Auth/AutoLoginToken`, Messages-host cookie-copy/handoff, `/nowy/inbox`, or the deleted `LibrusMailboxAccessBootstrapper`. These paths produced login/portal redirects or module-unavailable responses in real-device diagnostics and were removed to stop repeated unsuccessful traffic.
- Do not call Gateway API 2.0 `/Messages` or `/Messages/{id}`; these were separately retired after repeated 401 responses.
- Keep the second Inbox HTML route as a fallback. Do not remove it merely because the sampled IDs matched the primary route; do not call it after a successful primary response.
- Keep HTML message details, Sent HTML list, and existing Synergia recipient/compose/reply paths.
- Keep shared OAuth/session refresh only for bounded recovery after an actual denied Synergia HTML/compose request. Do not run mailbox bootstrap or routine preflight requests.
- Gateway `/Me` and `/Classes` may still be used by recipient lookup when class IDs are missing; they are not mailbox message-list/detail endpoints. Do not add `Auth/TokenInfo` or `Auth/UserInfo` as mailbox preflight.
- Reopen a retired route only with a new real-device trace showing valid parseable JSON list and detail responses, no login/portal redirect, and the correct Messages-host cookies attached. External SDK documentation or HTTP 200 alone is insufficient.
- Add request-absence tests for retired endpoints and keep Inbox primary/fallback, Sent list, both detail routes, and compose/reply regression tests. Run full unit tests and Android build before claiming success. Do not create a release unless explicitly requested.


### Release 0.1.113 preparation (2026-12-12)

- Target: `versionName 0.1.113`, `versionCode 115`, tag `v0.1.113`, title `MojaSzkola 0.1.113`.
- Previous public production release verified in `servitantgit/MojaSkola-releases`: `v0.1.112`; current source version before preparation was `0.1.112` / code `114`.
- Source branch: `main`; feature/source SHA: `187481d081ce0f32d664751b806a4c093d20c070`.
- Source CI: Android workflow #1565, run ID `48914872039`, completed successfully for that exact feature/source SHA. `assembleDebug` and `testDebugUnitTest` passed.
- Included changes: replace the bottom-navigation More destination with Frekwencja, move Settings to the top-bar gear beside the language selector, and add Polish/Ukrainian labels plus the initial Frekwencja placeholder screen.
- Attendance retrieval, summaries, history, account-scoped cache, and shared-sync integration are not implemented in this release. The UI explicitly remains a placeholder pending live Librus endpoint verification; do not describe attendance as a completed data feature.
- Version preparation commit: `d7772d13695c1b786d833ebb69984dda1586d595`; changelog commit: `dd9b59742c82342ea70f389d94207a50a85534ea`.
- Publication status: published on 2026-12-12 at https://github.com/servitantgit/MojaSzkola-releases/releases/tag/v0.1.113. Verified assets: `mojaszkola-0.1.113.apk` and `mojaszkola-0.1.113.apk.sha256`. Workflow #1566 (run ID `48915356620`) completed successfully.


## Frekwencja implementation and real-account gate (2026-12-12)

- The source implementation is on `main`: `LibrusAttendanceRepository` reads `Attendances`, `Attendances/Types`, `Lessons`, `Subjects`, and the optional `Justifications` feed.
- The attendance snapshot is stored in the encrypted account-scoped module cache and is part of the shared full-sync coordinator. The Frekwencja screen reads cached data; it does not initiate hidden network requests.
- School-defined attendance types are resolved from `Attendances/Types`; never hard-code type IDs. Unknown types remain unclassified.
- Type metadata is reused for 24 hours. Lesson-to-subject mappings are reused from the cached attendance snapshot; only unseen lesson IDs trigger the Lessons/Subjects directory lookup.
- Justifications are optional and displayed separately. The app does not submit justifications; the Synergia endpoint is read-only.
- Never calculate attendance percentages from attendance records alone. Librus may omit entire subjects when teachers do not record marks.
- Routine diagnostics must report endpoint names, HTTP statuses, and aggregate record counts only. The Frekwencja screen may provide an explicit user-triggered local copy action for justification investigation; it may include attendance dates, lesson numbers, type labels, justification periods/status/counts, and sanitized raw date/number lesson fields only. Never include student names, school names, account IDs, record IDs, cookies, credentials, or parent justification text. Do not write this content to logs or transmit it automatically.
- Source-level CI must pass before creating a signed candidate. Real-account validation is still required for endpoint statuses, root keys, record counts, type mapping, Lessons resolution, and Justifications availability. Do not publish a production release until the user confirms the signed candidate works on the real Librus account.
- Candidate #1583 (`0.1.114-rc.1`, code 116) passed Android apksigner v2 verification and signer comparison, but has been superseded after the user requested UI refinements and reported that late marks were not apparent. Do not install it as the final attendance test candidate.
- New candidate target: `0.1.114-rc.2`, `versionCode 117`. Changes: absence counter toggles an absence-only filter; both filtered and full attendance histories are grouped by date; late marks are counted separately from other presence-kind marks using Librus's Polish `Spóźnienie` label. Tests must pass before issuing a new signed candidate. The summary also keeps the unknown-type count visible.
- Because candidate code 117 is now reserved, production `0.1.114` must use `versionCode 118` after real-account validation.


### Attendance filters and production release 0.1.114 (2026-12-12)

- Attendance summary counters are interactive independent filters: tap absence count to show only records with `IsPresenceKind=false`; tap lateness count to show only records whose Polish type label begins with `Spóźn` or `Spozn`; tap the active counter again to restore all records.
- Full history and both filtered views remain grouped by date. Empty filtered views have their own localized messages.
- Filter logic lives in `AttendanceFilter.kt`; regression tests are in `AttendanceFilterTest.kt` and cover all/absence/late selection plus accented and unaccented Polish labels.
- Production version metadata: `0.1.114`, `versionCode 118`, tag `v0.1.114`; candidate code 117 remains reserved.
- The user explicitly instructed that production publication should follow green CI tests for this change. The release workflow must run debug build, all unit tests, signed release build, APK v2/v3 signature verification, signer-certificate match against the latest public APK, SHA-256 generation, and publication to `servitantgit/MojaSzkola-releases`.
- Do not claim publication until the workflow succeeds and the public release page plus APK and SHA-256 assets are verified.
- Release workflow order is mandatory: debug build and all unit tests first, then signed release APK, signature and certificate checks, checksum, and only then publication.


## Automatic synchronization trigger

- The active account's shared 30-minute freshness coordinator must be checked after local session restoration and whenever the app resumes.
- Also check freshness on every dashboard tab change. This is a trigger only: it must call the existing `refreshActiveAccountIfDue` path and must not force a network request when the last successful full sync is still fresh.
- This behavior must work with a single account; do not rely on account switching as an autosync trigger.
- Keep cache-first rendering. Never clear visible cached data while a due sync runs or when it fails.

### Attendance justification diagnostics candidate 0.1.115-rc.2

- Candidate version: 0.1.115-rc.2, versionCode 120; source branch remains main.
- The Frekwencja screen has an explicit copy action. It compares raw Librus Justifications item/lesson counts with parsed item/lesson counts, including HTTP status and content type.
- The diagnostic includes attendance dates, lesson numbers, type labels, justification periods/status/counts, and sanitized raw lesson date/number values. It excludes names, school/account/record identifiers, credentials, cookies, and parent text. It is generated only after the user taps Copy; it is not logged or sent automatically.
- A focused repository test covers a malformed raw lesson that remains visible in raw counts but is rejected by the parser.
- CI must pass before installing the signed candidate. The user should copy the diagnostic from the real account and return it for analysis. Do not publish a stable release before investigating the discrepancy and receiving real-account confirmation.


## Frekwencja tabs and compact primary navigation

- Keep Frekwencja as one of the six primary destinations. Inside it, use four mutually exclusive tabs: All, Absences, Late, and Justifications. Never render the attendance history and Justifications list simultaneously.
- The total-record, absence, and late summary cards navigate to the corresponding attendance tab. Preserve the four equal-height summary cards.
- The Justifications tab contains only justification requests and the explicit copy-diagnostic action. Show individual lesson dates/numbers only when Librus supplies them; otherwise show a localized missing-details note. Do not infer lesson coverage from a date range and do not present `justifiedAbsences` as a reliable lesson count.
- Keep the bottom navigation at six destinations. All six icons remain visible; only the selected destination shows its text label. Preserve destination indices and accessibility content descriptions.
- The next production version is `0.1.117`, `versionCode 122`. Use the normal signed stable release workflow only after all CI tests pass. No RC, beta, candidate APK, or manual sideloading.

### Release 0.1.118 published (2026-12-12)
- Target: versionName 0.1.118, versionCode 123, tag v0.1.118; source branch main; release repository servitantgit/MojaSkola-releases.
- Previous latest stable release was v0.1.117. Confirmed v0.1.118 was unused before publishing.
- UI implementation commit: 2132f6b4a5356974d66ebb7bd6d4bc9c4ce7e106. Documentation commits: 5b5d33ac42f39a91dfa6cf6cd34980956b7cc790 and 7407cc8eb65f9ceacaf65c7302d1c3bdf9afac7e. Version bump commit: a6d67cd711567e773ae44c878618dfef6fcd4155.
- Feature/source CI #1639 (run ID 48973921476, feature commit 2132f6b4a5356974d66ebb7bd6d4bc9c4ce7e106) passed debug build and unit tests. Version-bump CI #1642 (run ID 48974508906, version commit a6d67cd711567e773ae44c878618dfef6fcd4155) also passed debug build and unit tests.
- Release trigger commit on main: 3dfd4f3cb6434b97ba2aba71bff3f78a2091197a, message "Record and trigger stable release 0.1.118 [publish-release]".
- Stable release workflow #1643, run ID 48974612245, head SHA 3dfd4f3cb6434b97ba2aba71bff3f78a2091197a, completed with conclusion success. Determine release metadata, Prepare release signing key, Build debug APK and run unit tests, Build signed release APK, Verify signed release APK (including v2/v3 signature and signer match), Verify public releases repository credential, and Publish GitHub Release all succeeded.
- Verified public release: https://github.com/servitantgit/MojaSkola-releases/releases/tag/v0.1.118. Title "MojaSzkola 0.1.118"; tag v0.1.118; draft=false; prerelease=false.
- Verified production assets: mojaszkola-0.1.118.apk (SHA-256 ccd00e9048a033049f16df5f7dffd6639069b82b96f0fe4c927ae344b465af59) and mojaszkola-0.1.118.apk.sha256. Both are uploaded assets on the public release. The workflow verified the checksum file against the built APK before publishing.
- The release is available through the in-app updater. Real-device visual verification of the compact bottom filter layout remains pending; no device screenshot/test was performed as part of this release.


### Release 0.1.117 published (2026-12-12)
- Target: versionName 0.1.117, versionCode 122, tag v0.1.117; source branch main; release repository servitantgit/MojaSkola-releases.
- Feature commits: c0339d4a2e952566c01366b693a52e7777daba72 (Frekwencja tabs), b9113429f0c22e8d78268d25d33fd3f3bee4afbd (active-only bottom-navigation labels), fd36184181dbf1bf7b6e9156ed874aa4bc56fd78 (Ukrainian localization), 9f294d7521a9afd2858bd5664a2e6b6891145a28 (Polish localization), 7bbd17a7a2209ef4a0c28198ed66fbc42a240186 (version bump).
- Source Android CI #1637 (run ID 48936496475) passed build and unit tests, but skipped release publication because it lacked the [publish-release] marker.
- Stable release workflow #1638 (run ID 48936858253), triggered from main by commit 906a603c8e143b515c529a840247407e1c24d1a0, completed successfully. Debug build/unit tests, signed release APK assembly, signature verification, signer comparison, public release credential verification, and Publish GitHub Release all passed.
- Verified public release: https://github.com/servitantgit/MojaSkola-releases/releases/tag/v0.1.117. It is not a prerelease and contains mojaszkola-0.1.117.apk and mojaszkola-0.1.117.apk.sha256. APK SHA-256 reported by GitHub: 758ee0adb537feb2b0ebd9ec4f0ef10cf1c7657265185fbfa322c0c60c5d7990.


### 2026-12-12 shared bottom filter navigation

- User-requested UI adjustment implemented on main in commit 2132f6b4a5356974d66ebb7bd6d4bc9c4ce7e106.
- A shared MojaSzkolaFilterBar is shown in the Scaffold bottom bar above primary navigation for Tasks and Frekwencja. It uses smaller label typography, reduced horizontal padding, and tighter chip spacing.
- Frekwencja tabs are no longer in the scrolling page body. Their selected index is held by the dashboard and reset when the active account changes. Summary-card tap behavior and the underlying attendance filters are unchanged.
- Tasks and Frekwencja now use the same component and presentation. No data, sync, mailbox, or Librus protocol behavior changed.
- CI workflow #1639, run ID 48973921476, completed successfully; Build debug APK and run unit tests passed. Release/signing steps were skipped because this UI change did not request a release. No real-device visual check or release has been performed.


## Tasks: Sprawdziany and Kartkówki separation (2026-12-12)

- The Tasks bottom filter now has four tabs: Homework, Sprawdziany, Kartkówki, and Notices. It uses the existing shared compact bottom filter bar; the six primary navigation destinations are unchanged.
- Homework remains sourced from HomeWorkAssignments. The separate HomeWorks agenda resolves Category references through HomeWorks/Categories. Classification is based on the resolved Librus category name, not assignment text or date: names containing "kartkow" map to kind "kartkowka"; Sprawdzian, egzamin, dyktando, and the exact category "test" map to kind "sprawdzian". Other lesson-bound agenda records retain the previous Homework classification; unrelated events without a lesson number remain excluded.
- No endpoint, network request, cache namespace, sync trigger, or account behavior was added. Existing cache entries with legacy kind "exam" remain visible in Sprawdziany until refreshed.
- Both assessment tabs preserve nearest/farthest sorting and collapsed past items. Home daily summary and timetable lesson indicators include both assessment kinds.
- Polish and Ukrainian labels were added. Parser and presentation tests cover category-driven classification, distinct tabs, and legacy cache compatibility.
- Source commits: parser 286d7a0a1c753412e4c9e028bb53e545dc628c36 and 9bc11a2e0aa91cbb5ca24179dab5c0f85dbe0df8; presentation helpers e5bd48f1b33d28d7054601327c17570b881971ad; Tasks screen 6042618c407c5c7211e7c193299a5988e7d01017 and a4d7ca3df954b6da89eaf121145a8a654547f407; bottom tabs acd0aea75736b33380343dbc3828a67854ff7435; Polish/Ukrainian resources 01056718bd5723d9fe23f0a27b6c263efa9c92c9 / 29fc03168579302ad379a784357aae9646675bad; tests a223543e6e06e609c87f0c1ead97b80f72186691, eb2acf78e211b6f97ce907b5b0cb344f54a72328, and 9309a29bf03d763dc30a301b1f8df930429c672c.
- Android CI workflow #1655 (run ID 49001311669) for the final source commit a4d7ca3df954b6da89eaf121145a8a654547f407 completed all jobs successfully. The Build debug APK and run unit tests step passed, including the full unit-test suite. Earlier failures were intermediate commits before both localized resources and the final test assertions/imports had landed; they are superseded by this successful complete-source run. Real-device verification: pending.


### Release 0.1.119 preparation (2026-12-12)

- Target: versionName 0.1.119, versionCode 124, tag v0.1.119, title MojaSzkola 0.1.119; source branch main; public release repository servitantgit/MojaSkola-releases.
- Previous production release verified: v0.1.118, versionCode 123. Target tag v0.1.119 was checked and is not present in the source tags or public releases repository.
- Includes the Tasks split into Homework, Sprawdziany, Kartkówki, and Notices. Category resolution uses Librus HomeWorks/Categories; old cached kind exam remains under Sprawdziany. No sync, cache namespace, or protocol endpoint changes.
- Feature source commit: a4d7ca3df954b6da89eaf121145a8a654547f407. Android CI #1655 (run ID 49001311669) passed for that exact commit, including assembleDebug and testDebugUnitTest.
- Version bump and changelog are being prepared for the stable signed production release. Publication remains pending until the release workflow and public APK/SHA-256 assets are verified.
- Real-device visual and live-account verification remains pending; CI is synthetic verification only.

- Stable release trigger: the following main-branch documentation commit carries the required `[publish-release]` marker and targets version 0.1.119. The release workflow itself must pass all build, test, signing, signer-match, credential, and publication steps before the release can be announced.

### 2026-12-12 Tasks category diagnostic

- Added a user-triggered Copy diagnostic action to the Kartkówki filter. It reports cached task totals, counts by normalized kind, counts by resolved category label, and the number of records with empty/unresolved category labels.
- The report excludes task text, subjects, teacher names, dates, and Librus record IDs. It describes the normalized cache only; it does not expose raw Librus payloads.
- Implementation commits: `796fe00c77feabbaa9f87ddf6c2c6268d9561cfb` (diagnostic builder), `2b6acc1157eba67a7e840a0e13b01044cca20cf4` (Tasks UI), `0be9c1b0bada7e34f3ac29fa5ff9f4a5682f35fa` (Polish strings), `1bd7ae879a9e0ce02dff6752a15dae6c2cd4e707` (Ukrainian strings), `fb005d39a93e052a1547f60cd31341c936bcb3e6` (privacy regression test), and `7ab335e64ca9901a33cec21240c4b6d17305d01a` (architecture note).
- Android CI workflow #1671 (run ID `49009865854`) passed for the diagnostic source commit `da5da16b6724b8dba60bcaaff645e310c205eb5c`, including `assembleDebug` and `testDebugUnitTest`. This diagnostic is intended as the first live-account evidence before changing the category resolver. Real-device validation is pending.


### Release 0.1.120 preparation (2026-12-12)

- Target: `versionName 0.1.120`, `versionCode 125`, tag `v0.1.120`; source branch `main`; public release repository `servitantgit/MojaSkola-releases`.
- Previous stable release `v0.1.119` was verified in the public releases repository. Target tag `v0.1.120` was checked before preparation and was not present.
- Includes the privacy-safe, user-triggered Kartkówki diagnostic described above. The report covers normalized cached data only and excludes task content and personal identifiers.
- Diagnostic source commit: `da5da16b6724b8dba60bcaaff645e310c205eb5c`; Android CI #1671 (run ID `49009865854`) passed `assembleDebug` and `testDebugUnitTest`.
- Version bump commit: `f3a4e1b817d04ccc219947eb6cfe2fb24c7b76ab`; changelog commit: `d9b92df5481a7c68fb688756d153687d8e839be0`.
- Stable publication must use the normal signed release workflow. It must independently run debug build/unit tests, assemble the signed APK, verify APK v2/v3 signature and match the latest public production signer, generate and verify SHA-256, then publish to the public releases repository. Do not announce release until workflow success and public assets are verified.
- Real-device verification of the diagnostic and Kartkówki category data remains pending; green CI is not live-account validation.


Stable release trigger for `0.1.120`: this main-branch documentation commit intentionally carries `[publish-release]`. The release workflow must pass all build, test, signing, signer-match, checksum, and publication steps before the release is considered complete.


### Task category reference diagnostics

- The Kartkówki task diagnostic may include category reference shape, category reference ID, resolution source (`embedded-name`, `directory-match`, `literal-label`, `unresolved-id`, or `missing-reference`), and the matched category directory label. These are category metadata, not task record IDs.
- The user explicitly approved including task text, subject, teacher, date, time, lesson number, task record ID, category label, category reference ID, and category-resolution metadata in the user-triggered copied diagnostic. Keep these fields so individual records can be correlated with Librus responses.
- Clearly disclose in the UI that the copied report contains task details and may include personal information; the user should review it before sharing.
- Never include account credentials, cookies, access/refresh tokens, student/account identifiers, or raw Librus response bodies. Escape line breaks and backslashes in field values so one task cannot corrupt the report structure.
- Existing cached `LibrusHomework` records remain compatible through default values for the added diagnostic-only fields. Do not change classification rules based only on diagnostic metadata; use observed live data first.


### Release 0.1.121 preparation (2026-12-12)

- Target: `versionName 0.1.121`, `versionCode 126`, tag `v0.1.121`; source branch `main`; public release repository `servitantgit/MojaSkola-releases`.
- Previous public stable release verified: `v0.1.120`; target tag `v0.1.121` must be checked before triggering publication.
- Includes the expanded user-triggered Kartkówki diagnostic with per-task details and an explicit privacy disclosure. Classification behavior is unchanged.
- Complete diagnostic source commit: `d07ce08e0f3a8965133e7f0e1ab5661aaf64bb13`; Android CI #1700 (run ID `49025231693`) passed the build and full unit-test job.
- Real-device/live-account verification remains pending; do not describe green CI as live Librus validation.
- The stable release workflow must independently run debug build/unit tests, assemble the signed release APK, verify v2/v3 signature and match the latest public production signer, generate and verify SHA-256, then publish the APK and checksum to the public releases repository. Announce success only after verifying the public release page and both assets.


Stable release trigger for `0.1.121`: this main-branch documentation commit intentionally carries `[publish-release]`. The release workflow must pass the debug build and full unit-test suite before assembling the signed APK, verifying v2/v3 signature and matching the latest public production signer, generating and checking SHA-256, and publishing to `servitantgit/MojaSkola-releases`. Verify the public release page and both assets before announcing publication.
