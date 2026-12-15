# Phase 4 — Chat & real-time: report

Date: 2026-12-15 · Status: complete, awaiting approval for Phase 5

Exit criterion: *two devices chat in real time; reconnect replays missed messages.* Covered by
`ChatSocketTest` against a real server and MongoDB replica set (two WebSocket clients, then a reconnect after
messages were sent, edited and deleted while offline). Not yet tried on two physical phones — see "Remaining".

## What was built

### Platform: Mongo transactions without JTA (a finding from this phase)
- **Problem.** With `quarkus-narayana-jta`, Panache commits the MongoDB transaction in a JTA `afterCompletion`
  callback. A failed commit (e.g. a write conflict between two concurrent joins) is logged and **swallowed**: the
  HTTP call returns 200 although nothing was saved. For money this is unacceptable.
- **Fix.** JTA is removed. `@MongoTransactional` (platform interceptor) runs the method inside the driver's
  `ClientSession.withTransaction`:
  - commit errors surface as errors;
  - transient conflicts re-run the whole method (driver retry), so concurrent writers both succeed;
  - snapshot reads, majority writes, primary reads; nested calls join the outer transaction;
  - `MongoTx.afterCommit(...)` runs callbacks only after a successful commit.
- All repositories (identity, group, platform, chat) now use plain driver collections through `Collections` +
  `MongoTx`. A new architecture rule forbids `jakarta.transaction.Transactional` and Panache entity/repository
  classes, so nothing can bypass it.
- `ConcurrentJoinTest`: 10 people accept the same invite at the same instant → all 200, member count, join orders
  and invite use count are exact.

### Platform: transactional outbox
- `OutboxPublisher.publish(groupId, type, payload)` writes `outbox_events` **in the same transaction** as the
  change, and wakes the dispatcher after commit.
- `OutboxDispatcher`: one worker thread, polls every 2 s (and on wake-up), claims events with a 60 s lease,
  retries with exponential backoff, marks `FAILED` after 10 attempts; delivered events expire after 7 days.
- Handlers are idempotent (`OutboxHandler`). `OutboxTest`: a committed event is delivered, a rolled-back one never
  is, a failing handler is retried.
- Group events now published: member joined / added / left / removed, group deleted.

### Chat module (`/api/v1`)

| Endpoint | Who |
|---|---|
| `GET /groups/{gid}/messages?beforeSeq=&limit=` (history) or `?afterRev=` (catch-up) | member |
| `POST /groups/{gid}/messages` `{clientMessageId, text}` → 201 (200 on retry) | member, group not archived |
| `PATCH /groups/{gid}/messages/{mid}` | author (text messages only) |
| `DELETE /groups/{gid}/messages/{mid}` | author, or an admin |
| `GET /groups/{gid}/messages/{mid}/history` | member |
| `POST /groups/{gid}/messages/read` `{seq}` | member |
| `GET /chats` (inbox: last message, unread count, newest first) | signed-in user |
| `wss://…/ws` | signed-in user |

- **Ordering and resume (deviation from §8.10).** The plan said "subscribe with `lastSeq`". That cannot replay
  *edits and deletes* of older messages. Each group now has two counters, allocated inside the transaction (so no
  gaps, no duplicates, even under concurrent sends — tested with 20 simultaneous sends):
  - `seq`: position in the conversation (1, 2, 3…);
  - `rev`: bumped on every create, edit and delete; each message carries the `rev` of its latest change.
  Clients resume with `afterRev` and get every message created or changed since. More than 200 changes →
  `resync.required`, and the client reloads the newest page.
- **Idempotent send.** The phone generates `clientMessageId`; a retry after a lost response returns the stored
  message instead of a duplicate. Another user cannot reuse someone else's id (409).
- **Edit history.** Edits keep every earlier version (visible via `/history`) and write an audit entry.
- **Delete = tombstone.** The message stays in place as "This message was deleted"; its text and edit history are
  removed from the message but **kept in the audit log** (who deleted, author or admin). Nothing is silently lost.
- **System messages** ("Ankit joined the group", "… was removed") come from the outbox, deduplicated per event.
- **Archived groups are read-only** (409 on send/edit/delete). Messages are limited to 4,000 characters, 30 sends
  per 10 s per user.
- **Isolation.** Non-members get 404 on every chat endpoint, and a message id from another group is never found.
- `attachments` is in the message shape (always empty for now) and `USER_ATTACHMENT` is a reserved kind —
  the placeholder for the attachments work in Phase 5/6.

### WebSocket (`/ws`, Quarkus WebSockets Next)
- First frame must be `{type:"auth", token}` (never in the URL). Unauthenticated sockets close after 10 s (4401);
  an expired token gets `auth.expired` and close 4403. Re-sending `auth` after a token refresh extends it.
- `subscribe {groupId, afterRev?}` checks membership, registers, then replays (`sync`). Subscribing before
  replaying means a message committed in between can arrive twice, never zero times; clients dedupe by id/rev.
- Pushed: `message.created|updated|deleted`, `typing` (max 1 per 2 s per user), `members.changed`,
  `group.removed` (a removed member's subscriptions are revoked immediately), `pong`.
- Fan-out is driven by the outbox, so only committed changes are pushed.

### Mobile
- **Realtime client** (`src/realtime/socket.ts`): auth frame, re-subscribes everything after reconnect with the
  latest `rev`, exponential backoff with jitter (max 30 s), ping every 25 s and closes a silent connection,
  refreshes the token when the server rejects it, re-authenticates when the app refreshes its token. The socket
  closes when the app goes to the background and reconnects (with replay) on return.
- **Chat state** (`src/features/chat/model.ts`, zustand store): one copy per message, newest `rev` wins; live
  events only advance the resume point one step at a time — a jump triggers a replay instead of silently skipping.
- **Send queue**: a message appears at once as "Sending", is saved to device storage first, and is retried with the
  same `clientMessageId` when the connection is back (also after an app restart). Refused messages show "Not
  sent" with Try again / Delete. Unsent messages are wiped on sign-out.
- **Chat screen** (`groups/[id]/chat`, FlashList): bubbles with sender names, system messages, "edited" marker,
  deleted placeholders, long-press to edit / delete / see earlier versions (admins can delete any member message),
  typing indicator, offline banner, load older on scroll, marks read while open; read-only when archived or removed.
- **Inbox** (Chat tab): groups by latest activity, last message preview, unread badge; live because every group in
  the inbox is subscribed. "Open chat" button on the group screen.

## Tests executed

| Suite | Result |
|---|---|
| Backend `./mvnw spotless:check verify` (real MongoDB replica set via Dev Services) | ✅ 89/89 — BUILD SUCCESS |
| — `MessageRulesTest` (new: text cleaning, emoji length, client ids, previews) | 3/3 |
| — `MessageApiTest` (new): idempotent send and foreign-id 409, validation, **20 concurrent sends → contiguous seq**, edit history + audit + catch-up, delete tombstone with text kept in audit, author/admin permissions, archived read-only, paging | 7/7 |
| — `InboxAndSystemMessagesTest` (new): join system message via outbox, inbox order and unread counts, read position never moves back, **outsider isolation** | 3/3 |
| — `ChatSocketTest` (new): **two devices in real time** (create, edit, typing, ping), **reconnect replays a missed send, edit and delete**, unauthenticated/invalid token → 4401, outsider cannot subscribe, removed member stops receiving | 3/3 |
| — `ConcurrentJoinTest` (new) | 1/1 |
| — `OutboxTest` (new) | 2/2 |
| — Phase 1–3 suites (money, identity, group domain, smoke, auth flow, group/member/invitation/isolation APIs) | 62/62 |
| — `ArchitectureRulesTest` (+ new rule: Mongo access only through `@MongoTransactional`/`MongoTx`) | 8/8 |
| Mobile `npm run check` (tsc, ESLint, Prettier, Jest) | ✅ 77/77 |
| — `realtimeSocket.test.ts` (new): auth first frame, resume rev after reconnect, backoff schedule, token refresh on 4403, dead-connection detection, clean stop, URL building | 8/8 |
| — `chatModel.test.ts` (new): dedupe/newest wins, gap detection and replay, not-loaded window | 5/5 |
| — `chatController.test.ts` (new): open once, pending → confirmed, **offline send retried with the same id**, refused not retried, restore after restart, gap → resync, malformed frames ignored, resync.required, removed group, read only forwards, sign-out wipe | 11/11 |
| — `chatFormat.test.ts` (new) | 3/3 |
| Mobile `expo export --platform android` | ✅ bundled |

## Issues found and fixed during the phase
- **Swallowed Mongo commit failures under JTA** (above) — the most important finding; replaced, with an
  architecture rule to keep it that way.
- An outbox test failed only because it read a field of a CDI bean through its client proxy (always the initial
  value); accessor methods fixed it. The dispatcher was fine.
- A single `@Path("/")` chat resource would lose JAX-RS matching to `/groups`; split into `MessageResource` and
  `InboxResource`.
- Typing indicator names were computed from the first character of the member id (a destructuring slip), caught
  by the type checker before any test ran.

## Known limitations (deliberate for now)
- **Single API instance for real-time.** The hub keeps sockets in memory; with several instances, the outbox
  dispatcher must publish to a broker that every node listens to (§8.10, risk R13). Rate limits are in-memory too.
- Chat history is not cached on the device between app launches (only unsent messages are). Opening a chat loads
  the newest 50 messages.
- Replies (`replyToMessageId`) are accepted by the API but have no UI yet. Attachments: placeholder only.
- No push notifications yet (Phase 9).

## Remaining tasks
- Try the exit criterion on two physical phones against a dev server (`EXPO_PUBLIC_API_URL` set to the
  machine's LAN address).
- Phase 5: AI expense extraction into proposals in the chat (the `AI_PROPOSAL` / `AI_CLARIFICATION` kinds are
  reserved). The LLM will only ever create proposals; it never writes the ledger.
