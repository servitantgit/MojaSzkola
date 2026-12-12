# Mailbox history, failed approaches, and regression guardrails

Status: historical engineering record and decision log. This file is not a protocol specification and does not override the current implementation. Read it before changing mailbox authentication, transport, fallback order, or recovery.

Audit scope: from the first mailbox implementation after the user's requested starting point (MojaSzkola 0.1.30) through the current main implementation. Repository: servitantgit/MojaSzkola, branch main.

## Executive conclusion

The mailbox took two substantial implementation cycles.

1. The first implementation, introduced as a read-only mailbox, grew into a broader attempt covering separate messages-host authentication, Synergia fallback, HTML parsing, message details, reply, recipient discovery, and compose UI. It was eventually removed wholesale.
2. The replacement native Kotlin implementation was built around the observed WolnaSzkola request flow. The user's real-device confirmation is that Inbox and Sent work. The currently verified working path is not proof that every fallback endpoint works.
3. The separate messages-domain API (https://wiadomosci.librus.pl/api/...) and the Synergia Gateway API 2.0 endpoint (/gateway/api/2.0/Messages) are different channels. Do not conflate them.
4. The Gateway API 2.0 /Messages and /Messages/{id} routes repeatedly returned 401 in MojaSzkola. They have now been removed from the active mailbox request chain to avoid an unproductive request on every Inbox/detail fallback. Keep their history here; do not reintroduce without a concrete, discriminating test.
5. The mailbox must not be destabilized to pursue retired endpoints. Preserve the verified Synergia HTML Inbox/Sent/detail behavior; the separate Messages-domain API and its bootstrap/recovery chain are also retired from active code by the 2026-12-12 decision below.

## Current decision — HTML-only mailbox transport (2026-12-12)

This section supersedes earlier implementation plans in this document and in `LIBRUS_PROTOCOL_RESEARCH.md`. The current device evidence does not justify continuing to call the separate Messages-domain API or its bootstrap/recovery chain.

### Retired from active mailbox requests

Remove and keep removed unless new live-device evidence meets the reopening criteria below:

- Messages-domain JSON endpoints: `/api/inbox/messages`, `/api/outbox/messages`, `/api/sent/messages`, and their message-detail routes on `wiadomosci.librus.pl`.
- Synergia preflight visits `/wiadomosci2` and `/wiadomosci3` used for that API handoff.
- The SPA/JSON-first Inbox path that attempted the Messages-domain API before HTML.
- Messages-domain recovery chain: `Auth/AutoLoginToken`, manual Synergia-cookie copying to the Messages host, `/nowy/inbox`, repeated `/wiadomosci3` bootstrap, and mailbox-only saved-credential reauthentication.
- The five-request `LibrusMailboxAccessBootstrapper` module probe. It was only used to support the retired Messages-domain flow.
- `Auth/TokenInfo` and `Auth/UserInfo` calls that were made solely to prepare that retired handoff.

Observed device outcomes: `/wiadomosci2` redirected through the Messages host to the portal; `/wiadomosci3` returned HTTP 200 but was classified as `module-unavailable`; Messages-domain requests redirected to login/portal rather than yielding a valid parsed JSON list. These are not successful mailbox responses.

Gateway API 2.0 `/Messages` and `/Messages/{id}` were already removed separately after repeated 401 responses. Do not restore them.

### Active, retained HTML routes

- Inbox primary: Synergia `GET /wiadomosci/5`.
- Inbox fallback: Synergia `GET /wiadomosci`, called only when the primary route fails, is denied, or yields no parseable messages. Earlier device/test comparisons found identical ID sets for these two pages in sampled runs; that is not a universal equivalence claim.
- Sent list: Synergia `GET /wiadomosci/6`.
- Inbox detail: Synergia `GET /wiadomosci/1/5/{id}`.
- Sent detail: Synergia `GET /wiadomosci/1/6/{id}`.
- Keep the existing Synergia HTML recipient lookup, compose, and reply flows unchanged. They are separate from the retired Messages-domain JSON API.

Shared Synergia session recovery remains only for an actual denied/login response from an HTML page or an existing Synergia compose/recipient flow. It is bounded; do not run it as a routine mailbox bootstrap. `/Me` and the API `/Classes` lookup remain available only where recipient discovery needs class IDs; they are not mailbox-list/detail requests.

### Reopening criteria

Do not reintroduce a retired method because an external library documents it, because a route returns HTTP 200, or because a cookie exists. Reconsider only after a new device trace from the same account/session shows:

1. No login/portal redirect.
2. A valid JSON response from the exact list endpoint, with a non-empty or legitimately empty parseable message-list shape.
3. A corresponding message-detail response with a parseable body.
4. The expected Messages-host cookies are actually attached to those requests.
5. The result is repeatable and does not add password-login loops or affect the HTML paths.

Any experiment must be isolated and disabled by default until the device test and focused regression tests pass. Do not restore the retired bootstrapper, API calls, or retries as a bundle.

The user's estimate of roughly five days and around 250 failed attempts refers to the first prolonged mailbox effort. Git history confirms a large sequence of work and a full removal, but commit counts for the whole repository must never be reported as mailbox-only counts.

## Timeline and verified repository evidence

### First implementation

- 5743b53aba8f924f4e193a2c9a73725ec5c45f4e — feat(messages): add read-only Librus inbox. Introduced a read-only inbox, repository, cookie handling, app wiring, strings, and tests.
- 3ebcfc487de94c232bc2104366cd98c108593ae0 — feat(mailbox): add Synergia API and HTML inbox fallbacks. Added alternate Synergia API and HTML list paths.
- 9b7e61481980c3295d9320b86b583f13ce840de2 — feat(mailbox): add Synergia HTML reply flow.
- f0425678a646bada95cda14f7346e36e3b77fba7 — feat(mailbox): add recipient discovery and new message compose.
- 7fd110c8d468eb0a42d67a47d91481fe797bdfcb — recipient selection and new-message UI.
- 618a7c7cf464a45cfb2cf27a615df478ca86c51b — Remove legacy Librus mailbox implementation. This is a hard architectural boundary: the previous implementation was removed, not merely patched. Do not treat its code as current behavior.

The commits above are representative milestones, not an exhaustive list of mailbox-related commits. The repository-wide commit volume in this interval includes unrelated app work and must not be presented as a count of mailbox changes.

### Replacement implementation

The replacement is native Kotlin, centered on LibrusMessagesClient.kt, wired per account by AppContainer. The user later confirmed Inbox and Sent on a real device. This confirmation does not automatically cover compose, reply, recipient lookup, every message detail route, or every fallback.

Relevant later milestones:

- 9854860bb509258b23711d20a6f0893f63935a54 — Restore mailbox AutoLoginToken session handoff. This was a targeted restoration of a hand-off path after the replacement's authentication/session behavior evolved. Treat it as historical evidence, not an instruction to reintroduce the old architecture wholesale.
- aafc8c4a8fcb8aa267f7a7fc8e67e7fd156683d6 — added debug mailbox diagnostics screen and bounded ring buffer. Diagnostics are intended to be copyable and must not expose cookie values, tokens, message bodies, or personal identifiers.
- Recent Inbox HTML selection changes try /wiadomosci/5 first and skip /wiadomosci when the primary page yields valid message IDs; the second page remains a fallback. This was based on repeated observed ID-set equality, not a claim that the two pages are universally identical.
- Bounded recovery was added for an authentication-shaped failure on the primary HTML Inbox page. It refreshes/re-authenticates at most once and then falls back. Preserve the bound; do not introduce retry loops.
- 3bf71e2d22568bcfabc89cd835856f0f105442db — historical experiment adding mobile Origin/User-Agent to Gateway /Messages and /Messages/{id}; these headers and calls were later removed when the fallback was retired.
- 302865d35af02880186d6ad1cefdd902fc655342 — tests those request headers and verifies no Bearer Authorization header is added.
- CI run #1518 (run ID 48889830698) passed debug build and unit tests. Signed release and publish steps were skipped. This is synthetic verification only; it is not proof that Gateway /Messages works against Librus.

## Keep these channels distinct

| Channel | Host / route | Role in current Inbox flow | Evidence status |
|---|---|---|---|
| Messages service API | wiadomosci.librus.pl/api/... | Retired from active code | Device traces redirected to portal/login; no valid JSON list/detail response established in the current implementation |
| Synergia Gateway API 2.0 | synergia.librus.pl/gateway/api/2.0/Messages | Removed from active Inbox flow | Repeated 401 in MojaSzkola; retained as historical research only |
| Synergia legacy HTML | /wiadomosci/5, then /wiadomosci | HTML fallback | Used by current fallback and observed to parse messages |
| Synergia HTML Sent | /wiadomosci/6 | Sent fallback | Part of current legacy fallback; preserve |
| Gateway API v3 route used by another project | /3.0/Messages | Not MojaSzkola's Gateway v2 route | Different API version/auth implementation; do not use as proof for v2 |

Do not shorten all of these to “the Messages API”. Always name the host and API version.

## What external project research establishes

### andrewkoltsov/librus-sdk

Repository: https://github.com/andrewkoltsov/librus-sdk

- Its Gateway API 2.0 OpenAPI document declares /Messages and cookie authentication.
- Its Gateway authentication client uses a cookie-mode Synergia API client.
- Its shared Synergia request builder sends Origin: app://librus and a Librus mobile User-Agent.
- This supports keeping the endpoint as a technically legitimate candidate and motivated the narrowly scoped headers added in commit 3bf71e2d.
- It does not prove that the current MojaSzkola cookie jar, selected API root, session state, or request parameters are accepted by Librus.

References:
- https://github.com/andrewkoltsov/librus-sdk/blob/master/openapi/gateway_api_20_openapi.json
- https://github.com/andrewkoltsov/librus-sdk/blob/master/src/sdk/synergia/GatewayApi20AuthClient.ts

### adrbogacz/WolnaSzkola

Repository: https://github.com/adrbogacz/WolnaSzkola

- It uses the separate messages-domain API as the preferred mailbox route.
- Its Synergia /Messages route is a fallback before legacy HTML in the referenced client.
- This is a behavioral reference, not an official Librus contract and not proof that MojaSzkola's request is equivalent.

Reference:
- https://github.com/adrbogacz/WolnaSzkola/blob/main/src/librus/client.ts

### przemeklagod/eduvulcan-clone

Repository: https://github.com/przemeklagod/eduvulcan-clone

- It uses /3.0/Messages with a different API version and Bearer-token approach.
- It must not be cited as evidence that /gateway/api/2.0/Messages with cookie authentication works.

## Previous mistakes and lessons

1. **Conflating endpoint existence with endpoint usability.** An endpoint in an OpenAPI file or another app is not proof our account/session can call it.
2. **Conflating API versions.** Gateway /Messages, /3.0/Messages, and wiadomosci.librus.pl/api/inbox/messages are not interchangeable.
3. **Treating a successful /Me as mailbox authorization.** /Me validates the Synergia API session only. It does not prove that the separate messages host or a particular mailbox route is authorized.
4. **Treating HTTP 200 as mailbox success.** HTML login pages, access-denied pages, and module-unavailable pages can return 200. Only a valid, parsed response from the actual mailbox list/detail endpoint proves that endpoint works.
5. **Treating cookies being present as proof of session handoff.** Verify the cookie is applicable to the destination host/path and is actually sent on the mailbox request. Never log cookie values.
6. **Changing shared authentication to fix one mailbox route.** Do not alter global login, OAuth refresh, cookie persistence, or account session behavior solely because Gateway /Messages returns 401. First prove the request-level cause.
7. **Repeatedly trying speculative fixes without a discriminating test.** Every proposed change must predict a measurable difference in a captured request/response. If it does not, do not implement it.
8. **Letting a failing fallback affect the working route.** A reserve endpoint failure must not invalidate a successful primary or HTML result.
9. **Using synthetic tests as live verification.** Tests can prove headers, parsing, retry bounds, and fallback ordering. Only a real device/account response can prove Librus accepts the request.
10. **Repeating broad rewrites after a working baseline exists.** Preserve the verified Inbox/Sent baseline and make the smallest isolated change.

## Gateway /Messages status — deferred and removed from active flow

The Gateway API 2.0 /Messages Inbox-list fallback and /Messages/{id} detail fallback have been removed from LibrusMessagesClient. They were producing repeated HTTP 401 responses and adding traffic before the existing HTML fallback, while the messages-domain API and HTML routes remain the supported mailbox paths.

The mobile Origin and User-Agent experiment was removed with these calls. No Gateway /Messages request is made from the active Inbox or detail flow, so this endpoint cannot trigger a mailbox fallback request or endpoint-specific retry.

**Do not remove the Synergia Gateway API root or its other authentication/bootstrap routes as part of this change.** /Me, /Auth/TokenInfo, /Auth/UserInfo, /Auth/AutoLoginToken, and other non-message calls are separate and may still be used by mailbox session preparation or other modules. The removal is limited to the Gateway mailbox message-list/detail endpoints.

This is a prioritization decision, not proof that Librus permanently disables the endpoint. Reopen only when there is a concrete new source of evidence (for example, a captured successful request from the same account/session or a documented request/authentication difference). Any reintroduction must be disabled by default until tested, must not initiate saved-password login because of its own 401, and must have a regression test proving that the working messages-domain and HTML paths are unaffected.


## Required diagnostic procedure if Gateway work is ever reopened

Do not start by changing code. First obtain a fresh diagnostic run from a build containing the current headers and capture, without secrets:

1. Exact selected API root host and sanitized path.
2. HTTP status and content type for /Messages.
3. Whether the response body is valid JSON and whether it contains a parseable message list; log counts only, never subjects, names, IDs, or body text.
4. Cookie names applicable to the request host/path and cookie names actually attached to the request. Never log cookie values.
5. Whether the same account's /Me succeeds immediately before the request.
6. Whether the primary messages-domain API succeeded or failed in the same run.
7. Whether the result changes across the user's two accounts, without exposing account identifiers.

Then classify the failure before proposing a change:

- **401 with no expected session cookie attached:** investigate cookie domain/path/expiry and request URL construction only.
- **401 with expected cookies attached and /Me succeeds:** investigate Gateway endpoint auth/session requirements and exact request parity with a known working client. Do not assume a global login defect.
- **200 HTML or non-JSON:** classify as an intermediary/login/error response, not success.
- **200 JSON but parser returns zero:** inspect a sanitized schema/key/type sample or fixture; do not alter auth.
- **Valid JSON with messages:** mark the route live-verified for that account and retain it as fallback.
- **404/403/module unavailable:** distinguish route availability, account authorization, and school module entitlement before retrying or reauthenticating.

Any diagnostic enhancement must be privacy-safe and bounded. No raw request headers, cookies, tokens, personal message data, or response bodies in logs.

## Change policy and acceptance criteria

- Preserve the current Inbox/Sent behavior and cache behavior.
- Keep Gateway /Messages and /Messages/{id} out of the active request chain. Reconsider only when a new, discriminating piece of evidence is available.
- Do not spend another broad sequence of speculative commits on it. Each attempt needs a testable hypothesis and a diagnostic that distinguishes it from alternatives.
- Do not issue this route from the active flow. If it is ever reintroduced for a controlled experiment, it must not trigger saved-password login, clear cache, mark the mailbox unavailable when another channel succeeds, or block the HTML fallback.
- Do not add a new retry/recovery branch unless the observed response specifically justifies it and a bounded regression test covers it.
- Do not change global login/refresh flow without separate evidence and tests for all app modules.
- After every mailbox code change: focused unit tests, full relevant unit suite, debug build, CI result, and explicit real-device verification status must be recorded.
- A release is not a substitute for a device test. Do not publish a release for a Gateway-only experiment unless the user explicitly requests it.

## Open questions (not yet proven)

- Whether the current account's Gateway v2 /Messages route is enabled and usable.
- Whether 401 is caused by cookie/session state, an unreplicated request detail, account/school entitlement, or another server-side rule.
- Whether the independent SDK's exact authentication setup is required, beyond its Origin/User-Agent headers.
- Whether Gateway /Messages/{id} works even if the list route does not.
- Whether the route adds practical value over the existing messages-domain API and HTML fallback.

Do not turn any of these open questions into facts without new evidence.


## 2026-12-12 — external protocol research and messages-session differential

A broader review was recorded in [LIBRUS_PROTOCOL_RESEARCH.md](LIBRUS_PROTOCOL_RESEARCH.md). The strongest current references are MichalZaniewicz/librus-synergia (MIT, maintained client plus API notes based on real accounts) and emsi/librus_pyapi (AGPL-3.0, independent post-2026-03-28 login/bootstrap implementation).

New findings:
- Both references describe the current portal OAuth flow and a separate messages-domain session.
- The minimal messages bootstrap is `GET /wiadomosci3` with the main Synergia cookie session, followed by verification that the response created a cookie for `wiadomosci.librus.pl`. The same cookie jar then calls the messages API.
- The independent Python client does not use `Auth/AutoLoginToken`, manual Synergia-to-messages cookie copying, or `/nowy/inbox` in its normal login path.
- The current API notes record `Auth/AutoLoginToken` as 404 on one tested parent account (2026-10-09); this is not universal proof, but it weakens assumptions about that recovery route.
- The messages subsystem session expires independently from the main Synergia session. A successful `/Me` is not proof of messages-host authentication.
- The latest device trace still shows the legacy HTML Inbox parsing 50 messages and opening details successfully. Keep this fallback unchanged.

Current MojaSzkola's ordinary OAuth flow is substantially aligned with the newer references. The next investigation is to capture privacy-safe `/wiadomosci3` response cookie names/attributes and the cookie names actually sent to `wiadomosci.librus.pl/api`, then compare a direct bootstrap against the extra AutoLoginToken/cookie-copy/`nowy/inbox` recovery sequence. The current `module-unavailable` classification must be explained from the actual response marker before concluding that the account lacks the mailbox module.

No protocol code was changed and no release was created for this research update. Follow the ordered plan and acceptance criteria in `docs/LIBRUS_PROTOCOL_RESEARCH.md`.


## Historical experiment to avoid repeating: three auth buttons

A previous mailbox investigation implemented/tested **three distinct authentication approaches exposed as three separate manual-selection buttons**. Users could choose an approach to try. The experiment did not solve the mailbox problem. The exact three method names are not recoverable from the currently available record and must not be invented.

Treat this as a completed negative experiment. Do not reintroduce the three-button selector, add a fourth speculative authentication option, or repeat a manual-choice experiment as the next debugging step. It does not need to be restored in code; it must remain documented as a failed direction so future work does not cycle back to it. Investigate the observed mailbox session/bootstrap behavior instead, with the working Inbox/Sent baseline and HTML fallback protected.


## Correction: identify the three technical methods, not just the buttons

The three historical buttons each represented a different mailbox access/authentication route:

1. **Gateway API 2.0 with Synergia cookie/session auth**: `/gateway/api/2.0/Messages`, using the main Synergia cookies. A later captured request returned `401` even though cookies were attached and `/Me` returned `200`.
2. **Librus API 3.0 with Bearer auth**: `/3.0/Messages` on `api.librus.pl`, using a Bearer token for the selected child/account. External SDK evidence showed this as a distinct route, but the retrieved conversation does not prove a successful live MojaSzkola result for this method.
3. **Dedicated Messages API**: `/api/...` on `wiadomosci.librus.pl`, requiring its own Messages-domain session. Historical MojaSzkola attempts encountered authentication/session failures or redirects; the current research therefore focuses on the `/wiadomosci3` bootstrap and cookie handoff.

The point to retain is that **all three technical routes had already been tried through the diagnostic buttons and none provided a dependable mailbox in that experiment**. This is not merely a failed UI design. Do not retry these same three approaches as if they were new ideas. Also do not confuse them with the separate HTML route `/wiadomosci/5` (Inbox) and `/wiadomosci/6` (Sent), which is a different transport and later became the working baseline. Exact button labels and full per-button results are not present in the recovered history; do not fabricate them. This section supersedes the earlier vague note that mentioned only three buttons.
