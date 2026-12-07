# MojaSzkola architecture

Status: Android project scaffold, bundled protocol catalog, OAuth authentication, encrypted per-account session persistence, account registry, encrypted Room cache, offline dashboard, and data repositories for profile, class, timetable, grades, homework, and school notices are implemented. The Room cache is the source of truth for display. App startup, account switching, dashboard navigation, and timetable week navigation read local data only and never contact Librus. Librus requests are allowed only during initial login/data loading and explicit manual synchronization. Manual synchronization processes all registered accounts sequentially. Synchronization diagnostics are transient UI state from the latest manual run; after successful reauthentication, diagnostics for that account are cleared while other accounts' diagnostics remain visible. They are rendered only on the Settings tab, collapsed by default, and expand on tap. Dashboard content is top-aligned. Periodic background synchronization is disabled until reliable long-lived Librus sessions are supported. A restored cookie snapshot is renewed through Synergia's `/refreshToken` endpoint before foreground synchronization. Renewal is accepted only when HTTP 200 explicitly sets a valid `oauth_token` cookie. If renewal does not succeed, the coordinator checks the protected `/Me` gateway endpoint before changing account state. A data-module HTTP 401 triggers one refresh-and-retry attempt before `/Me` validation. Only a confirmed `/Me` HTTP 401 marks that account as requiring login; a valid, unavailable, or ambiguous validation result preserves the saved session and reports a temporary sync failure. Cached data remains available after session expiry, logout, or network failure. Each account has an independent cookie jar, encrypted session snapshot, and cache namespace.

## Launcher icon

The launcher uses the open-book mark with a turquoise check and yellow bookmark on a dark-blue background. `mipmap-anydpi/ic_launcher.xml` provides the legacy vector fallback. Android 8.0 and newer use `mipmap-anydpi-v26/ic_launcher.xml` and its round counterpart as adaptive icons, with a monochrome layer for supported themed-icon launchers. The existing local WebP launcher artwork is reused for the legacy icon and adaptive foreground; a local vector drawable supplies the monochrome themed-icon layer. No remote image or runtime asset dependency is used.

## Product

MojaSzkola is an independent Android school companion. The app name and repository name are both `MojaSzkola`. Initial Android application ID: `pl.mojaszkola.app`.

The first milestone is a private client for school information. The initial data areas are profile, timetable, and grades. Homework, tests, attendance, calendar, and messages follow after the first modules are stable. Librus mailbox support is read-oriented for browsing and announcements, with narrowly scoped write operations for composing and replying to messages.

## Trust boundaries

- The Android app performs authentication and all data requests directly to the school platform.
- The Librus protocol catalog is stored as an application asset and shipped with each APK version.
- MojaSzkola does not download protocol metadata from any external catalog service.
- Credentials, OAuth tokens, cookies, identifiers, grades, timetable, homework, messages, and upstream responses remain on the device.
- The catalog contains no executable code. A bounded Kotlin engine interprets only capabilities implemented in the APK.
- If the upstream protocol requires behavior unsupported by the engine, the APK must be updated. Do not claim that every upstream change can be fixed remotely.

## Runtime architecture

Logical boundaries (not necessarily separate Gradle modules):

- `protocol`: bundled catalog loading, schema/version validation, compatibility checks, and declarative interpretation.
- `transport`: HTTPS, cookie handling, redirect policy, OAuth/session flow, trusted-host enforcement.
- `domain`: stable models and normalization rules.
- `data`: repositories, Room persistence, refresh orchestration, and cache status.
- `app`: Compose UI, navigation, localization, and themes.

`LibrusAccountId` derives a stable SHA-256 identifier from a normalized Librus login; raw logins are not stored in Room keys or SharedPreferences names. `AccountScopedModuleCache` namespaces each module with an account-derived prefix, so cache reads, writes, deletes, and module clearing are isolated. `LibrusAccountSessionFactory` creates a separate cookie jar and encrypted session store for each account, with account-bound AES-GCM associated data. `LibrusAccountRegistry` persists up to three independent accounts and the active selection. `AppContainer` routes authentication and all implemented data repositories through the selected account runtime; the legacy single-account runtime remains only as a compatibility fallback. The `MojaSzkolaApplication` creates an application-scoped `AppContainer`. The container lazily provides `ProtocolCatalogRepository` backed by the bundled `assets/protocol/librus-protocol.json` file. Catalog loading performs local asset I/O only; it does not use a network transport or app-private catalog cache.

The protocol layer currently converts validated endpoint entries into typed, inert descriptors. It accepts only the built-in GET and POST method enum, validates endpoint identifiers and path forms, and supports only the catalog's constrained `Pages.Next` pagination policy. The parser does not resolve URLs or execute remote instructions.

`ProtocolUrlResolver` resolves a known endpoint ID using only catalog base URLs and the endpoint's declared path/query fields. Path placeholders are encoded as individual URL path segments. Query parameters not declared as string-valued fields for that endpoint are rejected. Resolved destinations are rechecked for HTTPS and the Librus host allowlist. The resolver returns an OkHttp `HttpUrl`.

`ProtocolRequestFactory` builds GET requests with a fixed JSON Accept header and continues to reject POST. `ProtocolAuthenticationRequestFactory` is a separate, narrowly scoped exception for Librus OAuth: it verifies the catalog-declared `oauth-login` endpoint host, path, and client ID, places device-entered credentials only in an `application/x-www-form-urlencoded` body, and constructs the fixed portal warm-up, 2FA completion, and optional Grant GET requests. It does not execute requests or persist credentials. These fixed authentication steps are explicit and bounded, not remote catalog instructions. `ProtocolHttpExecutor` still executes only bodyless GET requests.

`LibrusCookieJar` stores cookies only in memory and only when received from a trusted HTTPS Librus host. It checks that a cookie's domain matches the response host, then relies on OkHttp's cookie matching for domain, path, expiry, and Secure attributes when sending cookies. It rejects cookie domains outside `librus.pl`. The required `DZIENNIKSID` and `SDZIENNIKSID` cookies count as an established session only when both match the final gateway URL. The short-lived `oauth_token` cookie is renewed with the fixed `https://synergia.librus.pl/refreshToken` endpoint before foreground synchronization.

`LibrusCookieSnapshotCodec` serializes only the cookie fields required to reconstruct OkHttp matching behavior: name, value, domain, host-only flag, path, Secure, HttpOnly, persistence, and persistent-cookie expiry. The format is versioned and bounded to 100 cookies and 64 KiB. It rejects unsupported versions, malformed fields, non-Librus domains, and invalid paths. Expired persistent cookies are omitted individually so an expired `oauth_token` does not discard the still-valid session cookies. The codec returns plaintext JSON and must be used only with the encrypted session store.

`LibrusCookieJar.snapshotCookies()` returns a defensive copy of unexpired cookies. `restoreCookies()` validates the complete candidate set before replacing the jar, rejects untrusted domains, invalid paths, expired cookies, and excessive counts, and preserves cookie identity and OkHttp host/path/Secure matching behavior. Restoration is atomic with respect to the in-memory jar.

`LibrusRedirectResolver` resolves relative or absolute redirect locations without network I/O. It validates both source and target URLs against the HTTPS Librus host boundary and rejects chains beyond ten hops. `LibrusLoginResponseParser` extracts the optional `goTo` destination from the OAuth JSON response, falls back to the HTTP Location header, validates the selected target through the redirect resolver, and surfaces an explicit Librus login rejection. `LibrusAuthenticationTransport` executes only trusted GET requests and the exact modeled OAuth form POST, disables automatic redirects, uses the in-memory cookie jar, validates each redirect before following it, converts redirects to GET requests without forwarding credentials or arbitrary headers, and adds the fixed browser User-Agent required by the current Librus login flow, then caps response bodies at 2 MiB. TLS-backed MockWebServer integration tests exercise the real OkHttp path with synthetic certificates and credentials, including redirect conversion, domain/path cookie delivery, untrusted redirect rejection, the ten-hop limit, and response-size enforcement.

`LibrusLoginClient` implements the observed Synergia OAuth sequence: it clears stale cookies, warms up `https://synergia.librus.pl/loguj/portalRodzina`, submits credentials to the catalog-declared OAuth login endpoint, follows any validated `goTo` destination, completes `GET /OAuth/Authorization/2FA`, and attempts the optional `GET /OAuth/Authorization/Grant`. It checks the required `DZIENNIKSID` and `SDZIENNIKSID` cookies against the actual protected `me` gateway URL, not the OAuth URL where cookie path scoping can hide them. It returns that same protected URL for encrypted session persistence. A successful OAuth POST alone is not treated as an established session. `LibrusSessionPersistence` connects the cookie jar, versioned snapshot codec, and encrypted store: it saves only when both required cookies match the gateway URL, restores the complete cookie set atomically, rejects incomplete/corrupt/expired snapshots, and clears both memory and encrypted storage on logout or invalid restoration. `LibrusAuthenticationCoordinator` is created per account and receives that account's cookie jar and encrypted session persistence. Login uses the selected account runtime on `Dispatchers.IO`; a successful login is registered only after authentication succeeds. Startup and account switching restore encrypted cookies locally and do not call Librus. The Compose login screen clears the password field after success and presents generic network/authentication errors without exposing raw response bodies. During synchronization, the first protected data request determines whether Librus still accepts the saved session. HTTP 401 marks that account as requiring login but does not clear its offline cache or trigger repeated automatic requests. Network errors and unknown responses leave the session snapshot and cache intact. Profile, class, timetable, grades, and homework repositories use the matching account transport and encrypted cache. The initial post-login data load, manual action, and WorkManager use the same per-account synchronization routine. Manual and scheduled runs process every registered account sequentially; account locks prevent login, startup restore, logout/removal, and overlapping syncs from racing over the same cookie jar. Account switching changes only the local active-account pointer; it does not restore cookies or send requests. Timetable-week navigation reads only that account's Room cache and never contacts Librus. If the selected week has not been downloaded, the timetable shows an explicit empty-state message. A dedicated action on the timetable screen downloads or refreshes only the currently selected week through the established account-scoped session, refresh-token, retry, and lock path; other dashboard modules are not synchronized by this action. The screen displays the last successful cache update time for that week. Failed requests preserve the previous cached timetable and its timestamp. The account selector can switch among up to three accounts even when one has no valid session, because its local data remains accessible. Removing an account clears only its own cookie jar, encrypted session snapshot, and five user-specific Room cache modules (`timetable`, `homework`, `grades`, `profile`, `class`). The legacy single-account coordinator remains available only when no account-registry selection exists. The validated protocol catalog is loaded from the APK asset and is immutable for the installed app version. Orchestration tests use a synthetic executor; transport tests independently exercise OkHttp over local TLS. No test contacts Librus.

The initial Room cache stores a module identifier, a non-sensitive logical cache key, an encrypted payload, and its update timestamp. Payload encryption uses a dedicated Android Keystore AES-256-GCM key and separate authenticated associated data from session-cookie encryption. Plaintext personal data is never written to the Room table. The cache rejects empty or oversized payloads (2 MiB maximum), and an undecryptable record is deleted and treated as a cache miss. Cache operations must run off the main thread. The timetable repository stores fully parsed and substitution-enriched weeks by week start. A timetable request retries once after a network I/O failure or HTTP 5xx before falling back to the last known cache; cached fallback data is marked stale and does not advance the cache timestamp; homework stores the parsed assignment collection; and the grades repository stores the complete standard plus successfully loaded optional grade result. Profile and class metadata are also persisted in the encrypted module cache under non-identifying logical keys. The cache is always used for display, including when a sync request returns HTTP 401 or fails. A failed request never erases the last known good data. Logout clears only the in-memory cookie jar and encrypted cookie snapshot; the five user-specific Room cache modules remain available. Explicit manual refresh and optional periodic refresh use the same coordinator to synchronize every registered account. Each account is restored locally before its data requests; no separate `Me` session-probe request is sent. A confirmed HTTP 401 marks that account as requiring login, and subsequent manual/automatic sync attempts skip it until a successful login clears that flag. Periodic refresh defaults to off. The user can select 6, 12, or 24 hours. WorkManager requires a connected network and a battery that is not low, so execution is best-effort rather than an exact clock schedule. Transient failures are retried.


## Inbox messages

Status as of 2026-12-06: the native Kotlin mailbox client and Compose mailbox UI are implemented as an independent port of the observed WolnaSzkola request flow. This is implementation status only; live Librus authorization and end-to-end mailbox behavior remain unverified after the user's repeated 401 reports.

Implemented:
- Account-scoped `LibrusMessagesClient` with API-root selection in Gateway → API v2 → API v3 order.
- Initial messages preparation through `refreshToken`, TokenInfo/UserInfo, and Synergia `/wiadomosci2` and `/wiadomosci3`.
- Received-message loading from the Wiadomości SPA API, followed by selected-root Synergia JSON and legacy HTML fallbacks.
- Sent-message loading from SPA outbox/alternate sent routes, followed by legacy `/wiadomosci/6` HTML.
- Message details, recipient-group and recipient discovery, compose, and reply using the legacy Synergia form flow with live hidden fields and CSRF values.
- Recovery after messages API 401/403 or HTML: OAuth refresh, selected-root AutoLoginToken hand-off, `/loguj/{token}`, cookie host-copy, `/nowy/inbox`, messages preparation, and a real inbox retry; one saved-credential reauthentication stage follows if needed.
- The actual inbox/outbox/detail JSON response, not `/api/me`, cookies, or a successful HTML page, determines whether the messages-domain session works.
- SPA list requests preserve the browser-observed `sort=date:DESC` parameter and same-origin inbox Referer.
- Synergia HTML fallback rejects login and access-denied pages rather than interpreting them as an empty folder.

Not implemented: a persistent encrypted mailbox cache. Automated tests are synthetic protocol simulations and do not prove that Librus accepts the live account's SSO hand-off. The user's latest device diagnostics still report unauthorized responses during mailbox recovery. Do not claim the mailbox works or publish a release until inbox, sent, details, recipient lookup, send, and reply have been verified against a real Librus account. Tokens, cookie values, credentials, identifiers, response bodies, and message content must never enter logs or diagnostics.

## User-created additional weekly activities

Users can create recurring additional activities for each child account with a weekday, title, teacher, and place. Activities are stored in the account-scoped encrypted local module cache, never sent to Librus, and cleared when that child account is permanently removed. The timetable shows activities for the selected weekday in a separate section after Librus lessons. They have no configured time slot, so the app does not infer a time or treat them as timetable conflicts. The user can add, edit, and delete entries.

## Timetable homework and exam indicators

The homework and exam lists display each valid due date with the date on the first line and its localized weekday directly below, using the active app locale. This compact vertical layout keeps the date from consuming horizontal space needed by assignment content. ISO and Polish-formatted dates are supported; unparseable dates remain unchanged.

Each timetable lesson is matched to locally cached homework and exam entries by exact calendar date and subject name (case-insensitive after trimming). A pencil icon marks homework and a notebook icon marks a test; both indicators may appear together. Tapping any lesson opens its details and all matching assignment/test descriptions. Missing or invalid dates and blank subjects are not guessed. The feature uses the existing on-device homework cache and introduces no additional network requests.

## Application updates

The Settings screen checks the GitHub Releases API at `https://api.github.com/repos/servitantgit/MojaSkola-releases/releases/latest` for the newest published release with a matching `mojaszkola-<version>.apk` asset. Release metadata and APK assets live in the public `servitantgit/MojaSkola-releases` repository; application source remains in the private `servitantgit/MojaSzkola` repository. The release workflow writes to the public repository using the `RELEASES_REPO_TOKEN` Actions secret, scoped to that repository. Semantic version comparison includes prerelease identifiers, so a newer release candidate can be offered without treating an older stable/prerelease as newer by string sorting. Draft releases, non-matching APK names, mismatched asset/tag versions, and non-GitHub HTTPS asset URLs are ignored.

APK downloads are delegated to Android DownloadManager and survive app process restarts. The app stores only the DownloadManager ID, target version, and optional SHA-256 digest in app-private preferences. Before installation, a provided GitHub asset digest is verified by streaming the downloaded file. Android's package installer performs the package/signature compatibility checks. The user must explicitly allow installs from MojaSzkola on Android 8+ and confirm installation; silent installation is not supported. The APK retains the same application ID and signing identity, so normal upgrades preserve the encrypted session store, Room cache, and account registry.

The updater reads only public GitHub release metadata and downloads the release asset. It does not send Librus credentials, cookies, or personal school data to GitHub. No background update installation is scheduled.

## Data and offline behavior

- Room is the local source of truth for UI.
- Display the last valid cache while refresh runs.
- Update cached data transactionally only after a response is parsed and validated.
- Distinguish a successful empty response from partial failure and unavailable sources.
- A failed request must not erase the last known good data.
- Track last successful refresh per data module.
- Dashboard data modules remain offline-viewing/read-only. The only approved write-back exception is the mailbox's explicit compose and reply workflow, isolated behind its dedicated transport.

Failures in one data module must not block other modules.## Security and privacy

- Keep credentials, cookies, and tokens on-device.
- Protect secrets using Android Keystore-backed storage.
- Permit only HTTPS requests to explicitly trusted upstream hosts.
- Never forward cookies or authorization headers across hosts or to untrusted redirects.
- Never log secrets, full personal responses, or message contents.
- Do not add telemetry by default. Any future anonymous diagnostics require a separate explicit product decision.

## Compatibility workflow

1. Reproduce upstream changes against Librus using a controlled test account.
2. Verify transport, authentication, endpoint behavior, and actual response shapes.
3. Add synthetic fixtures and regression tests without personal data.
4. Publish a new catalog version if the change fits the existing engine capabilities.
5. Update the APK first if the required behavior is not supported by the engine.
6. Keep catalog and engine compatibility explicit.

Do not run frequent automated logins against the upstream service.

## Delivery sequence1. Initialize the Android project and CI baseline.2. Bundle the protocol catalog, validate its schema/version, and enforce safe compatibility handling.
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
- [x] Bundled protocol catalog asset, validation, and compatibility checks added.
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
- [x] Librus OAuth sequence: portal warm-up, credential POST, validated destination traversal, mandatory 2FA completion, optional Grant, and gateway-scoped two-cookie verification.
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
- [ ] Background synchronization: intentionally disabled until Librus supports reliable long-lived sessions in background execution.
- [ ] Tests, attendance, calendar, and messages.


## Current-user profile

`LibrusProfileRepository` reads the catalog-declared `me` endpoint through `ProtocolRequestFactory` and `LibrusAuthenticationTransport`. It parses the Gateway API 2.0 `Me` envelope into `Account`, `User`, nullable `Class`, and primitive `Refresh` fields. The `User.FirstName` and `User.LastName` properties are read as optional strings and combined for display when available. `Account`, `User`, and `Class` remain JSON objects because the upstream Gateway API schema treats their properties as open records; no class-name or school-name mapping is assumed. The repository returns explicit unauthorized, unavailable, and unknown outcomes and does not persist or log personal data. The repository is constructed with the selected account's cookie jar and is invoked after that account's validated startup session or successful login. The UI displays only the `User.FirstName` and `User.LastName` fields, when present; class and school names remain undisplayed because their mapping is not confirmed. Profile data is persisted as an encrypted cache payload under the logical `current` key; no personal identifiers are included in cache metadata.


## Homework assignments

`LibrusHomeworkRepository` reads actual assignments from the catalog-declared `homework-assignments` endpoint (`GET /HomeWorkAssignments`). It separately reads the general `/HomeWorks` agenda and includes only entries whose category or text matches the test/exam markers; category IDs are resolved through `/HomeWorks/Categories`. Trips, meetings, and unrelated agenda entries are excluded. The optional agenda lookup cannot invalidate a successfully parsed homework collection. The repository accepts the catalog's documented collection property variants and resource envelope, resolves subject references from embedded response resources and supplements missing IDs from the catalog-declared `GET /Subjects` directory (matching the grades repository). It resolves both object and primitive ID references, including a subject nested under `Lesson`, before the same homework model is consumed by the overview and homework screens. When an assignment has no subject reference or usable subject name, the repository may infer a subject from the loaded timetable only if that teacher is associated with exactly one distinct subject; teachers with multiple subjects remain unresolved rather than being guessed. Teacher references are resolved from response resources and the global catalog-declared `GET /Users` directory, including assignments that contain only a teacher ID; the resolved teacher name is then used for the conservative timetable fallback. Due dates are normalized to their date portion. If the optional directory lookup fails, embedded names and any direct subject names remain usable. It returns explicit unauthorized, unavailable and unknown outcomes; a valid empty collection is distinct from an unsupported response. Homework assignments are displayed in the authenticated screen and persisted in the encrypted module cache for offline fallback. Tests use synthetic data only.


## Multiple Librus accounts

Each saved Librus account has an independent cookie jar, encrypted session snapshot, and cache namespace. The Android foundation adds `LibrusAccountId`, derived from the normalized login with SHA-256, `AccountScopedModuleCache`, and `LibrusAccountRegistry`. The registry model supports up to three account references, updates duplicate logins by derived ID, persists an active selection through an injected storage interface, and stores no raw login or password. It validates stored IDs and repairs an invalid active selection by falling back to the first valid account. `SharedPreferencesLibrusAccountRegistryStorage` persists the registry locally. `LibrusAccountSessionFactory` creates a distinct cookie jar and encrypted session store for each account; account-specific AES-GCM associated data binds each ciphertext to its opaque account ID. `AppContainer` exposes the registry, session factory, and account-scoped cache factory. Login registers an account only after successful authentication. Startup restores the selected account's encrypted session locally without server validation. Account selection changes only the local active-account pointer; session restoration is deferred until an explicit or scheduled sync. The registry also persists a `requiresLogin` flag after a missing session or HTTP 401; successful login clears it. Profile, class, timetable, grades, and homework requests use the selected account's cookie jar and cache namespace. The Compose screen supports up to three saved accounts, switching between them, and adding another account without deleting the current one. A successful profile response updates the account's display label. Removing an account clears only its own session and five cache modules. The legacy single-account runtime remains as a compatibility fallback for sessions created before the account registry was introduced. Account switching and data routing are covered by synthetic account/session/cache tests and Android CI, but have not yet been verified against multiple real Librus accounts. Persist Librus login and password only after a successful user-initiated login, encrypted in app-private storage with a dedicated Android Keystore AES-256-GCM key and account-ID authenticated data. Credentials never leave the device. Logout retains them for automatic reauthentication; permanent account removal deletes them.


## Authenticated dashboard UI

Dashboard sections use compact content layouts with rounded cards, compact labels, and clear accent colors; the decorative page-header banners are omitted from Grades, Homework, Tests, and Settings to reclaim vertical space. A user-selected light or dark Material color scheme is persisted locally in the `mojaszkola_appearance` SharedPreferences file; it is presentation-only and does not affect Librus sessions or cached data. Each child account also has an independent selected accent/background tint from a fixed accessible palette, stored locally under its opaque account ID. The tint subtly colors the app background, surfaces, and accent controls in both light and dark modes; removing an account also removes its color preference. No school data or credentials are involved. Timetable, grades, homework/tests, and account settings retain their existing data sources, sorting, filters, week navigation, substitution details, cache freshness, account actions, and sync behavior; this is a presentation-only change.

The authenticated Compose screen is organized as a compact dashboard with five destinations: overview, timetable, grades, combined homework/tests, and settings. The overview uses a child-facing visual hierarchy: a personalized greeting, a colored daily-plan panel, three compact navigation metrics, a local-data freshness/status strip, a visible substitutions alert when the selected timetable cache contains replacements, recent grades, and upcoming homework. Metric counts are derived only from cached Librus records; no average or unsupported school data is invented. The overview shows the first name from the saved account label and keeps account management in Settings. The visual system uses a light indigo/blue palette, mint and warm accent surfaces, rounded cards, and labeled bottom navigation. The timetable displays all seven days from Monday through Sunday in a compact horizontally scrollable day selector, selects the current day by default for the current week (Monday for another week), and shows the selected day's lessons below. The timetable tab uses the week and day dates as its headings; it does not repeat the word “Розклад” or show lesson totals. Empty days remain selectable so future clubs and activities can be added without changing the weekly structure. The five bottom navigation destinations are pinned to a bottom navigation bar and use compact thematic icons with visible short labels to fit narrow screens. The timetable entries are grouped by date and rendered as lesson rows with period, time, subject, room, teacher, and explicit cancellation/substitution details. A substitution row shows only the active lesson's subject, teacher, and classroom. Tapping the row opens a `Було` / `Стало` dialog with date, lesson number, time, subject, teacher, classroom, and any note. Missing original values are not replaced with current values, preventing misleading duplicate details. Unchanged placeholder substitution flags are suppressed, using the established timetable behavior. Grades are presented as a bordered table with one row per subject, a dedicated subject column, and individual grade cells arranged horizontally from oldest to newest. Numeric percentage grades use consistent colored badges in the overview, table, and detail dialog: 0–20 red, 21–40 orange, 41–60 yellow, 61–80 light blue, and 81–100 green. Symbolic and descriptive values use the neutral surface/surface-variant colors rather than the theme's secondary container, which is intentionally green in dark mode. On narrow screens, the grade cells scroll horizontally while the subject column remains visible. Selecting a grade opens its date, category, semester, teacher/author, and comment details. The combined homework/tests destination has an internal switcher fixed immediately above the bottom navigation, outside the vertically scrolling content, preserving the two source datasets as separate types. The selected list remains stable while navigating within the dashboard. Actual homework comes only from `/HomeWorkAssignments`; tests and exams are selected from the general `/HomeWorks` agenda using category/title matching and category labels from `/HomeWorks/Categories`. Both lists show today and future items by default; homework is sorted newest-date-first, while tests and exams are sorted nearest-date-first. Past items are collapsed behind an explicit count and can be expanded. Undated or malformed-date records remain visible rather than being silently discarded. The UI consumes typed repository results only; it does not calculate unsupported averages or invent attendance data. Navigation and presentation changes do not alter login, account isolation, or encrypted caching.

### Data freshness and manual refresh

Each encrypted Room module-cache record retains the timestamp of its last successful write. The app exposes this timestamp through the account-scoped cache without decrypting or displaying the payload. The authenticated dashboard shows the last successful cache update time for timetable (the currently selected week), grades, and homework; a missing timestamp is shown as not yet updated. Times are rendered in the device's local time zone.

The dashboard's **Pull from Librus** action invokes the synchronization coordinator. Each run processes all registered accounts in sequence, using each account's own restored encrypted session and cache namespace. A per-account lock prevents duplicate manual requests for the same account. Before fetching profile, class metadata, the selected timetable week, grades, and homework, the coordinator calls Synergia's `/refreshToken` endpoint with that account's cookies. Renewal is accepted only when the response is HTTP 200 and explicitly sets a valid `oauth_token` cookie. If renewal does not succeed, the coordinator checks the protected `/Me` endpoint; only a confirmed `/Me` HTTP 401 marks the account as requiring login. If a data module returns HTTP 401 during the fetch, the coordinator attempts one refresh and retries the account sync once before validating `/Me`. Only a confirmed `/Me` HTTP 401 marks the account as requiring login; a module-specific 401 with a valid `/Me` session does not invalidate the account. Unavailable or ambiguous validation preserves the session and reports a temporary failure. A failed module request leaves its last valid cache intact. Cache timestamps change only after a repository successfully writes validated data. Periodic background refresh is currently disabled and has no user-facing setting. On application startup, the app cancels any periodic Librus refresh work registered by older versions. Reconsider background synchronization only after reliable long-lived Librus session support has been implemented and verified.

### Transactional account switching
The launcher Activity handles orientation, screen-size, and keyboard-visibility configuration changes without being destroyed. Compose therefore retains the in-memory authenticated UI and does not rerun startup session restoration merely because the device was rotated. A real Activity/process recreation restores the encrypted session locally and loads the Room cache; it does not validate the session against Librus. Encrypted session snapshots are written after successful login and when the account-scoped cookie jar detects a real change to the required session cookies. Ordinary authenticated responses do not trigger writes. If an account runtime still has both required gateway-scoped cookies in memory but its encrypted snapshot is absent, restoration re-persists that account's own in-memory session; it never borrows cookies from another account.

When a user selects another saved Librus account, the app changes only the active account selection and reads the target account's Room cache. Cookie restoration is deferred until synchronization. Even if no session snapshot exists or Librus previously rejected the session, the account's cached data remains accessible. No Librus request is sent while switching. Diagnostic logging records only the local restore-result category and does not include account IDs, credentials, cookie values, request URLs, or response bodies. Synchronization diagnostics may include cookie names and remaining TTL only.




### Local encrypted Librus credentials and Android Autofill

The login form exposes the Librus username and password fields through Compose Autofill content types (Username and Password), so the active Android Autofill service, such as Google Password Manager, can recognize and fill the form. After successful authentication, the app commits the Autofill operation while the fields are still present; Google Password Manager may continue offering to save or fill credentials.

Separately, after OAuth succeeds, MojaSzkola stores the login and password for that account in app-private SharedPreferences as AES-256-GCM ciphertext. A dedicated non-exportable Android Keystore key protects this credential vault; authenticated additional data binds each encrypted record to its SHA-256 account ID. The credential vault uses a separate key alias from session-cookie and cache encryption. Plaintext credentials exist only in memory while the login request is being made and are never logged, backed up, or sent to Cloudflare or another service. The account registry continues to store only opaque account IDs and display labels.

When a foreground synchronization confirms that an account session has expired, the app attempts one fresh OAuth login using that account's locally decrypted credentials, then resumes the same synchronization path. A Librus credential rejection clears the rejected saved credentials and leaves the existing manual reauthentication dialog available. Missing credentials, transient failures, and other unsuccessful automatic attempts also fall back to that dialog; cached school data remains available. Logging out clears only the session and retains credentials. Permanently removing an account deletes its credentials together with its session and cache. Removing the app or clearing its app data removes the local vault; no credential migration from Google Password Manager is attempted.

### Reauthentication for accounts whose sessions have expired

The account registry stores only a hashed login reference and display label. The separate encrypted credential vault stores each successfully authenticated account's login and password, bound to its account ID. For accounts created before the vault was introduced, or when saved credentials are unavailable, the manual reauthentication dialog remains available. The user-entered login is checked against the selected account ID before network authentication; a mismatch is rejected without creating or changing an account.

A successful login updates the existing registry entry, clears only that account's reauthentication flag, persists its own encrypted session, and performs its initial data sync through the normal account-locked path exactly once. The UI then proceeds to the next account. A failed login leaves the dialog open for retry; skipping or dismissing it advances to the next account. Skipped or still-failing accounts remain registered and keep their encrypted offline caches. Reauthenticating one account does not clear or modify another account's session, login flag, or cache. Background WorkManager synchronization is disabled; the app does not attempt credential login outside an explicit foreground login flow. Session persistence diagnostics distinguish missing, corrupt, incomplete, and restored snapshots. Synchronization diagnostics may report only cookie names and remaining TTL, never snapshot contents or cookie values.


### Session cookie snapshot refresh

The account-scoped cookie jar detects changes to `DZIENNIKSID`, `SDZIENNIKSID`, `oauth_token`, and `DeviceCookie`, and signals its matching persistence service once per response. The encrypted snapshot is refreshed only when the complete required session-cookie pair still matches the trusted gateway; unrelated responses and unchanged cookies do not write storage. Cookie change notifications run after the jar lock is released. Confirmed session-validation HTTP 401 continues to clear the session, while transient or ambiguous validation failures preserve it. This mechanism does not change module caches or account-switch network behavior.


## Account logout and removal

Logging out of a saved account clears only that account's in-memory cookies and encrypted session snapshot. Its account-registry entry and account-scoped offline cache remain, so the user can sign in again without recreating the account. The separate **Remove account** action clears that account's session, offline module cache, and registry entry. Removing the active account selects the next remaining registry entry; removing another account does not change the active selection. Both operations are scoped to one account and do not affect other accounts. A fresh local installation uses the ordinary Librus sign-in flow; no local session migration is performed.


## In-app application updates

AppUpdateManager checks the public GitHub Releases API only after the user taps **Check for updates** in Settings and compares release tags with the installed semantic version. The compact Settings control shows only the installed version and the check button. The result is presented in a dialog: an available update shows its version and APK size with an **Update** action; an up-to-date result confirms the installed version. The user explicitly starts the update; Android DownloadManager downloads the APK and exposes its normal system download notification. The app also tracks progress independently of the Settings screen while it remains active or is backgrounded. When the download completes, the app verifies the GitHub-provided SHA-256 digest when available and opens the Android package installer automatically. A pending install is persisted so returning from Android's per-source install permission settings resumes the installer without requiring another tap.

Android always owns the final installation confirmation for an ordinary app installed outside a managed/system-device context. MojaSzkola cannot silently replace itself. If Android has not yet granted this app permission to install packages from this source, the app opens the relevant system settings and resumes installation when the user returns. The Android installer then asks the user to confirm the update.

An in-place update preserves the app's private Room database, encrypted sessions, account registry, and preferences when the APK uses the same application ID (pl.mojaszkola.app), is signed with the same release certificate, and has a higher versionCode. Uninstalling the app, clearing its storage, changing the signing certificate, or publishing a non-increasing version code is not an in-place update and must not be used for normal releases. The release pipeline must keep the signing key stable and increment versionCode for each published APK.

Update discovery runs only when manually requested from Settings. It does not poll GitHub continuously while the app is closed and does not send background update notifications. After download and SHA-256 verification, the Android package installer is opened automatically; there is no separate installer button in the app.
### Synchronization diagnostics
A foreground manual synchronization returns structured `SyncDiagnostic` entries alongside the account totals. Each entry identifies the account label, affected module, stable three-digit code, user-facing explanation, and safe technical detail. The dashboard displays these entries across all tabs until the next manual synchronization or logout. Diagnostics never include credentials, cookie values, account IDs, request URLs, or response bodies. Session diagnostics may include only cookie names and remaining TTL (or `session` for session cookies); cookie values, domains, and paths are never included.
The stable code catalog is: `001` empty response, `002` confirmed expired session, `003` forbidden, `004` rate limited, `005` Librus server error, `006` temporary unavailability, `007` unsupported/invalid response, `008` partial sync, `009` local storage error, and `010` internal app error. Current repository result types expose confirmed session expiry (`002`), generic unavailability (`006`), and unknown/unsupported results (`007`). Codes `001`, `003`-`005`, and `008`-`010` are reserved in the catalog but are not emitted until the lower layers expose enough evidence to distinguish them reliably. In particular, `006` deliberately does not claim whether the cause was network failure or HTTP 5xx: the current repository result API conflates those cases and does not retain the status code. No HTTP status is guessed. A module-specific HTTP 401 still triggers `/Me` validation; only confirmed expiry produces `002`.


Cached fallback is explicitly marked on typed module success results via `fromCache`. Manual sync therefore reports code `006` even when an old cache lets the UI keep showing usable data; it does not mistake cached fallback for a fresh Librus response. The exact underlying HTTP/network cause remains unspecified until the transport preserves it.


## Grade color classification

Only point grades carry a percentage for color classification. The percentage is calculated from Librus `PointGrades.GradeValue` divided by the matching `PointGrades/Categories.ValueTo`; a plain numeric-looking display value is not assumed to be a percentage. Ordinary 1–6, symbolic, descriptive, free-text, and behaviour grades use a fixed neutral gray unless Librus provides a verified point percentage. The color bands are 0–20 red, 21–40 orange, 41–60 yellow, 61–80 light blue, and 81–100 green. Numeric grade labels are presentation-formatted to remove insignificant trailing decimal zeroes (for example, `87.00` displays as `87`) without modifying stored values or percentage calculations.


## Project attribution

The Settings screen includes an About section identifying the application author as **Servitant** and linking to the public project and releases repository: https://github.com/servitantgit/MojaSkola-releases. The public releases repository contains a `NOTICE` file with the same attribution. The source repository remains private.


## Interface language

The app defaults to Polish on a fresh installation. The selected interface language is stored locally in the `mojaszkola_language` preferences and can be changed between Polish and Ukrainian in Settings. `MainActivity.attachBaseContext` applies the saved locale before UI composition; changing the selection recreates the Activity. UI copy is stored in Android string resources: Polish is the base resource set in `res/values/strings.xml`, and Ukrainian overrides are in `res/values-uk/strings.xml`. Compose resolves these resources against the selected locale. Dynamic labels use resource-backed prefixes while preserving Librus-provided values. Date names and weekday abbreviations follow the selected locale, lesson counts use localized Android plural resources, and synchronization diagnostics use localized resource-backed titles, messages, and technical descriptions. Login, account-switching, session-restore, and app-update status messages use resource-backed translations and formatted placeholders. Homework, exam, and synchronization-problem counts use localized Android plural resources. Missing or unsupported saved language values resolve to Polish; only Polish and Ukrainian can be selected. Librus-provided content, including subject and teacher names and assignment descriptions, remains in the language supplied by Librus.


## Compact dashboard app bar

The authenticated dashboard uses a compact 56 dp top bar below the Android status-bar inset. The launcher retains the application label, while the Activity-level label and window title remain empty. The top bar shows the active child's name as the profile selector; when multiple accounts are registered, its dropdown switches the active account using the existing local-only account-selection flow and cached data. A single **Оновити** action starts the existing manual synchronization of all registered accounts. The redundant current-section title and overflow menu are omitted because section navigation and Settings already have dedicated bottom-navigation destinations. Account management in Settings retains add/remove actions but does not duplicate profile switching. The bottom navigation, session handling, cache isolation, and synchronization scope remain unchanged.


## Settings layout

The Settings destination groups controls into distinct cards: synchronization status, per-module freshness, and the explicit all-account refresh action; appearance mode and the active child's color palette; interface language; and application attribution. Synchronization diagnostics remain a separate expandable card above these sections. This is a presentation-only organization: it does not change account/session behavior, sync scope, local preference keys, language persistence, or update behavior.


## School notices (Ogłoszenia)

The Tasks destination includes a third filter for school notices alongside homework and tests. Notices are fetched from the Synergia gateway using the existing account-scoped session and the bundled GET-only `school-notices` endpoint (`/SchoolNotices`). The supported fields are the string identifier, subject, content, creation date, validity start/end dates, and Librus' `WasRead` flag. The app displays notice content and available dates in descending creation-date order. It does not call Librus' mark-as-read operation; viewing a notice is read-only. The notice collection is stored in the account-scoped encrypted Room cache under module `announcements`, and remains available offline. Manual all-account synchronization refreshes this module with the other dashboard data. HTTP 401 follows the existing session-validation path; HTTP 403 is reported as access forbidden; transient failures retain cached notices.

## Mailbox session and fallback architecture

Protocol behavior is tracked against the working reference project: https://github.com/adrbogacz/WolnaSzkola. Source points: `src/librus/client.ts` (API root selection, inbox/sent/detail, recovery, compose/reply), `src/librus/http.ts` (session cookies and redirects), `src/librus/normalize.ts` (message normalization), and `src/librus/scrape.ts` (legacy HTML parsing).

The WolnaSzkola reference selects its API root from the first successful `/Me` response in Gateway → API v2 → API v3 order during login. The Android mailbox client performs the same ordered `/Me` probes before mailbox bootstrap because its existing login/session model does not retain that root. `/Me` selects the Synergia API root; it does not validate the separate messages-domain session. The selected root is reused for TokenInfo, UserInfo, AutoLoginToken, and the JSON fallback endpoints.

Cookie transfer is a hand-off operation, not ordinary bootstrap behavior: do not proactively clone Synergia cookies to the messages host. After a successful AutoLoginToken visit to `wiadomosci.librus.pl/loguj/{token}`, copy the Synergia cookies to the messages host, visit `/nowy/inbox`, and re-activate the messages session. Validate recovery with the actual messages SPA inbox/outbox endpoint, never with `/api/me` alone.

The Kotlin mailbox port follows the working WolnaSzkola sequence (reference commit `061c5b20e6d3cee22aad85e1d75e900f0e052088`):
1. Select the API root by probing `/Me` in Gateway → API v2 → API v3 order; use that root for subsequent authentication resources.
2. Prepare Wiadomości: `/refreshToken` → `/Auth/TokenInfo` → `/Auth/UserInfo/{identifier}` → Synergia `/wiadomosci2` → `/wiadomosci3`.
3. Inbox: `/api/inbox/messages?page=1&limit=80`; sent: `/api/outbox/messages?page=1&limit=80`, then `/api/sent/messages?page=1&limit=80`; details use inbox/outbox detail endpoints, then legacy Synergia HTML and `/Messages/{id}` fallback.
4. On messages API 401/403/HTML: refresh OAuth → `/Auth/AutoLoginToken` → `/loguj/{token}` → copy the complete unexpired Synergia cookie set to the messages host → visit `/nowy/inbox` → repeat Wiadomości preparation → retry. If retry fails, perform one saved-credential re-login and retry.
5. Recipient discovery uses the compose page and `POST /getRecipients`; compose/reply uses the Librus-generated hidden fields, CSRF request key, `GET /wiadomosci/3/5/{id}` for replies, and `POST /wiadomosci/5`. Only a positive Librus success notice confirms sending.

The current Android implementation includes inbox, sent, details, recipient groups/recipients, compose/reply, and UI. Mailbox caching is not implemented. Automated tests are protocol simulations and do not establish live-account authorization. **Publication remains blocked** until the user verifies inbox, sent, detail, and send/reply on a real Librus account.

## 2026-12-07 — ізольований тест трьох способів поштової авторизації
У main додано тимчасову діагностичну панель у вікні пошти з трьома незалежними кнопками:

1. **OAuth AutoLoginToken** — вибір API root через /Me, refreshToken, /Auth/AutoLoginToken, перехід /loguj/{token}, cookie host-copy і /nowy/inbox.
2. **Legacy MultiDomainLogon / AutoLogon** — ручне проходження redirect chain, починаючи з /wiadomosci2, з фіксацією кожного hop і Set-Cookie. Це перевіряє протокольну гіпотезу з dziennikGG; не вважається підтвердженим успішним flow.
3. **Direct /wiadomosci3** — ручне проходження redirect chain від /wiadomosci3, додаткова перевірка /api/me лише як діагностичного показника.

Після кожного сценарію виконується однакова контрольна перевірка /api/inbox/messages. Кожен запуск створює окремий LibrusCookieJar, початково скопійований зі знімка поточної сесії; жоден тест не змінює основний jar акаунта. Тести read-only: не надсилають повідомлень і не змінюють стан скриньки. У результаті показуються тільки статуси, host/path, назви cookies, HTML/JSON класифікація та кількість розібраних повідомлень. Значення cookies, токени, паролі й тіла відповідей не показуються.

**Що потрібно від реального тесту:** натиснути кожну кнопку окремо та передати три окремі результати. Позитивним результатом вважати не HTTP 200 на HTML-сторінці і не успішний /api/me, а успішний JSON-відгук inbox API з коректним розбором відповіді. На момент додавання функції CI ще виконується, а реальний тест на обліковому записі не проведено. Це діагностична збірка, не реліз пошти.

## Current Librus authentication and Wiadomości protocol (2026-12-07)

This section supersedes older authentication/mailbox flow descriptions above where they conflict. The reference is the unofficial librus-synergia 0.3.33 client, source revision 669ebc6365a91fd2ee6da5998fa5b3f0f09c4f0c:
- https://github.com/MichalZaniewicz/librus-synergia/blob/669ebc6365a91fd2ee6da5998fa5b3f0f09c4f0c/docs/authentication.md
- https://github.com/MichalZaniewicz/librus-synergia/blob/669ebc6365a91fd2ee6da5998fa5b3f0f09c4f0c/docs/messages.md
- https://github.com/MichalZaniewicz/librus-synergia/blob/669ebc6365a91fd2ee6da5998fa5b3f0f09c4f0c/src/librus_synergia/client.py
- https://github.com/MichalZaniewicz/librus-synergia/blob/669ebc6365a91fd2ee6da5998fa5b3f0f09c4f0c/src/librus_synergia/const.py

This is observed community behavior, not official Librus API documentation and not a runtime dependency.

### Required Synergia login sequence

1. GET https://synergia.librus.pl/loguj/portalRodzina with automatic redirects disabled; read Authorization URL from Location.
2. GET that Authorization URL with redirects disabled to initialize API-side cookies.
3. POST https://api.librus.pl/OAuth/Authorization?client_id=46 with action=login, login, pass, and the upstream browser-like XHR headers.
4. Parse JSON goTo. Resolve it against https://api.librus.pl/OAuth/Authorization?client_id=46&response_type=code&scope=mydata.
5. Manually follow every redirect hop as GET, preserving one account-scoped cookie jar and all intermediate Set-Cookie values; maximum 10 hops.
6. Treat the login handshake as established only when the redirect chain terminates and a new oauth_token cookie exists for synergia.librus.pl.

Do not insert the older explicit PerformLogin → Grant → TokenInfo → UserInfo sequence into this handshake unless new upstream evidence requires it. A protected /Me request may validate the resulting data session separately, but is not an extra OAuth redirect step. Credential POST itself is not proof of login.

The Kotlin request builder must match upstream headers: Accept, Accept-Language, Cache-Control, Origin, Pragma, Referer, Sec-Fetch-Dest, Sec-Fetch-Mode, Sec-Fetch-Site, User-Agent and X-Requested-With. Redirect GETs must not forward credential form bodies or arbitrary credential headers.

### Cookie persistence and session renewal

- Keep one cookie jar per Librus account.
- Persist allowlisted DeviceCookie from api.librus.pl with exact Path=/OAuth; it is not visible when filtering cookies only for https://api.librus.pl/.
- Persist cookie domain, host-only/domain flag, path, expiry, Secure and HttpOnly through the existing encrypted session store. Test export/import round-trip for DeviceCookie explicitly.
- GET https://synergia.librus.pl/refreshToken is successful only when it returns HTTP 200 and that response sets a new oauth_token. An old cookie already present in the jar is not evidence of renewal.
- Upstream refreshes after about 8 minutes idle and applies a 30-minute cooldown after a failed refresh. Keep retries bounded and persist rotated cookies.
- The upstream explanation that DeviceCookie likely marks a known device and helps avoid captcha is a hypothesis, not a confirmed causal guarantee.

### Wiadomości bootstrap and recovery

1. Use the main Synergia cookie jar for GET https://synergia.librus.pl/wiadomosci3.
2. Preserve cookies set by this response for wiadomosci.librus.pl.
3. Classify the response body. Brak dostępu may mean that the school has no messages module enabled; it is not automatically an expired-session marker. Distinguish it from login HTML and other access errors.
4. Call the real messages API. /api/me is supplementary identity/diagnostic data, not the bootstrap gate.
5. On messages API 401/403/other 4xx except 404, bootstrap once and retry the same request. If the retry is still 401, perform one full password login, bootstrap and retry once more. Do not loop.
6. Do not trigger password login for 404, 429, 5xx, network failures or timeouts without an independent signal that the Synergia session expired.
7. A successful mailbox result requires valid parsed JSON from the requested mailbox endpoint. HTTP 200 HTML, a bootstrap page, cookie presence or /api/me alone is not success.

Relevant endpoints include inbox/unread count, /inbox/messages, /outbox/messages, /<mailbox>/messages/{id}, /me, recipient types/groups/student-subjects, and /messages/reply. Listing messages does not mark them read; fetching a message detail does. Upstream docs mark reply as live-tested, while new-message sending is described from the web application's request shape but not yet live-confirmed. Keep destructive operations, archive/withdrawal and attachment download out of scope unless separately approved.

### Implementation status and gate

At the time this protocol was recorded, MojaSzkola's LibrusLoginClient and LibrusMessagesClient still implemented an older handshake/AutoLoginToken recovery design and therefore did not yet match this reference. This documentation entry does not imply the Kotlin implementation is already corrected. Follow future_mailbox.md in order: verify encrypted cookie snapshot and DeviceCookie path; port login; correct refresh lifecycle; port mailbox bootstrap/recovery; add synthetic regression tests; run CI; then use a normal signed Release for real-device validation. Do not publish a mailbox fix based only on green synthetic tests.
 
## Implementation status — 2026-12-07

The current Kotlin implementation has begun moving to the pinned librus-synergia 0.3.33 reference. The implementation and synthetic regression tests are recorded in future_mailbox.md. Latest code/test correction: 55b714239915f41d188844b75506ec5d141575e0.

- DeviceCookie is retained across new login attempts; encrypted session snapshot already preserves its domain/path attributes. The previous defect was clearing the whole jar before login, not a root-only snapshot.- Login now follows portal Location, authorization warm-up, credential POST, and the manual goTo/Location chain. The legacy explicit PerformLogin/Grant/TokenInfo/UserInfo sequence has been removed from the login handshake. /Me remains a separate protected-session check.
- Mailbox bootstrap now starts at Synergia /wiadomosci3 and the messages API is checked by parsed JSON. Old AutoLoginToken hand-off is no longer used.
- Recovery is bounded: one bootstrap retry, then at most one full login after a repeated 401 or rejected bootstrap. 404/429/5xx/network errors do not trigger password login. Brak dostępu is distinguished as possible missing school module.- refreshToken success requires HTTP 200 plus oauth_token in that response's Set-Cookie; body text alone is not proof.
- CI #928 ran 320 tests; only a stale User-Agent assertion failed. It was corrected in 55b7142. The rerun for 55b7142 is pending. No new release or real-device verification has occurred.
- Remaining: CI green confirmation, refresh idle/cooldown coordination, tests for 429/5xx and refresh-without-new-cookie, then real-device test. Do not treat synthetic tests as proof of the user's live mailbox access. 
## Latest implementation verification — 2026-12-07

The current Kotlin implementation is documented in future_mailbox.md. CI #951 for commit dd06ad7745d4aaf887e9c7ecd4c605de645c3ac0 passed: Android compile, unit tests, and debug APK build/upload succeeded. Release signing/publishing was skipped.

The implementation now uses the current portal → Authorization warm-up → credential POST → manual goTo/Location chain, preserves DeviceCookie across login, validates oauth_token from cookies, and checks /Me separately. The messages client uses /wiadomosci3 bootstrap and bounded recovery; it no longer uses the old AutoLoginToken hand-off. A persistent per-account refresh state applies an 8-minute idle threshold and 30-minute failed-refresh cooldown, with activity updated by account transport responses.

CI green is synthetic verification only. The new flow has not yet been tested on the user's real Librus account, and no new signed release has been published for this code. Live mailbox access remains unconfirmed.
 
## Librus protocol update — 2026-12-07

The current Kotlin implementation is on main and passed CI #972 (Android compile, unit tests, debug APK build/upload): https://github.com/servitantgit/MojaSzkola/actions/runs/47778285176

Confirmed source rules now implemented:
- Login preserves API-domain DeviceCookie, DZIENNIKSID and SDZIENNIKSID with their original paths, while clearing old Synergia and messages-domain sessions before a new login.
- Captcha detection runs on the credential POST and OAuth redirect responses, not on the authorization warm-up page.
- Session refresh is triggered after 8 minutes idle OR 2 hours since the last successful login/refresh. Failed refreshes have a 30-minute cooldown. A protected API 401 can force refresh immediately, but cannot bypass that cooldown.
- The response must set oauth_token in Set-Cookie and the jar must contain it; a token-like response body is never accepted.
- The same refresh state is shared per account and activity is updated by completed account transport responses.
- Mailbox bootstrap is GET /wiadomosci3 followed by parsed JSON from the mail API. 404/429/5xx/network errors do not cause password-login loops; repeated 401 permits one full login and final retry. Brak dostępu is treated as possible missing school module.

CI does not prove live Librus access. The current code still needs a signed release and on-device test of login, refresh, bootstrap and parsed inbox messages. No release for this implementation has yet been published.
 
## 2026-12-07 — MojaSzkola 0.1.75 published

Release workflow #979 succeeded: https://github.com/servitantgit/MojaSzkola/actions/runs/47778897826

- versionName 0.1.75 / versionCode 77.
- Debug build and unit tests passed.
- Permanent signing key prepared; signed release APK built and signature verified.
- Public releases repository credential verified and GitHub Release publishing succeeded.
- Tag: v0.1.75 in servitantgit/MojaSzkola-releases. The workflow uploaded the APK and SHA-256 file.

This release contains the new current Librus OAuth, API cookie preservation, 8-minute idle / 2-hour age refresh, 30-minute cooldown, forced refresh after protected 401, and Wiadomosci bootstrap/recovery.

The mailbox is not yet confirmed on a real account. Next gate is the user's in-app update and real-device test; only a parsed inbox JSON response proves mailbox API access. Do not treat successful Synergia login, HTTP 200 HTML, or green unit tests as live mailbox success.


## Mailbox operational status — 2026-12-07

The user has confirmed that received and sent messages both work on a real account. The temporary three-button authentication experiment panel and its dedicated experiment runner were removed. The production mailbox flow remains in place; this cleanup only removes diagnostic UI and its unused callback/service plumbing.
