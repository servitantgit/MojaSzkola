# MojaSzkola architecture

Status: Android project scaffold, protocol catalog client/validation, bounded endpoint interpretation, OAuth authentication transport, multi-step login orchestration, encrypted session persistence, current-user profile and class metadata loading, and current-week timetable loading with Compose week navigation, standard and optional grade collections, and homework assignment loading are implemented. The application container connects the catalog repository and authentication flow. New accounts use an account-specific runtime with an independent cookie jar, encrypted session persistence, and account-scoped module cache; the legacy single-account runtime remains available only for sessions created before account registration. Network login runs on an IO dispatcher. Startup restoration of the encrypted cookie snapshot is integrated into the Compose launch flow. The startup flow validates restored sessions through the protected current-user `Me` gateway endpoint. A valid JSON `Me` response confirms the session; HTTP 401 expires and clears it. Network failures, HTTP 403, and unknown response shapes preserve the encrypted snapshot. The current-user profile response is parsed into a typed, in-memory profile model; the confirmed user display name is extracted from `User.FirstName` and `User.LastName` and shown in the authenticated screen. Class metadata is loaded without assuming undocumented display-name fields. The weekly timetable is normalized and displayed with previous/next/current-week navigation; validated timetable weeks, homework assignments, and complete grade results are persisted in the encrypted Room cache. Matching cached data is used on network I/O failures and HTTP 5xx; HTTP 401 and invalid responses are never hidden by cache. Cache operations run on the app's IO-dispatched load path. Profile and class snapshots are persisted in the encrypted Room cache and restored on transient network failures or HTTP 5xx. The dashboard exposes cache timestamps for all five implemented modules.

## Launcher icon

The launcher uses the open-book mark with a turquoise check and yellow bookmark on a dark-blue background. `mipmap-anydpi/ic_launcher.xml` provides the legacy vector fallback. Android 8.0 and newer use `mipmap-anydpi-v26/ic_launcher.xml` and its round counterpart as adaptive icons, with a monochrome layer for supported themed-icon launchers. The existing local WebP launcher artwork is reused for the legacy icon and adaptive foreground; a local vector drawable supplies the monochrome themed-icon layer. No remote image or runtime asset dependency is used.

## Product

MojaSzkola is an independent Android school companion. The app name and repository name are both `MojaSzkola`. Initial Android application ID: `pl.mojaszkola.app`.

The first milestone is a private, read-only client for school information. The initial data areas are profile, timetable, and grades. Homework, tests, attendance, calendar, and messages follow after the first modules are stable.

## Trust boundaries

- The Android app performs authentication and all data requests directly to the school platform.
- FSC is not a proxy and does not receive personal school data from Android.
- FSC publishes only a public, versioned, declarative protocol catalog at `https://dzvinok.pages.dev/api/v1/librus/protocol`.
- Credentials, OAuth tokens, cookies, identifiers, grades, timetable, homework, messages, and upstream responses remain on the device.
- The catalog contains no executable code. A bounded Kotlin engine interprets only capabilities implemented in the APK.
- If the upstream protocol requires behavior unsupported by the engine, the APK must be updated. Do not claim that every upstream change can be fixed remotely.

## Runtime architecture

Logical boundaries (not necessarily separate Gradle modules):

- `protocol`: catalog download, schema/version validation, compatibility checks, and declarative interpretation.
- `transport`: HTTPS, cookie handling, redirect policy, OAuth/session flow, trusted-host enforcement.
- `domain`: stable models and normalization rules.
- `data`: repositories, Room persistence, refresh orchestration, and cache status.
- `app`: Compose UI, navigation, localization, and themes.

`LibrusAccountId` derives a stable SHA-256 identifier from a normalized Librus login; raw logins are not stored in Room keys or SharedPreferences names. `AccountScopedModuleCache` namespaces each module with an account-derived prefix, so cache reads, writes, deletes, and module clearing are isolated. `LibrusAccountSessionFactory` creates a separate cookie jar and encrypted session store for each account, with account-bound AES-GCM associated data. `LibrusAccountRegistry` persists up to three independent accounts and the active selection. `AppContainer` routes authentication and all implemented data repositories through the selected account runtime; the legacy single-account runtime remains only as a compatibility fallback. The `MojaSzkolaApplication` creates an application-scoped `AppContainer`. The container lazily provides `ProtocolCatalogRepository` with the app-private file cache. Container creation does not trigger a network request. Call `refresh()` only from a background dispatcher or worker, never from the Android main thread.

The protocol layer currently converts validated endpoint entries into typed, inert descriptors. It accepts only the built-in GET and POST method enum, validates endpoint identifiers and path forms, and supports only the catalog's constrained `Pages.Next` pagination policy. The parser does not resolve URLs or execute remote instructions.

`ProtocolUrlResolver` resolves a known endpoint ID using only catalog base URLs and the endpoint's declared path/query fields. Path placeholders are encoded as individual URL path segments. Query parameters not declared as string-valued fields for that endpoint are rejected. Resolved destinations are rechecked for HTTPS and the Librus host allowlist. The resolver returns an OkHttp `HttpUrl`.

`ProtocolRequestFactory` builds GET requests with a fixed JSON Accept header and continues to reject POST. `ProtocolAuthenticationRequestFactory` is a separate, narrowly scoped exception for Librus OAuth: it verifies the catalog-declared `oauth-login` endpoint host, path, and client ID, places device-entered credentials only in an `application/x-www-form-urlencoded` body, and constructs the fixed FSC-modeled portal warm-up, 2FA completion, and optional Grant GET requests. It does not execute requests or persist credentials. These fixed authentication steps are explicit and bounded, not remote catalog instructions. `ProtocolHttpExecutor` still executes only bodyless GET requests.

`LibrusCookieJar` stores cookies only in memory and only when received from a trusted HTTPS Librus host. It checks that a cookie's domain matches the response host, then relies on OkHttp's cookie matching for domain, path, expiry, and Secure attributes when sending cookies. It rejects cookie domains outside `librus.pl`. The required `DZIENNIKSID` and `SDZIENNIKSID` cookies count as an established session only when both match the final gateway URL.

`LibrusCookieSnapshotCodec` serializes only the cookie fields required to reconstruct OkHttp matching behavior: name, value, domain, host-only flag, path, Secure, HttpOnly, persistence, and persistent-cookie expiry. The format is versioned and bounded to 100 cookies and 64 KiB. It rejects unsupported versions, malformed fields, non-Librus domains, invalid paths, and expired persistent cookies. The codec returns plaintext JSON and must be used only with the encrypted session store.

`LibrusCookieJar.snapshotCookies()` returns a defensive copy of unexpired cookies. `restoreCookies()` validates the complete candidate set before replacing the jar, rejects untrusted domains, invalid paths, expired cookies, and excessive counts, and preserves cookie identity and OkHttp host/path/Secure matching behavior. Restoration is atomic with respect to the in-memory jar.

`LibrusRedirectResolver` resolves relative or absolute redirect locations without network I/O. It validates both source and target URLs against the HTTPS Librus host boundary and rejects chains beyond ten hops. `LibrusLoginResponseParser` extracts the optional `goTo` destination from the OAuth JSON response, falls back to the HTTP Location header, validates the selected target through the redirect resolver, and surfaces an explicit Librus login rejection. `LibrusAuthenticationTransport` executes only trusted GET requests and the exact modeled OAuth form POST, disables automatic redirects, uses the in-memory cookie jar, validates each redirect before following it, converts redirects to GET requests without forwarding credentials or arbitrary headers, and adds the fixed browser User-Agent used by FSC, then caps response bodies at 2 MiB. TLS-backed MockWebServer integration tests exercise the real OkHttp path with synthetic certificates and credentials, including redirect conversion, domain/path cookie delivery, untrusted redirect rejection, the ten-hop limit, and response-size enforcement.

`LibrusLoginClient` mirrors the working FSC OAuth sequence: it clears stale cookies, warms up `https://synergia.librus.pl/loguj/portalRodzina`, submits credentials to the catalog-declared OAuth login endpoint, follows any validated `goTo` destination, completes `GET /OAuth/Authorization/2FA`, and attempts the optional `GET /OAuth/Authorization/Grant`. It checks the required `DZIENNIKSID` and `SDZIENNIKSID` cookies against the actual protected `me` gateway URL, not the OAuth URL where cookie path scoping can hide them. It returns that same protected URL for encrypted session persistence and later validation. A successful OAuth POST alone is not treated as an established session. `LibrusSessionPersistence` connects the cookie jar, versioned snapshot codec, and encrypted store: it saves only when both required cookies match the gateway URL, restores the complete cookie set atomically, rejects incomplete/corrupt/expired snapshots, and clears both memory and encrypted storage on logout or invalid restoration. `LibrusAuthenticationCoordinator` is created per account and receives that account's cookie jar and encrypted session persistence. Login, startup restoration, and session validation use the selected account runtime on `Dispatchers.IO`; a successful login is registered only after authentication succeeds. The Compose login screen clears the password field after success and presents generic network/authentication errors without exposing raw response bodies. A restored session is checked with the catalog-declared `me` endpoint using the same account-specific cookie jar and bounded authentication transport. A 2xx JSON response with a supported current-user envelope confirms the session; HTTP 401 clears that account's expired snapshot. Network errors, 403, non-JSON, malformed JSON, and unknown response shapes do not clear saved cookies and are reported as unverified. Profile, class, timetable, grades, and homework repositories are constructed with the selected account's transport and account-scoped encrypted cache. The account selector can switch among saved sessions and add up to three independent accounts. Removing an account clears only its own cookie jar, encrypted session snapshot, and five user-specific Room cache modules (`timetable`, `homework`, `grades`, `profile`, `class`). The legacy single-account coordinator remains available only when no account-registry selection exists, preserving sessions created before multi-account support. The protocol catalog cache is retained because it contains public protocol metadata, not user data. Orchestration tests use a synthetic executor; transport tests independently exercise OkHttp over local TLS. No test contacts Librus.

The initial Room cache stores a module identifier, a non-sensitive logical cache key, an encrypted payload, and its update timestamp. Payload encryption uses a dedicated Android Keystore AES-256-GCM key and separate authenticated associated data from session-cookie encryption. Plaintext personal data is never written to the Room table. The cache rejects empty or oversized payloads (2 MiB maximum), and an undecryptable record is deleted and treated as a cache miss. Cache operations must run off the main thread. The timetable repository stores fully parsed and substitution-enriched weeks by week start; homework stores the parsed assignment collection; and the grades repository stores the complete standard plus successfully loaded optional grade result. These modules use their matching encrypted cache only for network I/O failures and HTTP 5xx; HTTP 401 and invalid responses are never masked by cached data. Cache reads and writes run through the app's existing IO-dispatched load path. Profile and class metadata are also persisted in the encrypted module cache under non-identifying logical keys. All five modules use cached data only for network I/O failures and HTTP 5xx; HTTP 401 and invalid responses are never masked. Logout clears the in-memory cookie jar, encrypted cookie snapshot, and all five user-specific Room cache modules on an IO dispatcher. Per-module cache freshness is exposed in the authenticated dashboard. Manual refresh updates the active account's profile, class, selected timetable week, grades, and homework without initiating a login. Periodic refresh is scheduled through WorkManager only when explicitly enabled.

Recommended technologies:

- Kotlin and Jetpack Compose
- OkHttp for HTTP and cookie handling
- kotlinx.serialization for JSON
- Room for local persistence
- Coroutines and Flow
- WorkManager for controlled background refresh
- Android Keystore for protecting local secrets

Avoid splitting into many Gradle modules until there is a concrete build or ownership benefit.

## Data and offline behavior

- Room is the local source of truth for UI.
- Display the last valid cache while refresh runs.
- Update cached data transactionally only after a response is parsed and validated.
- Distinguish a successful empty response from partial failure and unavailable sources.
- A failed request must not erase the last known good data.
- Track last successful refresh per data module.
- Initial scope is offline viewing; writing data back to the school platform is out of scope.

Failures in one data module must not block other modules.

## Security and privacy

- Keep credentials, cookies, and tokens on-device.
- Protect secrets using Android Keystore-backed storage.
- Permit only HTTPS requests to explicitly trusted upstream hosts.
- Never forward cookies or authorization headers across hosts or to untrusted redirects.
- Do not log secrets, full personal responses, or message contents.
- Do not add telemetry by default. Any future anonymous diagnostics require a separate explicit product decision.
- Do not use FSC edit passwords, pairing codes, or device tokens for Android authentication.

## Compatibility workflow

1. Reproduce upstream changes in FSC using a controlled test account.
2. Verify transport, authentication, endpoint behavior, and actual response shapes.
3. Add synthetic fixtures and regression tests without personal data.
4. Publish a new catalog version if the change fits the existing engine capabilities.
5. Update the APK first if the required behavior is not supported by the engine.
6. Keep catalog and engine compatibility explicit.

Do not run frequent automated logins against the upstream service.

## Delivery sequence

1. Initialize the Android project and CI baseline.
2. Implement catalog download, parsing, version checks, and safe compatibility handling.
3. Implement local transport, cookies, redirect protections, and authentication.
4. Add local encrypted session storage.
5. Implement profile, timetable, and grades incrementally.
6. Add Room cache and offline viewing.
7. Add homework, tests, attendance, calendar, and messages.
8. Add controlled background refresh and compatibility regression tests.

## Current status

- [x] Repository created.
- [x] Initial project README and architecture documented.
- [x] Android Gradle scaffold and CI workflow added.
- [x] Gradle Wrapper added for Gradle 9.8.2.
- [x] Protocol catalog download, ETag handling, validation, compatibility checks, and app-private cache added.
- [x] Application-scoped dependency container added without automatic network activity.
- [x] Validated endpoint definitions converted into typed, non-executable descriptors with focused unit tests.
- [x] Safe endpoint URL resolution added with declared-parameter allowlists and trusted-host revalidation.
- [x] Bounded GET request construction added; general POST remains blocked.
- [x] Bounded, credential-free GET HTTP execution added with redirect/cookie blocking and response-size limits.
- [x] Dedicated OAuth login request builder added with fixed endpoint validation.
- [x] In-memory Librus cookie jar added with trusted-domain and native cookie-matching enforcement.
- [x] OAuth login response parsing and trusted destination validation.
- [x] Redirect-aware authentication HTTP transport with in-memory cookie integration.
- [x] TLS-backed MockWebServer integration tests for redirects, cookie delivery, redirect limits, and response-size enforcement.
- [x] FSC-aligned Librus OAuth sequence: portal warm-up, credential POST, validated destination traversal, mandatory 2FA completion, optional Grant, and gateway-scoped two-cookie verification.
- [x] Encrypted session snapshot storage primitive backed by Android Keystore and private SharedPreferences.
- [x] Versioned, bounded cookie snapshot codec and atomic trusted-cookie restoration.
- [x] Encrypted cookie snapshot persistence integrated with the login flow.
- [x] Initial Compose login UI connected to the application authentication coordinator.
- [x] Automatic local restoration of the encrypted session snapshot during app startup, with explicit local-only status and logout.
- [x] Startup validation of restored sessions through the protected `Me` gateway endpoint, with conservative expiry and offline handling.
- [x] Current-user profile repository connected to the application container and Compose authenticated screen; profile response remains in memory only.
- [x] Current class metadata and weekly timetable repositories connected to the authenticated screen.
- [x] Current-week timetable display with previous/next week navigation and a current-week shortcut.
- [x] Read-only homework assignment loading from the catalog-declared HomeWorkAssignments endpoint.
- [x] Room database and encrypted module-cache storage foundation with dedicated Android Keystore key.
- [x] Connect validated timetable weeks, homework assignments, grade results, profile, and class metadata to the encrypted cache with network-failure fallback.
- [x] Account-derived identifiers and account-isolated encrypted cache namespaces with synthetic isolation tests.
- [x] Three-account registry model with active selection, duplicate detection, invalid-state normalization, and local SharedPreferences persistence.
- [x] Per-account session runtime factory with independent cookie jars, preferences files, and account-bound AES-GCM ciphertext.
- [x] Route login, restore, repositories, account removal, and UI switching through the selected account runtime.
- [x] Per-account session orchestration, account management UI, and active-account switching.
- [x] Per-module cache freshness indicators and manual refresh for all implemented dashboard modules.
- [x] Optional WorkManager background refresh with 6/12/24-hour intervals, network and battery constraints, and no credential-based login.
- [ ] Tests, attendance, calendar, and messages.


## Current-user profile

`LibrusProfileRepository` reads the catalog-declared `me` endpoint through `ProtocolRequestFactory` and `LibrusAuthenticationTransport`. It parses the Gateway API 2.0 `Me` envelope into `Account`, `User`, nullable `Class`, and primitive `Refresh` fields. The `User.FirstName` and `User.LastName` properties are read as optional strings and combined for display when available. `Account`, `User`, and `Class` remain JSON objects because the upstream Gateway API schema treats their properties as open records; no class-name or school-name mapping is assumed. The repository returns explicit unauthorized, unavailable, and unknown outcomes and does not persist or log personal data. The repository is constructed with the selected account's cookie jar and is invoked after that account's validated startup session or successful login. The UI displays only the `User.FirstName` and `User.LastName` fields, when present; class and school names remain undisplayed because their mapping is not confirmed. Profile data is persisted as an encrypted cache payload under the logical `current` key; no personal identifiers are included in cache metadata.


## Homework assignments

`LibrusHomeworkRepository` reads actual assignments from the catalog-declared `homework-assignments` endpoint (`GET /HomeWorkAssignments`). It separately reads the general `/HomeWorks` agenda and includes only entries whose category or text matches the FSC test/exam markers; category IDs are resolved through `/HomeWorks/Categories`. Trips, meetings, and unrelated agenda entries are excluded. The optional agenda lookup cannot invalidate a successfully parsed homework collection. The repository accepts the catalog's documented collection property variants and resource envelope, resolves subject references from embedded response resources and supplements missing IDs from the catalog-declared `GET /Subjects` directory (matching the grades repository). It resolves both object and primitive ID references, including a subject nested under `Lesson`, before the same homework model is consumed by the overview and homework screens. When an assignment has no subject reference or usable subject name, the repository may infer a subject from the loaded timetable only if that teacher is associated with exactly one distinct subject; teachers with multiple subjects remain unresolved rather than being guessed. Teacher references are resolved from response resources and the global catalog-declared `GET /Users` directory, matching FSC when an assignment contains only a teacher ID; the resolved teacher name is then used for the conservative timetable fallback. Due dates are normalized to their date portion. If the optional directory lookup fails, embedded names and any direct subject names remain usable. It returns explicit unauthorized, unavailable and unknown outcomes; a valid empty collection is distinct from an unsupported response. Homework assignments are displayed in the authenticated screen and persisted in the encrypted module cache for offline fallback. Tests use synthetic data only.


## Multiple Librus accounts

FSC configures separate Librus credentials for each child (up to three), syncs each account independently, and selects the visible child by stable child ID. It does not reuse one cookie session for several children. MojaSzkola follows that account model: each child requires an independent cookie jar, encrypted session snapshot, and cache namespace. The Android foundation adds `LibrusAccountId`, derived from the normalized login with SHA-256, `AccountScopedModuleCache`, and `LibrusAccountRegistry`. The registry model supports up to three account references, updates duplicate logins by derived ID, persists an active selection through an injected storage interface, and stores no raw login or password. It validates stored IDs and repairs an invalid active selection by falling back to the first valid account. `SharedPreferencesLibrusAccountRegistryStorage` persists the registry locally. `LibrusAccountSessionFactory` creates a distinct cookie jar and encrypted session store for each account; account-specific AES-GCM associated data binds each ciphertext to its opaque account ID. `AppContainer` exposes the registry, session factory, and account-scoped cache factory. Login registers an account only after successful authentication. Startup restores the selected account; account selection validates that account's own encrypted session. Profile, class, timetable, grades, and homework requests use the selected account's cookie jar and cache namespace. The Compose screen supports up to three saved accounts, switching between them, and adding another account without deleting the current one. A successful profile response updates the account's display label. Removing an account clears only its own session and five cache modules. The legacy single-account runtime remains as a compatibility fallback for sessions created before the account registry was introduced. Account switching and data routing are covered by synthetic account/session/cache tests and Android CI, but have not yet been verified against multiple real Librus accounts. Do not persist Librus passwords.


## Authenticated dashboard UI

The authenticated Compose screen is organized as a compact dashboard with five destinations: overview, timetable, grades, combined homework/tests, and settings. The overview shows count summaries and a short preview of recent grades and upcoming homework; selecting a summary opens the corresponding section. The five bottom navigation destinations are pinned to a bottom navigation bar and use compact thematic icons with accessible text descriptions to fit narrow screens. Timetable entries are grouped by date and rendered as lesson rows with period, time, subject, room, teacher, and explicit cancellation/substitution details. Grades are grouped by subject and presented in aligned value/type/semester/date columns, with comments and teacher details retained below each entry. The combined homework/tests destination has an internal switcher fixed immediately above the bottom navigation, outside the vertically scrolling content, preserving the two source datasets as separate types. The selected list remains stable while navigating within the dashboard. Actual homework comes only from /HomeWorkAssignments; tests and exams are selected from the general /HomeWorks agenda using category/title matching aligned with FSC and category labels from /HomeWorks/Categories. Both lists show today and future items by default, with upcoming items ordered nearest-first; past items are collapsed behind an explicit count and can be expanded. Date parsing accepts ISO dates and common localized day-month-year forms. Undated or malformed-date records remain visible rather than being silently discarded. The UI consumes typed repository results only; it does not calculate unsupported averages or invent attendance data. Navigation and presentation changes do not alter login, account isolation, or encrypted caching.


### Grade subject resolution

The grades repository resolves subject names from each response's embedded `Resources.Subjects` collection and supplements missing entries from the catalog-declared `GET /Subjects` directory, matching FSC's ID-to-name resolution. Both object references (`Subject: { Id }`) and primitive ID references are resolved before grades are grouped in the UI. Directory lookup failure does not block valid grade records; unresolved names remain empty rather than being assigned a false subject.


### Grades added during the current school week

The grades screen offers an optional “Додані цього тижня” filter. Its range starts on Monday and ends on the current date, including Saturday and Sunday. Thus on Tuesday it includes Monday and Tuesday only; on Saturday it includes Monday through Saturday, and on Sunday it includes the full Monday–Sunday period. The filter uses the API's addition timestamp fields (`AddDate`, `AddedDate`, `Created`, or `CreatedAt`) kept separately from the grade's display date. Records without a valid addition date are not included in this filter.


### Account settings and child-specific dashboard

The bottom navigation has five destinations: overview, timetable, grades, homework, and settings. The settings destination contains the active child's display name and school-day status, per-module last-successful-update times, manual refresh, automatic refresh interval, saved-account switching, and the add-child action. Account switching and add-child controls are not shown on the other dashboard destinations. The settings view is scoped to the currently selected Librus account.

### Homework subject inference across timetable weeks

Librus homework assignments do not reliably include a subject. When a direct subject reference/name cannot be resolved, the app resolves the assignment teacher through embedded resources or the global `/Users` directory and infers the subject from that teacher's lessons across both the current and following timetable weeks, matching FSC's `buildTeacherSubjectMap([current, next])` behavior and the independent `ha-librus-synergia` implementation. A subject is assigned only when the teacher is associated with exactly one distinct subject across both weeks; ambiguous teachers remain without an inferred subject. The overview's upcoming assignments and the full homework list consume the same resolved homework model.


## Data freshness and manual refresh

Each encrypted Room module-cache record retains the timestamp of its last successful write. The app exposes this timestamp through the account-scoped cache without decrypting or displaying the payload. The authenticated dashboard shows the last successful cache update time for timetable (the currently selected week), grades, and homework; a missing timestamp is shown as not yet updated. Times are rendered in the device's local time zone.

The dashboard's **Pull from Librus** action requests profile, class metadata, the selected timetable week, grades, and homework sequentially using the currently selected account's existing authenticated session. It does not initiate a new login. A failed module request leaves its last valid cache and currently displayed data intact; other modules continue to refresh unless profile/class authorization indicates that the session is no longer authorized. Cache timestamps are refreshed only when a repository successfully writes validated data. Automatic refresh is opt-in and defaults to off. The user can select 6, 12, or 24 hours. WorkManager requires a connected network and a battery that is not low, so execution is best-effort rather than an exact clock schedule. The worker validates the already-saved encrypted session and never performs a credential login. Transient failures are retried; expired, absent, or unsupported sessions do not trigger a new login. Only the currently selected account is scheduled.
