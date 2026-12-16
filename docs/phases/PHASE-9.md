# Phase 9 — Dashboards & Excel export: report

Scope (ARCHITECTURE §13, row 9):
* Home and group dashboards, plus an admin overview.
* A 10-sheet workbook with formulas.
* Share or save the workbook on the phone.

Exit criteria:
* The export's totals equal `/reconciliation`.
* The file opens correctly in Excel and Sheets.

Both are checked by automated tests (see *Tests run*). The workbook was also recalculated independently in
LibreOffice.

## What was built

### Dashboards (`export` module, API)
* **`GET /dashboard`** (any signed-in user). Covers every trip I am in:
  * my net in each trip;
  * how much is waiting for my confirmation (expenses, contributions, payments I received);
  * totals of what I am owed and what I owe, **per currency** (never added across currencies);
  * the unread notification count.
* **`GET /groups/{gid}/dashboard`** (members). Shows:
  * **My position:** what I paid, contributed and owe as my share, what is settled, and my net.
  * **Spending:** confirmed expenses by category, my share, and what was paid from the fund.
  * **The fund:** balance, collected, spent, target, my part and what I still have to give.
  * **What needs me:** items to confirm, payments to make or confirm, and the amounts to pay and to receive.
  * **The settlement plan's** status.
* **The admin overview** (admins only; `admin` is `null` for members):
  * the full reconciliation (the same figures as `/reconciliation`);
  * proposed expenses and contributions;
  * payments in progress and disputed;
  * the last export.
* **`GET /groups/{gid}/audit-logs`** (admin only). Paged, newest first, with the actor's name, using the
  `before`/`nextBefore` cursor. Read-only: there is no way to change or delete an entry.
* The figures come from the same application services as the finance screens (`BalanceService`, `FinanceQueries`,
  `SettlementService`, `SettlementPaymentService`). The dashboard computes nothing of its own over the ledger.

### Excel workbook (`export` module)
* **10 sheets:**
  1. **Dashboard:** the 8 reconciliation figures, the check cell `receivable − payable = fund balance → OK`, and
     the closing fund balance.
  2. **Members:** linked to the balances sheet.
  3. **Chat History:** up to 50,000 messages, oldest first; deleted messages show as deleted.
  4. **Collections.**
  5. **Expense Register:** a paid and a share column per member.
  6. **Individual Balances:** contributed, paid, share, settled and net, each a `SUMIFS` over the registers, next
     to the ledger's own figure and a check cell.
  7. **Common Fund Ledger:** running balance `=previous + amount`, beside the recorded balance and a check.
  8. **Settlement Plan.**
  9. **Payment History.**
  10. **Audit Log.**
* **Formulas are real formulas,** so the file stays live if someone edits it in Excel:
  * Only CONFIRMED rows count. Reversed and superseded expenses stay on the register for the record, but are not
    counted (the ledger nets them to zero).
  * Each member is matched on an exact-match key in a hidden column. The key escapes `*`, `?` and `~`, so a
    name like `Ravi*bhai` or `>5 Mayur` cannot act as a wildcard or an operator.
  * Names are made unique, ignoring case, and can never equal `[Common fund]`.
* **The reconciliation gate.** The service never publishes a file it has not checked against the ledger:
  1. It builds the workbook from the ledger, recording the ledger position (`ledgerSeq`) at the start.
  2. It writes the file, reopens it and evaluates every formula with POI.
  3. It compares each figure with the ledger: all 8 dashboard figures, the OK cell, each member's 5 figures, and
     every fund-ledger row.

  It publishes nothing if any of these hold:
  * the ledger does not reconcile (`ledger-does-not-reconcile`);
  * any figure differs by ≥ 0.005 (`reconciliation-mismatch`; the first 5 mismatches are logged and audited);
  * the ledger moved while the file was being built (retried 1 s later; `ledger-busy` after 3 attempts).
* **Safety:**
  * User text is always written as text, never as a formula, so a description like `=HYPERLINK(...)` stays plain
    text.
  * Cells are capped at Excel's 32,767 characters.
  * Money is numeric with a `₹#,##0.00` format; times are shown in the configured time zone.
  * The file is flagged to recalculate when opened.
* **The job** (`export_jobs`):
  * `POST` returns `202` and the job. Asking again while a job is running returns that same job.
  * Limited to 6 per group per hour.
  * Storage must be configured, or the request gets `503`.
  * A scheduled worker claims jobs with a 5-minute lease and makes at most 3 attempts.
  * The requester must still be an admin when the job runs.
* **Storage and download:**
  * Files are stored at `groups/<gid>/exports/<job>.xlsx` in the existing object store, with a SHA-256 checksum,
    and kept for 7 days. After that the job shows EXPIRED.
  * `GET …/exports/{id}/download` (admin, READY only) returns a fresh 5-minute presigned link that downloads under
    a clean file name, `TripLedger-<trip>-<date>.xlsx`. Each download is audited.
* **Audit and notification:**
  * Audited actions: `EXPORT_REQUESTED`, `EXPORT_READY`, `EXPORT_FAILED`, `EXPORT_DOWNLOADED`.
  * When the file is ready, the requester gets an `EXPORT_READY` notification and push that opens the export
    screen.
* **The LLM is not involved.** The export only reads the ledger.

### Mobile
* **Activity tab:** a home summary (owed to me and owed by me per currency, things to confirm, trips that need
  me). Each trip opens its overview.
* **Trip overview** (`/groups/[id]/dashboard`, from a new **Trip overview** button on the group): my position,
  what needs me (each line links to the right screen), spending by category with bars, the fund, and the admin
  overview with a **Reconciled / Does not reconcile** badge.
* **Export** (`/groups/[id]/export`, admin):
  * **Create workbook** polls every 1.5 s while the job runs.
  * **Save or share** gets a fresh link, downloads the file to the app's cache (`expo-file-system`) and opens the
    share sheet (`expo-sharing`), from which the user can save it to Files or Drive or send it.
  * Failures are shown in plain words.
  * Earlier exports are listed.
  * The file name is sanitized again on the phone.
* **Audit log** (`/groups/[id]/audit`, admin): an infinite list.
* **Notifications:** `screen: export` and `screen: dashboard` now open the right screen.
* **Refresh:** any finance change also refreshes the home summary.

## Files
**Backend: new**
* `modules/export/…/domain/ExportStatus.java`, `SheetText.java`
* `modules/export/…/application/`:
  * `DashboardService.java`
  * `ExportAssembler.java`, `ExportData.java`
  * `ExportService.java`, `ExportJob.java`, `ExportJobRepository.java`, `ExportConfig.java`
  * `WorkbookRenderer.java`
* `modules/export/…/infrastructure/PoiWorkbookRenderer.java`, `ExportJobDocument.java`,
  `MongoExportJobRepository.java`, `ExportIndexes.java`
* `modules/export/…/api/DashboardResource.java`, `GroupDashboardResource.java`, `ExportResource.java`,
  `AuditLogResource.java`
* `platform/…/audit/AuditReader.java`
* Tests:
  * `modules/export/src/test/…/SheetTextTest.java`, `PoiWorkbookRendererTest.java`
  * `app/src/test/…/export/ExportApiTest.java`, `DashboardApiTest.java`

**Backend: changed**
* `pom.xml`: Apache POI 6.0.1.
* `modules/export/pom.xml`: module dependencies, POI, and the log bridge so POI logs to the Quarkus log.
* `file/…/ObjectStore.java`, `S3ObjectStore.java`: `put` and `presignDownload` (with the download file name).
* `finance/…/BalanceService.java`: the `Figures` and `Totals` records, used by other modules without reaching into
  the finance domain.
* `finance/…/ExpenseService.java`, `ContributionService.java`: `all(ctx)` (the export must not truncate).
* `finance/…/FinanceQueries.java`: `awaiting(ctx)`.
* `payment/…/SettlementPaymentService.java`: `all(ctx)`.
* `notification/…/NotificationType.java` (`EXPORT_READY`) and `NotificationService.java` (a name-based
  `notifyMembers`).
* `app/…/application.properties` and `.env.example`: `tripledger.exports.*` and `EXPORT_TIME_ZONE`.

**Mobile: new**
* `src/api/dashboard.ts`
* `src/features/dashboard/queries.ts`, `exportFile.ts`, `deviceFiles.ts`, `format.ts`, `HomeSummary.tsx`
* `src/app/groups/[id]/dashboard.tsx`, `export.tsx`, `audit.tsx`
* `__tests__/dashboard.test.ts`

**Mobile: changed**
* `src/app/_layout.tsx` (routes)
* `src/app/(tabs)/index.tsx` (home summary)
* `src/app/groups/[id]/index.tsx` (Trip overview button)
* `src/features/notifications/routes.ts`
* `src/features/finance/queries.ts`
* `src/api/notifications.ts`

## Tests run
* `./mvnw -B spotless:check verify`: BUILD SUCCESS.
  * App API tests: 96 (6 new):
    * **Export end to end** (real MongoDB and S3-compatible storage):
      * The trip includes fund contributions, a pending contribution, a personal expense, a fund expense, a
        corrected expense, a reversed expense, and a confirmed cash payment from a placeholder member named
        `Kedar*`.
      * Members get 403 and strangers get 404.
      * The job is created with 202, polled until READY, and downloaded through the presigned link (checking
        Content-Disposition and size).
      * The file is opened with POI and evaluated. All 8 Dashboard figures equal `/reconciliation`, and every
        member's net equals `/balances`.
      * There are 10 sheets in order.
      * Asking twice while a job runs returns the same job.
      * The audit trail and the EXPORT_READY notification (with its deep-link data) are present.
    * **Gate:** when the cached balances are corrupted, `/reconciliation` reports `ok:false` and the job FAILS
      with `ledger-does-not-reconcile`. No file is stored, download returns 409, and `EXPORT_FAILED` is audited.
    * **Group dashboard:** values for a member and for the admin; the admin block appears only for admins; "to
      pay" equals the ledger's net; strangers get 404.
    * **Home:** two trips; the totals equal the sum of positive and negative nets; the pending counts.
    * **Audit log:** admin only; newest first; pages follow `nextBefore`; a bad cursor gets 400.
  * Export module tests: 5.
    * `SheetText`: escaping, unique labels, file names.
    * The renderer with awkward names (`Ravi*bhai`, `~Kedar`, `>5 Mayur`):
      * the formulas reproduce the ledger;
      * the key column is hidden;
      * `=HYPERLINK` text stays text;
      * the recalculate-on-open flag is set;
      * a ₹1 tampering is reported.
  * All earlier module tests and the 8 architecture rules pass. The new module depends only on other modules'
    application layers.
* **Independent recalculation:**
  * The renderer test's workbook was dumped (`-Dtripledger.export.dump=…`) and every cached value stripped.
  * LibreOffice 24 (headless) then recalculated it from scratch.
  * All **78 formulas** gave the same results as POI, with **0 differences**, and the Dashboard check cell read
    `OK`.
* Mobile `npm run check` (typecheck, lint, prettier, jest): 17 suites, 115 tests (10 new):
  * the API paths and schemas;
  * start, poll and download link;
  * audit paging;
  * the save flow: download then share, the fallback when the phone cannot share, and no download without a link;
  * file names cannot escape the cache folder;
  * failure texts;
  * labels;
  * deep links.
* `npx expo export --platform android` bundles.

## Deviations from the plan
* **XSSF, not SXSSF.** The file has to be reopened and evaluated before release, and SXSSF cannot evaluate
  formulas once rows have been flushed. Trip-sized data fits easily in memory; chat history is capped at
  50,000 rows.
* **The download link has its own endpoint** (`GET …/exports/{id}/download`) instead of being in the status
  response. The link is short-lived and each download is audited; the status can be polled freely.
* **Exports use the same bucket as receipts,** under their own prefix, and expire after 7 days. There is no
  separate `S3_EXPORTS_BUCKET`.
* **Audit action names:** `EXPORT_REQUESTED`, `EXPORT_READY`, `EXPORT_FAILED`, `EXPORT_DOWNLOADED` (the plan
  mentioned `EXPORT_GENERATED`).
* **Mobile layout:** the home summary is on the existing Activity tab. The trip overview is its own screen
  rather than replacing the group screen.
* **Not checked by hand:** opening the file in Google Sheets and on a phone. The second spreadsheet engine
  checked was LibreOffice.

## Remaining
* **Check by hand:**
  * Open an exported file in Excel and Google Sheets.
  * Save and share from a real Android and iOS device (the share sheet's "Save to Files"/"Drive").
* **From Phase 8:**
  * Real-device push: an EAS `projectId` and a development build.
  * One settlement between two phones.
* **From Phase 6:** run the assistant eval with a real key.
* **Phase 10** (per the plan): production readiness — offline outbox hardening, security review, load tests,
  observability, backups, deployment.
