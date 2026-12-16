package app.tripledger.export.application;

import app.tripledger.finance.application.BalanceService;
import app.tripledger.finance.application.Expense;
import app.tripledger.finance.application.ExpenseService;
import app.tripledger.finance.application.FinanceQueries;
import app.tripledger.finance.application.SettlementPlan;
import app.tripledger.finance.application.SettlementService;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.group.application.GroupService;
import app.tripledger.notification.application.NotificationService;
import app.tripledger.payment.application.SettlementPayment;
import app.tripledger.payment.application.SettlementPaymentService;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.bson.types.ObjectId;

/**
 * Read-only overviews: the home screen across all my trips, a trip's dashboard, and the admin's overview. Every
 * figure comes from the ledger or the registers; nothing here writes money.
 */
@ApplicationScoped
public class DashboardService {

    private final GroupService groups;
    private final BalanceService balances;
    private final FinanceQueries queries;
    private final ExpenseService expenses;
    private final SettlementService settlements;
    private final SettlementPaymentService payments;
    private final NotificationService notifications;
    private final ExportJobRepository exports;

    DashboardService(
            GroupService groups,
            BalanceService balances,
            FinanceQueries queries,
            ExpenseService expenses,
            SettlementService settlements,
            SettlementPaymentService payments,
            NotificationService notifications,
            ExportJobRepository exports) {
        this.groups = groups;
        this.balances = balances;
        this.queries = queries;
        this.expenses = expenses;
        this.settlements = settlements;
        this.payments = payments;
        this.notifications = notifications;
        this.exports = exports;
    }

    // ---- home ------------------------------------------------------------------------------------------------------

    public record GroupLine(GroupService.GroupView view, BigDecimal net, int toConfirm, int paymentsToConfirm) {}

    /** Per currency: what others owe me in total and what I owe, by ledger balance. */
    public record CurrencyTotal(String currency, BigDecimal toReceive, BigDecimal toPay) {}

    public record Home(List<GroupLine> groups, List<CurrencyTotal> totals, int pendingActions, long unread) {}

    public Home home(ObjectId userId) {
        List<GroupLine> lines = new ArrayList<>();
        Map<String, BigDecimal[]> byCurrency = new TreeMap<>();
        int pending = 0;
        for (BalanceService.GroupSummary s : balances.mySummary(userId, queries)) {
            var view = s.view();
            int paymentsToConfirm = 0;
            if (!"ARCHIVED".equals(String.valueOf(view.group().status()))) {
                paymentsToConfirm = (int)
                        payments.list(new MemberContext(view.group(), view.me()), "CLAIMED,DISPUTED", null).stream()
                                .filter(SettlementPaymentService.View::canConfirm)
                                .count();
            }
            lines.add(new GroupLine(view, s.net(), s.awaitingMe(), paymentsToConfirm));
            pending += s.awaitingMe() + paymentsToConfirm;
            BigDecimal[] t = byCurrency.computeIfAbsent(
                    view.group().currency(), k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
            if (s.net().signum() > 0) {
                t[0] = t[0].add(s.net());
            } else {
                t[1] = t[1].add(s.net().negate());
            }
        }
        List<CurrencyTotal> totals = new ArrayList<>();
        byCurrency.forEach((cur, t) -> totals.add(new CurrencyTotal(cur, t[0], t[1])));
        return new Home(lines, totals, pending, notifications.unread(userId));
    }

    // ---- a group ---------------------------------------------------------------------------------------------------

    public record CategoryTotal(String category, BigDecimal amount, int count) {}

    public record Spending(
            BigDecimal total, int count, BigDecimal myShare, BigDecimal paidFromFund, List<CategoryTotal> byCategory) {}

    public record Fund(
            boolean enabled,
            BigDecimal balance,
            BigDecimal collected,
            BigDecimal spent,
            BigDecimal expected,
            BigDecimal myContributed,
            BigDecimal myRemaining) {}

    /**
     * What waits for me. {@code toPay} / {@code toReceive}: the open steps of the current plan I carry out or
     * receive.
     */
    public record Actions(
            int expensesToConfirm,
            int contributionsToConfirm,
            int paymentsToConfirm,
            int paymentsToMake,
            BigDecimal toPay,
            BigDecimal toReceive) {}

    public record Settlement(String status, int planVersion, boolean complete) {}

    public record AdminOverview(
            BalanceService.ReconciliationReport reconciliation,
            int proposedExpenses,
            int proposedContributions,
            int paymentsInProgress,
            int paymentsDisputed,
            ExportJob lastExport) {}

    public record GroupDashboard(
            MemberContext ctx,
            BalanceService.Figures me,
            Spending spending,
            Fund fund,
            Actions actions,
            Settlement settlement,
            AdminOverview admin) {}

    public GroupDashboard group(MemberContext ctx) {
        BalanceService.Figures me = balances.mine(ctx).figures();

        List<Expense> confirmed = expenses.all(ctx).stream()
                .filter(e -> "CONFIRMED".equals(String.valueOf(e.status())))
                .toList();
        Map<String, BigDecimal[]> cats = new TreeMap<>();
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal myShare = BigDecimal.ZERO;
        BigDecimal fromFund = BigDecimal.ZERO;
        for (Expense e : confirmed) {
            total = total.add(e.amount());
            String cat = e.category() == null ? "OTHER" : String.valueOf(e.category());
            BigDecimal[] c = cats.computeIfAbsent(cat, k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
            c[0] = c[0].add(e.amount());
            c[1] = c[1].add(BigDecimal.ONE);
            for (Expense.Share s : e.splits()) {
                if (s.memberId().equals(ctx.memberId())) {
                    myShare = myShare.add(s.amount());
                }
            }
            for (Expense.Source s : e.fundingSources()) {
                if (s.isFund()) {
                    fromFund = fromFund.add(s.amount());
                }
            }
        }
        List<CategoryTotal> byCategory = new ArrayList<>();
        cats.forEach((k, v) -> byCategory.add(new CategoryTotal(k, v[0], v[1].intValue())));
        byCategory.sort(Comparator.comparing(CategoryTotal::amount).reversed());
        Spending spending = new Spending(total, confirmed.size(), myShare, fromFund, byCategory);

        FinanceQueries.FundOverview f = queries.fund(ctx);
        var mine = f.perMember().stream()
                .filter(m -> m.member().id().equals(ctx.memberId()))
                .findFirst();
        Fund fund = new Fund(
                f.enabled(),
                f.balance(),
                f.collected(),
                f.spent(),
                f.expected(),
                mine.map(FinanceQueries.MemberFund::contributed).orElse(BigDecimal.ZERO),
                mine.map(FinanceQueries.MemberFund::remaining).orElse(BigDecimal.ZERO));

        FinanceQueries.Awaiting awaiting = queries.awaiting(ctx);
        List<SettlementPaymentService.View> open = payments.list(ctx, "INITIATED,CLAIMED,DISPUTED", null);
        int paymentsToConfirm = (int)
                open.stream().filter(SettlementPaymentService.View::canConfirm).count();

        SettlementPlan plan = settlements.current(ctx);
        int toMake = 0;
        BigDecimal toPay = BigDecimal.ZERO;
        BigDecimal toReceive = BigDecimal.ZERO;
        for (SettlementPlan.Step s : plan.steps()) {
            if (SettlementPlan.RETAIN.equals(s.kind())) {
                continue;
            }
            ObjectId doer = s.fromFund() ? plan.custodianMemberId() : s.fromMemberId();
            if (ctx.memberId().equals(doer)) {
                toMake++;
                toPay = toPay.add(s.amount());
            }
            if (ctx.memberId().equals(s.toMemberId())) {
                toReceive = toReceive.add(s.amount());
            }
        }
        boolean complete = plan.steps().stream().allMatch(s -> SettlementPlan.RETAIN.equals(s.kind()))
                && plan.reserved().isEmpty();
        Actions actions =
                new Actions(awaiting.expenses(), awaiting.contributions(), paymentsToConfirm, toMake, toPay, toReceive);

        AdminOverview admin = null;
        if (ctx.isAdmin()) {
            var pending = queries.pending(ctx);
            List<SettlementPayment> all =
                    open.stream().map(SettlementPaymentService.View::payment).toList();
            admin = new AdminOverview(
                    balances.reconciliation(ctx),
                    pending.expenses().size(),
                    pending.contributions().size(),
                    (int) all.stream()
                            .filter(p -> !"DISPUTED".equals(String.valueOf(p.status())))
                            .count(),
                    (int) all.stream()
                            .filter(p -> "DISPUTED".equals(String.valueOf(p.status())))
                            .count(),
                    exports.list(ctx.groupId(), 1).stream().findFirst().orElse(null));
        }
        return new GroupDashboard(
                ctx, me, spending, fund, actions, new Settlement(plan.status(), plan.planVersion(), complete), admin);
    }
}
