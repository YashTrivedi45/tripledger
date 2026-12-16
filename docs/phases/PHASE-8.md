# Phase 8 — Payments & notifications: report

Scope (ARCHITECTURE §13): UPI intent/QR, claim/confirm/dispute, payment history; Expo push and reminders. Phase **8a**
is built. **8b** (PSP provider with webhooks, MCP tool server) is optional and waits for a business and legal decision,
so it is not built.

Exit criteria: **end-to-end settlement on real devices with manual confirmation; push received.** The whole flow passes
end to end through the API, and push delivery passes against a stand-in Expo server. Two things need real hardware and
an EAS project, so they are not done yet: a check on physical phones, and a push through Expo's real service (see
Remaining).

## What was built

### UPI payments (`payment` module)
* **Pay by UPI.** `POST …/payments/upi {settlementId, stepId, amount}` comes from the payer only (the fund holder for
  fund money), against the current plan. It needs INR and the payee's UPI ID. The amount is **reserved** at once
  (status INITIATED) and lapses after `tripledger.payments.initiated-ttl` (30 min) if nobody says they paid. A
  scheduler expires lapsed payments and releases the reservation. Rate limit: 30 links per member per hour.
* **The link.** `GET …/payments/{id}/upi-link` returns `upi://pay?pa=&pn=&am=&cu=INR&tn=&tr=`, a QR PNG (ZXing,
  base64), the payee and the expiry. `tr` is our reference (`TL…`). Only the payer or an admin can get it.
* **"I've paid".** `POST …/{id}/claim {utr?, evidenceReceiptId?}` moves INITIATED to CLAIMED. The UTR (12 digits,
  spaces allowed) is unique per group; reusing one gives 409 `utr-used`. Evidence must be a verified receipt. A lapsed
  link gives 409 `link-expired`.
* **Confirm or dispute.**
  * The receiver or an admin confirms. Only confirmation posts the journal, through `SettlementService.postPayment`,
    as in Phase 7.
  * The receiver can dispute with a reason; the executor and the admins are notified.
  * Only an admin resolves a dispute: confirm ("received"), or cancel ("not paid", which the executor can also do).
* **No fake verification.** The app never claims a UPI payment succeeded. Coming back from the UPI app proves nothing;
  the payment counts only when a person who can see the receiving account confirms it.
* **Other methods.** `POST …/payments` takes `method` CASH, BANK_TRANSFER or OTHER. A UTR is allowed only with
  UPI or BANK_TRANSFER; anything else is a 400.
* **History.**
  * Every payment keeps an append-only `history` of `{status, at, by, note}`. A lapsed link shows `by: null` (the
    system).
  * Cancel and expiry clear the UTR from the live field so a correct record can use it, but keep it in the history note.
  * `GET …/payments?status=A,B&memberId=` filters the list.
* **UPI IDs.** A member's UPI ID comes from their profile, or from a group-level ID
  (`PUT …/members/{mid}/upi-id`, `member_upi_ids` collection). The member or an admin can set the group-level ID, so
  admins can add one for placeholder members who aren't on the app. Each set or removal is audited as UPI_ID_SET.
* **Audit.** PAYMENT_RECORDED, PAYMENT_INITIATED, PAYMENT_CLAIMED, PAYMENT_DISPUTED, PAYMENT_CONFIRMED, PAYMENT_CANCELLED,
  PAYMENT_EXPIRED, plus the Phase 7 entries. No UPI PIN, OTP or bank credential is ever asked for or stored. Only the
  UPI ID and the UTR the user types are kept.

### Notifications (`notification` module)
* **Events name their recipients.** Finance and payment events now carry who to tell (platform `Recipients`: actor,
  members, admins, everyone). For example: whoever must confirm an expense or contribution; the payee of a claimed
  payment; the executor and admins on a dispute; everyone when a plan is shared. The actor is never told about their
  own action.
* **Feed.** `FinanceNotifications`, an outbox handler, turns events into per-user notifications. Each has a title
  `"<group> · <what>"`, the event text, and `data {groupId, screen, id}` for deep links. The dedupe key `evt:<eventId>`
  plus the `{userId, dedupeKey}` unique index mean an outbox retry never notifies twice.
  * `GET /notifications?before&limit` returns `{items, unread, nextBefore}`; `POST /notifications/read {ids?}` marks
    the given ones or all.
  * Placeholder members (no app) cannot be notified.
  * The feed expires after 180 days (TTL). It is a convenience; the ledger and the audit log are the records.
* **Phones.** `PUT/DELETE /me/devices/{deviceId} {expoPushToken, platform}`. Only Expo tokens are accepted. The device
  id is a random per-install id, not a hardware id. A token that moves to another account is unlinked from the old
  one.
* **Push.** `PushDispatcher` runs every 3 s and claims waiting notifications with a 2-minute lease, so a crashed sender
  is retried. It sends batches of up to 100 to Expo (`ExpoPushSender`, plain `java.net.http`).
  * Outcomes are SENT, FAILED or NO_DEVICE. `DeviceNotRegistered` removes the token. If the service can't be reached,
    the batch is retried after the lease.
  * Configuration comes only from env: `PUSH_ENABLED`, `EXPO_ACCESS_TOKEN` (optional), `EXPO_PUSH_URL`.
* **Reminders.**
  * Automatic: payers once a day, for a plan shared more than a day ago that still has open steps; receivers once a day,
    for payments claimed more than 24 h ago. The day is in the dedupe key.
  * Manual: an admin can send them with `POST /groups/{gid}/reminders` (twice per group per hour, audited
    REMINDERS_SENT; the sender is not reminded).

### Mobile
* **Settle up:**
  * Steps you pay: **Pay by UPI** (part amount allowed), then a dialog with **Open UPI app** (`Linking.openURL`;
    message if none is installed), the QR code, the expiry, and **I've paid** with an optional UTR.
  * **Paid another way** records Cash, Bank transfer (optional UTR) or Other.
  * The in-progress list shows the actions the server allows (`can*` flags): open UPI, I've paid, confirm received,
    not received (dispute with reason), admin resolve, withdraw.
  * **Where to pay** shows UPI IDs; you can edit your own, an admin can edit anyone's.
  * An admin can **remind everyone**. History shows method, status and UTR.
* **Activity tab** (was the placeholder Home): the notification feed with unread badge, mark read and mark all read.
  Tapping opens the screen in `data`.
* **Push:** `PushBridge` asks permission and gets the Expo token (needs an EAS `projectId`; skipped on simulators, web,
  or without one), then registers with the random install id. Tapping a push (including a cold start) deep-links;
  ids are validated. Signing out unregisters the phone first (new `sessionManager.onBeforeSignOut`).
  `expo-notifications` plugin added to `app.json`.

## Files

**Backend — new**
* payment:
  * `domain/{PaymentMethod, Upi}`
  * `application/{PaymentConfig, PaymentExpiry, QrRenderer, UpiIdRepository, UpiIdService}`
  * `infrastructure/{ZxingQrRenderer, MemberUpiIdDocument, MongoUpiIdRepository}`
  * `api/UpiIdResource`
  * test `domain/UpiAndRulesTest`
* notification (module was empty):
  * `domain/{NotificationType, PushStatus, PushToken}`
  * `application/{Notification, NotificationRepository, DeviceRepository, PushSender, NotificationConfig,
    NotificationService, FinanceNotifications, PushDispatcher, Reminders}`
  * `infrastructure/{NotificationDocument, DeviceDocument, MongoNotificationRepository, MongoDeviceRepository,
    NotificationIndexes, ExpoPushSender}`
  * `api/{NotificationResource, DeviceResource, ReminderResource}`
  * test `domain/PushTokenTest`
* platform: `outbox/Recipients`.
* app tests:
  * `finance/UpiPaymentApiTest`
  * `notification/NotificationApiTest`
  * `support/FakeExpoPush` (a local HTTP server that answers like Expo)

**Backend — changed**
* payment: `PaymentStatus` (+INITIATED, DISPUTED, EXPIRED), `PaymentRules`, `SettlementPayment` (method, UPI
  fields, history), repository and Mongo document, `SettlementPaymentService`, `ClaimedPaymentsInFlight` (reserves
  every open status), `SettlementPaymentResource`, `PaymentResponse`, `PaymentIndexes`.
* finance:
  * `FinanceEvents` (+SETTLEMENT_PAYMENT_DISPUTED)
  * Recipients added in `ExpenseService`, `ContributionService` and `SettlementService`
  * `SettlementService.groupsSettlingUp`, `SettlementRepository` and its Mongo implementation, `FinanceIndexes`
* group: `GroupAccessService.adminContext`.
* file: `Receipt.isReady()`.
* build: `pom.xml` (ZXing 3.5.4), payment and notification poms.
* config: `application.properties` (payments, push, notifications), `.env.example`.
* tests: `FinanceTestSupport` made public for reuse.

**Mobile — new:**
* `src/api/notifications.ts`
* `src/features/notifications/{routes, queries, push}.ts`, `PushBridge.tsx`
* `__tests__/settlementPayments.test.ts`

**Mobile — changed:**
* `src/api/settlement.ts` (full payment schema, UPI calls, UPI IDs, filters)
* `src/features/settlement/{format, queries}.ts`
* `src/app/groups/[id]/settle.tsx`
* `src/app/(tabs)/{index, _layout}.tsx`
* `src/app/_layout.tsx`
* `src/auth/session.ts`
* `app.json`

## Tests run
* `./mvnw -B spotless:check verify` — BUILD SUCCESS.
  * App API tests: 90. New tests cover:
    * UPI start, link format, QR PNG, UTR claim, dispute, and an admin resolving it.
    * UTR reuse rejected; history; outsiders get 404.
    * An unclaimed link expires and frees the reservation.
    * Admin-set UPI IDs for placeholders.
    * Cash waits for the receiver; a UTR with cash is refused.
    * The right people are notified (never the actor) and the push reaches their phone with the deep-link data.
    * Read and mark-all; validation of device id, token and platform; dead tokens removed; unregister.
    * Manual reminders are admin-only; daily reminders go out once a day after a day.
    * Feeds are private; unauthenticated requests get 401.
  * Module tests: payment 3, notification 1, finance 15, platform 10, identity 9, group 5, chat 3, AI 20
    (1 skipped: the eval needs a key), file 2.
  * Architecture rules: 8.
* Mobile `npm run check` (typecheck, lint, prettier, jest): 16 suites, 105 tests.
  `npx expo export --platform android` bundles.

## Deviations from the plan
* 8b (PSP and webhooks, MCP server) is not built: it waits for the business and legal decision.
* Push receipts (Expo's second step, `getReceipts`) are not polled. Tickets are checked; delivery failures reported
  only in receipts are not seen yet.
* Notification preferences (mute a group, quiet hours) are not built. The in-app feed always has everything.
* Payment evidence screenshots are accepted by the API (`evidenceReceiptId`), but the app does not offer attaching one
  yet; UTR is the main proof.
* The UPI app's result is never read. It cannot be trusted, and reading it would invite fake verification.

## Remaining
* **To meet the exit criteria on real devices:**
  1. Create an EAS project and put its `projectId` in `app.json` → `extra.eas.projectId`.
  2. Build a development client.
  3. Run one settlement between two phones (UPI link, then "I've paid", then confirm) and receive the push.
* Phase 9: exports (Excel), closing a trip, settlement in the export.
* From Phase 6: run the assistant eval with a real key and agree the ≥95% target.
