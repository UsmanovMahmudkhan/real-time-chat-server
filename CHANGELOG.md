# Changelog

All notable changes to this project will be documented in this file.

## Unreleased - 2026-12-15

- Added ephemeral message bookmarks (`BOOKMARK` / `BOOKMARKED`,
  `UNBOOKMARK` / `UNBOOKMARKED`), sharing a 10 per 10s per-user rate
  limit; a missing `targetMessageId` is rejected with `INVALID_MESSAGE`.
  Bookmarks are provisional display signals like pins: not persisted and
  not ownership-checked.
- Added ephemeral nudges (`NUDGE` / `NUDGED`) so a participant can ask
  the room for attention, rate-limited to 3 per 10s per user — the
  tightest ephemeral limit, since a nudge is attention-seeking by design.
- Added ephemeral poll votes (`VOTE` / `VOTED`): `targetMessageId` names
  the poll message and `content` must be exactly one allowlisted option
  (`A`–`E`, enforced by the new `PollOptionValidator`), carried in
  `detail`; clients tally votes locally. Rate-limited to 10 per 10s per
  user; anything else is rejected with `INVALID_MESSAGE`.
- `PING` is now rate-limited to 10 per 10s per user; over-limit pings
  are silently dropped (no `PONG`) instead of costing one outbound frame
  each. It was previously the only unlimited client event.
- Rate-limit checks now reuse a per-session cached user-id string
  instead of re-rendering the UUID on every event.

## Unreleased - 2026-12-14

- Added ephemeral reaction removal (`UNREACT` / `REACTION_REMOVED`) with
  the same nine-emoji allowlist and shared 10 per 10s per-user reaction
  rate limit as `REACT`; a missing target or invalid emoji is rejected
  with `INVALID_MESSAGE`.
- Added ephemeral raise/lower hand (`RAISE_HAND` / `HAND_RAISED`,
  `LOWER_HAND` / `HAND_LOWERED`) for moderated rooms, sharing a 5 per 10s
  per-user rate limit.
- Added ephemeral room mute signals (`MUTE` / `MUTED`, `UNMUTE` /
  `UNMUTED`), sharing a 5 per 10s per-user rate limit.
- Read receipts (`ACK` with `afterMessageId`) now go through the shared
  rate-limited ephemeral path (10 per 10s per user, counted in
  `realtimechat_ephemeral_published_total`); they were previously the only
  unlimited ephemeral publish.
- Events with a `correlationId` longer than 128 characters are now
  rejected as `INVALID_EVENT`.

## Unreleased - 2026-12-13

- Added ephemeral message pins (`PIN` / `PINNED`, `UNPIN` / `UNPINNED`),
  sharing a 10 per 10s per-user rate limit; a missing `targetMessageId` is
  rejected with `INVALID_MESSAGE`. Pins are provisional display signals
  like reactions: not persisted and not ownership-checked.
- Added explicit stop-typing (`STOP_TYPING` / `TYPING_STOPPED`) so clients
  can clear typing indicators immediately instead of waiting for a timeout;
  it shares the typing rate-limit budget (5 per 10s per user).
- Added ephemeral presence statuses (`STATUS` / `STATUS_CHANGED`) with a
  strict allowlist (`ONLINE`, `AWAY`, `BUSY`, `DO_NOT_DISTURB`) enforced by
  the new `PresenceStatusValidator`, rate-limited to 5 per 10s per user;
  anything else is rejected with `INVALID_MESSAGE`.
- Added ephemeral delivery receipts (`DELIVERED` with `afterMessageId`
  publishes `DELIVERED`), distinct from read receipts (`READ`): delivered
  means the device received it, read means it was seen. Rate-limited to
  10 per 10s per user.
- Refactored the rate-limited ephemeral paths in `V2SessionManager` onto one
  shared `publishRateLimited` helper (the event is only built when it will
  actually be published, so dropped events allocate nothing) and an
  `EnumSet` for ephemeral-type checks; added the
  `realtimechat_ephemeral_published_total` counter.
- Events with a blank `correlationId` are now rejected as `INVALID_EVENT`
  (previously only a missing one was).

## Unreleased - 2026-12-12

- Added ephemeral message edits (`EDIT` / `EDITED`): `EDIT` with
  `targetMessageId` and replacement `content` (non-blank, within the
  configured maximum message length) publishes an `EDITED` event with the
  new content in `detail`, rate-limited to 10 per 10s per user; invalid
  edits are rejected with `INVALID_MESSAGE`.
- Added ephemeral message deletes (`DELETE` / `DELETED`), rate-limited to
  10 per 10s per user. Edits and deletes are provisional display signals
  like reactions: they are not persisted and not ownership-checked.
- Added ephemeral room presence announcements: joining publishes `JOINED`
  and leaving publishes `LEFT` (both with `actorId`/`actorDisplayName`),
  never echoed back to the actor; a failed fan-out never fails a join or
  a disconnect.
- Extracted the shared message-content rule into `MessageContentValidator`,
  now used by both the durable send path and the ephemeral edit path.
- `V2SessionManager` now encodes outbound events to JSON outside the
  per-session lock, shortening lock hold time on busy sessions.

## Unreleased - 2026-12-11

- Added ephemeral typing indicators (`TYPING` client event, `TYPING` server
  event with `actorId`/`actorDisplayName`), rate-limited to 5 per 10s per
  user and never echoed back to the sender.
- Added ephemeral message reactions (`REACT` / `REACTION`) with a strict
  nine-emoji allowlist (`👍 ❤️ 😂 🎉 😮 😢 🔥 👏 🙏`), rate-limited to 10
  per 10s per user; invalid emoji or a missing target is rejected with
  `INVALID_MESSAGE`.
- Turned the previously dead `ACK` into read receipts: `ACK` with
  `afterMessageId` now publishes an ephemeral `READ` server event for the
  room; a bare `ACK` remains a no-op.
- Throttled presence touches in `V2SessionManager` to at most once per
  15 seconds per session (was one Redis call per WebSocket event).

## 2.1.1 - 2026-06-10

- Pinned Netty to 4.2.15.Final (above the version managed by Lettuce) to fix
  CVE-2026-44249, CVE-2026-45416, CVE-2026-45674, and CVE-2026-47691 in the
  transitive `netty-handler` and `netty-resolver-dns` dependencies.

## 2.1.0 - 2026-06-10

- Management API now returns accurate HTTP statuses: 401 for authentication
  failures, 429 for rate limits, 409 for duplicate requests, 503/500 for
  server-side failures (previously every protocol error returned 403, and
  internal failures were mislabeled as 400). Documented the error contract in
  `docs/openapi.yaml`.
- Internal management API failures are now logged with the correlation id
  instead of being silently reported as client errors.
- Configuration loading rejects non-numeric integer settings with a clear
  message instead of an unexplained `NumberFormatException`.
- Added `issueManagement` to the parent POM so Maven Central links to the
  GitHub issue tracker.
- The Central publisher now excludes `chat-server-integration-tests` from the
  upload bundle via `excludeArtifacts`; the module also skips GitHub Packages
  deployment.
- README gained Maven Central badges, installation snippets, a published
  artifact matrix, and contribution/support links.
- Added unit tests for the WebSocket handshake origin validation and tenant
  path extraction, and for the management API status mapping.

## 2.0.0 - 2026-06-07

- Converted the project to a multi-module enterprise architecture.
- Added OIDC/JWT authentication with multiple approved issuers.
- Added tenant RBAC, room authorization, PostgreSQL persistence, durable
  outbox/replay, Redis coordination, distributed limits, retention, legal
  holds, audited management APIs, metrics, OCI packaging, and Helm deployment.
- Kept v1 demo endpoint disabled by default.

## 1.0.0 - 2026-06-07

- Added Jakarta WebSocket room-based chat endpoint.
- Added thread-safe in-memory room and session management.
- Added Jackson JSON protocol, validation, and safe browser test client.
- Added unit tests and Maven Central publishing configuration.
