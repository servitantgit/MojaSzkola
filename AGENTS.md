# Repository instructions

Read this file completely before making changes. Then read `docs/ARCHITECTURE.md` and the relevant implementation notes before touching code.

## Working rules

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


## Librus Wiadomości research references

Before investigating the inbox integration again, use the findings below and the detailed notes in `docs/LIBRUS_API_RESEARCH.md` and the implementation contract in the **Inbox messages** section of `docs/ARCHITECTURE.md`. These sources capture the browser investigation already performed; do not repeat the same endpoint discovery unless current behavior contradicts it.

### Primary observed browser flow

The current web inbox is the separate SPA at:

- `https://wiadomosci.librus.pl/nowy/inbox`
- API origin: `https://wiadomosci.librus.pl/api`

The user inspected the logged-in browser's Network/XHR activity. The SPA made these GET requests:

- `/api/me` — validates the messages-domain session.
- `/api/inbox/messages?page=1&limit=10&sort=date:DESC` — observed inbox-list request. Preserve the browser-observed `sort=date:DESC` parameter and same-origin inbox Referer.
- `/api/inbox/unreadMessagesCount` — unread count.
- `/api/inbox/messages/senders` — sender filter data.
- `/api/receivers/student-subjects` — recipient/subject metadata.
- `/api/tags` — tags.

The observed SPA assets included `/nowy/assets/index-*.js`, `/nowy/assets/App-*.js`, and `/nowy/config.json`. Hashed asset filenames are build-specific and are not stable references. If the API contract itself changes, inspect the current browser Network panel and current SPA bundle rather than relying on an old hash.

### Authentication and cross-domain hand-off

The messages API has a separate session from `synergia.librus.pl`. The actual inbox/sent JSON API response is the only check of the messages-domain session; `/api/me` is not a bootstrap gate. The uppercase Synergia API resource `/Me` is used separately to select the authenticated API root, exactly as the reference client does. After 401/403 or HTML, recovery follows the verified client order: GET `/refreshToken` (accepting `oauth_token` from Set-Cookie or response body), probe Synergia `/Me` in the verified `GATEWAY → API_V2 → API_V3` order and use the first successful JSON root for GET `/Auth/AutoLoginToken`, GET `/loguj/{token}`, copy every unexpired cookie visible to the Synergia host to host-only cookies for `wiadomosci.librus.pl`, visit `/nowy/inbox`, repeat the best-effort hand-off, and retry the real inbox/sent API. If that retry still fails, perform one full saved-credential re-login and repeat the hand-off and real API retry. A hand-off or cookie alone is never reported as a successful recovery. Keep identifiers, tokens, cookies, credentials, and message content out of logs and diagnostics.

Important browser evidence:
- The user confirmed the browser request URL exactly as `https://wiadomosci.librus.pl/api/inbox/messages?page=1&limit=10&sort=date:DESC`.
- The browser loaded `/nowy/inbox` successfully on `wiadomosci.librus.pl`.
- The old Synergia route `/wiadomosci/5` is a distinct legacy, server-rendered inbox. Its list is an HTML table; `/js/wiadomosci.*.js` contains list-related delete/restore actions, not the new SPA list API. Do not confuse this legacy route with the current `/nowy/inbox` SPA or use it as evidence that the new API is unavailable.
- The legacy routes observed were `/wiadomosci/5` (received), `/wiadomosci/6` (sent), `/wiadomosci/7` (trash), and `/wiadomosci/10` (notes/comments). The target mailbox scope is received, sent, school announcements, message details, recipient discovery, composing, and replies. Trash, delete, archive, forwarding, and attachment download remain out of scope unless separately approved. The legacy Synergia HTML compose form is a verified implementation reference; independently implement its request sequence and parsing in Kotlin rather than copying source code.

Current implementation status (2026-12-06): the independent Kotlin `LibrusMessagesClient`, recipient discovery, compose/reply flow, mailbox UI, and mailbox-specific protocol tests are present on `main`. The client implements account-scoped bootstrap/recovery, sticky API-root selection (Gateway → API v2 → API v3), SPA inbox/outbox and alternate sent endpoints, Synergia JSON/HTML fallbacks, message details, recipient lookup, and CSRF/hidden-field compose/reply. SPA list requests must include the browser-observed `sort=date:DESC` query parameter. Synergia HTML login/access-denied pages must never be treated as an empty folder. Persistent encrypted mailbox caching is still missing. Most importantly, automated tests are synthetic: the user's latest real-device diagnostics still show mailbox authorization failures, so do not describe the mailbox as working or release-ready until the complete flow is verified against a real Librus account.

### Community implementation references (unofficial)

Use these as corroborating implementation examples, not as an official API specification:

- `https://github.com/emsi/librus_pyapi` — Synergia OAuth and MultiDomainLogon/session behavior.
- `https://github.com/FlakM/librus-rs` — observed Librus endpoints and messages-domain hand-off.
- `https://github.com/MichalZaniewicz/librus-synergia` — Synergia API usage.
- `https://github.com/SimonB50/librusek` — parallel messages-client implementation examined during research.
- `https://github.com/adrbogacz/WolnaSzkola` — parallel implementation examined for activation/reauthentication flow.
- `https://github.com/Mati365/librus-api/issues/32` — discussion related to the separate messages session.

The official terms at `https://synergia.librus.pl/regulamin` acknowledge a Synergia API, but no public official endpoint schema/OpenAPI specification was found during the research recorded in `docs/LIBRUS_API_RESEARCH.md`. Treat all concrete messages endpoints and session steps above as observed, unofficial behavior, not a guaranteed Librus contract.

### Scope guardrails

- Keep inbox reads GET-only. Recipient discovery may use its observed, non-mutating POST form; sending/replying may use only the separately scoped mailbox compose POST. Do not add forwarding, delete, archive, trash, or attachment-download operations.
- Opening a message fetches its detail and marks it read; this behavior was explicitly approved.
- Keep inbox bootstrap/recovery isolated from other modules' authentication and synchronization behavior.
- Do not repeat broad community-source research or browser endpoint discovery without a concrete new failure or contradictory evidence. First inspect the current implementation, its tests, and the two project documents named above.


The current recovery mirrors `adrbogacz/WolnaSzkola` (`src/librus/client.ts`, `refreshOauth`, `bootstrapWiadomosciToken`, and `wiadomosciJson`): refresh OAuth before AutoLoginToken, hand off all Synergia-host cookies, retry the real messages API, then use one full re-login stage if needed. The inbox/sent API's successful JSON response, not `/api/me`, cookies, or an HTML page, determines whether recovery succeeded. The token and cookie values must never be logged or included in diagnostics.


## Mailbox implementation scope

- Implement the full mailbox in native Kotlin; use other clients only to understand observed Librus request sequences and response behavior. Do not copy their source files or add their dependencies.
- Support received messages, sent messages, school announcements, message details, recipient discovery, composing, and replies.
- Keep POST capability isolated to an explicit mailbox transport/repository boundary. Do not broaden the general protocol request factory or authenticated transport permissions for unrelated modules.
- Use the existing account-scoped cookie jar, session persistence, and encrypted module cache. Never expose credentials, cookie values, CSRF values, message content, or recipient identifiers in logs/diagnostics.
- Parse compose forms and hidden fields defensively; obtain CSRF/request keys from the live form and validate all destinations against trusted Librus hosts and explicit mailbox paths.
- Do not implement destructive mailbox actions (trash, delete, archive), forwarding, or attachment downloads without separate approval.
- Add synthetic tests for list/detail parsing, sent/announcement loading, recipient resolution, form encoding, CSRF handling, and strict transport allowlists. Do not use personal school data in fixtures.

## Mailbox implementation parity gate

The working protocol reference is https://github.com/adrbogacz/WolnaSzkola, primarily `src/librus/client.ts`, `src/librus/http.ts`, `src/librus/normalize.ts`, and `src/librus/scrape.ts`. Implement the same request order and fallback behavior in Kotlin; do not infer equivalence from matching endpoint names.Required invariants:- Select the first API root whose Synergia `/Me` succeeds, in order Gateway, API v2, API v3. Use that same root for `TokenInfo`, `UserInfo`, and `AutoLoginToken`.
- Select the root before `refreshToken` when possible. Keep it through the AutoLoginToken hand-off; do not probe and switch to another root mid-flow.
- Do not copy Synergia cookies to `wiadomosci.librus.pl` during ordinary bootstrap. Copy them only after a successful `/loguj/{token}` hand-off, matching the reference.
- Treat the real messages SPA inbox/outbox/detail API response as the session check. `/api/me` is not a bootstrap gate. A 401/403 or HTML response triggers OAuth refresh and AutoLoginToken hand-off, then full reauthentication only if the retry still fails.
- Inbox fallback order: messages SPA inbox API, selected-root Synergia `/Messages?alternativeBody=true&changeNewLine=1&getAllTypes=1&page=1&limit=80`, then Synergia HTML.
- Sent fallback order: `/api/outbox/messages`, `/api/sent/messages`, then `/wiadomosci/6`. A valid empty SPA response still permits the legacy fallback.
- Detail fallback order: messages SPA detail API, Synergia HTML detail, then selected-root Synergia `/Messages/{id}`.
- Compose/reply use the legacy Synergia form flow. Try `DoKogo[]` first and retry an ambiguous successful response with scalar `DoKogo`.
- JSON parsing must not depend solely on the HTTP Content-Type; accept valid JSON in text/plain and recognize HTML by body as well as headers.

Release gate: do not publish a stable release until CI passes and the complete mailbox flow has been verified against a real Librus account: inbox, sent, detail, recipients, new send, and reply. Green unit tests alone do not prove account-level authentication works. Do not send intermediate/debug APKs for user testing.


## Verified Wiadomości reference implementation (2026-12-05)

Use the working implementation in `https://github.com/adrbogacz/WolnaSzkola` as the behavioral reference. The inspected upstream `main` tree was `061c5b20e6d3cee22aad85e1d75e900f0e052088`.

Relevant source files:
- `src/librus/client.ts`: login-selected `apiRoot`, `refreshOauth`, `activateWiadomosciUser`, `bootstrapWiadomosciToken`, `wiadomosciJson`, inbox/outbox/detail, recipient lookup and HTML compose/reply.
- `src/librus/http.ts`: shared `CookieJar`, redirect-following session requests, cross-host cookie copy.
- `src/librus/normalize.ts`: JSON message and recipient normalization.
- `src/librus/scrape.ts`: Synergia HTML parsing, CSRF/hidden form fields, recipient and message detail parsing.
- `src/librus/receiversPlan.ts`, `src/librus/types.ts`: recipient type plan and message contracts.

Verified reference behavior:
1. Keep the API root selected by successful OAuth login for subsequent mailbox API calls.
2. On mailbox API 401/403 or HTML in place of JSON, first run `refreshOauth()`, then `bootstrapWiadomosciToken()` through the selected API root.
3. `apiJson()` itself retries HTTP 401: first re-establish portal login, then perform a full session recovery on the next 401. This retry behavior is part of the AutoLoginToken hand-off, not optional diagnostics.
4. Visit `https://wiadomosci.librus.pl/loguj/{token}`, copy Synergia cookies to `wiadomosci.librus.pl`, visit `/nowy/inbox`, run the regular Wiadomości bootstrap, then retry the original inbox/outbox request.
5. If that still fails, perform full session recovery and retry once more. Never treat Synergia HTML fallback as proof that the Wiadomości SPA session is authenticated.
6. Inbox: `/api/inbox/messages?page=1&limit=80`; sent: `/api/outbox/messages?page=1&limit=80`, then `/api/sent/messages?page=1&limit=80`; details use inbox/outbox message detail endpoints, then Synergia HTML.
7. Recipient discovery and send/reply use the Synergia compose form, hidden inputs, CSRF request key, `/getRecipients`, and `/wiadomosci/5`. The reference retries the legacy scalar `DoKogo` form when the array form is ambiguous.

MojaSzkola parity note:
- The previous home-grown mailbox client/parser/UI and its allowlisted cookie-copy path were replaced on `main` in commit `21f67420168576fd023748846185f56085da0ae0`. The replacement is a Kotlin port of the working session and mailbox flow in WolnaSzkola, not a byte-for-byte code copy.
- Reference snapshot: `adrbogacz/WolnaSzkola` commit `061c5b20e6d3cee22aad85e1d75e900f0e052088`, especially `src/librus/client.ts`, `src/librus/http.ts`, and `src/librus/scrape.ts`.
- The port selects the API root using the first successful `/Me` probe in Gateway → API v2 → API v3 order, then uses that root for TokenInfo/UserInfo activation, OAuth refresh, `/wiadomosci2` and `/wiadomosci3` preparation, AutoLoginToken handoff, complete Synergia-to-Wiadomości cookie host-copy, inbox/outbox/detail API and HTML fallbacks, recipient discovery, CSRF/hidden-field compose, send/reply, and UI.
- Mailbox POST transport is explicitly restricted to the known OAuth login, /getRecipients, and /wiadomosci/5 form endpoints. Cookie transfer uses the full unexpired cookie set for the source host, matching the reference CookieJar.copyHost behavior.
- Automated tests are only protocol simulations. They cannot prove that a live Librus account accepts the session handoff. Do not publish a release until the build/tests pass and the user verifies the real mailbox on-device.

## Current Librus protocol baseline (2026-12-07)

Before changing Synergia login, refresh, or mailbox behavior, read the final dated sections of:
- future_mailbox.md
- docs/ARCHITECTURE.md
- docs/LIBRUS_API_RESEARCH.md

The pinned current community reference is librus-synergia 0.3.33 at upstream commit 669ebc6365a91fd2ee6da5998fa5b3f0f09c4f0c. It is an unofficial behavioral reference, not a runtime dependency or official Librus contract. Do not revive the older mandatory PerformLogin/Grant/TokenInfo/UserInfo login sequence or AutoLoginToken mailbox hand-off unless newer evidence contradicts this baseline.

Preserve DeviceCookie for api.librus.pl with Path=/OAuth in the encrypted cookie snapshot. Refresh succeeds only when the refresh response itself sets a new oauth_token. Wiadomości bootstrap is GET Synergia /wiadomosci3; Brak dostępu can mean the school has no message module. Mailbox recovery must be bounded and must not password-login on 404, 429, 5xx, network errors, or timeouts. Only parsed JSON from the requested mailbox endpoint proves mailbox access.

The roadmap records prior failed experiments and exact diagnostic outcomes. Do not repeat them without a specific new hypothesis. After every implementation or test stage, update future_mailbox.md with commit SHA, CI result, and whether the real-device test has happened. Keep architecture and research docs aligned with behavior changes. Preserve the full existing document when editing; never reconstruct a large document from a truncated excerpt.
 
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


## Mailbox status and diagnostic UI policy — 2026-12-07

The user has confirmed live mailbox operation on their account: both received (inbox) and sent (outbox) messages work. Treat earlier roadmap entries saying mailbox access is unconfirmed as historical.

The temporary three-method mailbox authentication experiment UI and its callback/service implementation have been removed. Do not reintroduce these controls unless the user explicitly requests diagnostics. Keep the production mailbox client, authentication/session lifecycle, inbox, outbox, detail, reply and send flows unchanged when making unrelated UI changes.
