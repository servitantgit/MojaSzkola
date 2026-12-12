# Librus protocol research across independent implementations

Status: research record, not an official Librus API specification. Last reviewed: 2026-12-12. No application protocol code was changed as part of this research update.

This document supplements [MAILBOX_HISTORY_AND_FAILURES.md](MAILBOX_HISTORY_AND_FAILURES.md). Read both before changing login, cookies, mailbox bootstrap, message API transport, or recovery. The current MojaSzkola implementation and real-device results remain authoritative for what works in this app.

## Executive findings

1. The strongest current external reference is **MichalZaniewicz/librus-synergia**. It is an actively maintained, typed Python client and an unofficial API reference, also used as the engine for a Home Assistant integration. Its documentation explicitly labels observations as confirmed, reference-only, or unverified, and says its endpoint and response notes are based on real parent/student accounts.
2. **emsi/librus_pyapi** independently documents the post-2026-03-28 login transition and a minimal mailbox bootstrap: use one HTTP cookie session, complete the current OAuth flow, request `GET /wiadomosci3`, verify that the messages-domain cookie was created, then call the messages API. Its code does not use `Auth/AutoLoginToken`, manual cookie copying, or `/nowy/inbox` in the normal login path.
3. The new reference says the messages subsystem has its own session, separate from the main Synergia session. A successful `/Me` or Gateway call does not prove that the messages session exists.
4. The new reference records `Auth/AutoLoginToken` as HTTP 404 on its tested account. This is account/observation-specific, not proof that the endpoint is unavailable to every account. It is nevertheless a reason not to assume that MojaSzkola's AutoLoginToken recovery path is a reliable current protocol.
5. MojaSzkola's main OAuth login sequence is already substantially aligned with the current independent references. The highest-value investigation is now the **messages-domain cookie handoff and bootstrap result**, not another broad rewrite of OAuth or Gateway `/Messages`.
6. The last supplied device trace remains mixed: `/wiadomosci3` returned HTTP 200 and was classified by MojaSzkola as `module-unavailable`; the messages-domain SPA API redirected to login; meanwhile the legacy Synergia HTML Inbox page parsed 50 messages and message details opened. This does not justify changing the working HTML fallback.

## 1. Strongest external reference: librus-synergia

Repository: https://github.com/MichalZaniewicz/librus-synergia  
API notes: https://michalzaniewicz.github.io/librus-synergia/  
Authentication notes: https://michalzaniewicz.github.io/librus-synergia/authentication/  
Messages notes: https://michalzaniewicz.github.io/librus-synergia/messages/  
Errors/status notes: https://michalzaniewicz.github.io/librus-synergia/errors/  
License: MIT.

The repository describes an async typed Python client covering Synergia data and private messages. It is also the engine behind the Home Assistant integration. The API notes explicitly distinguish:
- Confirmed: seen in a real response from a real account.
- Reference: field names taken from another parser but not yet seen populated.
- Unverified: inference without direct evidence.

### Current authentication findings

The reference describes the older OAuth password grant (`client_id=28`) as no longer supported since 2026-03-28. Its current flow is browser-like:
1. `GET https://synergia.librus.pl/loguj/portalRodzina`, without automatically following redirects.
2. Follow the returned Authorization URL with a GET to initialize API-side session cookies.
3. POST credentials to `https://api.librus.pl/OAuth/Authorization?client_id=46` using form fields `action=login`, `login`, and `pass`, with browser-like XHR headers.
4. Follow the returned `goTo` and subsequent Location redirects manually, preserving the same cookie jar. The reference caps this at 10 redirects.

Important cookie observations:
- `oauth_token` is the actual Synergia session cookie. Its observed Max-Age is 600 seconds; an idle session was observed failing after about 10–12 minutes.
- `GET https://synergia.librus.pl/refreshToken` with the session cookies can return HTTP 200 with an empty body and a renewed `oauth_token` cookie. The reference reports this also working after an idle-expired session.
- `DeviceCookie` is set for `api.librus.pl` with `Path=/OAuth` and a one-year lifetime. It must be preserved with its original path; looking up only cookies applicable to the host root can miss it.
- One cookie jar/session must be used per Librus account. Sharing one jar between accounts can overwrite the session cookie and mix account data.

### Messages subsystem findings

The reference explicitly describes messages as a separate subsystem on `wiadomosci.librus.pl`, with its own session.

Normal bootstrap:
- `GET https://synergia.librus.pl/wiadomosci3` using the main Synergia session cookies.
- The response is expected to set cookies for `wiadomosci.librus.pl`.
- The same cookie jar then sends those cookies to `https://wiadomosci.librus.pl/api/...`.

The reference says that a response body containing `Brak dostępu` means the tested school/account has no messages module. It also says the messages session expires independently, sometimes within an hour. Its bounded recovery is to bootstrap the messages session again and retry. Only a repeated HTTP 401 leads to a password login and one final bootstrap/retry. 5xx, timeouts, rate limits, and non-JSON responses do not trigger password-login loops.

Confirmed API paths documented by this reference include:
- `GET /api/inbox/messages` — received message list.
- `GET /api/outbox/messages` — sent message list.
- `GET /api/inbox/unreadMessagesCount` — unread counters.
- `GET /api/inbox/messages/{id}` and `GET /api/outbox/messages/{id}` — full message.
- `GET /api/me` — identity for the messages session.
- Additional sender, recipient, attachment, archive, and compose endpoints.

Important side effect: opening a full Inbox message can mark it read. A list request does not. Do not use an unread message as a casual diagnostic detail request.

The reference also records `GET Auth/AutoLoginToken` as HTTP 404 on its tested parent account (checked 2026-10-09). This is not a universal guarantee, but it is direct evidence that this route may not be available in the current protocol/account context.

## 2. Independent implementation: emsi/librus_pyapi

Repository: https://github.com/emsi/librus_pyapi  
Source: https://github.com/emsi/librus_pyapi/blob/master/librus_pyapi/__init__.py  
License: AGPL-3.0.

Its README says version 0.2.0 supports the authentication changes introduced on 2026-03-28, including the Synergia OAuth bootstrap and MultiDomainLogon flow required for messages API access.

The inspected implementation performs this sequence:
1. Creates one `requests.Session`.
2. GETs `/loguj/portalRodzina` without following redirects.
3. GETs the returned OAuth Authorization URL without following redirects.
4. POSTs the login form to `/OAuth/Authorization?client_id=46`.
5. Manually follows the `goTo` redirect chain, with a maximum of 10 hops.
6. Verifies that an `oauth_token` cookie for Synergia exists.
7. GETs `https://synergia.librus.pl/wiadomosci3` with the same session.
8. Rejects a `Brak dostępu` response and verifies that a cookie for `wiadomosci.librus.pl` was created.
9. Calls the messages API using that same cookie session.

The README exposes Inbox/Sent selection through the `mailbox` argument, unread counts, and full message retrieval. This is a useful independent protocol comparison because it shows the minimal expected handoff. Its README is an author statement; it is not a guarantee that every account or current MojaSzkola session will behave identically.

**Licensing restriction:** this project is AGPL-3.0. Use it as a protocol/research reference only. Do not copy its implementation into MojaSzkola or add it as a runtime dependency without a separate explicit license review and approval.

## 3. Other implementations and repositories

### andrewkoltsov/librus-sdk

Repository: https://github.com/andrewkoltsov/librus-sdk  
Additional package overview: https://codomix.com/npm/librus-sdk

Useful distinctions:
- Gateway API 2.0 uses cookie-authenticated Synergia requests.
- API 3.0 uses a different Bearer-token flow.
- The separate messages-domain API has its own backend/session.
- An experimental `BffApiClient` reads `https://testbff.librus.pl/v1/Messages` with the selected child's token in `x-zse-authorization`.

The BFF client is research-oriented/experimental. No live success for MojaSzkola has been established. It is a separate possible research branch, not evidence that Gateway `/Messages` or the BFF endpoint is available to this app.

### FlakM/librus-rs

Repository: https://github.com/FlakM/librus-rs  
Rust crate: https://docs.rs/librus-rs/

It documents Inbox, Sent, unread counts, and full message operations. However, the repository identifies itself as forked from `kbaraniak/librus-api`. Treat it as another language port/fork in that lineage, not as fully independent confirmation of the underlying protocol.

### Mati365/librus-api (npm)

Package: https://www.npmjs.com/package/librus-api  
Repository: https://github.com/Mati365/librus-api  
Relevant issue: https://github.com/Mati365/librus-api/issues/90

The package exposes mailbox functions, but issue #90 (2026-04-10) reports that login stopped working after a Librus change and says the flow must begin at `https://synergia.librus.pl/loguj/portalRodzina` rather than the older OAuth password-grant URL. This corroborates the authentication transition; it is not evidence that its older mailbox transport solves the current messages-session problem.

### GitLab

Search surfaced `dani3l0/librusik` and related `librusik-notifier` projects:
- https://gitlab.com/dani3l0/librusik

The project dates from 2022. It may help understand older web-client behavior, but it is not a current reference for the 2026 OAuth/messages flow. GitLab's F-Droid metadata also points to older Librus clients and marks one prior client version as abandoned:
- https://gitlab.com/fdroid/fdroiddata/-/blob/master/metadata/pl.librus.client.yml
- https://gitlab.com/fdroid/fdroiddata/-/blob/master/metadata/com.wabadaba.dziennik.yml

### Stack Overflow and public discussion

Searches for Librus Synergia API, mailbox endpoints, OAuth, and `wiadomosci3` did not surface a relevant Stack Overflow technical answer. This is only a search result, not proof that no such discussion exists. The most useful current technical information found is in maintained code and the authors' API notes rather than Q&A threads.

## 4. Comparison with current MojaSzkola code

Inspected current `main` files:
- `LibrusLoginClient.kt`
- `LibrusAuthenticationTransport.kt`
- `LibrusCookieJar.kt`
- `LibrusSessionRefresher.kt`
- `LibrusMessagesClient.kt`
- `LibrusLoginClientTest.kt`
- `LibrusCookieJarTest.kt`

### OAuth login: mostly aligned

MojaSzkola already:
- starts at `/loguj/portalRodzina`;
- follows the portal-provided Authorization URL;
- warms the Authorization endpoint;
- POSTs credentials to `client_id=46`;
- manually follows the `goTo`/Location chain with a bounded redirect count;
- validates `oauth_token` and a protected `/Me` response;
- preserves the long-lived `DeviceCookie` at `/OAuth`;
- uses one account-scoped cookie jar.

The current refresher uses an 8-minute idle threshold, which is conservatively earlier than the approximately 10-minute idle expiry observed by the external reference. The external reference's reported `refreshToken` behavior is consistent with the purpose of MojaSzkola's shared session refresher. No broad OAuth rewrite is justified by this comparison.

### Messages bootstrap: main investigation target

MojaSzkola's normal mailbox preparation already requests `/wiadomosci3`. Its recovery path additionally attempts:
- `/Auth/AutoLoginToken`;
- copying Synergia cookies to the messages host;
- visiting `/nowy/inbox`;
- then bootstrapping `/wiadomosci3` again.

The independent `librus_pyapi` reference does not use those additional steps in its normal login path. It relies on the main cookie jar and the `/wiadomosci3` response to create messages-domain cookies.

This difference is a testable hypothesis, not a proven bug. Do not delete the existing recovery path before collecting discriminating evidence. In particular, determine whether `/wiadomosci3` actually sets a messages-domain cookie, whether the jar stores it with the original domain/path, and whether that cookie is attached to the subsequent `wiadomosci.librus.pl/api` request.

### Interpret the latest device trace carefully

The latest user-provided trace showed:
- `/gateway/api/2.0/Me`: HTTP 200.
- `/gateway/api/2.0/Messages`: HTTP 401 despite session cookies being attached.
- Messages-domain SPA requests redirected to login.
- `/wiadomosci3`: HTTP 200, classified by MojaSzkola as `module-unavailable`.
- Legacy HTML `/wiadomosci/5`: HTTP 200 and 50 parsed messages.
- Legacy HTML message details opened.

The current MojaSzkola bootstrap classifier treats a body containing the phrase `brak dostępu` as `NO_MODULE`. The external reference also associates `Brak dostępu` on `/wiadomosci3` with no mailbox module. But the same device trace successfully parsed messages through legacy HTML. Therefore the exact response marker and context must be verified before concluding that the account lacks the module. Current diagnostics record the outcome and body length, not enough information to distinguish every page variant safely.

The successful HTML path is the working fallback and must remain untouched during this investigation.

## 5. Next steps — ordered investigation plan

No protocol code change is approved by this research record. Proceed in this order.

### Step 1 — Improve privacy-safe bootstrap diagnostics

For each `GET /wiadomosci3`, record:
- status, content type, final host/path, and redirect count;
- response cookie **names only**, plus safe attributes needed for matching (domain, path, expiry/persistence, host-only if available); never values;
- whether the response body matched the exact no-module marker, login marker, or access-denied marker; log marker categories/booleans, not the body;
- number and names of messages-host cookies currently in the jar;
- names of cookies actually eligible/attached for `https://wiadomosci.librus.pl/api/me` and the Inbox/Outbox list URL.

Do not log cookie values, authorization headers, message text, subjects, sender/recipient names, IDs, login, school, or raw response bodies.

### Step 2 — Capture a controlled real-device sequence on both accounts

For each account separately, capture one bounded run:
1. Complete ordinary login (or restore the existing account session).
2. Record whether `/Me` succeeds.
3. Call `/wiadomosci3` once with the main session, without running the extra AutoLoginToken/copyHost/`nowy/inbox` recovery first.
4. Record the cookie names/attributes set by that response and those attached to the messages-domain API request.
5. Call `/api/me`, Inbox list, and Outbox list. Record status, content type, JSON validity, and parsed counts only.
6. If a detail test is needed, use an already-read message only, because opening an unread full message may mark it read.

Do not combine two accounts in one cookie jar. Do not publish identifying account data in logs.

### Step 3 — Compare the exact login/bootstrap contract

Compare MojaSzkola's actual request trace with `emsi/librus_pyapi`:
- initial portal URL and redirect handling;
- Authorization warm-up URL (query parameter names only; never log `state` values);
- credential POST form field names and required headers;
- redirect chain and where `oauth_token` is set;
- `/wiadomosci3` request cookies and response `Set-Cookie` names/domains/paths.

The main OAuth sequence already appears aligned. Focus on differences demonstrated by the captured trace, not cosmetic header matching.

### Step 4 — Isolate the extra recovery sequence

Only after Steps 1–3, compare these bounded alternatives on a test run:
- direct `/wiadomosci3` bootstrap with the main cookie jar, as in the independent Python client;
- current extra AutoLoginToken + cookie-copy + `/nowy/inbox` recovery sequence.

Record whether `Auth/AutoLoginToken` returns 404, a valid JSON token shape, or another response. Never log the token itself. Do not make repeated token requests or add unbounded retries. The Gateway `/Messages` route is now retired from the active flow; this differential work is deferred and does not justify restoring it.

### Step 5 — Keep unrelated routes isolated

- Gateway API 2.0 `/Messages` is removed from the active mailbox flow after repeated 401 responses and unnecessary extra traffic. Retain the research as historical context; do not restore the fallback without a concrete new request/authentication hypothesis.
- Do not use API 3.0 `/Messages` or experimental `testbff` as proof about Gateway API 2.0.
- Do not change global login, shared refresh, cache semantics, account switching, or the successful HTML fallback to fix one mailbox route.
- Preserve the current Inbox/Sent baseline and all diagnostics until the user confirms the new path works on device.

### Acceptance criteria before any implementation change is called successful

- On each tested account, `/wiadomosci3` response classification is explained by observed markers.
- The messages-domain session cookie is proven to be set and attached to the correct API host/path, without exposing its value.
- Inbox and Sent both return valid JSON and parse successfully, or a specific account/module restriction is demonstrated.
- Any recovery change has bounded retry behavior and focused regression tests.
- CI build/unit tests pass.
- Real-device status is explicitly recorded. A green synthetic test is not live verification.
- No release is implied by this research work.

## Source index

- Current OAuth/messages reference: https://michalzaniewicz.github.io/librus-synergia/
- Authentication and cookie lifetime: https://michalzaniewicz.github.io/librus-synergia/authentication/
- Messages bootstrap, endpoints, and session recovery: https://michalzaniewicz.github.io/librus-synergia/messages/
- Error/status classification: https://michalzaniewicz.github.io/librus-synergia/errors/
- Independent Python implementation: https://github.com/emsi/librus_pyapi
- Python implementation source: https://github.com/emsi/librus_pyapi/blob/master/librus_pyapi/__init__.py
- Gateway API 2.0 and experimental BFF SDK: https://github.com/andrewkoltsov/librus-sdk
- Rust fork/port: https://github.com/FlakM/librus-rs
- npm client and 2026 login-change report: https://github.com/Mati365/librus-api/issues/90
- GitLab older client: https://gitlab.com/dani3l0/librusik


## Historical dead end: three manually selectable authentication methods

The project previously tried exposing **three different mailbox authentication methods as three separate user-selectable buttons**. This was an explicit diagnostic/implementation experiment: the user could choose which authentication approach to try. It did not solve mailbox access. The exact labels and implementation details of those three buttons are not established in this research record, so do not guess or reconstruct them from memory.

**Do not repeat this experiment** by adding another set of authentication buttons, asking the user to choose between speculative auth methods, or treating a fourth auth variant as the next likely fix. The result indicates that merely exposing multiple login/authentication variants did not resolve the underlying mailbox problem. Future investigation must target an evidence-backed protocol/session boundary (especially messages-host bootstrap and cookie handling), while preserving the working HTML fallback. This is a historical negative result, not a request to restore the buttons or their code.


## Correction: what the three failed button-bound methods actually were

The historical experiment was not merely about having three UI buttons. Each button invoked a different technical route for obtaining mailbox data. The available prior-conversation record identifies the three routes as:

1. **Synergia Gateway API 2.0, cookie/session authentication** — `https://synergia.librus.pl/gateway/api/2.0/Messages`, relying on the main Synergia session cookies (`DZIENNIKSID`, `SDZIENNIKSID`, `oauth_token`, etc.). In the later captured test this endpoint returned HTTP 401 even when cookies were attached and `/Me` succeeded.
2. **Librus API 3.0, Bearer authentication** — `https://api.librus.pl/3.0/Messages`, using a Bearer token associated with the selected child/account. The prior research found this route documented/used by an external implementation, but the available conversation extract does not establish a successful MojaSzkola device result for this button.
3. **Dedicated Messages service API** — `https://wiadomosci.librus.pl/api/...`, which has a separate Messages-domain session/bootstrap rather than being the same auth context as Synergia `/Me`. In MojaSzkola this route encountered session/authentication failures or login redirects during the historical experiments; later research treats `/wiadomosci3` bootstrap and cookie propagation as the relevant unresolved boundary.

These are the three technical approaches the historical buttons represented. They must be remembered as previously tried routes that did not provide a dependable working mailbox in that experiment. Do not describe the failed experiment as simply “three buttons did not help”, and do not conflate these routes with the separate HTML fallback (`/wiadomosci/5`, `/wiadomosci/6`), which is a different transport and later became the working baseline. Exact button labels and complete per-button logs are not present in the retrieved history, so avoid inventing those details. This correction supersedes the earlier paragraph that only recorded three manually selectable buttons without naming the underlying methods.


## 2026-12-12 implementation decision — historical bootstrap hypothesis superseded

The ordered investigation plan above is retained as historical protocol research. It is no longer the active implementation plan. Current MojaSzkola device diagnostics showed that the Messages-domain API attempts redirected to login/portal, `/wiadomosci2` redirected to the portal, and `/wiadomosci3` was classified as module-unavailable while the Synergia HTML Inbox/detail routes returned actual messages.

The implementation has therefore removed the Messages-domain JSON/SPA requests, `/wiadomosci2` and `/wiadomosci3` bootstrap probes, AutoLoginToken/cookie-copy/`/nowy/inbox` handoff, and the five-request mailbox module bootstrapper. Current active paths are Inbox `/wiadomosci/5` with `/wiadomosci` as conditional fallback, Sent `/wiadomosci/6`, and HTML details `/wiadomosci/1/5/{id}` / `/wiadomosci/1/6/{id}`. Existing Synergia HTML recipient/compose/reply paths remain.

The external reference still documents a separate Messages-domain session and a possible `/wiadomosci3` bootstrap contract. That documentation is not proof that this account/session can use it. Do not reintroduce the route unless a new device trace shows valid parseable JSON list and detail responses with the expected Messages-host cookies actually attached and no login/portal redirects. The working HTML routes must remain protected.

## Attendance / Frekwencja research — 2026-12-12

A maintained community reference was inspected: `MichalZaniewicz/librus-synergia` (unofficial typed client and endpoint notes), specifically `docs/endpoints.md` Attendance section:
https://github.com/MichalZaniewicz/librus-synergia/blob/main/docs/endpoints.md

Observed endpoint contract (reference evidence, not yet verified by MojaSzkola on either linked account):

- `Attendances` returns root key `Attendances`. Records include `Lesson.Id`, `LessonNo`, `Date`, `Semester`, and `Type.Id`. Attendance record IDs may be strings (for example `t41685`), so do not assume numeric IDs.
- `Attendances/Types` returns root key `Types`. Each type has `Id`, `Name`, and `IsPresenceKind`. School-specific types exist; never hard-code type IDs or assume the standard list is exhaustive.
- A presence-kind flag is not the same as an attendance-present event: `Spóźnienie` and `Zwolnienie` are examples marked `IsPresenceKind=true`. The reference notes that absences have `false`; excused absence has to be identified from the type name containing `uspr.` because there is no dedicated excused flag.
- Attendance records do not contain subject names; `Attendances[].Lesson.Id` must be resolved through `Lessons` to obtain lesson/subject context.
- `Justifications` is a separate endpoint with a lowercase JSON envelope (`data`) and parent-submitted justification details/status. It is not a substitute for the attendance records and must be parsed separately.
- The reference warns that attendance can be missing for entire subjects when teachers do not record presence. Therefore, do not calculate subject attendance percentages from the count of recorded marks unless the denominator is independently known and complete.

Implementation constraints:
1. Treat the above as an external research lead. A first-pass source implementation now uses these candidate endpoints, but they are not yet verified against the user's MojaSzkola account. Validate endpoint status and actual JSON shape on a signed candidate before production release.
2. On the real account, capture status, root keys, record counts, representative field types, and whether `Lessons` resolves every referenced lesson. Do not log personal names, student identifiers, justification text, or other sensitive values.
3. Requests are account-scoped and integrated with the cache-first module architecture. Type metadata is reused for 24 hours; resolved lesson-to-subject mappings are reused from the account's cached attendance snapshot. Only unseen lesson IDs trigger the Lessons/Subjects lookup.
4. Do not infer excused/unexcused state from numeric IDs. Read `Attendances/Types` every time its reference cache expires and use the returned type metadata. Treat unknown school-specific types as unknown until understood.
5. The first UI version should present verified attendance records and type breakdowns. Show an attendance percentage only if a trustworthy total number of lessons/denominator is available; otherwise omit it rather than inventing a misleading statistic.
6. The source implementation now exists in `LibrusAttendanceRepository`, the protocol catalog, encrypted account cache, shared full-sync coordinator, and Frekwencja UI. Unit tests cover the parser and cache behavior; real-account verification remains pending.

Confidence: endpoint names and field semantics are documented by an external maintained community client based on real-account observations, but they have not yet been confirmed against MojaSzkola's own accounts. Keep this distinction explicit until live diagnostics confirm them.
