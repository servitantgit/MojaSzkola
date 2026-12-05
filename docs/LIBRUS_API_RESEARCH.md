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

MojaSzkola now implements the following read sequence: Wiadomości inbox JSON, Synergia `/Messages` JSON fallback, legacy Synergia HTML inbox (`/wiadomosci/5`, `/wiadomosci`), Wiadomości outbox JSON with an alternate sent-list route, legacy sent HTML (`/wiadomosci/6`), and legacy HTML detail fallback (`/wiadomosci/1/5/{id}` or `/wiadomosci/1/6/{id}`). It also implements replying through the Synergia HTML compose form, with a positive confirmation check rather than treating any 2xx response as success. Recipient discovery and new-message composing are not yet implemented. Forwarding, deleting, archiving, and attachment downloads remain out of scope. Opening an incoming message intentionally invokes the detail route and may mark it read. The separate messages-domain cookies are persisted only inside the existing encrypted account session snapshot.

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
