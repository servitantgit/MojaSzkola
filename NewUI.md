# NewUI — MojaSzkola redesign plan

Status: **Stage 2 Home and timetable refinements implemented; broader redesign in progress**  
Branch: `main`  
Purpose: persistent product and implementation context for the complete MojaSzkola interface redesign. Read this document before every NewUI task and update it after every implementation stage.

> **Critical distinction:** the goal is a genuinely new interface, not small visual edits to existing screens presented as a redesign. A change limited to colors, padding, labels, or existing cards is not the planned NewUI.

## 1. Why this work exists

Core functionality is now present: accounts and child switching, cached school data, timetable, grades, homework/tests, notices, substitutions, synchronization, and Librus mailbox. The user has confirmed that received and sent mailbox folders work on a real device.

UI work was interrupted while mailbox authentication and API access were being investigated. The app accumulated functional modules, but the broader visual redesign was not completed. NewUI resumes that work without reopening solved protocol/mailbox investigations.

The current implementation on `main` is the functional baseline, not a design that must be preserved unchanged. Reuse working repositories, domain models, cache, synchronization, and user flows. Replace screen composition and visual styling where needed.

## 2. Product direction

Design direction: **Smart school** — a modern, friendly, colorful school planner that feels like one coherent product rather than a collection of technical screens.

The interface should be:
- clear and contemporary, with strong hierarchy and deliberate whitespace;
- colorful but controlled, using color to communicate section, subject, state, and urgency;
- consistent across destinations through shared design tokens and components;
- compact for everyday phone use without squeezing or clipping labels;
- understandable at a glance, especially today's schedule and upcoming work;
- fully usable in Polish and Ukrainian;
- complete in light and dark themes.

Do not copy another app's interface or assets. Create MojaSzkola's own component system.

## 2.1 Design sourcing and selection

Do not invent a visual direction from scratch when suitable established UI patterns and ready-made design references already exist. Search existing school diary, student planner, timetable, homework tracker, and education app interfaces (including visual galleries and design showcases).

- Collect concrete visual references for the actual screen being designed.
- Present a small, comparable shortlist to the user and let the user choose the preferred reference. Do not treat a search keyword or a broad mood-board label as an approved design.
- Prefer selecting a complete screen or a coherent set of screens from one design system. If references from different products are combined, document which parts are taken from each and check that they form one coherent interface.
- Once selected, reproduce the chosen composition, hierarchy, navigation, component placement, and interaction patterns in Compose, adapted to MojaSzkola's real data, functionality, localization, and accessibility requirements. The currently selected primary reference is recorded in the progress log below.
- Do not copy proprietary assets, logos, or source code. Recreate the approved visual structure with the app's own components and assets.
- Do not replace the selected reference with a simpler interpretation or revert to the old screen layout unless the user explicitly approves the change.
- The user approves the design direction before implementation. Implementation is reviewed against the selected reference, not against the previous MojaSzkola screen.

### 2026-12-07 — Primary visual reference selected

- User selected [Vidyalaya LMS — Learning Management App](https://dribbble.com/shots/26376793-Vidyalaya-LMS-Learning-Management-App) as the primary visual reference because its broader learning-management structure is closer to MojaSzkola's feature set.
- Treat this as the main reference for visual language, navigation, information hierarchy, and reusable screen patterns. Adapt it to MojaSzkola's actual destinations and workflows: grades, timetable, homework, tests, notices, and mailbox.
- Do not copy it literally or remove/rename MojaSzkola functionality to match the reference. Recreate the approved design structure with native Compose components and the app's real data.
- The earlier [Smart School Diary Dribbble concept](https://dribbble.com/shots/20428885-Education-mobile-app-I-Smart-school-diary-for-students) was reviewed and the user concluded that it does not fit the app's functionality. It is not the primary reference.
- This is a design-reference decision only. No application source code or runtime behavior changed.

## 2.2 Vidyalaya LMS reference breakdown

Primary reference: [Vidyalaya LMS — Learning Management App](https://dribbble.com/shots/26376793-Vidyalaya-LMS-Learning-Management-App), by Sapphire Software Solutions. The published shot presents three phone screens: My Classes, Home Dashboard, and Calendar. The creator's description also names My Classes, Attendance, Homework, Assignments, Pay Fees, and My Results. The three-screen visual is the evidence for the layout analysis; the feature list is not a requirement to add those features to MojaSzkola.

### Visual language observed

- Light cool-grey/blue page background with dark navy text and a dark indigo/navy navigation surface.
- White/light elevated content surfaces.
- Pastel subject/event cards, with distinct muted colors rather than one saturated color applied everywhere.
- Rounded cards and compact rounded day selectors.
- Simple line-style icons and short labels.
- Dense but separated information: time, subject/title, and secondary details occupy distinct visual positions.
- Bottom navigation is persistent on the dashboard and calendar examples.
- The shot's published palette lists: `#F2F7FA`, `#0F1125`, `#CBBBB6`, `#1D619A`, `#434957`, `#A9B586`, `#F13A0A`, `#399C0C`. Treat these as reference colors, not final MojaSzkola tokens. Validate contrast and derive a coherent dark theme before adoption.

### Screen A — Home Dashboard

Observed composition:
1. Top app bar: student avatar/name/class context; compact utility icons on the right.
2. A two-column by three-row grid of shortcut tiles.
3. A "Schedule" section with a compact chronological list of upcoming classes.
4. Persistent bottom navigation.

MojaSzkola adaptation:
- Header shows selected child and school-day context; keep language selection accessible without crowding the header.
- The Home shortcut grid was removed because it duplicated the persistent bottom navigation. Its place is a daily summary with localized date, selected-child greeting, and counts for lessons, homework, and tests; each count opens the relevant existing destination.
- Schedule preview shows the current lesson and the next two lessons from cached timetable data.
- Add a small, high-priority alert only when a real substitution or urgent notice exists; do not fabricate dashboard data.
- Do not import attendance, fee payment, course progress, or LMS point systems.

### Screen B — My Classes / Timetable

Observed composition:
1. Compact top bar with screen title and back/navigation affordance.
2. Horizontal weekday selector.
3. Vertical timeline with lesson time labels aligned separately from lesson cards.
4. Lesson cards use subject-specific pastel fills and show subject plus concise supporting detail.

MojaSzkola adaptation:
- Keep Monday–Sunday, current day selected by default.
- Retain the app's explicit current-week refresh and separate next-week download actions.
- Lesson cards prioritize subject, time, room, and teacher where available.
- Current, upcoming, completed, cancelled, additional, and substituted states remain distinguishable. Use semantic state indicators in addition to pastel subject colors.
- A substituted lesson displays the actual replacement lesson; original lesson details remain available on tap.
- Timetable navigation remains cache-only. The reference does not justify hidden network refreshes.

### Screen C — Calendar / Day agenda

Observed composition:
1. Compact horizontal week/date strip.
2. Selected-day agenda below it.
3. Time labels aligned with colored event cards.
4. A separate reminder/future-event area.

MojaSzkola adaptation:
- Use the date strip as an alternate way to move between days, if it complements rather than duplicates the timetable's weekday selector.
- Agenda content can surface tests, homework deadlines, and dated notices from existing data.
- Keep the main task destination as the canonical place for full homework/tests/notices lists; calendar is a day-oriented overview, not a second independent task system.
- Do not introduce assignment submission, LMS courses, fee reminders, or unsupported event types.

### MojaSzkola information architecture proposal derived from the reference

- Home: dashboard and shortcuts.
- Timetable: week/day lesson timeline.
- Grades: subject-grouped grade table/list; not a shortcut tile grid of individual marks.
- Tasks: one destination with three filters — Domowe, Sprawdziany, Ogłoszenia.
- Mailbox: received/sent and the currently supported message workflows.
- Settings/account management: reached from the profile/account control, not promoted as a primary dashboard tile.

The reference shows a four-item bottom bar in the visible dashboard/calendar screens, but it does not establish MojaSzkola's final navigation count. Do not copy that count mechanically: all six MojaSzkola destinations above must remain easy to reach. Before implementation, inspect the current navigation code and propose a concrete arrangement that preserves every destination.

### Design constraints and known limitations

- The Dribbble shot is a presentation of three screens, not a complete interactive prototype. It does not show grades detail, message inbox/sent/details/compose, task history, settings, offline/error states, or Polish/Ukrainian localization.
- Therefore, use it as the primary visual and layout reference for the dashboard, timetable, and date-agenda patterns. For missing screens, extend the same visual language using MojaSzkola's existing information architecture, then obtain user review before implementing those screens.
- No final color tokens, exact dimensions, bottom-navigation arrangement, or Compose implementation are approved by this breakdown alone.
- No application source code or runtime behavior changed during this reference analysis.

## 3. Global design system

Define these before applying the redesign screen by screen.

### Color and themes
- Semantic tokens: app background, elevated surface, primary/secondary text, outline/divider, primary action, accent, success, warning, error, and informational states.
- A coherent light palette and a separately tuned dark palette. Dark mode must not be a simple inversion.
- Preserve per-child color choice as a personalization input without reducing text contrast or overriding semantic status colors.
- Preserve grade percentage bands: 0–20 red, 21–40 orange, 41–60 yellow, 61–80 light blue, 81–100 green. Letter/behavior marks must never become numeric zero.
- Never rely on color alone to communicate status.

### Typography and layout
- Define a type scale for screen title, section title, card title, primary value, body, metadata, and compact labels.
- Consistent spacing, corner radii, elevation, icon sizes, touch targets, and content widths.
- Avoid clipped text, forced equal-width chips, and layouts that only work in one language.
- Support system font scaling and narrow screens.

### Shared components
Create/reuse coherent components for:
- app bars and child/language selection;
- bottom navigation and selected states;
- section headers and action rows;
- summary cards;
- lesson cards and timetable day selectors;
- grade rows/table cells and grade indicators;
- homework, exam, and notice rows;
- empty, loading, offline, stale-data, and error states;
- icon-only actions with localized accessibility descriptions;
- dialogs, sheets, filters, and confirmations.

Do not force reuse where interaction or information hierarchy is genuinely different.

## 4. Navigation and app shell

- Keep main navigation obvious and stable, with a modern bottom bar and concise labels.
- Review actual destinations and information architecture against live code before implementation. Do not silently remove a working destination.
- Keep the top area focused: active child selection and language selection remain accessible without crowding.
- Synchronization remains an explicit, understandable action. Do not scatter duplicate sync buttons.
- Account management (add, switch, remove, logout) remains distinct and predictable.
- Preserve selected child and account-scoped data behavior on every screen.

## 5. Screen concepts

These are design intentions, not claims about current implementation. Before coding each screen, inspect its composable, state model, and data sources.

### 5.1 Home / Today dashboard

The home screen should answer: **what matters for this student today?**

Proposed hierarchy:
1. Compact greeting/context area with active child.
2. Today's date and current-day summary.
3. Current/next lesson card with subject, time, room, teacher where available, and state/progress.
4. Upcoming lessons in a compact timeline.
5. Homework and nearest tests requiring attention.
6. Relevant notices or substitution alerts.
7. Small grade summary only if it does not overload the screen.

Use real cached data and explicit empty states. Do not invent production school content. Avoid a long dashboard of equally important cards.

### 5.2 Timetable

- Week navigation Monday–Sunday, current day selected by default.
- Clear day selector and readable vertical lesson timeline.
- Distinguish current, upcoming, completed, cancelled, additional, and substituted lessons.
- Substitution card shows the actual replacement lesson; tapping may reveal original lesson details.
- Preserve classroom/teacher information and existing timetable semantics.
- Week download/refresh actions may be icon-based, with accessible descriptions.
- No ended lessons in the current-time summary.
- Common sync covers the current week; next-week download remains a separate explicit action. Do not introduce previous-week loading unless requirements change.
- Timetable navigation remains cache-only and must not trigger hidden network calls.

### 5.3 Grades

- Prefer a readable table/list grouped by subject, not a grid of decorative grade cards.
- Clearly show grade value, date, category/description, and weight where available.
- Preserve percentage bands and special letter/behavior values.
- Provide useful subject summaries without hiding individual grades.
- Keep sorting/filtering understandable and compact.
- Do not change grade calculations or source normalization in a visual-only task.

### 5.4 Tasks: homework, tests, notices

- Three clear filters: **Domowe / Домашні**, **Sprawdziany / Контрольні**, **Ogłoszenia / Оголошення**. Use approved resource strings in code.
- Homework and tests have distinct recognizable icons/markers.
- Show current and future items first; older items remain available in a collapsed history where supported.
- Sort tests by nearest date first and show weekday with date.
- Make due dates and subject prominent without badge overload.
- Notices are visually distinct from personal tasks.

### 5.5 Mailbox

- Retain the working mailbox transport and account-scoped session architecture unchanged during UI work.
- Preserve received/sent folders, refresh, new message, details, recipient selection, compose, and reply as currently implemented.
- Keep the compact single-row folder/action toolbar where usable.
- Clearly distinguish unread/read, sender, subject, date, and message content.
- Design empty/loading/error states without confusing authentication failures with an empty inbox.
- Inbox, Sent, and opened message details use the encrypted account-scoped Room cache. Folder/detail snapshots are rendered first; automatic requests are skipped while the snapshot is within the five-minute freshness window, manual refresh bypasses the window, and cached content is preserved on refresh failure.
- Do not add delete/archive/forward/attachment-download features without explicit approval.
- Any mailbox interaction changes require regression tests and separation from transport code.

### 5.6 Settings and account management

- Group by purpose: accounts, synchronization, appearance, language, and app information.
- Keep diagnostics collapsed by default and out of the primary user journey.
- Polish is default; Ukrainian selectable.
- Keep light/dark theme and per-child accent selection clear.
- Clearly distinguish removing an account from logging out.
- Preserve security boundaries and encrypted local credential/session handling.

## 6. Localization and accessibility

- Polish is the default language; Ukrainian is fully supported.
- Every app-owned visible string uses resources/localization, including dialogs, errors, empty states, tooltips, and accessibility labels.
- Librus-provided subjects, names, message subjects, and bodies are upstream content and must not be translated by the app.
- Verify every screen in both languages; resource-key existence alone is not visual verification.
- Long Polish/Ukrainian labels must wrap, scroll, or adapt; never silently truncate essential actions.
- Icon-only controls require localized content descriptions.
- Support TalkBack order, touch target size, font scaling, and sufficient contrast.

## 7. Implementation rules — prevent another fake redesign

1. **Choose a real reference first.** Find existing design examples, show concrete options, and get the user's selection before implementation. Record the chosen reference and target screen structure here.
2. **Implement the selected design faithfully.** Match its composition, hierarchy, navigation, component placement, and interaction patterns while connecting real app data. Do not silently simplify or substitute it.
3. **No fake redesign.** Changing only colors, padding, dimensions, labels, or spacing of the old screen is not a redesign. The old UI is a source of working functionality and data flows, not a layout scaffold. Reject an implementation that is merely the old screen restyled.
4. **Review against the approved reference.** Compare the implemented screen with the selected reference and its recorded specification before considering the stage complete. Any deviation that changes the design requires user approval.
5. **Keep the data layer stable.** Reuse ViewModels, repositories, Room cache, and domain models unless a documented UI requirement exposes a real data-contract gap.
6. **No speculative backend work.** UI tasks must not reopen Librus API/authentication/mailbox experiments without a reproduced user-facing defect.
7. **One coherent system.** Establish shared tokens/components first, then migrate screens.
8. **Small reviewable stages.** Implement one coherent stage at a time, inspect diff, run relevant tests/build, and record exact results here.
9. **Protect working behavior.** Preserve features, child/account switching, offline-first startup, cache behavior, and explicit sync rules.
10. **No release by implication.** Create a signed GitHub release only when the user explicitly requests it.
11. **No false verification.** CI success is not real-device UI verification. Record device testing separately.
12. **Update this file continuously.** Every UI stage records changed screens/files, commit SHA, tests, CI, device status, and remaining gaps.

## 8. Implementation sequence

### Stage 0 — Baseline audit (completed 2026-12-08)
- Inspected current `main` at baseline commit `69e2fc4db4428633b7650d8a64248828a28ecd09`, app version `0.1.83` / versionCode `85`. This is the user-confirmed good release and the rollback/reference point for future UI work.
- Inspected `MainActivity.kt`, `SchoolDashboardContent.kt`, `AppText.kt`, Polish and Ukrainian string resources, `app/build.gradle.kts`, `AGENTS.md`, and `docs/ARCHITECTURE.md`.
- Navigation currently has six destinations: Home (0), Timetable (1), Grades (2), Tasks (3), Settings/More (4), and Mailbox (5). The bottom bar shows all six; Tasks has a separate three-filter strip above it (homework, tests, notices).
- The top app bar contains the active child/account selector and language selector. Account removal/addition and logout controls are currently partly injected by `MainActivity` around the Settings destination; updater UI is also hosted there.
- Theme palettes, child-accent blending, and shapes are defined inside `MainActivity.kt`, not in a dedicated design-system package. There is no shared semantic token/component layer yet.
- Most authenticated destination composition lives in the large `SchoolDashboardContent.kt` file: Home, Timetable, Grades, Homework, Notices, Settings, navigation, and supporting components. Mailbox is a separate composable/file. `MainActivity.kt` owns login/session state, account switching, cached dashboard loading, synchronization callbacks, shell, and update flow.
- Home already has a first reference-inspired composition: greeting/date, six shortcut tiles, today's current/upcoming lessons, local-data status, substitution notice, upcoming tasks, and recent grades. It is the only destination with the new composition started; it remains a partial Stage 2 implementation pending review and refinement.
- Timetable currently uses a week/date selector, a selected-day lesson list, refresh/download action, additional-lesson editor, and lesson detail dialog. It does not yet follow the reference's clear time-column plus pastel lesson-card timeline composition.
- Grades currently uses a subject-by-subject horizontal grade table and a detail dialog. Preserve this data presentation and grade semantics while redesigning its composition.
- Tasks currently uses a shared filter strip for homework/tests/notices, current/future plus collapsible past items, and date sorting. Notices are a separate list composition under the same destination.
- Settings currently combines sync status/actions, expandable per-module freshness/refresh controls, theme toggle, child accent palette, language controls, diagnostics, about/update, account management, and logout. It needs grouping and hierarchy, not feature removal.
- Mailbox currently provides received/sent, refresh, detail, compose, recipient selection, and reply UI. Keep its transport and account-scoped cache behavior unchanged during the visual migration.
- Localization uses Polish base resources, Ukrainian resources, and the app's `AppText` mapping wrapper. Existing UI still mixes resource lookups and literal strings; complete screen-by-screen Polish/Ukrainian visual and accessibility verification remains outstanding.
- The authenticated shell applies a general vertical scroll container and fixed content padding; navigation and content hierarchy are currently functional but not yet a shared, reusable app-shell design.
- Screen-by-screen gaps are recorded in the findings above and implementation sequence below. No application source code or runtime behavior changed during this audit.

### Stage 1 — Design foundation (in progress)
- [x] Centralize semantic light/dark palettes, child accent, typography defaults, spacing, shapes, elevation, and icon-size conventions.
- [x] Extract reusable section/empty-state primitives, authenticated top bar, and six-destination navigation presentation.
- [ ] Settle the outer Scaffold/content shell without moving app state or screen ownership unnecessarily.
- [ ] Complete representative-screen localization/accessibility review in Polish/Ukrainian and light/dark themes.
- Theme foundation extracted: existing light/dark Material color schemes, child-accent blending, rounded shapes, and spacing/shape tokens live in design/MojaSzkolaTheme.kt. Existing palette values and theme-selection behavior are preserved.
- Material typography defaults are explicit in MojaSzkolaTypographyTokens, retaining Material 3 defaults while establishing a single owner for future typography decisions.
- Added shared elevation levels and vector-icon size conventions. The shared empty-state card now explicitly uses the existing 1 dp Material card elevation, preserving its current appearance.
- Added shared MojaSzkolaSectionHeading and MojaSzkolaEmptyState primitives and moved the primary six-destination navigation bar into design/MojaSzkolaNavigationBar.kt.
- Navigation labels now use localized Polish/Ukrainian string resources instead of fixed Ukrainian literals. A few adjacent Grades/Tasks headings and empty-state messages now use the existing localized resources.
- Remaining in Stage 1: settle the outer Scaffold/content shell (which still owns the screen layout in MainActivity) and complete a broader localization/accessibility audit on representative screens.
- Dashboard localization pass: removed hardcoded Ukrainian UI copy from timetable/additional-lesson dialogs, lesson/substitution details, grade filters/table/details, and homework/test sorting and cards. These now use the existing Polish/Ukrainian resources. Added localized native language names and plural-aware past-task controls. Accessibility descriptions for lesson-linked homework/tests now use the selected app language.
- Code-level localization audit: visible user-facing text in MainActivity (login, account management, reauthentication, diagnostics, and update dialogs) has also been moved to existing Polish/Ukrainian resources. The remaining bilingual literals in MainActivity are internal module-name matching values, not displayed copy.
- Remaining verification: review representative screens on a real device in Polish/Ukrainian and light/dark themes, including layout fit, TalkBack focus/order, and menu/dialog behavior. This is not yet verified.

### Stage 2 — Home dashboard (partially implemented; awaiting design-system migration and device review)
- Implement new information hierarchy and visual composition.
- Connect existing cached state/data only.
- Verify loading, empty, offline, and populated states.

### Stage 3 — Timetable (not started)
- Redesign week/day navigation, lesson timeline/cards, current lesson, and substitution presentation.
- Preserve cache-only navigation and existing download/sync boundaries.

### Stage 4 — Grades (not started)
- Redesign subject grouping and grade table/list while preserving grade semantics and color bands.

### Stage 5 — Tasks and notices (not started)
- Redesign homework, tests, and notices with distinct hierarchy and sorting/date presentation.

### Stage 6 — Mailbox (not started)
- Apply the new visual system to inbox, sent, details, compose, and reply.
- Keep networking/authentication untouched unless a separate bug is demonstrated.

### Stage 7 — Settings and remaining screens (not started)
- Apply the system to account management, sync settings, appearance, language, and diagnostics.

### Stage 8 — Consistency and regression pass (not started)
- Audit Polish and Ukrainian strings on-device.
- Check light/dark, narrow screens, large fonts, accessibility, and loading/empty/error states.
- Run unit tests, available UI/instrumentation tests, and full debug/release build gates.
- Test core flows on a real device before release.

## 9. Definition of done

NewUI is complete only when:
- all primary destinations use the same intentional design system;
- home, timetable, grades, tasks, mailbox, and settings are redesigned at composition/hierarchy level;
- Polish and Ukrainian layouts are checked, not merely compiled;
- light and dark themes are coherent;
- loading, empty, offline, stale, and error states are designed;
- accessibility labels and touch targets are covered;
- existing data, cache, account, sync, and mailbox behavior has not regressed;
- automated checks pass and real-device verification is recorded;
- the user has reviewed the actual result.

A partial migration must be labeled partial. Do not describe the old UI as replaced until all primary destinations are migrated.

## 10. Progress log

Append a dated entry after every stage. Never erase failed attempts; add the correction and outcome.

### 2026-12-07 — Home dashboard first implementation

- Implemented the first reference-inspired Home composition in `SchoolDashboardContent.kt`: student/date header, 2 × 3 shortcut grid, today's lesson timeline, compact local-data status, substitution notice, upcoming tasks, and recent grades.
- Shortcut actions open the existing destinations. Homework, tests, and notices set the corresponding existing task filter before opening the task screen. Mail opens the existing mailbox.
- Reused current cached timetable, grades, homework, substitutions, freshness, and account state. No mock records, new backend calls, or mailbox transport changes.
- Added Polish and Ukrainian resource strings for the new home sections and empty states.
- Changed files: `SchoolDashboardContent.kt`, `MainActivity.kt`, `values/strings.xml`, `values-uk/strings.xml`.
- Source commits: `7bae5cf72901d19de95affea3058bdf52bca43f5`, `0efa7cba6ef30c2a8928dd85bcc5cc42258f5f8b`, `23b8b7f707645089a62c30c9f40e6664d09aa708`, `601fa96680b82848960551f45ead315fcf43985c`.
- CI run #1056 was triggered by the source changes; build and unit tests were still running at the time of this entry. No release was requested or published.
- CI follow-up: run #1056 failed at Kotlin compilation because the new timeline used `Modifier.height` without importing the extension. Added the missing `androidx.compose.foundation.layout.height` import in commit `2fda3aaec907ef1d12f4501ba867b8459f0dcc5f`. This was a compile-only correction; no behavior or layout changed. A new CI run is required to verify the fix.
- Follow-up refinement: home tasks now use the existing parsed-date comparator with `nearestFirst = true`, avoiding incorrect lexicographic ordering for localized date strings. Commit: `7d9e21611196412f64e7c82fc1b234d874c1c0c9`. This is a presentation-order change only.
- CI verification: GitHub Actions run #1060 for source commit `7d9e21611196412f64e7c82fc1b234d874c1c0c9` completed successfully. `assembleDebug` and `testDebugUnitTest` passed. The normal push workflow skipped signing and publishing, as expected.
- Release request: user explicitly requested a release after green tests. The next commit is marked `[publish-release]` to invoke the repository's existing release path. That run must repeat tests, build the permanently signed release APK, verify its signature, and publish to `servitantgit/MojaSzkola-releases`.
- Real-device verification: not yet performed. Stage remains in progress pending user review of the actual screen.

### 2026-12-07 — Design selection workflow clarified
- User clarified that there is no need to invent a visual design from scratch: search the large range of existing ready-made school/student app designs, present concrete references, and implement the one the user likes.
- Added a mandatory reference-selection step and a prohibition on substituting the approved design with a cosmetic restyle of the old screens.
- The old UI remains a source of functioning data and workflows only, not a layout template.
- No application source code or runtime behavior changed.

### 2026-12-07 — Plan created
- Created this document as the persistent design and implementation brief.
- Reviewed current `AGENTS.md`, `docs/ARCHITECTURE.md`, and `CHANGELOG.md` on `main`.
- Confirmed the repository contains Compose screens and theme/account/localization infrastructure. This plan does not assume the previous Smart school concept was fully implemented.
- No application source code, visual components, or runtime behavior changed in this planning step.
- Initial document commit: `059b625e0446a6a3caa401dcdbc2f6de4c1b1cc0`. Repository instructions now point to this brief in commit `683f38a2d7bac60555f3c50b5f5c96ed102a8368`.
- CI: documentation-only changes; workflow status will be checked separately.
- Real-device verification: not applicable; no UI change made.
- Real-device verification: not applicable; no UI change made.

### 2026-12-08 — Stage 0 baseline audit completed

- Audited the current app shell, navigation, theme setup, localization, and all primary destination composables before making further UI changes.
- Baseline: user-confirmed good release `0.1.83`, versionCode `85`, source commit `69e2fc4db4428633b7650d8a64248828a28ecd09`. Preserve this commit as the known-good reference if a later UI change causes a regression.
- Confirmed six primary destinations and mapped each to its current composition and state/data inputs. Details are recorded under Stage 0 above.
- Confirmed that the Home dashboard is the only destination with a new composition started. Other screens still use their earlier layouts and are not considered redesigned.
- Identified the next structural work: extract theme tokens and shared components from the Activity-level theme setup, define the reusable app shell/navigation, and audit localization coverage before migrating the Home screen further.
- Changed files: `NewUI.md` only. No application code, data flow, cache, synchronization, mailbox transport, or runtime behavior changed.
- CI: not run; documentation-only audit update.
- Real-device verification: not performed as no UI/runtime changes were made.
- Next: Stage 1 — establish the design foundation, then continue Stage 2 Home against the approved Vidyalaya LMS reference.

## 11. Current non-goals

- Do not rewrite Librus authentication, protocol catalog, data repositories, or mailbox API as part of NewUI.
- Do not add server dependencies or require online access to display cached school data.
- Do not remove supported functionality to simplify a screen.
- Do not create mock-only screens disconnected from actual application state.
- Do not start a parallel UI framework or replace Compose without a concrete technical reason.


### 2026-12-07 — Release version bump

- The current app configuration was verified on `main`: `versionName = 0.1.77`, `versionCode = 79`.
- For the requested next release, the app version is incremented to `0.1.78` / `versionCode = 80`.
- This is a version-only change; the dashboard implementation and mailbox transport are unchanged.
- The previously verified CI run for the dashboard was green before this version bump. This version bump must pass the Android workflow's build, unit tests, signed release build, and APK signature verification before publication.
- The release is triggered by the dedicated `[publish-release]` commit marker on `main`; the workflow publishes the signed APK and SHA-256 file to `servitantgit/MojaSzkola-releases`.


### 2026-12-08 — Stage 1 theme foundation extraction

- Extracted the application Material theme from app/src/main/java/pl/mojaszkola/app/MainActivity.kt into app/src/main/java/pl/mojaszkola/app/design/MojaSzkolaTheme.kt.
- Centralized the existing light/dark color schemes, per-child accent tinting, Material shapes, and an initial spacing/shape token scale. Existing palette values and theme-selection behavior were preserved.
- MainActivity.kt now delegates theme application to MojaSzkolaTheme; no destination composition, navigation state, data flow, account/session logic, synchronization, mailbox transport, or cache behavior was changed.
- Source commits: 85d1a065b51c68566441c615d70cdb87c787a42f (new theme module) and c06c4483d8bd9b4e45b623683ed33e74e51222ca (Activity integration).
- Build and unit-test verification: pending.
- Real-device verification: not performed. The extraction is intended to preserve the current appearance; confirm both light/dark themes and child accent selection during later representative-screen review.
- Stage 1 remains in progress; shared components and reusable navigation shell are not yet extracted.


### 2026-12-08 — Stage 1 shared components and navigation

- Added shared section-heading and empty-state Compose primitives under the design package; dashboard/settings destinations now consume them.
- Extracted the six-destination primary navigation bar and authenticated top app bar into the design package while preserving destination indices, account selection, language switching, and callbacks.
- Replaced hardcoded Ukrainian primary-navigation labels with existing Polish/Ukrainian resources. Also localized the adjacent Grades and Tasks section headings and empty-state messages using existing resources.
- Made Material 3 typography defaults explicit in the shared theme. No typography values were changed.
- No account/session, navigation-state ownership, sync, mailbox, cache, or protocol behavior was changed.
- Verification: user confirmed the previous CI run was green; CI for these subsequent commits must also pass before this step is treated as build-verified. No real-device visual verification has been performed.
- Stage 1 remains in progress: full app-shell/top-bar extraction, elevation/icon conventions, and broader localization/accessibility audit remain.


### 2026-12-08 — Stage 1 authenticated top bar extraction

- Moved the authenticated top app bar and its account/language dropdown presentation into design/MojaSzkolaTopBar.kt.
- Account registry, active-account state, session switching, locale persistence, and callbacks remain owned by MainActivity. The extracted component owns only transient dropdown expansion state and forwards selections.
- Preserved status-bar inset, 56 dp height, horizontal padding, account display fallback, disabled-while-loading behavior, and Polish/Ukrainian language options.
- The outer Scaffold and screen content layout remain in MainActivity; this extraction does not transfer app state or screen ownership.
- Verification: CI for the complete current set of commits is pending. No real-device visual verification has been performed.
- Stage 1 remains in progress pending elevation/icon conventions and the broader localization/accessibility review.


### 2026-12-08 — Stage 1 elevation and icon tokens

- Added shared elevation levels and vector-icon size conventions to MojaSzkolaTheme.kt.
- Applied the shared 1 dp card elevation explicitly to the reusable empty-state surface, matching the existing Material 3 Card default.
- No screen data, state, or navigation behavior changed.
- CI verification for the final Stage 1 change set: pending. No real-device visual verification has been performed.


### 2026-12-08 — Dashboard localization and accessibility pass

- Replaced hardcoded Ukrainian strings throughout the timetable, additional-lesson editor, lesson and substitution details, Grades filters/table/details, and homework/test cards and sorting with existing localized Polish/Ukrainian resources.
- Used Android plural resources for collapsing/expanding past tasks so counts follow Polish and Ukrainian plural rules.
- Added native language-name resources for the language selector and reused them in both the Settings screen and authenticated top bar.
- Removed language-dependent string matching from the Home local-data warning icon. It now identifies the known localized reauthentication status messages by comparing against the active locale's resource values.
- Localized the accessibility description for lesson-linked homework and tests.
- No Librus transport, session, cache, synchronization, account state, or data sorting behavior was changed.
- CI for the complete current change set is pending; visual verification on a device in Polish/Ukrainian and light/dark themes remains outstanding.


### 2026-12-08 — Main app shell localization pass

- Replaced hardcoded Ukrainian labels and messages in account management, login, reauthentication, diagnostics, and app-update dialogs with existing Polish/Ukrainian resources.
- Localized update version and APK-size formatting through resources; the numeric size remains formatted with a locale-neutral decimal separator before insertion.
- The only remaining Polish/Ukrainian literals found in MainActivity are internal module-name matching values used by sync logic, not visible UI.
- No login/session, account switching, update download, or sync behavior was changed.
- CI for the complete current change set is pending; real-device layout and TalkBack review in both languages and themes remains outstanding.


## CI compile correction (2026-12-08)

- The first CI run including MainActivity shell localization failed at Kotlin compilation because `androidx.compose.ui.res.stringResource` was used without importing it in `MainActivity.kt`.
- Added the missing import only. No UI behavior, account/session flow, synchronization, mailbox transport/cache, or partial-refresh behavior changed.
- The next validation must include `assembleDebug` and `testDebugUnitTest`; a production release is only valid after the signed release workflow, signature check, and public asset verification all succeed.


## 2026-12-08 — Timetable substitution and grade author regression

- Audited the current timetable and grade UI plus the Librus repository parsers and their commit history. The recent dashboard localization commit changed the strings in the substitution and grade dialogs, but did not change the underlying `lesson` or `grade` data fields. The current “Now” section previously contained only the optional substitution note; replacement subject/teacher/room were displayed above the “Was/Now” sections. The exact first affected app release cannot be established from the available history.
- Changed substitution details so “Was” contains the original subject/teacher/room and “Now” explicitly contains the current replacement subject/teacher/room plus any note.
- Grade author/teacher references now resolve through embedded `Resources.Users` and the catalog-declared `users` directory for both standard and optional grade collections. Supported author aliases include `Teacher`, `AddedBy`, `Author`, `AddedByUser`, `CreatedBy`, and `User`.
- Timetable resource resolution now maps primitive ID references through the subject/user/classroom directories before treating them as literal names.
- Added regression tests for standard and point-grade teacher IDs, primitive timetable substitution IDs, and original/replacement substitution details. CI and device verification are pending.
- No mailbox, authentication, cache policy, synchronization, account state, or partial-refresh behavior was changed.


### 2026-12-08 — Stage 2 Home dashboard refinement

- Refined the Home today's-schedule hierarchy: the lesson currently in progress is now a distinct primary surface with its own localized “now” label, subject, time range, room/teacher details, and substitution indicator.
- Upcoming lessons are presented separately in a compact timeline, limited to the next two lessons. This prevents the current lesson and future lessons from competing for the same visual emphasis.
- Preserved the existing cached timetable source, current-time progress calculation, timetable navigation action, and empty states. No new network requests or data-layer changes were introduced.
- Added Polish and Ukrainian labels for the current-lesson and upcoming-lessons sections.
- Changed files: `SchoolDashboardContent.kt`, `values/strings.xml`, `values-uk/strings.xml`.
- Source commits: `7b0adca8274d8ef9952c293e64e1869436e985ad`, `64e3a47510a07469ba2b79642fe36b86f38ac8b9`, `1211aaa1219b537146c09211a9ac3baf305cfe4f`.
- Build and unit-test verification: pending CI.
- Real-device verification: not performed. Review Home in Polish and Ukrainian, light and dark themes, and with/without an active lesson before marking Stage 2 complete.
- Stage 2 remains in progress; the remaining Home sections and overall visual balance still need review against the approved Vidyalaya LMS composition. Stage 1 app-shell extraction and localization/accessibility review also remain open.

### 2026-12-08 — Stage 2 release candidate 0.1.86

- Prepared version `0.1.86` (versionCode `88`) containing the Home current/upcoming lesson hierarchy refinement.
- Release candidate includes the completed Polish/Ukrainian resources and Stage 2 documentation.
- Release workflow must pass unit tests, signed APK build, signature verification, and public release publication before this version is considered released.


### 2026-12-08 — Stage 2 Home: daily summary replaces shortcut grid

- Removed the six Home shortcut tiles because they duplicated the persistent bottom navigation.
- Replaced the shortcut grid and backpack greeting block with a compact daily summary: localized weekday/date including the year, selected-child greeting, and counts for today's non-cancelled lessons, homework, and tests.
- Summary counts use the already-loaded timetable and homework/test cache only. No new Librus requests or changes to synchronization/cache behavior.
- Each count opens its corresponding existing destination; the current lesson remains the primary section immediately below the summary, followed by upcoming lessons and the existing dashboard modules.
- Added Polish and Ukrainian plural resources for lesson counts and localized daily-summary labels.
- Changed files: `SchoolDashboardContent.kt`, `values/strings.xml`, `values-uk/strings.xml`.
- Build/unit-test verification: pending CI. Real-device verification: not performed.


### 2026-12-08 — Stage 2 Timetable timeline redesign

- Reworked the selected-day lesson list into a chronological vertical timeline: start/end time and lesson number on the left, a connected timeline marker, and a distinct subject card with room, teacher, substitution/cancellation state, note, and linked homework/test markers.
- The lesson currently in progress is detected from the selected date and local clock, refreshed every 30 seconds, and highlighted with a stronger primary surface and localized “Now” label. The interval includes its start and excludes its end; cancelled lessons are never highlighted as current.
- Improved the selected-day heading with the localized date, today's marker, and a plural-aware lesson count. Existing week navigation and day selection remain unchanged; current day is still selected by default when it belongs to the loaded week.
- Kept additional lessons, add/edit/delete actions, lesson detail/substitution dialog, and linked task indicators. No repository, cache, network, sync, or mailbox behavior changed.
- Added Polish and Ukrainian labels and unit tests for lesson-in-progress time boundaries and invalid times.
- Changed files: `SchoolDashboardContent.kt`, `TimetableWeekPresentation.kt`, `TimetableWeekPresentationTest.kt`, `values/strings.xml`, `values-uk/strings.xml`.
- Build/unit-test verification: pending CI. Real-device verification: not performed.


### 2026-12-08 — Stage 2 release candidate 0.1.87

- Prepared version `0.1.87` (versionCode `89`) with the Home daily summary and selected-day timetable timeline.
- CI for the complete change set passed `assembleDebug` and `testDebugUnitTest` on commit `b4736eea3d5f529c2f7209c00d85902ada220423`.
- Production release validation must still complete signed APK build, signature verification, and publication to the public releases repository. The release workflow is triggered by the `[publish-release]` commit marker.
- Real-device visual verification remains outstanding.


### 2026-12-08 — Stage 2 Grades presentation and Home metric alignment

- Aligned all three Home daily-summary metric surfaces to a shared fixed height and compact two-line label treatment, preventing pluralized Polish/Ukrainian values from producing uneven tiles.
- Refined Grades as a subject-grouped table rather than grade cards: a fixed subject column, horizontally scrollable chronological grade cells, consistent row/cell dimensions, and compact grade-type/date metadata. Tapping a grade still opens its full detail dialog.
- Added a compact percentage-color legend for the existing 0–20 red, 21–40 orange, 41–60 yellow, 61–80 light-blue, and 81–100 green bands. Symbolic/behavior grades remain neutral because only Librus point-grade percentage metadata determines color; grade labels are not coerced into numbers.
- Preserved the current-week filter, oldest-first order within each subject, and all existing grade data/cache/synchronization behavior.
- Implementation commit: `9c61dbe992e00b12a6f424d361f954164dfc87d9`.
- Build/unit-test verification: pending CI. Real-device visual verification: not performed.

### 2026-12-12 — Navigation decision: Frekwencja replaces Więcej

User-approved information-architecture change:

- Keep exactly six primary destinations in the bottom navigation.
- Replace **Więcej / Ще** with **Frekwencja / Відвідуваність**. Attendance is a first-class school feature, not a miscellaneous settings destination.
- Keep the existing five other destinations unchanged: Home, Timetable, Grades, Tasks, and Mailbox.
- Move the settings entry point to a gear icon in the authenticated top bar, immediately beside the language selector. The child/account selector remains on the left; language and settings remain on the right.
- The settings screen retains its existing groups and behavior: accounts, synchronization, appearance, language, diagnostics, and app information. Moving its entry point must not change account/session, cache, or synchronization behavior.
- Do not create a seventh bottom-navigation item and do not leave a second Settings/More destination in the main navigation.
- Attendance screen scope: summary for the selected child and current school term, counts by attendance status (present, absent excused/unexcused, late, and other Librus-provided statuses), attendance percentage only when its denominator and source semantics are known, and a chronological lesson-level history with date, subject, lesson/time, and status. Preserve Librus status labels and details where available; do not infer excused status or calculate percentages from incomplete data.
- Before implementing attendance transport, inspect Librus protocol/catalog evidence and existing cached module architecture. Identify the actual Frekwencja endpoint(s), response shape, pagination/date filters, and account scoping. Do not guess endpoint names or add speculative requests.
- Implement attendance as an account-scoped cached module and include it in the existing shared sync only after endpoint behavior is verified. Screen navigation must remain cache-first and must not trigger hidden network requests.
- Empty, unavailable, stale-cache, and loading states must be distinct. Polish remains default; Ukrainian must be complete. Add parser, repository/cache, navigation, and presentation tests.
- Do not remove the existing settings implementation while moving its entry point. Keep settings reachable from the gear icon throughout the migration.

Implementation status on 2026-12-12: this is an approved product/navigation decision and implementation specification. The attendance endpoint has not yet been verified, and no application source/runtime behavior is changed by this documentation entry.

Implementation update — 2026-12-12:

- Implemented the six-item bottom navigation with Frekwencja replacing Więcej.
- Moved Settings access to a gear control beside the language selector in the top bar. The existing settings destination remains available internally and retains account management, sync, appearance, diagnostics, and update/logout actions.
- Added Polish and Ukrainian labels and an initial Frekwencja screen placeholder.
- The attendance screen intentionally does not display fabricated counts or percentages. It currently states that Librus data is not yet available.
- Attendance API transport, parsing, account-scoped cache, shared-sync integration, and meaningful attendance presentation are still pending live endpoint verification. This is not a completed attendance feature and must not be released as such.


Implementation update — 2026-12-12 (source-level; real-account verification pending):

- Added the read-only attendance repository and protocol catalog entries for Attendances, Attendances/Types, Lessons, and Justifications.
- Attendance records resolve subjects through Lessons and Subjects. School-defined type IDs are read dynamically from Attendances/Types; unknown types remain unknown.
- Attendance is cached per child account in the encrypted module cache and included in the shared full-sync flow. The screen is cache-first and does not issue its own requests.
- Added chronological lesson-level records, a tap-to-filter absence counter, date-grouped history, a dedicated late count based on the Librus Polish status label, and a separate parent-justifications section when available.
- Type metadata is reused for 24 hours, and resolved lesson-to-subject mappings are reused from the attendance snapshot. Unknown/new lesson IDs trigger the directory lookup.
- Percentages remain intentionally omitted because Librus may omit attendance records for whole subjects.
- Unit tests cover parsing, type classification, subject resolution, optional justifications, cache fallback, and lookup reuse. CI run #1573 passed for the 24-hour lookup cache.
- The code has not yet been validated against the user's live Librus account. Valid signed candidate `0.1.114-rc.1` is available from workflow #1583, run ID `48918760415`, as Actions artifact `mojaszkola-signed-candidate-0.1.114-rc.1` (artifact ID `16591802843`). Its APK SHA-256 is `b6db4c1167f7e12abcef93f7ff5bc486726df6ac8e2e73518b8713e3a598b21e`. Android apksigner verified v2 and the signer fingerprint matches the latest public production APK. Install this candidate over `0.1.113`; production release remains blocked until real-device verification succeeds.


### 2026-12-12 — Shared compact bottom filter navigation

- User requested smaller filter controls, Frekwencja tabs at the bottom of the screen, and matching tab styling in Tasks.
- Added one shared MojaSzkolaFilterBar above the primary six-destination navigation. It is used for the three Tasks filters and four Frekwencja filters.
- Moved Frekwencja selection state to the dashboard host so the selected filter is reflected in the bottom bar; the state resets when the active Librus account changes.
- Removed the duplicate in-content Frekwencja chip row and the separate Tasks switcher implementation. Existing filter semantics and attendance summary-card navigation are unchanged.
- Implementation commit: 2132f6b4a5356974d66ebb7bd6d4bc9c4ce7e106.
- Android CI workflow #1639 (run ID 48973921476) completed successfully; debug APK build and all unit tests passed. Release/signing steps were skipped because no release was requested.
- Stable production release 0.1.118 (versionCode 123) was published through workflow #1643, run ID 48974612245. The public release contains the signed APK and matching SHA-256 asset. Real-device visual verification remains pending.
