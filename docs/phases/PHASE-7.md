# Phase 7 — Settlement & receipts: report

Exit criteria (ARCHITECTURE §13): **Scenario F passes; the plan is reproducible from the ledger.** Both hold, in the
optimizer's golden test and end to end through the API.

## What was built

### Settlement optimizer (`finance/domain/SettlementOptimizer`, pure)
* Algorithm `GREEDY_FUND_FIRST_V1`. Input: every member's net balance, the fund balance, the fund holder, join order
  and the payments under way. Steps:
  1. Refuse if Σ nets ≠ fund (ledger does not reconcile).
  2. Apply payments under way (reservation), so nobody is asked to pay twice.
  3. The fund holder **keeps** min(their credit, fund) of the cash they hold (a RETAIN step).
  4. The rest of the fund pays creditors, largest first (FUND_PAYOUT steps, carried out by the fund holder).
  5. Remaining debtors pay remaining creditors, largest to largest (TRANSFER steps).
  6. Ties: join order, then id. Deterministic.
* Golden Scenario F test (exact instructions: Yash keeps 585.70; fund → Kedar 4,585.70, → 8 members 585.72 each,
  → Ankit 342.84; Harsh → Mayur 414.28; Ravi bhai → Ankit 242.86 and → Mayur 171.42). Property test (jqwik, 1,000
  tries): every balance clears, paise only, at most n−1 transfers, same input → same plan.

### Settlement plans (`finance`)
* `settlements` collection, one document per **version** (`ux_group_version`). `GET …/settlements/current` returns
  the plan for the ledger as it is now: when the ledger sequence, the fund holder or the payments under way changed,
  version n+1 is computed and stored and version n becomes SUPERSEDED. Statuses PROVISIONAL → PUBLISHED (admin shares
  it; posts in chat) → SUPERSEDED / COMPLETED (nothing left to pay).
* Each version stores the ledger sequence it was computed from and the payments it reserved.
  `GET …/settlements/{id}/check` (admin) recomputes it from the journals up to that sequence and answers
  `{reproducible: true}` only if steps, balances and fund are identical.
* Q11 visibility: members see the steps they pay, receive or carry out (as fund holder), their own balance and the
  totals; admins (or everyone, if the group shares balances) see all.
* Two requests racing to store the same version: the loser's transaction is retried from the start
  (`MongoErrors.retryTransaction`, a transient-labelled error), so it reads the winner's version.

### Manual settlement payments (`payment` module)
* `settlement_payments` collection. Someone records "paid X" against a step of the **current** plan (the request
  carries the plan id; a stale plan → 409 `plan-changed`). Part payments allowed, never more than the step
  (400 `more-than-due`).
* Who: the payer (the fund holder for fund money), the receiver, or an admin. It counts **at once** when the
  receiver or an admin records it (they vouch the money arrived); otherwise it is CLAIMED and **reserved** in the
  plan until the receiver or an admin confirms. The payer alone can never confirm — no fake verification.
* Confirm → `SettlementService.postPayment` → one journal (`SETTLEMENT_PAYMENT` or `FUND_PAYOUT`, source PAYMENT),
  balance and fund invariants enforced by `LedgerPoster`. Withdraw (CLAIMED only) → CANCELLED, reservation released.
  A confirmed payment never changes.
* Audit: PAYMENT_RECORDED, PAYMENT_CONFIRMED, PAYMENT_CANCELLED, SETTLEMENT_PAYMENT_POSTED, SETTLEMENT_PUBLISHED.
  Chat: plan shared, payment waiting for confirmation, payment posted, payment withdrawn.
* The payment module implements finance's `PaymentsInFlight` port (no dependency cycle).

### Receipts (`file` module)
* `POST …/receipts/upload-url {mime, sizeBytes, sha256}` → receipt id + presigned PUT (5 min; type and length are
  signed). The app uploads straight to storage. `POST …/{rid}/complete` (uploader) checks the stored object: size,
  **real type from its first bytes** (JPEG/PNG/HEIC/PDF only), SHA-256. A mismatch → REJECTED, the object is deleted,
  422. `GET …/{rid}` → 5-minute view link. `POST …/{rid}/links {expenseId}` (uploader/admin, append-only) and
  `GET …/receipts?expenseId=`. Same photo twice → `duplicateOf` hint.
* Private bucket, per-group key prefix, keys never contain user text, 10 MB limit, 60 upload URLs per member per hour.
* Storage via AWS SDK v2 (S3-compatible). Configuration only from env: `S3_ENDPOINT`, `S3_PUBLIC_ENDPOINT`,
  `S3_REGION`, `S3_ACCESS_KEY_ID`, `S3_SECRET_ACCESS_KEY`, `S3_RECEIPTS_BUCKET`, `S3_PATH_STYLE`. Without them
  receipts answer 503 and everything else works.

### Mobile
* **Settle up** screen (group → Settle up): your steps first, everyone else's (admin), record a payment (part amount,
  one idempotency key per dialog), confirm/withdraw, admin "share the plan", history.
* **Receipts** on the expense screen: take a photo or choose one; the photo is **re-encoded as JPEG on the phone**
  (expo-image-manipulator), which drops EXIF/location, then hashed (SHA-256), uploaded to the presigned URL,
  completed and linked. View opens a short-lived link (photo inline, PDF in the browser).

## Files

**Backend — new**
* finance: `domain/SettlementOptimizer`; `application/{SettlementPlan, SettlementRepository, SettlementService,
  PaymentsInFlight}`; `infrastructure/{SettlementDocument, MongoSettlementRepository}`;
  `api/{SettlementResource, SettlementResponse}`; test `SettlementOptimizerTest`.
* payment: `domain/{PaymentStatus, PaymentRules}`; `application/{SettlementPayment, SettlementPaymentRepository,
  SettlementPaymentService, ClaimedPaymentsInFlight}`; `infrastructure/{SettlementPaymentDocument,
  MongoSettlementPaymentRepository, PaymentIndexes}`; `api/{SettlementPaymentResource, PaymentResponse}`.
* file: `domain/{MimeSniffer, ReceiptRules, ReceiptStatus}`; `application/{Receipt, ReceiptRepository, ObjectStore,
  ReceiptConfig, ReceiptService}`; `infrastructure/{S3Settings, S3ObjectStore, ReceiptDocument,
  MongoReceiptRepository, FileIndexes}`; `api/{ReceiptResource, ReceiptResponse}`; test `ReceiptRulesTest`.
* app tests: `finance/SettlementApiTest`, `finance/ReceiptApiTest`, `support/SeaweedS3Resource` (throwaway
  SeaweedFS container with per-run random credentials).

**Backend — changed**
* `LedgerPoster` (FUND_PAYOUT fund type and member), `FundTransaction.PAYOUT`, `PostedJournal.SourceRef.PAYMENT`,
  `FinanceEvents` (+4 events, all shown in chat), `FinanceIndexes` (settlements), platform `MongoErrors`
  (`retryTransaction`), `pom.xml` (AWS SDK BOM 2.61.1), `modules/payment/pom.xml`, `modules/file/pom.xml`,
  `app/pom.xml` (testcontainers, test scope), `application.properties` (tripledger.files.*), `.env.example`.

**Mobile — new**: `src/api/{settlement, receipts}.ts`; `src/features/settlement/{queries, format}.ts`;
`src/features/receipts/{queries, prepare}.ts`, `ReceiptsSection.tsx`; `src/app/groups/[id]/settle.tsx`;
`__tests__/settlementApi.test.ts`. **Changed**: group screen (Settle up button), expense screen (receipts),
`package.json` (+ expo-image-manipulator ~58.0.16).

## Tests run
* `./mvnw -B spotless:check verify` — BUILD SUCCESS. App API tests 82 (new: Scenario F settles to zero with every
  version reproducible and chat messages; partial payments reserved until the receiver confirms, Q11, stale plan,
  over-payment, roles, outsiders 404; four concurrent records of one step → exactly one succeeds; receipt upload →
  verify → link → view against real SeaweedFS; fake JPEG, wrong checksum, wrong size, oversized, wrong type
  rejected). Finance module 15 (incl. optimizer golden + property), file 2, platform 10, identity 9, group 5,
  chat 3, architecture rules 8.
* Mobile `npm run check` (typecheck, lint, prettier, jest): 15 suites, 98 tests. `npx expo export --platform android`
  bundles.

## Deviations from the plan
* Payments use CLAIMED / CONFIRMED / CANCELLED. UPI links/QR, UTR, dispute and provider webhooks are Phase 8 (as
  agreed when Phase 7 started).
* EXIF is stripped **on the device** by re-encoding; the server verifies type, size and checksum but does not
  re-encode, and makes no thumbnails (the app shows the image through the view link). Width/height are not stored.
* `quarkus-amazon-s3` was replaced by the plain AWS SDK v2 client: same S3 API, no LocalStack dev service, works
  with SeaweedFS in tests.
* Receipts link to expenses only (payment evidence comes with Phase 8).
* A fully settled group is not moved to SETTLED automatically; closing a trip stays an admin action (Phase 9).

## Remaining
* Phase 8: UPI deep links/QR, UTR capture, disputes, push notifications for "please confirm".
* Settle-up payment reminders; settlement in the group's Excel export (Phase 9).
* From Phase 6: run the assistant eval with a real key and agree the ≥95% target.
