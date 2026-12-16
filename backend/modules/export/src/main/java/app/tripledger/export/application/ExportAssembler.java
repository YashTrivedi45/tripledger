package app.tripledger.export.application;

import app.tripledger.chat.application.ChatMessage;
import app.tripledger.chat.application.ChatService;
import app.tripledger.export.domain.SheetText;
import app.tripledger.finance.application.BalanceService;
import app.tripledger.finance.application.Contribution;
import app.tripledger.finance.application.ContributionService;
import app.tripledger.finance.application.Expense;
import app.tripledger.finance.application.ExpenseService;
import app.tripledger.finance.application.FinanceQueries;
import app.tripledger.finance.application.FundTransaction;
import app.tripledger.finance.application.SettlementPlan;
import app.tripledger.finance.application.SettlementService;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.group.application.Member;
import app.tripledger.group.application.MemberService;
import app.tripledger.payment.application.SettlementPayment;
import app.tripledger.payment.application.SettlementPaymentService;
import app.tripledger.platform.audit.AuditReader;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.bson.types.ObjectId;

/**
 * Reads everything a group's workbook shows, as its admin sees it. If the ledger moves while reading, the caller
 * gets {@link LedgerMoved} and tries again, so a workbook never mixes two states of the ledger.
 */
@ApplicationScoped
public class ExportAssembler {

    /** Chat and audit rows above this are left out (and the dashboard says so). */
    static final int MAX_ROWS = 50_000;

    public static final class LedgerMoved extends RuntimeException {
        LedgerMoved() {
            super("The ledger changed while the export was being read");
        }
    }

    private final MemberService members;
    private final BalanceService balances;
    private final FinanceQueries queries;
    private final ExpenseService expenses;
    private final ContributionService contributions;
    private final SettlementService settlements;
    private final SettlementPaymentService payments;
    private final ChatService chat;
    private final AuditReader audit;
    private final ExportConfig config;
    private final Clock clock;

    ExportAssembler(
            MemberService members,
            BalanceService balances,
            FinanceQueries queries,
            ExpenseService expenses,
            ContributionService contributions,
            SettlementService settlements,
            SettlementPaymentService payments,
            ChatService chat,
            AuditReader audit,
            ExportConfig config,
            Clock clock) {
        this.members = members;
        this.balances = balances;
        this.queries = queries;
        this.expenses = expenses;
        this.contributions = contributions;
        this.settlements = settlements;
        this.payments = payments;
        this.chat = chat;
        this.audit = audit;
        this.config = config;
        this.clock = clock;
    }

    public ExportData assemble(MemberContext ctx, String requestedBy) {
        BalanceService.ReconciliationReport before = balances.reconciliation(ctx);

        List<Member> roster = new ArrayList<>(members.list(ctx, true));
        roster.sort(Comparator.comparingInt(Member::joinOrder).thenComparing(Member::id));
        List<String> labels =
                SheetText.uniqueLabels(roster.stream().map(Member::displayName).toList());
        Map<ObjectId, String> label = new HashMap<>();
        for (int i = 0; i < roster.size(); i++) {
            label.put(roster.get(i).id(), labels.get(i));
        }
        Names names = new Names(label);

        Map<String, BalanceService.Figures> totals = balances.balances(ctx).members().stream()
                .collect(Collectors.toMap(b -> b.member().id().toHexString(), BalanceService.MemberBalance::figures));
        ObjectId custodian =
                ctx.group().fund() == null ? null : ctx.group().fund().custodianMemberId();
        List<ExportData.MemberRow> memberRows = new ArrayList<>();
        for (Member m : roster) {
            BalanceService.Figures t = totals.getOrDefault(m.id().toHexString(), BalanceService.Figures.ZERO);
            memberRows.add(new ExportData.MemberRow(
                    label.get(m.id()),
                    String.valueOf(m.role()),
                    String.valueOf(m.status()),
                    m.id().equals(custodian),
                    m.joinedAt(),
                    t.contributed(),
                    t.paidPersonally(),
                    t.share(),
                    t.settled(),
                    t.net()));
        }

        // Chat, oldest first.
        List<ExportData.ChatRow> chatRows = new ArrayList<>();
        Long beforeSeq = null;
        boolean chatTruncated = false;
        while (true) {
            ChatService.Page page = chat.history(ctx, beforeSeq, ChatService.MAX_PAGE);
            List<ChatMessage> msgs = page.messages();
            for (int i = msgs.size() - 1; i >= 0; i--) {
                ChatMessage m = msgs.get(i);
                chatRows.add(new ExportData.ChatRow(
                        m.seq(),
                        m.createdAt(),
                        m.senderMemberId() == null ? "TripLedger" : names.of(m.senderMemberId()),
                        String.valueOf(m.kind()),
                        m.deleted() ? "(deleted)" : SheetText.cell(m.text()),
                        m.editedAt() != null,
                        m.deleted()));
            }
            if (!page.hasMore() || msgs.isEmpty()) {
                break;
            }
            if (chatRows.size() >= MAX_ROWS) {
                chatTruncated = true;
                break;
            }
            beforeSeq = msgs.get(0).seq();
        }
        java.util.Collections.reverse(chatRows);

        List<ExportData.ContributionRow> contributionRows = contributions.all(ctx).stream()
                .sorted(Comparator.comparing(Contribution::id))
                .map(c -> new ExportData.ContributionRow(
                        c.createdAt(),
                        names.of(c.memberId()),
                        c.amount(),
                        c.method() == null ? "" : String.valueOf(c.method()),
                        c.reference(),
                        String.valueOf(c.status()),
                        names.orBlank(c.confirmedByMemberId()),
                        SheetText.cell(c.closeReason() != null ? c.closeReason() : c.note())))
                .toList();

        List<ExportData.ExpenseRow> expenseRows = expenses.all(ctx).stream()
                .sorted(Comparator.comparing(Expense::expenseDate).thenComparing(Expense::id))
                .map(e -> {
                    Map<String, BigDecimal> paidBy = new LinkedHashMap<>();
                    BigDecimal fund = BigDecimal.ZERO;
                    for (Expense.Source s : e.fundingSources()) {
                        if (s.isFund()) {
                            fund = fund.add(s.amount());
                        } else {
                            paidBy.merge(names.of(s.memberId()), s.amount(), BigDecimal::add);
                        }
                    }
                    Map<String, BigDecimal> shares = new LinkedHashMap<>();
                    for (Expense.Share s : e.splits()) {
                        shares.merge(names.of(s.memberId()), s.amount(), BigDecimal::add);
                    }
                    return new ExportData.ExpenseRow(
                            e.expenseDate(),
                            SheetText.cell(e.description()),
                            e.category() == null ? "" : String.valueOf(e.category()),
                            String.valueOf(e.status()),
                            e.amount(),
                            fund,
                            paidBy,
                            shares,
                            e.splitType() == null ? "" : String.valueOf(e.splitType()),
                            names.orBlank(e.proposedByMemberId()),
                            names.orBlank(e.confirmedByMemberId()),
                            SheetText.cell(e.closeReason()));
                })
                .toList();

        // The fund statement, oldest first, with each movement as a signed change of the balance.
        List<FundTransaction> statement = new ArrayList<>(queries.fundStatement(ctx));
        statement.sort(Comparator.comparing(FundTransaction::occurredAt).thenComparing(FundTransaction::id));
        List<ExportData.FundRow> fundRows = new ArrayList<>();
        BigDecimal previous = BigDecimal.ZERO;
        for (FundTransaction t : statement) {
            fundRows.add(new ExportData.FundRow(
                    t.occurredAt(),
                    t.type(),
                    names.orBlank(t.memberId()),
                    SheetText.cell(t.description()),
                    t.balanceAfter().subtract(previous),
                    t.balanceAfter()));
            previous = t.balanceAfter();
        }

        SettlementPlan plan = settlements.current(ctx);
        List<ExportData.PlanRow> planRows = new ArrayList<>();
        for (SettlementPlan.Step s : plan.steps()) {
            ObjectId doer = s.fromFund() ? plan.custodianMemberId() : s.fromMemberId();
            planRows.add(new ExportData.PlanRow(
                    s.kind(),
                    s.fromFund() ? SheetText.FUND : names.of(s.fromMemberId()),
                    names.of(s.toMemberId()),
                    names.orBlank(doer),
                    s.amount(),
                    SettlementPlan.RETAIN.equals(s.kind()) ? "Kept by the fund holder" : "To pay"));
        }
        for (SettlementPlan.Reserved r : plan.reserved()) {
            planRows.add(new ExportData.PlanRow(
                    "PAYMENT",
                    r.fromMemberId() == null ? SheetText.FUND : names.of(r.fromMemberId()),
                    names.of(r.toMemberId()),
                    names.orBlank(r.fromMemberId() == null ? plan.custodianMemberId() : r.fromMemberId()),
                    r.amount(),
                    "In progress (waiting for confirmation)"));
        }
        boolean complete = plan.steps().stream().allMatch(s -> SettlementPlan.RETAIN.equals(s.kind()))
                && plan.reserved().isEmpty();
        ExportData.Plan planData = new ExportData.Plan(
                plan.planVersion(),
                plan.status(),
                plan.basedOnLedgerSeq(),
                plan.algorithm(),
                plan.publishedAt(),
                complete,
                planRows);

        List<ExportData.PaymentRow> paymentRows = payments.all(ctx).stream()
                .map(p -> new ExportData.PaymentRow(
                        p.createdAt(),
                        p.fromMemberId() == null ? SheetText.FUND : names.of(p.fromMemberId()),
                        names.of(p.toMemberId()),
                        names.orBlank(p.executorMemberId()),
                        p.amount(),
                        p.method() == null ? "" : String.valueOf(p.method()),
                        String.valueOf(p.status()),
                        verification(p, names),
                        p.utr(),
                        p.upiTxnRef(),
                        names.orBlank(p.recordedByMemberId()),
                        names.orBlank(p.confirmedByMemberId()),
                        p.confirmedAt(),
                        SheetText.cell(firstNonBlank(p.disputeReason(), p.closeReason(), p.note()))))
                .toList();

        List<AuditReader.Entry> entries = audit.all(ctx.groupId(), MAX_ROWS + 1);
        boolean auditTruncated = entries.size() > MAX_ROWS;
        List<ExportData.AuditRow> auditRows = entries.stream()
                .limit(MAX_ROWS)
                .map(a -> new ExportData.AuditRow(
                        a.createdAt(),
                        a.actorMemberId() != null
                                ? names.of(a.actorMemberId())
                                : (a.actorType() == null ? "System" : a.actorType()),
                        a.action(),
                        a.entityType() == null ? "" : a.entityType(),
                        SheetText.cell(details(a.details()))))
                .toList();

        BalanceService.ReconciliationReport after = balances.reconciliation(ctx);
        if (after.ledgerSeq() != before.ledgerSeq()) {
            throw new LedgerMoved();
        }
        var f = after.totals();
        ExportData.Totals ledger = new ExportData.Totals(
                f.totalExpenses(),
                f.paidPersonally(),
                f.totalShares(),
                f.fundCollected(),
                f.fundSpent(),
                f.fundBalance(),
                f.totalReceivable(),
                f.totalPayable(),
                after.ok());
        var g = ctx.group();
        return new ExportData(
                new ExportData.Info(
                        g.name(),
                        g.currency(),
                        String.valueOf(g.status()),
                        g.startDate(),
                        g.endDate(),
                        Instant.now(clock),
                        ZoneId.of(config.zone()),
                        requestedBy,
                        after.ledgerSeq(),
                        custodian == null ? "" : names.of(custodian)),
                memberRows,
                chatRows,
                chatTruncated,
                contributionRows,
                expenseRows,
                fundRows,
                planData,
                paymentRows,
                auditRows,
                auditTruncated,
                ledger);
    }

    /** How the payment came to count, in words. The app never verifies a payment by itself. */
    static String verification(SettlementPayment p, Names names) {
        return switch (String.valueOf(p.status())) {
            case "CONFIRMED" -> {
                if (p.confirmedByMemberId() == null) {
                    yield "Confirmed";
                }
                if (p.confirmedByMemberId().equals(p.toMemberId())) {
                    yield "Receiver confirmed";
                }
                yield "Admin confirmed (" + names.of(p.confirmedByMemberId()) + ")";
            }
            case "CLAIMED" -> "Payer says paid; waiting for the receiver";
            case "INITIATED" -> "UPI link opened; not paid yet";
            case "DISPUTED" -> "Receiver disputes; an admin decides";
            case "CANCELLED" -> "Withdrawn";
            case "EXPIRED" -> "UPI link expired unused";
            default -> String.valueOf(p.status());
        };
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return "";
    }

    private static String details(Map<String, Object> details) {
        if (details == null || details.isEmpty()) {
            return "";
        }
        return new TreeMap<>(details)
                .entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining("; "));
    }

    /** Member id → unique label. */
    record Names(Map<ObjectId, String> labels) {
        String of(ObjectId id) {
            if (id == null) {
                return SheetText.FUND;
            }
            return labels.getOrDefault(id, "Former member");
        }

        String orBlank(ObjectId id) {
            return id == null ? "" : of(id);
        }
    }
}
