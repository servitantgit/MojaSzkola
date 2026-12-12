# MojaSzkola architecture

Status: Android project scaffold, bundled protocol catalog, OAuth authentication, encrypted per-account session persistence, account registry, encrypted Room cache, offline dashboard, and data repositories for profile, class, timetable, grades, homework, and school notices are implemented. The Room cache is the source of truth for display. App startup, account switching, dashboard navigation, and timetable week navigation read local data only and never contact Librus. Librus requests are allowed only during initial login/data loading and explicit manual synchronization. Manual synchronization processes all registered accounts sequentially. Synchronization diagnostics are transient UI state from the latest manual run; after successful reauthentication, diagnostics for that account are cleared while other accounts' diagnostics remain available in memory. Network/HTTP and synchronization diagnostic panels are currently hidden from the Settings UI, but their collection, ring buffer, and rendering code are retained for possible future reactivation. Frekwencja's explicit local copy action for justification diagnostics remains visible. Frekwencja also offers an explicit local copy action for justification diagnostics; it includes dates, lesson numbers, type labels, justification periods/status/counts, and sanitized raw date/number fields, but excludes names, school/account/record identifiers, credentials, cookies, and parent text. It is not logged or transmitted automatically. Dashboard content is top-aligned. Periodic background synchronization is disabled until reliable long-lived Librus sessions are supported. A restored cookie snapshot is renewed through Synergia's `/refreshToken` endpoint before foreground synchronization. Renewal is accepted only when HTTP 200 provides a valid `oauth_token` either as a Set-Cookie value or in the response body, and the required Synergia session cookies are available. If renewal does not succeed, the coordinator checks the protected `/Me` gateway endpoint before changing account state. A data-module HTTP 401 triggers one refresh-and-retry attempt before `/Me` validation. Only a confirmed `/Me` HTTP 401 marks that account as requiring login; a valid, unavailable, or ambiguous validation result preserves the saved session and reports a temporary sync failure. Cached data remains available after session expiry, logout, or network failure. Each account has an independent cookie jar, encrypted session snapshot, and cache namespace.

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

The mailbox is implemented natively in Kotlin by the account-scoped `LibrusMessagesClient` and Compose `MailboxContent`. The active transport for list/detail traffic is the Synergia HTML interface because the separate Messages-domain JSON API and its bootstrap/recovery chain repeatedly redirected to login/portal or returned a module-unavailable page in the user's device diagnostics.

Active list/detail routes:

- Inbox: `GET /wiadomosci/5` first; `GET /wiadomosci` only as a fallback when the primary route is denied, fails, or yields no parseable messages.
- Sent: `GET /wiadomosci/6`.
- Inbox detail: `GET /wiadomosci/1/5/{id}`.
- Sent detail: `GET /wiadomosci/1/6/{id}`.

The sampled Inbox HTML routes previously returned identical message ID sets, but this is not treated as universal equivalence. The second route remains a fallback and is not requested after a successful primary response. Inbox, Sent, and opened message details are stored in the encrypted account-scoped Room cache. Cached snapshots are rendered first; automatic folder/detail requests are skipped while the corresponding snapshot is within the five-minute freshness window. Manual refresh bypasses the window, and cached content remains visible if refresh fails.

The separate Messages-domain API (`wiadomosci.librus.pl/api/...`), `/wiadomosci2` and `/wiadomosci3` bootstrap probes, SPA-first mailbox request, AutoLoginToken/cookie-copy/`/nowy/inbox` recovery chain, and the five-request mailbox module bootstrapper have been removed from active code. They did not produce a valid parsed list/detail response in the device traces and caused unnecessary login/portal redirects and HTTP traffic. Gateway API 2.0 `/Messages` and `/Messages/{id}` were retired separately after repeated 401 responses.

Shared Synergia session refresh remains only for bounded recovery after an actual denied/login response from an HTML or compose/recipient request. Do not run a routine mailbox preflight. Gateway `/Me` and `/Classes` remain available to recipient discovery when class IDs are missing; they are not mailbox list/detail requests. Existing Synergia HTML recipient lookup, compose, and reply paths remain unchanged.

A retired Messages-domain route may be reconsidered only after a new real-device trace demonstrates a valid parseable JSON list and detail response without login/portal redirects and with the correct Messages-host cookies attached. HTTP 200 by itself is not success. See [MAILBOX_HISTORY_AND_FAILURES.md](MAILBOX_HISTORY_AND_FAILURES.md) for the full evidence and reopening criteria.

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

## Mailbox architecture and current status

**This section is authoritative and supersedes older mailbox/authentication descriptions previously recorded in this file.**

### Live verification

As of 2026-12-07, the user confirmed on a real device that both received and sent messages load. The production implementation is on `main`. The last published signed release containing the working mailbox is MojaSzkola `0.1.75` (versionCode 77, tag `v0.1.75`). The subsequent removal of the temporary authentication experiment panel and the mailbox localization changes are source changes after that release and require their own CI/release cycle. Only inbox and outbox are currently confirmed by the user's device report; do not overstate live verification of detail, recipient lookup, compose, or reply.

### Account/session wiring

- `AppContainer` creates one `LibrusMessagesClient` per account runtime and passes that account's cookie jar, transport, saved-credential reauthentication callback, and shared session-refresh callback.
- The same account-scoped `LibrusSessionRefresher` is used by ordinary protected API requests and mailbox requests. It is not recreated for each mailbox operation.
- OAuth login follows the current portal → authorization warm-up → credential POST → bounded manual redirect chain. API-domain `DeviceCookie`, `DZIENNIKSID`, and `SDZIENNIKSID` are preserved with their original cookie attributes.
- Mailbox bootstrap is `GET https://synergia.librus.pl/wiadomosci3`. The resulting cookie jar retains host/path scoping; there is no separate experimental AutoLoginToken hand-off or manual cross-host cookie-copy step in the current production flow.
- The messages API response itself is the access check. `/api/me`, Synergia API success, HTTP 200 HTML, and cookie presence are not sufficient.

### Request flow

1. Before mailbox JSON requests, consult the shared per-account refresh coordinator. If OAuth refresh succeeds, mark the messages session unprepared and bootstrap again.
2. Bootstrap `/wiadomosci3`; distinguish a login/access-denied page from the school's possible `Brak dostępu` (mail module unavailable) result.
3. Inbox: request `/api/inbox/messages?page=1&limit=10&sort=date:DESC`.
4. Sent: request `/api/outbox/messages?page=1&limit=10&sort=date:DESC`, then `/api/sent/messages?page=1&limit=80&sort=date:DESC`.
5. On an authentication-shaped response, bootstrap once and retry the same request. A repeated 401 allows one full saved-credential re-login, bootstrap, and final retry. 403 and other 4xx after bootstrap are returned as failures. 404, 429, 5xx, connectivity errors, and timeouts do not initiate password-login loops.
6. Inbox fallback order is legacy HTML `/wiadomosci/5`, then `/wiadomosci`. The Gateway API 2.0 `/Messages` fallback is retired and must not be called. Sent fallback is legacy HTML `/wiadomosci/6`.
7. Message details try the messages-domain inbox/outbox detail endpoint, then legacy Synergia HTML. Gateway `/Messages/{id}` is retired.
8. Recipient discovery loads the legacy compose form and CSRF/hidden fields, then calls `POST /getRecipients`.
9. Compose/reply posts the form to `/wiadomosci/5`, using Librus-generated hidden fields and CSRF. It first submits `DoKogo[]` and retries an ambiguous successful response with scalar `DoKogo`. A positive Librus success notice is required to report send success.

### UI and localization

The mailbox Compose UI provides received/sent folder switching, refresh, message list/detail, recipient group and recipient selection, new-message composition, and reply. The UI is account-scoped. Persistent encrypted mailbox caching is not implemented, so offline display of prior mailbox contents is not guaranteed.

All mailbox UI labels, actions, empty states, and errors must use the app's localized `Text` wrapper from `AppText.kt`. Polish is the base resource set in `res/values/strings.xml`; Ukrainian translations are in `res/values-uk/strings.xml`. Directly importing `androidx.compose.material3.Text` inside mailbox composables bypasses this mapping and is prohibited. Librus-provided message subjects, names, and message bodies remain in the language supplied by Librus.

### Security and maintenance

- Credentials, tokens, cookies, CSRF values, recipient identifiers, message content, and raw response bodies must not be logged or included in diagnostics.
- Keep mailbox POST operations inside the dedicated mailbox client/transport boundary; do not enable general-purpose POST in the protocol engine.
- Delete, archive, trash, forwarding, and attachment download remain out of scope unless explicitly approved.
- Do not reintroduce the removed three-button authentication experiment panel or its runner without explicit user request.
- Behavioral reference: `https://github.com/adrbogacz/WolnaSzkola` (request order and fallback behavior, not source to copy). Current login/refresh reference: `https://github.com/MichalZaniewicz/librus-synergia`. Both are unofficial references, not official API specifications or runtime dependencies.
- Keep `AGENTS.md` and this section aligned after every change. Record implementation commit, CI result, and real-device validation status. The former `future_mailbox.md` roadmap has been retired; do not recreate it.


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


## Task filter tab labels (2026-12-07)

The three filter chips in the Tasks destination use full localized labels instead of count-based plural phrases. Homework uses `homework_title`, tests use `exams_title`, and school notices use `school_notices`. The chips no longer receive equal one-third widths; their row supports horizontal scrolling so labels are not clipped on narrow displays. Existing Polish base strings and Ukrainian overrides already provide the correct wording, including `Ogłoszenia` and `Оголошення`, so no string-resource edits were necessary.

Implementation: `5e416f97a2740bed3caa807736fafe9a41a0d4c8`. Version `0.1.76` / versionCode `78`: `3a5b18f2554bb1f282c6cad60ab8dab121454c7e`. Changelog: `20f458617734aaea5fb2fcee46d87e201a3e2c3c`. Android CI runs #1015–#1019 were triggered for the implementation, version, changelog, and documentation commits and were still in progress at this checkpoint. The release workflow will also run `assembleDebug` and `testDebugUnitTest` before creating the signed release APK. The UI change has not been confirmed on a real device yet.


### Release verification: 0.1.76 (2026-12-07)

MojaSzkola `0.1.76` (`versionCode 78`, tag `v0.1.76`) was successfully built and published by Android workflow #1022 (run ID `47788588979`), triggered by commit `afae07ae719298e373d7b2f9480f9049bf929a45`. The workflow passed `assembleDebug`, `testDebugUnitTest`, `assembleRelease`, and `jarsigner -verify`. The public release contains `mojaszkola-0.1.76.apk` and its SHA-256 file at https://github.com/servitantgit/MojaSzkola-releases/releases/tag/v0.1.76. The UI label fix is build-verified but has not yet been confirmed on a real device.


### Compact mailbox toolbar (2026-12-07)

The inbox/outbox list screen no longer renders a second heading that repeats the selected folder name. Its toolbar is a single row containing four controls in order: received tab, sent tab, icon-only refresh, and icon-only new-message action (with a spacer pushing the actions to the right). The refresh and compose actions use Material 3 `IconButton` and core Material icons (`Refresh`, `Edit`); the existing localized resources `mail_refresh` and `mail_new_message` provide accessibility descriptions in Polish and Ukrainian. No new strings or protocol behavior were added.

Implementation commits: `860fb555e075d200e4ed6fc8d4bfa11413a0219f`, `be9913dccc77f652614344b0ed9cf52f3b051911`. Changelog: `be7c1cac5aca35f9e64176441aeae4f89d0f98a7`. Android workflow #1025 for the first UI-only commit failed at Kotlin compilation because the icon imports were pushed before the dependency commit (`material-icons-core` was not yet present). This was a commit-order issue, not a remaining source failure. The dependency was added in `be9913d`; workflows #1026, #1027, #1028, and #1029 all passed `assembleDebug` and `testDebugUnitTest` with the complete source state (run IDs `47790121660`, `47790153195`, `47790179809`, `47790205632`). No version bump/release was requested. Real-device verification is still pending.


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


## Isolated synchronization-module diagnostics (2026-12-07)

Settings exposes an individual refresh icon beside each of its five existing freshness rows: profile, class, timetable, grades, and tasks/homework. The action sends only that module's repository request through the selected account's existing cookie jar. It deliberately skips the common full-sync session restore, OAuth refresh, session validation, and saved-credential re-login preflight, and it does not call the mailbox client. This allows the user to run one data module, switch to Mailbox, and check whether that request alone changes mailbox access before running the next module. The expanded freshness list remains open and displays a localized reminder to check the mailbox between steps.

The homework action uses the already cached timetable to derive the teacher/subject map; it does not fetch the timetable as an additional request. The five controls mirror the five rows already shown in Settings. Full synchronization also fetches the school-notices (announcements) feed separately, but that feed is not represented in the existing five-row list and is not part of these individual controls. If none of the five isolated requests restores mailbox access, the next candidates are the common full-sync session preflight or the separate announcements request; the diagnostic controls intentionally do not conflate those with the five visible rows.

Implementation commits: bcc5d1eca87e9397a99d72ea0a9f6b7e0a818123, aa08a9edf0871f963254243feffa9682e2bd3e7f, and 712ea63ba245e94fa93c5fa5a4f770c1a67855cf. CI #1066 (run 47831279282) caught a Compose compilation error in the first version; the semantics description was moved to a composable scope. CI #1067 (run 47831598571) and final-source CI #1068 (run 47831973029) both passed assembleDebug and testDebugUnitTest. Mailbox transport/authentication is unchanged. No release or real-device verification has been performed.



## Release 0.1.79 preparation (2026-12-07)

The requested next production version is `0.1.79` with Android `versionCode 81`. It carries the already documented 0.1.78 feature set: isolated refresh actions for the five synchronization modules and the compact mailbox toolbar. No mailbox authentication or transport behavior is changed in this version bump. The feature commit `eb7d86ed141f2d9b00d5fbb2c0662bb711f72c25` passed Android CI #1069 (run ID `47832417829`). Version bump commit: `a9e432f6ca66d20b70820eb982609d519c203a09`; changelog commit: `c447f09bd19a2cf7adec1758ff689d22fddcc0d4`. Release publication remains pending until CI for the final source state and the complete signed-release workflow succeed.


## Individual synchronization session preflight correction (2026-12-07)

The first implementation of the five individual refresh actions intentionally skipped session restore and refresh to isolate each raw module request. Device testing showed diagnostic code `006` for all five actions. Code inspection identified the missing shared session preflight as a functional difference from full synchronization.

The current implementation routes an individual refresh through `refreshAccountData(moduleOnly=...)`. It now performs the same account-scoped encrypted-session restore, idle-session refresh, and bounded unauthorized recovery used by full sync, then invokes only the selected module repository. It does not fetch the other four data modules, does not call the mailbox client, and does not change mailbox transport/authentication behavior. Homework still derives its teacher/subject mapping from the locally cached timetable.

The previous paragraph above describing the intentional omission of session preflight is historical and superseded by this correction. Source fix commits: `49d485d7a6a57ccf4586953d838e8744dd78cd56` (shared preflight) and `9be12e2717fa4b6588e860781dfd44f267605c8b` (remove redundant cache read). Final source/documentation commit `eaf2ff8341a410b1c594b59dfd609e1a6678ddae` passed Android CI workflow #1084 (run ID `47848097271`). Real-device verification remains pending.

## Release 0.1.79 result

Release workflow #1077 (run ID `47843801300`) completed successfully for trigger commit `006f0dff03bb8492e304370f48f706ba86bce8ab`. The workflow logs confirm signed release build and signature verification, then upload of `mojaszkola-0.1.79.apk` and `mojaszkola-0.1.79.apk.sha256` to https://github.com/servitantgit/MojaSzkola-releases/releases/tag/v0.1.79. Direct release API lookup returned 404; the successful authenticated publish-step log is the evidence for the uploaded assets.


## Release 0.1.80 preparation (2026-12-07)

The user approved a production release after the individual-module session-preflight correction passed CI. Target version: `0.1.80`, Android `versionCode 82`. The release includes the shared account-scoped session restore/refresh/authorization preflight for individual profile, class, timetable, grades, and homework refresh actions; each action still fetches only its selected module and does not invoke the mailbox client. Mailbox transport/authentication is unchanged. Final source commit `eaf2ff8341a410b1c594b59dfd609e1a6678ddae` passed Android workflow #1084 (run ID `47848097271`). The signed release workflow must independently pass build, unit tests, release assembly, signature verification, and publication before the release is considered available. Real-device verification is pending.


## Independent refresh retry isolation correction (2026-12-07)

A device test found that an individual Profile refresh could fall through to full synchronization when the shared `markRequiresLogin()` branch performed automatic reauthentication. The retry call omitted `moduleOnly`, unlike the other retry branches. The fix forwards `moduleOnly` through this reauthentication retry, so the selected module remains isolated after recovery. Source fix commit: `c65f59696d3a1ef840ffcece59d269347e4b9b7c`. The 0.1.80 release workflow had already started from the earlier source commit and therefore does not contain this correction; verify the corrected source with CI before publishing a corrected signed release. Real-device verification of the corrected build is pending.


## Individual refresh retry isolation and release 0.1.81 (2026-12-07)

When an individual module refresh encounters an expired session and `markRequiresLogin()` performs saved-credential reauthentication, its retry must retain the original `moduleOnly` selection. The retry now forwards that argument, preventing an individual Profile/Class/Timetable/Grades/Homework action from becoming a full-account synchronization. This does not change mailbox transport or authentication code. Source fix: `c65f59696d3a1ef840ffcece59d269347e4b9b7c`. CI for final pre-release source/documentation commit `0f6f2c4241c3e55a92af68971aee51740141bc76` passed workflow #1092 (run ID `47856043664`), including debug assembly and unit tests. Target release: `0.1.81` / versionCode `83`; version bump commit `04f42aae1ef7924d587a292dfdef3a3c08b15298`; changelog commit `3b29fcfa9aa3eb75aaff3340ff6a23e3c8cc3482`; AGENTS update commit `f20f778ac1c4e941c3ab49cc0ebc7e980d2c966a`. The 0.1.80 release predates this correction. Real-device verification of the corrected build is pending.


## Mailbox detail fallback for metadata-only JSON (2026-12-07)

`LibrusMessagesClient.loadMessageDetail` must not treat a successful JSON response containing only message metadata as a successfully loaded message. If `LibrusMessageParser.parseDetail` returns an empty body, the client continues to the legacy Synergia detail page (`/wiadomosci/1/{folder}/{id}`) and then the remaining API fallback. This prevents a metadata-only outbox response from suppressing the HTML source that contains the actual sent-message body. A regression test covers the sent-folder path. Source commit: `235d1abebfd091ceeef46d1c3429986219f49fe2`; test commit: `e5c33b050e509237a0c3e52521bb2175ed1990bf`; changelog commit: `d64b6613adeae1181d957e38de40178aedf0e2d2`; AGENTS commit: `32e198fdb487100849b9062a1ff1e5774f31b506`. CI and device verification pending. Partial module-refresh work remains frozen while mailbox behavior is investigated.


### Mailbox message-detail fallback for both folders

A successful Wiadomości JSON detail response is not sufficient when it contains only message metadata. LibrusMessagesClient.loadMessageDetail accepts that response only when the parsed body is nonblank. When the body is empty, it requests the legacy Synergia detail page for the same message: `/wiadomosci/1/5/{id}` for Inbox or `/wiadomosci/1/6/{id}` for Sent, then continues to the remaining API fallback if necessary. This behavior is independent of list refresh: refreshing a folder does not guarantee that the server's detail endpoint will include the body. Regression tests cover metadata-only JSON for both folders and verify that the legacy HTML body is returned. Real-device verification remains required.


## OAuth refresh body-token handling

The shared `LibrusSessionRefresher` accepts the Librus `/refreshToken` response contract observed in the tested WolnaSzkola client: `oauth_token` may arrive as a response cookie or in the response body. A body token is validated for a bounded length and absence of whitespace, then stored as a host-only, Secure, HttpOnly cookie for `synergia.librus.pl` at path `/`. Refresh is accepted only for HTTP 200 when a usable OAuth cookie and both required Synergia session cookies are present. This restores support removed by commit `5742f9eecc22e44247577a7c4e64c6927f0221dc`. Source commit: `62f0516901e7ec40c255c26dc151a674b744aa6b`; regression test commit: `837596422d85ec27ea0d948dff920d553442c678`.

This fix addresses the OAuth refresh-token response contract only. It does not establish that the separate Wiadomości handoff is complete or that Inbox/Sent/detail flows work on a real device. CI and device verification remain required.


## Mailbox session handoff regression

Commit `bb5a07249e84e8ebb8601f20321d2e0e7f59521e` removed the previous mailbox recovery handoff and reduced initial preparation to Synergia `/wiadomosci3`. The removed sequence had selected a Synergia API root, performed best-effort `TokenInfo`/`UserInfo` activation, warmed `/wiadomosci2` and `/wiadomosci3`, and on a real messages API authentication failure requested `AutoLoginToken`, visited `/loguj/{token}`, copied unexpired Synergia host cookies to the messages host, visited `/nowy/inbox`, then retried the real API. This was the concrete code regression consistent with the user's report that mailbox behavior deteriorated after auth-flow changes.

The current client restores this sequence as a bounded first recovery stage, but delegates OAuth refresh to the shared account-scoped `LibrusSessionRefresher`. API-root selection remains best-effort and must not gate mailbox access; the real Inbox/Sent JSON response is the only success criterion. If handoff fails, one bounded saved-credential reauthentication may follow. Code restoration started at `9854860bb509258b23711d20a6f0893f63935a54`; follow-up corrections are recorded through `9c785285fc12e8a2bc60039f5ad5afb1ab868246`. Regression test commits: `a5e72fd6c6c60eac9f000cf5211b2db682cd586d`, `27f1a43144b9b437e1de9f8d85e4fd6c2057e781`. CI and real-device validation are pending.


## Mailbox authentication restoration and release 0.1.82 (2026-12-07)

This section supersedes earlier notes that described a bootstrap-only `/wiadomosci3` flow or marked the restored handoff as pending. The concrete regression was introduced by `bb5a07249e84e8ebb8601f20321d2e0e7f59521e`, which removed the prior Wiadomości session handoff. The current client restores best-effort Synergia API-root selection and TokenInfo/UserInfo activation, warms `/wiadomosci2` and `/wiadomosci3`, and on an actual Inbox/Sent API authentication failure runs the bounded OAuth refresh → AutoLoginToken → `/loguj/{token}` → Synergia-to-messages cookie transfer → `/nowy/inbox` → real API retry sequence. If that stage fails, one bounded saved-credential login may follow. The shared refresher accepts a validated `oauth_token` from either Set-Cookie or the `/refreshToken` response body. API-root selection and `/api/me` remain non-gating; only a real Inbox/Sent API response validates mailbox access.

Implementation commits: OAuth body-token restoration `62f0516901e7ec40c255c26dc151a674b744aa6b`; handoff restoration `9854860bb509258b23711d20a6f0893f63935a54` with follow-up corrections through `9c785285fc12e8a2bc60039f5ad5afb1ab868246`. Regression-test commits: `837596422d85ec27ea0d948dff920d553442c678`, `a5e72fd6c6c60eac9f000cf5211b2db682cd586d`, `27f1a43144b9b437e1de9f8d85e4fd6c2057e781`, and final assertion correction `67f5cef6b40b4d286391479af82d65e7e0d0e4e8`. Final pre-release CI run `47889822186` passed debug assembly and unit tests. Device validation remains pending; do not infer live mailbox reliability from unit tests. Release target: `0.1.82` / versionCode `84`.


## Mailbox authentication test contract and device checkpoint (2026-12-07)

The mailbox authentication chain is now treated as a protected protocol contract. Test fixtures must identify Synergia authentication endpoints by path/suffix rather than hard-coding a host or API root, because root selection can legitimately choose Gateway, API v2, or API v3. Regression coverage must lock down initial preparation order; non-gating /Me and API-root selection; the complete forced-refresh -> AutoLoginToken -> /loguj/{token} -> host-cookie handoff -> /nowy/inbox -> mailbox bootstrap -> retry sequence; invalidation/re-bootstrap after a successful OAuth refresh; and reuse of the same recovery path by Inbox, Sent, and message-detail requests. Tests must also protect bounded recovery, distinct 401/403/404/429/5xx handling, body-or-cookie OAuth token acceptance, and secret-free diagnostics.

Two additional regression tests were added after the initial restoration:
- oauthRefreshOfAnExistingMailboxSessionForcesMessagesBootstrapAgain verifies that an OAuth refresh cannot leave a stale wiadomosciReady state in place.
- sentMessageDetailUnauthorizedUsesTheSameAutoLoginHandoffAndRetriesDetailApi verifies that a 401 from a Sent detail endpoint runs the same handoff and retries that exact detail request with transferred cookies.

On-device checkpoint reported by the user on 2026-12-07: Inbox and Sent lists load, message details open, and current-session behavior is working. Expired-session recovery has not yet been observed after this release; it remains an explicit pending device test. Passing unit tests must not be presented as proof of expired-session recovery.


## Mailbox local cache

Mailbox Inbox, Sent, and opened message details are stored in the existing encrypted Room module cache under an account-scoped messages module. Folder snapshots use separate inbox and sent keys; detail snapshots use folder-qualified message keys. On opening a folder, the UI reads and displays the cached snapshot first. It skips the automatic network request while the snapshot is no older than five minutes; after that it refreshes from Librus. Manual refresh bypasses this freshness window. Successful network responses replace the corresponding encrypted snapshot. Network, invalid-response, or authorization failures must not erase a previously cached list or detail. The manual refresh control continues to call the real network loader. Cache serialization, folder separation, and account isolation are covered by LibrusMessagesCacheCodecTest. This is a local cache only; freshness is checked by a network request on folder open.


## UI design foundation

The shared Compose Material theme is owned by app/src/main/java/pl/mojaszkola/app/design/MojaSzkolaTheme.kt. It contains the application's light and dark color schemes, per-child accent blending, Material shape definitions, and the initial spacing/shape token scale. MainActivity.kt applies this theme through MojaSzkolaTheme; it should not own palette or shape definitions. This extraction preserves the existing palette values and theme behavior. UI screen migration is tracked separately in NewUI.md. Do not change navigation, account/session state, synchronization, mailbox transport, or cache behavior as a side effect of visual refactoring.


## Shared Compose UI primitives and navigation

Reusable presentation-only Compose components live in app/src/main/java/pl/mojaszkola/app/design/. MojaSzkolaSectionHeading and MojaSzkolaEmptyState provide consistent section and empty-state treatment. MojaSzkolaNavigationBar owns the six primary navigation items and resolves labels through localized Android string resources. It preserves the existing destination index contract and delegates selection to the caller; it does not own navigation state. Material typography defaults are explicit in MojaSzkolaTypographyTokens and currently retain the standard Material 3 values. The authenticated app shell and top app bar remain in MainActivity pending a separate extraction that must preserve all account, language, update, and navigation behavior.


The authenticated top app bar is implemented in design/MojaSzkolaTopBar.kt. It receives account and language options plus the selected IDs and callbacks from MainActivity. Account registry, active account/session state, locale persistence, and account switching remain owned by the Activity. Only transient dropdown expansion state is local to the composable. The outer Scaffold and screen content layout remain in MainActivity and are not yet extracted.


The shared design foundation also defines MojaSzkolaElevationTokens (card/raised/overlay levels) and MojaSzkolaIconTokens (16/20/24/32 dp sizes for vector icons). Shared empty-state cards use the explicit 1 dp card token, matching the previous Material 3 default. Typography remains the unchanged Material 3 default until the approved visual design calls for a deliberate type scale change.


## Dashboard localization and accessibility

All user-facing copy in SchoolDashboardContent.kt should be sourced from Android string/plural resources so the Polish base locale and Ukrainian locale remain equivalent. The timetable, additional-lesson editor, lesson/substitution detail, Grades, and homework/test screens use localized resources for labels, status text, and plural-aware past-item controls. Accessibility descriptions that describe homework/test types must use the active locale as well. Never inspect a translated UI string for business state; determine session/account state from typed state or known localized resource values, not a single hardcoded-language substring. Native language names ("Polski", "Українська") are intentionally displayed in their own language via shared resources.


MainActivity's visible login, account-management, reauthentication, diagnostics, and update-dialog copy is also resource-backed in Polish and Ukrainian. Remaining bilingual literal sets in that file are internal sync-module matching values and must not be surfaced as UI labels.


## Librus grade authors and substitution details

Grade repositories resolve author/teacher names from embedded `Teacher`, `AddedBy`, or `Author` values and from ID references backed by `Resources.Users` or the catalog-declared `users` endpoint. The directory is optional: unavailable user metadata must not turn a valid grades response into a failure. Additional grade collections use the same resolver.

Timetable `ResourceMaps` resolves both object references and primitive ID references for subjects, users, and classrooms. Substitution detail presentation keeps the original lesson in the “Was” section and explicitly renders replacement subject, teacher, and room in the “Now” section, with the substitution note as supplementary information.


## Timetable presentation

The timetable screen uses the existing account-scoped cached `LibrusTimetableWeek` data. Week navigation, selected-day behavior, current-week refresh/download, and locally stored additional lessons remain unchanged by the Stage 2 timeline presentation. The selected day is rendered as a chronological vertical timeline with a local-clock current-lesson highlight (start inclusive, end exclusive; cancelled lessons excluded), substitution/cancellation indicators, and linked homework/test markers. Current-state updates are local UI recompositions and do not trigger Librus requests.


## Grades presentation and Home daily summary metrics

The Grades destination remains a subject-grouped table, not a grid of independent grade cards. Each subject has a fixed label column; grade cells are displayed oldest-first in a horizontally scrollable row with consistent dimensions. Each grade cell shows the formatted grade value and compact category/date metadata and opens the existing detail dialog when tapped. The current-work-week filter and grade sorting helpers remain unchanged.

Grade color is driven only by the optional Librus point-grade `percentage` metadata: 0–20 red, 21–40 orange, 41–60 yellow, 61–80 light blue, and 81–100 green. Standard numeric grades, letter grades, text grades, and behavior marks without a point percentage remain neutral. Never infer a percentage from a grade's display string or coerce symbolic values to zero. The visible legend documents the percentage bands; it does not change grade interpretation.

The Home daily-summary lesson/homework/test metrics use the same fixed height so localized plural strings do not create uneven tiles. These are presentation-only changes. They use already-loaded data and do not change Librus requests, cache freshness, repository behavior, synchronization, account state, or mailbox behavior.

Implementation commit: `9c61dbe992e00b12a6f424d361f954164dfc87d9`. CI and device visual verification are pending.


## Grade semester boundary from Librus class metadata

- The authenticated `GET /Classes` response is parsed and encrypted-cached as `LibrusClassMetadata.fields`. The current class object includes the documented `BeginSchoolYear`, `EndFirstSemester`, and `EndSchoolYear` date fields.
- The Grades > Periods view uses `EndFirstSemester` for grades with a valid grade date inside the current school year. The boundary date belongs to the first semester; later dates belong to the second.
- If class metadata, the boundary, or the grade's own date is missing/invalid, or a grade date is outside the current school year, the UI preserves the semester label attached to that grade by Librus. It never substitutes a generic Polish school-calendar date.
- Both Polish and Ukrainian labels are localized. This affects presentation only; no extra Librus requests were introduced because the existing class metadata cache is reused.
- Source evidence (unofficial independent API references, not official Librus contracts): https://github.com/MichalZaniewicz/librus-synergia/blob/main/docs/endpoints.md#identity-and-school documents `Classes` with `EndFirstSemester` and marks it confirmed against a real account; https://github.com/0x113/librus-api-go documents `ClassDetails.EndFirstSemester` in its `GetUserClass()` example.
- Implementation commits: `abebe52c0f70a7b12eefabe9db81022f5c44a354`, `fc4ea860015d9795f44374a997fc1eacf57ebbe3`, `1ac5f4163bfeef738549dc6df7acb952149e446f`, `414c780e7da3ec4ec481d2dad85e9e78b4b561aa`, `ac6970efd4db653ea0896abd9215337abf138a05`, `379af997cff9151f92c1f8b39411e39883b1872c`.
- Test commits: `b9336dcb4745ed11523d2ed99ecd730223d046f9`, `3e47e6140fce9b04dd99466838b5d9d1059f261b`, `97fd704c4bb49b116e74a3265e43d1ce2d1ffc65`.
- CI for the final source state and documentation is pending. No release or real-device verification has been performed.


## Grade averages by scale

Grades > Periods calculates ordinary weighted 0–100 averages and point-grade percentage averages separately for each subject and semester. Standard grade values are weighted by the Librus category weight and included only when Librus explicitly marks the grade/category as counting toward the average. Teacher forecasts and semester/year grades on the separate 0–6 scale are excluded from the ordinary average. Point-grade percentages use only normalized percentage metadata derived from Librus point values and category maximums; a displayed point value is never treated as a percentage by itself. Ordinary values are labeled / 100, point values %, and counts are shown separately. The two sources are never combined. Both calculations are local fallbacks because a usable per-subject Librus average response has not been verified.


### 2026-12-09 More screen redesign

- Reworked the `Więcej` / `Ще` destination into a clearer page hierarchy: page heading and description, a prominent synchronization panel with expandable per-module refresh timestamps/actions, separate appearance and language panels, and a compact app-information panel.
- Existing actions and state are preserved: full Librus sync, per-module refresh for Profile/Class/Timetable/Grades/Tasks, diagnostics, dark/light theme, child accent color, Polish/Ukrainian language, and project link. No mailbox/authentication behavior was changed.
- Added localized page description in Polish and Ukrainian.
- UI implementation commit: `1396edc86a670da5c3f7a15b2d0f28b31513738f`; localization commits: `c5e49053f301bd2430eba9abd22bf3413c4dad61`, `7ad37040062e514fa7748006fbf2d279d09427a1`.
- Android CI for the final localization commit: run `48280027066`, pending at the time of this documentation update. No real-device visual test has been performed yet.


## Share the latest application release

The More/Settings page includes a Share app action. It generates a QR code locally with ZXing from the stable public release URL `https://github.com/servitantgit/MojaSzkola-releases/releases/latest`, which always resolves to the latest published release rather than a hard-coded version. The dialog also exposes Android's system share sheet for the same URL. QR generation does not contact a third-party service and does not transmit app or user data.


## Grade calculations: 0–100 ordinary grades and 0–6 report grades

The user's confirmed Librus semantics are that ordinary grades use a 0–100 scale, while semester and year grades use a separate 0–6 scale. Do not convert ordinary percentages to 1–6 or combine the scales. Forecast categories such as `przewidywana śródroczna` and `przewidywana roczna` are teacher forecasts, not final grades; retain them for display but exclude them from current averages. A grade is eligible for the local weighted average only when Librus explicitly indicates `CountToTheAverage=true` (on the grade or its category); missing metadata is not evidence that the grade counts. Prefer Librus-provided averages when a valid per-subject response becomes available; otherwise calculate locally using category weights, per subject and semester. Keep point-grade percentage averages separate. No 0–100 to 0–6 conversion formula has been established; do not invent one. These rules may be refined by later user clarification.


## 2026-12-09 — Unified account-scoped synchronization coordinator

- The More/Settings page now exposes one manual refresh action, «Оновити зараз». It invokes `AppContainer.refreshActiveAccountNow(accountId, weekStart)`; it does not refresh every registered child account.
- Automatic lifecycle refresh invokes `refreshActiveAccountIfDue()`. Both entry points delegate to `coordinateActiveAccountSync()`, which checks the active account, obtains the same account-scoped lock, and rechecks the active account before doing network work.
- The coordinator wraps the complete dashboard + mailbox-list operation in one `withSyncRequestCache()` context. Nested dashboard refresh reuses the active executor/tracker. Account transport callbacks from the mailbox client report request attempts into the same operation tracker. A forced manual attempt bypasses the previous cooldown but records its own attempt time so a failed manual request does not trigger an immediate automatic retry.
- The six dashboard modules remain the definition of the persisted `last_full_sync` marker. On successful dashboard sync, the coordinator refreshes stale Inbox/Sent lists; a forced manual refresh refreshes both lists even if their cache is fresh. If the dashboard is fresh, AutoSync may refresh only stale Inbox/Sent lists.
- Inbox/Sent list loaders acquire the same account lock. The lock is reentrant so calls made inside the coordinator do not deadlock. Opening a stale mailbox folder routes through the coordinator and then reads the updated cache; the separate mailbox refresh button is removed. Mailbox details and attachments remain on-demand.
- Dashboard marker semantics are deliberately unchanged: Inbox/Sent failures do not invalidate a successful six-module dashboard timestamp. Each mailbox folder advances its own cache timestamp only after a successful API response.
- Removed the all-registered-accounts manual refresh entry point and the public single-module refresh entry point. Removed the test-only per-module refresh UI/callbacks. Per-module timestamps remain read-only in Settings.
- Preserved `refreshTimetableWeek()` for loading a different week during timetable navigation. Selecting a week that is not cached fetches it automatically under the same account lock; the separate timetable refresh button is removed.
- No mailbox authentication or recovery behavior was changed.
- Merged into `main` as commit `c0d073cd78429ce8e4e4a53a74386bbff7db2248`. GitHub Actions PR run #1418 (`48400367134`) passed `assembleDebug` and `testDebugUnitTest`. Real-device validation remains pending; no release was created.


## 2026-12-11 — Network diagnostics by traffic source

`LibrusSyncNetworkRequestTracker` keeps aggregate endpoint/status counters and additionally records endpoint HTTP status counts independently for `DASHBOARD` and `MAILBOX`. Diagnostic output exposes `dashboardEndpointStatuses` and `mailboxEndpointStatuses`, allowing authentication failures such as `SessionRefresh:401` and `Me:401` to be attributed to the caller flow. OAuth authorization and known Librus host root paths have explicit safe labels. Remaining unrecognized paths are grouped by known host (`OtherApi`, `OtherSynergia`, `OtherMailbox`, `OtherPortal`, or `OtherLibrusHost`). Full request URLs, query parameters, identifiers, cookies, and tokens are not included. This is diagnostic-only and does not change request ordering, refresh cooldown, or mailbox fallback behavior. Source commit `7b171a9f591b743889397ded818336c86bb838da`; CI workflow #1472 / run `48787701381` succeeded. Real-device verification of the new fields is pending.


## 2026-12-11 — Inbox unauthorized fallback optimization

For the Synergia `/Messages` Inbox-list fallback only, HTTP 401 no longer triggers the generic automatic saved-credential reauthentication and second `/Messages` attempt. The client proceeds directly to the existing legacy HTML Inbox fallback. This is safe for the observed path because the device trace showed the endpoint failing with 401 while `/wiadomosci/5` returned the Inbox successfully. The default `apiJson()` retry policy is unchanged; Sent, message details (including `/Messages/{id}`), SPA mailbox access, bootstrap, cookie handoff, and redirects are unchanged. Regression test: `inboxMessagesApiUnauthorizedAfterNoModuleSkipsPasswordLoginAndUsesHtml`. CI run `48881769082` passed build and unit tests after the test URL matcher was corrected in commit `8ba786c4f13f71ae85d5d387efc4c572a4596f87`. No real-device verification of this optimization has been performed yet.


## 2026-12-11 — bounded recovery for denied Inbox HTML

The Inbox HTML-list path now applies the existing bounded Synergia session recovery when the primary /wiadomosci/5 page responds with HTTP 401/403, login HTML, or access-denied HTML. It performs one recovery (refreshSession(true) first, saved-credential reauthentication only if refresh did not succeed), then retries the primary page once. If recovery fails or the retry remains denied/empty, the existing /wiadomosci fallback is used. This closes the recovery gap observed in device diagnostics without changing Sent, message details, SPA mailbox access, the /Messages 401 policy, bootstrap, cookie handoff, redirects, or the successful-primary HTML optimization. Regression tests cover successful recovery and one-retry exhaustion followed by the fallback. Source commits: 4140705bd8ff0eb1befb8ac0ae1ac24e336c5d39, 910b3638663ebe6c9b9012987424890099eb55c1, 576ad70aa0ae9ecb8a62084fe02d1f6d51ce1fb8; test commit: 5de7aab88b6b587954cab54f2b9cbacaec07a74b. CI and device verification pending.


## 2026-12-11 — release 0.1.109 checkpoint

Release `0.1.109` (`versionCode 111`) packages the bounded Inbox HTML access-denied recovery described above. The recovery is limited to one attempt and one retry of `/wiadomosci/5`; the existing `/wiadomosci` fallback remains in place. The `/Messages` Inbox API 401 policy and Sent/detail flows remain unchanged. Unit-test CI passed before the version-only release preparation. Real-device verification is still required.

## 2026-12-11 — Gateway Messages API mobile request parity

The Synergia Gateway API 2.0 OpenAPI describes `GET /Messages` with cookie authentication. The independent `andrewkoltsov/librus-sdk` creates a cookie-mode Gateway API client and sends `Origin: app://librus` plus the Librus mobile User-Agent on Synergia API requests. MojaSzkola's `apiJson()` previously sent only `Accept: application/json` for `/Messages`, despite sharing the Synergia cookie jar. The Inbox list and message-detail `/Messages` calls now add those two mobile headers, while other API calls remain unchanged. No Bearer Authorization header is added. A 401 still bypasses saved-credential reauthentication for the Inbox-list fallback and continues to HTML. This is a parity correction supported by another implementation, not proof that missing headers were the sole cause of the device 401; validate on a real device before retaining the endpoint as a working fallback.

## 2026-12-12 — retire Gateway API 2.0 mailbox message routes

Gateway API 2.0 /Messages (Inbox list) and /Messages/{id} (message detail) were removed from LibrusMessagesClient. Device traces repeatedly returned HTTP 401 for the list endpoint, and the fallback added an extra request before the working HTML path. The mobile Origin/User-Agent header experiment was removed with it.

At this historical checkpoint, only Gateway API 2.0 /Messages and /Messages/{id} had been retired. The later 2026-12-12 HTML-only decision also removed the separate Messages-domain API, /wiadomosci2 and /wiadomosci3 bootstrap probes, AutoLoginToken/cookie-copy/nowy/inbox handoff, and mailbox module bootstrapper. Do not interpret this earlier checkpoint as permission to keep those later-retired calls active. The shared Synergia Gateway root remains for unrelated data modules and recipient class lookup.

## Mailbox history and regression guardrails

The maintained historical decision record is [MAILBOX_HISTORY_AND_FAILURES.md](MAILBOX_HISTORY_AND_FAILURES.md). Read it before modifying mailbox authentication, transport, fallback ordering, or recovery. It distinguishes the removed first implementation from the current native Kotlin implementation, separates the messages-domain API from Synergia Gateway API 2.0 and API v3, records the evidence for the currently working Inbox/Sent paths, and documents why Gateway /Messages and /Messages/{id} were removed from the active flow. Do not treat endpoint existence, /Me success, HTTP 200 HTML, green synthetic tests, or matching headers as proof of live mailbox access. Preserve the verified Inbox/Sent behavior; require a discriminating hypothesis, bounded test, CI, and explicit device-verification status for every protocol change.


## External Librus protocol research

The external protocol research in [LIBRUS_PROTOCOL_RESEARCH.md](LIBRUS_PROTOCOL_RESEARCH.md) is retained as historical reference alongside [MAILBOX_HISTORY_AND_FAILURES.md](MAILBOX_HISTORY_AND_FAILURES.md). It documents a possible separate Messages-domain session and `/wiadomosci3` bootstrap contract, but those steps are superseded in the active implementation by the 2026-12-12 HTML-only decision. Do not execute its old cookie-handoff investigation plan unless new real-device evidence meets the reopening criteria in the mailbox history.


## 2026-12-12 — remove unsuccessful Messages-domain mailbox requests

Real-device diagnostics confirmed that the separate Messages-domain JSON/SPA path was not producing mailbox data: `/wiadomosci2` redirected to the portal, `/wiadomosci3` returned a module-unavailable page, and Messages API calls redirected to login/portal. The active code now loads Inbox/Sent lists and details directly from the working Synergia HTML routes. The Inbox secondary page remains a conditional fallback, not a parallel duplicate request.

Removed the Messages-domain API list/detail calls, SPA-first path, `/wiadomosci2` and `/wiadomosci3` probes, AutoLoginToken/cookie-copy/`/nowy/inbox` handoff, and five-request mailbox bootstrapper. Kept bounded Synergia HTML recovery and existing compose/recipient/reply flows. Regression tests assert that retired endpoints are not called and cover Inbox primary/fallback, Sent list, Inbox/Sent details, and compose/reply behavior. This is a source change only; CI and real-device verification must be checked before release.


## Frekwencja / attendance module (2026-12-12)

The attendance data path is implemented as a read-only account-scoped module:

- `LibrusAttendanceRepository` loads `Attendances` and `Attendances/Types`. It resolves `Attendances[].Lesson.Id` through `Lessons` and `Subjects`, and reads parent-submitted records from the optional `Justifications` endpoint.
- The normalized `LibrusAttendanceSnapshot` is serialized into the encrypted `attendance/current` account cache. `CachedLibrusDashboard` exposes the snapshot to Compose; opening the Frekwencja destination does not start a network request.
- The shared full-sync coordinator loads attendance alongside the existing dashboard modules. The existing elapsed-time sync gate and manual refresh action remain the only refresh triggers.
- Attendance type metadata is reused for 24 hours. Lesson-to-subject names are carried forward in cached attendance records; only unseen lesson IDs trigger the Lessons/Subjects lookup.
- `IsPresenceKind` comes from Librus data, never hard-coded IDs. Unknown school-defined types remain unknown. No attendance percentage is calculated because the source may omit lessons/subjects.
- Justifications are optional and read-only. Their message text and identifiers are not written to diagnostics. The explicit copy diagnostic captures the endpoint HTTP status/content type, raw versus parsed item counts, per-item date range/status/`justifiedAbsences`, raw versus parsed lesson counts, and sanitized date/number entries. This lets a user compare what Librus returned with what the parser retained without exposing record IDs or free-text content.
- The implementation is source-level until a signed candidate has been tested on the user's real Librus account. Do not call the module production-verified or publish the production release before that device check.


## 2026-12-12 — Automatic sync freshness checkpoints

- Startup restoration and Activity resume both check the active account through the shared `refreshActiveAccountIfDue` coordinator.
- Dashboard tab navigation is an additional checkpoint: changing tabs invokes the same timestamp-gated coordinator, including for single-account installations.
- Tab navigation does not force synchronization. The persisted successful full-sync timestamp still controls the 30-minute threshold, and the per-account lock/cooldown prevents duplicate requests.
- The UI continues to render the account-scoped cache immediately; successful sync reloads the cache into the dashboard, while failures leave the displayed cache intact.
- Implementation commit: `6cfa226683f6139928e24e012491b63f5036e692`. CI and real-device validation are pending.

## 2026-12-12 — copyable Justifications diagnostics

The Frekwencja screen now provides an explicit copy action for investigating differences between attendance absence marks and the separate Justifications feed. The copied report includes the attendance absence date/lesson/type rows, Justifications HTTP status and content type, raw versus parsed item counts, per-item date range/status/justifiedAbsences, raw versus parsed lesson counts, and sanitized raw date/number fields. It intentionally excludes record IDs, account identifiers, names, credentials, cookies, and parent free text. The report is built locally only after the user taps Copy; it is not logged or transmitted automatically.

Implementation is a diagnostic aid, not a correction to Librus data or a new interpretation of justifiedAbsences. The real-account payload must be reviewed before changing matching or counting logic.


## 2026-12-12 — Frekwencja internal tabs and compact bottom navigation

- Frekwencja remains a single primary destination and contains four mutually exclusive content tabs: all attendance records, absences, late marks, and parent-submitted Justifications. Only the selected dataset is rendered.
- The total, absence, and late summary cards navigate to their matching tabs. The four summary cards retain equal fixed heights.
- The Justifications tab contains its own list and the explicit local copy-diagnostic action. Individual lesson date/number rows are displayed only when present in the Librus payload. If the payload omits lesson details, the UI says so; it does not infer that absences in the date range are covered. The unreliable `justifiedAbsences` field is omitted from normal UI and remains available in the diagnostic report.
- The six-item bottom navigation keeps all destination icons visible and shows labels only for the selected item. Destination indices and accessibility descriptions are unchanged.
- Production version: `0.1.117`, `versionCode 122`. CI and real-device validation are required before publication.


## Shared bottom filter navigation

Tasks and Frekwencja use the same compact MojaSzkolaFilterBar component in the Scaffold bottom bar, directly above the six-destination primary navigation. Tasks exposes homework, tests, and notices; Frekwencja exposes all attendance, absences, late marks, and justification requests. The filter bar is not part of the vertically scrolling content, so it remains at the bottom while lists scroll. Frekwencja's selected filter state is owned by the dashboard and scoped to the active Librus account. Existing filter semantics, attendance summary-card navigation, and data/cache behavior are unchanged.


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

## Tasks category diagnostic (2026-12-12)

The Kartkówki filter includes a user-triggered Copy diagnostic action. It reports the current cached task count, aggregate counts by normalized `kind`, aggregate counts by resolved Librus category label, and counts of Kartkówki/Sprawdziany/unresolved categories. It intentionally excludes task content, subject names, teacher names, dates, and Librus record IDs. The report describes the normalized cache only; it does not expose the raw `/HomeWorks` or `/HomeWorks/Categories` payload and therefore cannot alone prove whether an upstream category reference was absent or failed to resolve. Use it as a first diagnostic snapshot and keep any raw-payload investigation on-device and privacy-safe.
