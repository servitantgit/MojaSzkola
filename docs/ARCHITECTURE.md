# MojaSzkola architecture

Status: Android project scaffold, bundled protocol catalog, OAuth authentication, encrypted per-account session persistence, account registry, encrypted Room cache, offline dashboard, and data repositories for profile, class, timetable, grades, and homework are implemented. The Room cache is the source of truth for display. App startup, account switching, dashboard navigation, and timetable week navigation read local data only and never contact Librus. Librus requests are allowed only during initial login/data loading, explicit manual synchronization, or scheduled automatic synchronization. Manual and scheduled synchronization use one account-scoped coordinator and process all registered accounts sequentially. A restored cookie snapshot is not server-validated before synchronization; the first protected data request is the validity check. HTTP 401 marks only that account as requiring login and prevents repeated scheduled requests until successful reauthentication. Cached data remains available after session expiry, logout, or network failure. Each account has an independent cookie jar, encrypted session snapshot, and cache namespace.

## Launcher icon

The launcher uses the open-book mark with a turquoise check and yellow bookmark on a dark-blue background. `mipmap-anydpi/ic_launcher.xml` provides the legacy vector fallback. Android 8.0 and newer use `mipmap-anydpi-v26/ic_launcher.xml` and its round counterpart as adaptive icons, with a monochrome layer for supported themed-icon launchers. The existing local WebP launcher artwork is reused for the legacy icon and adaptive foreground; a local vector drawable supplies the monochrome themed-icon layer. No remote image or runtime asset dependency is used.

## Product

MojaSzkola is an independent Android school companion. The app name and repository name are both `MojaSzkola`. Initial Android application ID: `pl.mojaszkola.app`.

The first milestone is a private, read-only client for school information. The initial data areas are profile, timetable, and grades. Homework, tests, attendance, calendar, and messages follow after the first modules are stable.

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

`LibrusCookieJar` stores cookies only in memory and only when received from a trusted HTTPS Librus host. It checks that a cookie's domain matches the response host, then relies on OkHttp's cookie matching for domain, path, expiry, and Secure attributes when sending cookies. It rejects cookie domains outside `librus.pl`. The required `DZIENNIKSID` and `SDZIENNIKSID` cookies count as an established session only when both match the final gateway URL.

`LibrusCookieSnapshotCodec` serializes only the cookie fields required to reconstruct OkHttp matching behavior: name, value, domain, host-only flag, path, Secure, HttpOnly, persistence, and persistent-cookie expiry. The format is versioned and bounded to 100 cookies and 64 KiB. It rejects unsupported versions, malformed fields, non-Librus domains, invalid paths, and expired persistent cookies. The codec returns plaintext JSON and must be used only with the encrypted session store.

`LibrusCookieJar.snapshotCookies()` returns a defensive copy of unexpired cookies. `restoreCookies()` validates the complete candidate set before replacing the jar, rejects untrusted domains, invalid paths, expired cookies, and excessive counts, and preserves cookie identity and OkHttp host/path/Secure matching behavior. Restoration is atomic with respect to the in-memory jar.

`LibrusRedirectResolver` resolves relative or absolute redirect locations without network I/O. It validates both source and target URLs against the HTTPS Librus host boundary and rejects chains beyond ten hops. `LibrusLoginResponseParser` extracts the optional `goTo` destination from the OAuth JSON response, falls back to the HTTP Location header, validates the selected target through the redirect resolver, and surfaces an explicit Librus login rejection. `LibrusAuthenticationTransport` executes only trusted GET requests and the exact modeled OAuth form POST, disables automatic redirects, uses the in-memory cookie jar, validates each redirect before following it, converts redirects to GET requests without forwarding credentials or arbitrary headers, and adds the fixed browser User-Agent required by the current Librus login flow, then caps response bodies at 2 MiB. TLS-backed MockWebServer integration tests exercise the real OkHttp path with synthetic certificates and credentials, including redirect conversion, domain/path cookie delivery, untrusted redirect rejection, the ten-hop limit, and response-size enforcement.

`LibrusLoginClient` implements the observed Synergia OAuth sequence: it clears stale cookies, warms up `https://synergia.librus.pl/loguj/portalRodzina`, submits credentials to the catalog-declared OAuth login endpoint, follows any validated `goTo` destination, completes `GET /OAuth/Authorization/2FA`, and attempts the optional `GET /OAuth/Authorization/Grant`. It checks the required `DZIENNIKSID` and `SDZIENNIKSID` cookies against the actual protected `me` gateway URL, not the OAuth URL where cookie path scoping can hide them. It returns that same protected URL for encrypted session persistence. A successful OAuth POST alone is not treated as an established session. `LibrusSessionPersistence` connects the cookie jar, versioned snapshot codec, and encrypted store: it saves only when both required cookies match the gateway URL, restores the complete cookie set atomically, rejects incomplete/corrupt/expired snapshots, and clears both memory and encrypted storage on logout or invalid restoration. `LibrusAuthenticationCoordinator` is created per account and receives that account's cookie jar and encrypted session persistence. Login uses the selected account runtime on `Dispatchers.IO`; a successful login is registered only after authentication succeeds. Startup and account switching restore encrypted cookies locally and do not call Librus. The Compose login screen clears the password field after success and presents generic network/authentication errors without exposing raw response bodies. During synchronization, the first protected data request determines whether Librus still accepts the saved session. HTTP 401 marks that account as requiring login but does not clear its offline cache or trigger repeated automatic requests. Network errors and unknown responses leave the session snapshot and cache intact. Profile, class, timetable, grades, and homework repositories use the matching account transport and encrypted cache. The initial post-login data load, manual action, and WorkManager use the same per-account synchronization routine. Manual and scheduled runs process every registered account sequentially; account locks prevent login, startup restore, logout/removal, and overlapping syncs from racing over the same cookie jar. Account switching changes only the local active-account pointer; it does not restore cookies or send requests. Timetable-week navigation only reads that account's Room cache. No network refresh-on-switch setting exists. The account selector can switch among up to three accounts even when one has no valid session, because its local data remains accessible. Removing an account clears only its own cookie jar, encrypted session snapshot, and five user-specific Room cache modules (`timetable`, `homework`, `grades`, `profile`, `class`). The legacy single-account coordinator remains available only when no account-registry selection exists. The validated protocol catalog is loaded from the APK asset and is immutable for the installed app version. Orchestration tests use a synthetic executor; transport tests independently exercise OkHttp over local TLS. No test contacts Librus.

The initial Room cache stores a module identifier, a non-sensitive logical cache key, an encrypted payload, and its update timestamp. Payload encryption uses a dedicated Android Keystore AES-256-GCM key and separate authenticated associated data from session-cookie encryption. Plaintext personal data is never written to the Room table. The cache rejects empty or oversized payloads (2 MiB maximum), and an undecryptable record is deleted and treated as a cache miss. Cache operations must run off the main thread. The timetable repository stores fully parsed and substitution-enriched weeks by week start; homework stores the parsed assignment collection; and the grades repository stores the complete standard plus successfully loaded optional grade result. Profile and class metadata are also persisted in the encrypted module cache under non-identifying logical keys. The cache is always used for display, including when a sync request returns HTTP 401 or fails. A failed request never erases the last known good data. Logout clears only the in-memory cookie jar and encrypted cookie snapshot; the five user-specific Room cache modules remain available. Explicit manual refresh and optional periodic refresh use the same coordinator to synchronize every registered account. Each account is restored locally before its data requests; no separate `Me` session-probe request is sent. A confirmed HTTP 401 marks that account as requiring login, and subsequent manual/automatic sync attempts skip it until a successful login clears that flag. Periodic refresh defaults to off. The user can select 6, 12, or 24 hours. WorkManager requires a connected network and a battery that is not low, so execution is best-effort rather than an exact clock schedule. Transient failures are retried.


## Application updates

The Settings screen checks the GitHub Releases API for the newest published release with a matching `mojaszkola-<version>.apk` asset. Semantic version comparison includes prerelease identifiers, so a newer release candidate can be offered without treating an older stable/prerelease as newer by string sorting. Draft releases, non-matching APK names, mismatched asset/tag versions, and non-GitHub HTTPS asset URLs are ignored.

APK downloads are delegated to Android DownloadManager and survive app process restarts. The app stores only the DownloadManager ID, target version, and optional SHA-256 digest in app-private preferences. Before installation, a provided GitHub asset digest is verified by streaming the downloaded file. Android's package installer performs the package/signature compatibility checks. The user must explicitly allow installs from MojaSzkola on Android 8+ and confirm installation; silent installation is not supported. The APK retains the same application ID and signing identity, so normal upgrades preserve the encrypted session store, Room cache, and account registry.

The updater reads only public GitHub release metadata and downloads the release asset. It does not send Librus credentials, cookies, or personal school data to GitHub. No background update installation is scheduled.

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

## Delivery sequence

1. Initialize the Android project and CI baseline.
2. Bundle the protocol catalog, validate its schema/version, and enforce safe compatibility handling.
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
- [x] Optional WorkManager background refresh with 6/12/24-hour intervals, network and battery constraints, and no credential-based login.
- [ ] Tests, attendance, calendar, and messages.


## Current-user profile

`LibrusProfileRepository` reads the catalog-declared `me` endpoint through `ProtocolRequestFactory` and `LibrusAuthenticationTransport`. It parses the Gateway API 2.0 `Me` envelope into `Account`, `User`, nullable `Class`, and primitive `Refresh` fields. The `User.FirstName` and `User.LastName` properties are read as optional strings and combined for display when available. `Account`, `User`, and `Class` remain JSON objects because the upstream Gateway API schema treats their properties as open records; no class-name or school-name mapping is assumed. The repository returns explicit unauthorized, unavailable, and unknown outcomes and does not persist or log personal data. The repository is constructed with the selected account's cookie jar and is invoked after that account's validated startup session or successful login. The UI displays only the `User.FirstName` and `User.LastName` fields, when present; class and school names remain undisplayed because their mapping is not confirmed. Profile data is persisted as an encrypted cache payload under the logical `current` key; no personal identifiers are included in cache metadata.


## Homework assignments

`LibrusHomeworkRepository` reads actual assignments from the catalog-declared `homework-assignments` endpoint (`GET /HomeWorkAssignments`). It separately reads the general `/HomeWorks` agenda and includes only entries whose category or text matches the test/exam markers; category IDs are resolved through `/HomeWorks/Categories`. Trips, meetings, and unrelated agenda entries are excluded. The optional agenda lookup cannot invalidate a successfully parsed homework collection. The repository accepts the catalog's documented collection property variants and resource envelope, resolves subject references from embedded response resources and supplements missing IDs from the catalog-declared `GET /Subjects` directory (matching the grades repository). It resolves both object and primitive ID references, including a subject nested under `Lesson`, before the same homework model is consumed by the overview and homework screens. When an assignment has no subject reference or usable subject name, the repository may infer a subject from the loaded timetable only if that teacher is associated with exactly one distinct subject; teachers with multiple subjects remain unresolved rather than being guessed. Teacher references are resolved from response resources and the global catalog-declared `GET /Users` directory, including assignments that contain only a teacher ID; the resolved teacher name is then used for the conservative timetable fallback. Due dates are normalized to their date portion. If the optional directory lookup fails, embedded names and any direct subject names remain usable. It returns explicit unauthorized, unavailable and unknown outcomes; a valid empty collection is distinct from an unsupported response. Homework assignments are displayed in the authenticated screen and persisted in the encrypted module cache for offline fallback. Tests use synthetic data only.


## Multiple Librus accounts

Each saved Librus account has an independent cookie jar, encrypted session snapshot, and cache namespace. The Android foundation adds `LibrusAccountId`, derived from the normalized login with SHA-256, `AccountScopedModuleCache`, and `LibrusAccountRegistry`. The registry model supports up to three account references, updates duplicate logins by derived ID, persists an active selection through an injected storage interface, and stores no raw login or password. It validates stored IDs and repairs an invalid active selection by falling back to the first valid account. `SharedPreferencesLibrusAccountRegistryStorage` persists the registry locally. `LibrusAccountSessionFactory` creates a distinct cookie jar and encrypted session store for each account; account-specific AES-GCM associated data binds each ciphertext to its opaque account ID. `AppContainer` exposes the registry, session factory, and account-scoped cache factory. Login registers an account only after successful authentication. Startup restores the selected account's encrypted session locally without server validation. Account selection changes only the local active-account pointer; session restoration is deferred until an explicit or scheduled sync. The registry also persists a `requiresLogin` flag after a missing session or HTTP 401; successful login clears it. Profile, class, timetable, grades, and homework requests use the selected account's cookie jar and cache namespace. The Compose screen supports up to three saved accounts, switching between them, and adding another account without deleting the current one. A successful profile response updates the account's display label. Removing an account clears only its own session and five cache modules. The legacy single-account runtime remains as a compatibility fallback for sessions created before the account registry was introduced. Account switching and data routing are covered by synthetic account/session/cache tests and Android CI, but have not yet been verified against multiple real Librus accounts. Do not persist Librus passwords.


## Authenticated dashboard UI

The authenticated Compose screen is organized as a compact dashboard with five destinations: overview, timetable, grades, combined homework/tests, and settings. The timetable displays all seven days from Monday through Sunday as expandable sections, expands the current day by default for the current week (Monday for another week), and retains previous/next/current-week navigation. Empty days remain visible so future clubs and activities can be added without changing the weekly structure. The overview shows count summaries and a short preview of recent grades and upcoming homework; selecting a summary opens the corresponding section. The five bottom navigation destinations are pinned to a bottom navigation bar and use compact thematic icons with accessible text descriptions to fit narrow screens. The timetable entries are grouped by date and rendered as lesson rows with period, time, subject, room, teacher, and explicit cancellation/substitution details. A substitution row shows only the active lesson's subject, teacher, and classroom. Tapping the row opens a `Було` / `Стало` dialog with date, lesson number, time, subject, teacher, classroom, and any note. Missing original values are not replaced with current values, preventing misleading duplicate details. Unchanged placeholder substitution flags are suppressed, using the established timetable behavior. Grades are grouped by subject and presented in aligned value/type/semester/date columns, with comments and teacher details retained below each entry. The combined homework/tests destination has an internal switcher fixed immediately above the bottom navigation, outside the vertically scrolling content, preserving the two source datasets as separate types. The selected list remains stable while navigating within the dashboard. Actual homework comes only from `/HomeWorkAssignments`; tests and exams are selected from the general `/HomeWorks` agenda using category/title matching and category labels from `/HomeWorks/Categories`. Both lists show today and future items by default; homework is sorted newest-date-first, while tests and exams are sorted nearest-date-first. Past items are collapsed behind an explicit count and can be expanded. Undated or malformed-date records remain visible rather than being silently discarded. The UI consumes typed repository results only; it does not calculate unsupported averages or invent attendance data. Navigation and presentation changes do not alter login, account isolation, or encrypted caching.


### Data freshness and manual refresh

Each encrypted Room module-cache record retains the timestamp of its last successful write. The app exposes this timestamp through the account-scoped cache without decrypting or displaying the payload. The authenticated dashboard shows the last successful cache update time for timetable (the currently selected week), grades, and homework; a missing timestamp is shown as not yet updated. Times are rendered in the device's local time zone.

The dashboard's **Pull from Librus** action and WorkManager call the same synchronization coordinator. Each run processes all registered accounts in sequence, using each account's own restored encrypted session and cache namespace. A per-account lock prevents a manual and scheduled run from issuing duplicate requests concurrently. The coordinator fetches profile, class metadata, the selected timetable week, grades, and homework. It does not send a separate session-validation request and never performs a credential login. A failed module request leaves its last valid cache intact; other modules continue unless the account returns HTTP 401. On HTTP 401, the account is marked as requiring login and is skipped by later automatic/manual sync runs until reauthentication succeeds. Cache timestamps change only after a repository successfully writes validated data. Automatic refresh is opt-in and defaults to off. The user can select 6, 12, or 24 hours. WorkManager requires a connected network and a battery that is not low, so execution is best-effort rather than an exact clock schedule.


### Transactional account switching

The launcher Activity handles orientation, screen-size, and keyboard-visibility configuration changes without being destroyed. Compose therefore retains the in-memory authenticated UI and does not rerun startup session restoration merely because the device was rotated. A real Activity/process recreation restores the encrypted session locally and loads the Room cache; it does not validate the session against Librus. Encrypted session snapshots are written after successful login and when the account-scoped cookie jar detects a real change to the required session cookies. Ordinary authenticated responses do not trigger writes. If an account runtime still has both required gateway-scoped cookies in memory but its encrypted snapshot is absent, restoration re-persists that account's own in-memory session; it never borrows cookies from another account.

When a user selects another saved Librus account, the app changes only the active account selection and reads the target account's Room cache. Cookie restoration is deferred until synchronization. Even if no session snapshot exists or Librus previously rejected the session, the account's cached data remains accessible. No Librus request is sent while switching. Diagnostic logging records only the local restore-result category and never account IDs, credentials, cookies, request URLs, or response bodies.




### Android Autofill for Librus credentials

The login form exposes the Librus username and password fields through Compose Autofill content types (Username and Password) so the active Android Autofill service, such as Google Password Manager, can recognize and fill the form. After the authentication callback succeeds, the app calls the platform Autofill commit operation while the credential fields are still present, allowing the service to offer saving the credentials. MojaSzkola does not persist plaintext passwords or implement its own password store. Save/fill prompts and biometric confirmation are controlled by the user's configured Autofill provider and device settings; the app cannot force a provider to show a prompt or require fingerprint authentication.

### Reauthentication for an account without a saved session

The account registry stores only a hashed login reference and display label; an entry does not imply that an encrypted cookie snapshot exists. If account switching finds no restorable session or confirms expiry, the UI opens the credential form for that account while retaining the previously active account. Cancelling returns to the previous account. Reauthenticating with the same login refreshes its existing registry entry without erasing its display label. Session persistence diagnostics report only whether the snapshot is missing, incomplete, or unreadable; they never log snapshot contents or cookie values.


### Session cookie snapshot refresh

The account-scoped cookie jar detects changes to the required Librus session cookies and signals its matching persistence service once per response. The encrypted snapshot is refreshed only when the complete pair still matches the trusted gateway; unrelated responses and unchanged cookies do not write storage. Cookie change notifications run after the jar lock is released. Confirmed session-validation HTTP 401 continues to clear the session, while transient or ambiguous validation failures preserve it. This mechanism does not change module caches or account-switch network behavior.


## Account logout and removal

Logging out of a saved account clears only that account's in-memory cookies and encrypted session snapshot. Its account-registry entry and account-scoped offline cache remain, so the user can sign in again without recreating the account. The separate **Remove account** action clears that account's session, offline module cache, and registry entry. Removing the active account selects the next remaining registry entry; removing another account does not change the active selection. Both operations are scoped to one account and do not affect other accounts. A fresh local installation uses the ordinary Librus sign-in flow; no local session migration is performed.


## In-app application updates

AppUpdateManager checks the public GitHub Releases API once when the app starts and compares release tags with the installed semantic version. A newer release containing the matching APK asset is presented in an in-app dialog. The user explicitly starts the update; Android DownloadManager downloads the APK and exposes its normal system download notification. The app also tracks progress independently of the Settings screen while it remains active or is backgrounded. When the download completes, the app verifies the GitHub-provided SHA-256 digest when available and opens the Android package installer automatically. A pending install is persisted so returning from Android's per-source install permission settings resumes the installer without requiring another tap.

Android always owns the final installation confirmation for an ordinary app installed outside a managed/system-device context. MojaSzkola cannot silently replace itself. If Android has not yet granted this app permission to install packages from this source, the app opens the relevant system settings and resumes installation when the user returns. The Android installer then asks the user to confirm the update.

An in-place update preserves the app's private Room database, encrypted sessions, account registry, and preferences when the APK uses the same application ID (pl.mojaszkola.app), is signed with the same release certificate, and has a higher versionCode. Uninstalling the app, clearing its storage, changing the signing certificate, or publishing a non-increasing version code is not an in-place update and must not be used for normal releases. The release pipeline must keep the signing key stable and increment versionCode for each published APK.

Update discovery currently runs on app launch and can also be started manually from Settings. It does not poll GitHub continuously while the app is closed and does not send background update notifications.