# Librus Synergia API research

Research date: 2026-12-02

## What Librus officially confirms

The official **Regulamin serwisu LIBRUS Synergia**, version 1.6 dated 2024-07-01, explicitly describes an API:

- §1 defines the Synergia web service as exposing both its web interface and an API to logged-in users.
- §1 and §3 state that users can use the system through applications that use the system API, including mobile applications.
- §3 point 10 says the system provides the user with free access to the API for communication with external applications, particularly at the user's request. The examples include writing data through external applications and real-time export of the user's data to external services.
- §4 point 3(c) prohibits systematic and repeated data retrieval that could significantly destabilize the system or service.

Official terms:
https://synergia.librus.pl/regulamin

This confirms that an API is part of the official Synergia service and that the terms contemplate external application access. It does **not** publish endpoint schemas, authentication details, client registration instructions, rate limits, or an OpenAPI/Swagger specification.

## What is publicly documented

As of the research date, I did not find a public official developer portal, OpenAPI/Swagger document, or complete endpoint reference for Synergia. Community libraries document observed endpoints, but their own documentation describes the interface as undocumented, private, or reverse-engineered. These are useful technical references, not an official API contract.

Examples of community references:

- https://github.com/MichalZaniewicz/librus-synergia
- https://github.com/emsi/librus_pyapi
- https://github.com/FlakM/librus-rs

The Synergia Gateway API commonly used by these clients is:

`https://synergia.librus.pl/gateway/api/2.0/`

The OAuth login host commonly involved is:

`https://api.librus.pl/`

These addresses and observed routes should not be treated as a guaranteed public contract until Librus confirms them.

## Wiadomości service (observed, unofficial)

The separate inbox used by the current Librus web application is hosted at:

`https://wiadomosci.librus.pl/api/`

Community implementations observed these messages-domain endpoints:

- `GET /inbox/messages?page=1&limit=80&sort=date:DESC` — received-message summaries.
- `GET /inbox/unreadMessagesCount` — unread counts.
- `GET /inbox/messages/{messageId}` — full message details. Fetching details is observed to update the message's read state.
- `GET /outbox/messages?page=1&limit=80&sort=date:DESC` — sent-message summaries.
- `GET /outbox/messages/{messageId}` — sent-message details.
- `GET /sent/messages` — alternate sent-list route observed in community implementations.
- `GET /receivers/student-subjects` — recipient/subject metadata; this is not itself a complete recipient list.

The messages service uses a separate domain session. A community client documents a Synergia OAuth bootstrap through `GET https://synergia.librus.pl/wiadomosci3`, which establishes the MultiDomainLogon session for `wiadomosci.librus.pl`. This is observed behavior, not an official endpoint contract. The Android client must validate the bootstrap response and confirm that a valid cookie will be sent to the messages API host before calling the inbox API; otherwise a failed cross-domain handoff can be misreported as a bad Synergia login.

References:
- https://github.com/emsi/librus_pyapi
- https://github.com/FlakM/librus-rs
- https://github.com/Mati365/librus-api/issues/32

The earlier MojaSzkola mailbox implementation was removed on 2026-12-06 after repeated real-account failures. Its replacement now implements a native Kotlin read-only backend: selected API-root discovery, TokenInfo/UserInfo activation, refreshToken, AutoLoginToken hand-off, cookie transfer after hand-off, inbox JSON parsing, sent-folder JSON routes, message detail JSON and legacy HTML parsing, and one saved-credential reauthentication stage. Persistent cache, legacy folder-list fallback, recipients, compose/reply, and UI remain to be implemented. Do not treat the historical implementation description below as current app behavior.

The full working reference is `https://github.com/adrbogacz/WolnaSzkola/blob/main/src/librus/client.ts`; HTML parsing and form behavior are in `src/librus/scrape.ts`. These are unofficial behavioral references, not official API documentation. The Kotlin implementation is an independent port of the observed flow, not a literal code copy.

## Implications for MojaSzkola

MojaSzkola currently connects directly to Librus using its own Kotlin HTTP, authentication, endpoint-validation, parsing, and session code. The bundled catalog is only local endpoint metadata. No external catalog service is needed at runtime.

The current implementation is therefore independent of the catalog-publishing project, but it is **not yet using a documented, versioned public API contract**. It uses observed Synergia endpoints and response shapes, which may change.

## Recommended official clarification

Ask Librus support for:

1. The official Synergia API technical documentation and endpoint/schema reference.
2. The process for enabling API access for an individual authenticated user and a privately used third-party Android client.
3. Whether a client ID, OAuth registration, scopes, or an agreement is required.
4. Supported authentication and refresh/session mechanisms.
5. Published request limits and rules for periodic synchronization.

Official contact details in the terms: `librus@librus.pl`.

Do not send account passwords or session cookies in such a request. Ask for the documented integration procedure first.


### Legacy Synergia mailbox fallback and compose forms (observed, unofficial)

The working community client at https://github.com/adrbogacz/WolnaSzkola additionally demonstrates:

- GET https://synergia.librus.pl/Messages?alternativeBody=true&changeNewLine=1&getAllTypes=1&page=1&limit=80 — fallback inbox collection when the messages-domain JSON API is unavailable.
- GET /wiadomosci/5 and /wiadomosci — legacy received-message list pages.
- GET /wiadomosci/6 — legacy sent-message list page.
- GET /wiadomosci/1/5/{messageId} and /wiadomosci/1/6/{messageId} — legacy message detail pages.
- GET /wiadomosci/2/5 — new-message compose page and recipient context.
- POST /getRecipients — recipient-group lookup. The observed URL-encoded form includes poprzednia, tabZaznaczonych, czyWirtualneKlasy, idGrupy, and recipient type/class fields; the request uses X-Requested-With: XMLHttpRequest and the compose page as Referer.
- GET /wiadomosci/3/5/{messageId} — reply compose page.
- POST /wiadomosci/5 — new-message/reply submission. The form carries Librus-generated hidden fields, recipient ID, subject, body, and CSRF/request key where present. A positive Librus success notice is the confirmation; a generic 2xx response is ambiguous and must not trigger an automatic duplicate send.

The exact form shape is account/page dependent. Treat the current compose page as the source of hidden fields and CSRF values. Never guess recipient IDs or tokens. The source reference is https://github.com/adrbogacz/WolnaSzkola/blob/main/src/librus/client.ts and its parser helpers in https://github.com/adrbogacz/WolnaSzkola/blob/main/src/librus/scrape.ts.Porting reference snapshot (2026-12-06): WolnaSzkola `main` at commit `061c5b20e6d3cee22aad85e1d75e900f0e052088`. The reference selects and retains its API root during OAuth login by probing `/Me` in Gateway → API v2 → API v3 order. `/Me` selects the Synergia API root; it is not a check of the separate messages-domain session. TokenInfo/UserInfo activate the messages user on that selected root, while the actual inbox/outbox endpoint response validates the messages session. CookieJar.copyHost copies the source host's full applicable cookie set to the destination host; the Android port mirrors that behavior with its account-scoped OkHttp cookie jar.## Current reference update — 2026-12-07

The current primary community reference is librus-synergia 0.3.33, published 2026-11-18. PyPI provenance ties that release to upstream commit 669ebc6365a91fd2ee6da5998fa5b3f0f09c4f0c.

- Package: https://pypi.org/project/librus-synergia/0.3.33/
- Authentication docs: https://github.com/MichalZaniewicz/librus-synergia/blob/669ebc6365a91fd2ee6da5998fa5b3f0f09c4f0c/docs/authentication.md
- Messages docs: https://github.com/MichalZaniewicz/librus-synergia/blob/669ebc6365a91fd2ee6da5998fa5b3f0f09c4f0c/docs/messages.md
- Implementation: src/librus_synergia/client.py and src/librus_synergia/const.py.

### Authentication findings

The current flow is portal redirect → authorization URL warm-up → login-form POST → manual goTo/Location redirect chain. The authorization URL used to resolve goTo includes client_id=46&response_type=code&scope=mydata. Login is established only when the final chain has completed and the Synergia oauth_token cookie exists.

The upstream does not add separate mandatory PerformLogin, Grant, TokenInfo, or UserInfo calls after the redirect chain. MojaSzkola's older explicit sequence is therefore not protocol parity and must not be kept in the handshake without new evidence. A protected /Me probe can remain a separate validation after the handshake.

The exact login headers in pinned upstream const.py are Accept, Accept-Language, Cache-Control, Origin, Pragma, Referer, Sec-Fetch-Dest/Mode/Site, User-Agent and X-Requested-With.

### DeviceCookie and refresh

DeviceCookie is set for api.librus.pl with Path=/OAuth and a long lifetime. The upstream exports the whole cookie jar by allowlisted domain/name rather than asking for cookies matching the root URL. A root-only filter loses DeviceCookie. Its likely role as a known-device marker / captcha avoidance is explicitly a hypothesis in upstream comments.

refreshToken is cookie renewal, not a refresh-token OAuth grant. A refresh is accepted only when HTTP 200 and the response itself sets a new oauth_token. The upstream checks idle time (8 minutes), shares renewal among concurrent requests and applies a 30-minute cooldown after failed renewal. A 200 with no new cookie is a failed refresh.

### Messages findings

The messages subsystem has a separate session. GET Synergia /wiadomosci3 bootstraps the messages-domain cookies. Brak dostępu may mean the school has no messages module, and should not be collapsed into expired-session state.

Messages session recovery is deliberately bounded: on API 401/403/other 4xx except 404, bootstrap once and retry; if the retry remains 401, perform one full login, bootstrap and retry once. Do not trigger password login for 404, 429, 5xx or network/timeout failures. /api/me is a diagnostic/account endpoint, not the gate for bootstrap success. Only a valid parsed JSON response from the requested mailbox endpoint proves mailbox access.

Documented mailbox endpoints include inbox, unread count, sent/outbox, message detail, mail /me, recipient groups and reply. Bare JSON arrays are observed for some mailbox list responses in addition to the usual data/total envelope. Fetching one message detail marks it read; listing does not. Reply is marked live-tested in upstream docs; new-message POST is described from web-app behavior but not yet live-tested.

### Contrast with current MojaSzkola code

At the start of this audit, MojaSzkola's LibrusLoginClient.kt still performed explicit 2FA/PerformLogin/Grant/TokenInfo/UserInfo steps, and LibrusMessagesClient.kt still used the older AutoLoginToken hand-off / API-root recovery design. This conflicts with the pinned 0.3.33 client and is the target of the new implementation roadmap in future_mailbox.md.

This is an unofficial community reference, not an official Librus API contract. Do not claim that it proves the user's own account has mailbox access or that the school has the module enabled.
 
## Implementation status — 2026-12-07

The current Kotlin implementation has begun moving to the pinned librus-synergia 0.3.33 reference. The implementation and synthetic regression tests are recorded in future_mailbox.md. Latest code/test correction: 55b714239915f41d188844b75506ec5d141575e0.

- DeviceCookie is retained across new login attempts; encrypted session snapshot already preserves its domain/path attributes. The previous defect was clearing the whole jar before login, not a root-only snapshot.
- Login now follows portal Location, authorization warm-up, credential POST, and the manual goTo/Location chain. The legacy explicit PerformLogin/Grant/TokenInfo/UserInfo sequence has been removed from the login handshake. /Me remains a separate protected-session check.
- Mailbox bootstrap now starts at Synergia /wiadomosci3 and the messages API is checked by parsed JSON. Old AutoLoginToken hand-off is no longer used.
- Recovery is bounded: one bootstrap retry, then at most one full login after a repeated 401 or rejected bootstrap. 404/429/5xx/network errors do not trigger password login. Brak dostępu is distinguished as possible missing school module.
- refreshToken success requires HTTP 200 plus oauth_token in that response's Set-Cookie; body text alone is not proof.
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
