---
paths:
  - "src/main/java/dev/biribiri/elysium/api/**"
  - "src/main/java/dev/biribiri/elysium/federation/web/**"
  - "src/main/java/dev/biribiri/elysium/federation/webfinger/WebFingerController.java"
  - "src/main/java/dev/biribiri/elysium/federation/nodeinfo/NodeInfoController.java"
  - "src/main/java/dev/biribiri/elysium/federation/media/MediaProxyController.java"
  - "src/test/java/dev/biribiri/elysium/ApiDocsIntegrationTests.java"
  - "src/main/java/dev/biribiri/elysium/auth/internal/OAuthApiDocs.java"
---

# OpenAPI

The OpenAPI document repeats `docs/api.md` and `FEDERATION.md` for each endpoint, so a change to an endpoint's
behavior also changes its annotations. `ApiDocsIntegrationTests` checks that every endpoint is described.

## Client API

- Endpoints have an `@Operation` with a summary, a link to Mastodon's documentation, the differences from
  `docs/api.md` that apply to it, and its error responses.
- `api.web.ApiDocs` fills in what they have in common: the `Error` body for every error, the 401 and 403 that an
  endpoint's scopes imply, the 429 for too many requests without a token, form and multipart bodies like the JSON one,
  the 411 and 413 for multipart bodies, and the paging cursors and `Link` header for a list that takes `max_id`. The
  exception is the 404 from `GET /api/v1/instance/domain_blocks`, which has no body, as Mastodon's doesn't.
- Request bodies that are read by hand are documented with a private record in the controller, as JSON only. Where a
  form and a JSON mapping share a path, springdoc combines them and uses the JSON one's annotations.

## Federation

- Endpoints follow `FEDERATION.md`.
- `federation.web.FederationApiDocs` covers the endpoints in `federation.web`, `federation.webfinger`, and
  `federation.nodeinfo`. It only keeps a body on an error response whose annotation declares one, documents each
  `application/activity+json` body as `application/ld+json` too, describes the request every inbox takes, and adds the
  answers for a refused signature to `@SignedFetch` endpoints.
- `InboxController`'s class-level `@ApiResponse`s are what every inbox answers.
