# Phase 5 — Finance core (manual forms): report

Date: 2026-12-15 · Status: complete, awaiting approval for Phase 6

**Roadmap note.** My Phase 4 closing message called Phase 5 "AI expense extraction". That was wrong. The approved
roadmap (ARCHITECTURE §13) puts the **finance core** here, and AI extraction in Phase 6: AI may only *propose*
entries, so the ledger, posting rules and confirmation flow it proposes into must exist first. This phase follows
the roadmap.

Exit criterion: *Scenarios B–E pass via manual forms; property tests pass.*
- `ScenarioUdaipurApiTest` drives §4.8 through the REST API exactly as the app sends it:
  - 14 members, Kedar's ₹5,000, 11 contributions, the ₹800 breakfast from the fund;
  - fund ₹10,200.00, Σ net = fund, receivable − payable = fund, reconciliation ok.
- `ScenarioUdaipurTest` (domain) checks the exact golden numbers.
- `LedgerPropertiesTest` runs 4,500 random cases.

## What was built

### Ledger (finance domain, pure Java, BigDecimal scale 2, no rounding without a rule)
- **Double entry.** Two kinds of account:
  - `MEMBER(id)`: positive means the group owes them.
  - `FUND_CASH`: the money the custodian holds.
- Every journal balances (Σ debit = Σ credit). Journals are immutable: a correction is a reversing journal plus a
  new one. Nothing is updated or deleted.
- **Posting rules (§4.3):**
  - personal expense: Cr payer, Dr each share;
  - fund expense: Cr fund, Dr shares;
  - split-source: Cr fund part + Cr person part;
  - contribution: Dr fund, Cr member.
  - Settlement payments and fund payouts are already defined for Phase 7.
- **Splits:** `EQUAL`, `EXACT`, `PERCENTAGE`, `SHARES`.
  - Amounts are floored to the paisa. Leftover paise go one each by a rotation seeded from the expense (Q7).
  - Shares always sum exactly to the total.
  - The same seed is used for the preview, so the preview shows exactly what will be saved.
- **Invariants** (checked on every posting, and by property tests):
  - Σ member nets = fund balance;
  - the fund is never negative (Q3);
  - reversing everything returns every balance to zero.

### Persistence and posting
- `financial_ledger`: one document per journal, with a per-group sequence `seq`.
- Unique indexes:
  - `(groupId, seq)`;
  - `(groupId, postingKey)`, so a source is posted at most once and a journal is reversed at most once, even when
    two confirmations race.
- The ledger sequence lives on the group document (`ledgerSeq`). It serialises postings within a group, and it is
  what already locks the group's currency once money is recorded.
- `finance_balances`: a cached net per member plus the fund. It is updated in the same transaction as the journal,
  and the transaction aborts if Σ members ≠ fund. Balances can always be recomputed from journals, and the
  reconciliation endpoint does exactly that and compares.
- Other collections:
  - `expenses` and `expense_splits` (the register);
  - `contributions`;
  - `common_fund_transactions` (the fund statement with running balance).
- Every confirm, reject, reverse and correct writes an `audit_logs` entry and an outbox event, in the same
  transaction.

### Rules (from the approved decisions)
| Rule | Behaviour |
|---|---|
| Q2: who confirms | An expense counts only once the payer confirms it: for the fund part, the custodian; an admin may always confirm. Recording your own payment confirms it at once. Someone else's claim waits. |
| D1 / Q2: fund custody | Contributions are reports until the custodian (or an admin) confirms the money arrived. A UPI/bank reference can be claimed only once per group. |
| Q3 | A fund expense larger than the fund balance is refused (409 `fund-insufficient`, with the balance). The form offers "Fund + person" for split-source payments. Reversing a contribution the fund already spent is refused too. |
| Corrections | A confirmed expense is reversed and the corrected version posted in one transaction; the old one becomes `SUPERSEDED` and links to the new one. A proposal is simply replaced. Only someone who could confirm both versions may correct. |
| Reversal | Admin only, with a reason. |
| Q6 | A member with a non-zero balance cannot leave or be removed (409). |
| Q10 | In `SETTLING`, only admins confirm. `SETTLED` and `ARCHIVED` groups are read-only (409 `group-closed`). |
| Q11 | Members see all expenses, the fund statement, their own balance and the group totals. Admins (or every member, if the group turns the setting on) see every balance. The ledger and reconciliation are admin-only. |
| Retries | Every create takes a `clientRef` and an `Idempotency-Key`. A retry returns the original (200) and never posts twice. |

### API (`/api/v1`, every endpoint checks membership first; outsiders get 404)
| Endpoint | Who |
|---|---|
| `GET/POST /groups/{gid}/expenses` (filters: status, category, memberId, from, to) | member |
| `POST /groups/{gid}/expenses/preview` (split, nothing saved) | member |
| `GET /groups/{gid}/expenses/{id}` | member |
| `POST …/{id}/confirm`, `…/{id}/reject` | confirmer (Q2) |
| `POST …/{id}/corrections` | confirmer of both versions |
| `POST …/{id}/reverse` | admin |
| `GET /groups/{gid}/fund`, `/fund/transactions`; `POST /fund/expenses` | member |
| `GET/POST /groups/{gid}/contributions`, `GET …/{id}` | member |
| `POST …/{id}/confirm`, `…/{id}/reject` | custodian or admin |
| `POST …/{id}/reverse` | admin |
| `GET /groups/{gid}/balances`, `/balances/me`, `/pending` | member (Q11) |
| `GET /groups/{gid}/ledger`, `/reconciliation` | admin |
| `GET /finance/me` (net and "waiting for me" per group) | user |

- Money is always a decimal string ("5000.00").
- Every response names people (`{id, displayName}`) and lists the `actions` the caller may take.

### Chat and real time
- Each finance event posts a `SYSTEM_TRANSACTION` message in the group chat, e.g. "Kedar paid ₹5,000.00 for Villa
  advance · split between 14". The message is written once per event, even if the event is delivered twice.
- Connected apps receive `finance.changed` and refresh the expenses, fund and balance screens.

### Mobile
- Group screen: Expenses, Fund and Balances buttons.
- **Add / correct expense:**
  - description, amount, date, category;
  - paid by a person, the fund, or both;
  - split equally, by amounts, by % or by shares, with a participant checklist;
  - a **live preview** of each share from the server;
  - one `clientRef` and `Idempotency-Key` per form.
- **Expense list** with filters (all, waiting, confirmed, closed). **Expense detail** shows the split, who must
  confirm, and buttons for confirm, reject, correct and cancel (admin).
- **Fund:** balance, collected, spent and target; report or record a contribution (UPI / cash / bank + reference);
  "Received / Not received" for the custodian; who has paid in; the fund statement.
- **Balances:** each member's paid, contributed, share and net; group totals; a reconciliation card for admins.
- **Expenses tab:** your net in each group, with a badge for items waiting for you.

## Tests executed
| Suite | Result |
|---|---|
| Backend `./mvnw -B spotless:check verify` (incl. ArchUnit, real MongoDB replica set via Testcontainers) | **116 tests, all pass** (Phase 4: 89) |
| Finance domain | 10 tests: `SplitCalculatorTest` 5, `ScenarioUdaipurTest` 2, `LedgerPropertiesTest` 3 (2,000 + 2,000 + 500 random cases) |
| Finance API, new | 17 tests: `ScenarioUdaipurApiTest` 1, `ExpenseWorkflowApiTest` 9, `FundAndAccessApiTest` 7 |
| Mobile `npm run check` (typecheck, lint, prettier, jest) | **87 tests, all pass** (new: `financeForm` 6, `financeApi` 4) |
| `expo export --platform android` | bundles |

The API tests cover:
- proposals don't change balances; only the payer or an admin confirms; double confirm is harmless;
- reject, correct (reverse + re-post) and reverse (admin, reason required), each with audit entries;
- idempotency-key and clientRef replays; another user cannot reuse a clientRef;
- EXACT, % and subset splits; sub-paisa, negative and junk amounts are rejected;
- 4 concurrent confirmations produce exactly one journal;
- the custodian confirms contributions; a duplicate UTR is refused; reports on someone else's behalf are
  refused; the fund can never go negative; split-source payments work;
- outsiders get 404 on every finance endpoint; balances visibility follows Q11;
- members with a balance cannot leave; the currency locks after the first posting; archived groups are
  read-only; groups without a fund refuse fund money;
- the chat transaction message arrives.

## Issues found and fixed during the phase
- **Module-boundary rule.** Two places compared the group module's internal `MemberStatus` enum from finance code.
  Replaced with `Member.isRemoved()`.
- **Q11.** Group totals were first hidden from members. Q11 says members see group totals, so they are now
  returned to everyone; individual balances stay restricted.
- **Property test.** The first property test allowed a hedged outcome (fund negative *or* reconciles). Replaced
  with strict invariants, with reversals ordered so the fund can't go negative.

## Known limitations (deliberate for now)
- **Q5 (participants snapshot by date).** "Everyone" means the members active *now*, not on the expense date.
  The form lets you untick people. Date-based snapshots come with backdated expenses.
- **Not yet built:**
  - refunds (journal type defined, no endpoint);
  - settlement plan and payments (Phase 7);
  - custody transfer;
  - a nightly reconciliation job (the endpoint exists and is what the job will call);
  - proposal cards with buttons inside the chat (Phase 6 brings AI proposals, which need them).
- The register list returns at most 500 expenses per call (enough for a trip). Paging comes if needed.
- Not yet tried on two physical phones.

## Remaining tasks
- **Phase 6 (AI extraction)**, for your approval:
  - chat message → structured proposal → confirmation card, posting through the same services built here;
  - the AI never writes to the ledger;
  - eval set of Hinglish/English trip messages.
- Phase 7: settlement plan (fund first, then members), payments with receipts.
