package app.tripledger.finance.application;

import app.tripledger.finance.domain.Amounts;
import app.tripledger.finance.domain.ContributionStatus;
import app.tripledger.finance.domain.ExpenseStatus;
import app.tripledger.finance.domain.Journal;
import app.tripledger.finance.domain.MemberTotals;
import app.tripledger.finance.domain.Reconciliation;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.group.application.GroupService;
import app.tripledger.group.application.Member;
import app.tripledger.group.application.MemberService;
import app.tripledger.platform.error.ApiException;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bson.types.ObjectId;

/** Balances, the fund, reconciliation: all projections of the ledger (docs/ARCHITECTURE.md §4). */
@ApplicationScoped
public class BalanceService {

    private final LedgerRepository ledger;
    private final ExpenseRepository expenses;
    private final ContributionRepository contributions;
    private final MemberService members;
    private final GroupService groups;

    BalanceService(
            LedgerRepository ledger,
            ExpenseRepository expenses,
            ContributionRepository contributions,
            MemberService members,
            GroupService groups) {
        this.ledger = ledger;
        this.expenses = expenses;
        this.contributions = contributions;
        this.members = members;
        this.groups = groups;
    }

    public record MemberBalance(Member member, MemberTotals totals) {

        /** The same figures without the domain type, for other modules. */
        public Figures figures() {
            return new Figures(
                    totals.paidPersonally(), totals.contributed(), totals.share(), totals.settled(), totals.net());
        }
    }

    /** A member's position: {@code net = paid + contributed + settled − share} (settled: paid out − received). */
    public record Figures(
            BigDecimal paidPersonally, BigDecimal contributed, BigDecimal share, BigDecimal settled, BigDecimal net) {

        public static final Figures ZERO = new Figures(
                BigDecimal.ZERO.setScale(2),
                BigDecimal.ZERO.setScale(2),
                BigDecimal.ZERO.setScale(2),
                BigDecimal.ZERO.setScale(2),
                BigDecimal.ZERO.setScale(2));
    }

    /** The §4.4 reconciliation figures, for other modules. */
    public record Totals(
            BigDecimal totalExpenses,
            BigDecimal paidPersonally,
            BigDecimal totalShares,
            BigDecimal fundCollected,
            BigDecimal fundSpent,
            BigDecimal fundBalance,
            BigDecimal totalReceivable,
            BigDecimal totalPayable) {}

    public record GroupBalances(
            List<MemberBalance> members,
            boolean complete,
            BigDecimal fundBalance,
            long ledgerSeq,
            Reconciliation totals) {}

    /** Every member's position. Members see only their own row unless they are admin or the group shares all (Q11). */
    public GroupBalances balances(MemberContext ctx) {
        List<PostedJournal> journals = ledger.all(ctx.groupId());
        List<Journal> js = journals.stream().map(PostedJournal::journal).toList();
        Map<String, MemberTotals> totals = MemberTotals.of(js);
        boolean all = ctx.isAdmin() || ctx.group().settings().membersSeeAllBalances();
        List<MemberBalance> rows = new ArrayList<>();
        for (Member m : new Roster(members.roster(ctx)).all()) {
            MemberTotals t = totals.getOrDefault(m.id().toHexString(), MemberTotals.zero());
            boolean relevant = !m.isRemoved() || t.net().signum() != 0;
            if (relevant && (all || m.id().equals(ctx.memberId()))) {
                rows.add(new MemberBalance(m, t));
            }
        }
        Reconciliation r = Reconciliation.of(js);
        long seq = journals.isEmpty() ? 0 : journals.get(journals.size() - 1).seq();
        return new GroupBalances(rows, all, r.fundBalance(), seq, r);
    }

    public MemberBalance mine(MemberContext ctx) {
        Map<String, MemberTotals> totals = MemberTotals.of(
                ledger.all(ctx.groupId()).stream().map(PostedJournal::journal).toList());
        return new MemberBalance(
                ctx.member(), totals.getOrDefault(ctx.memberId().toHexString(), MemberTotals.zero()));
    }

    public record ReconciliationReport(
            Reconciliation figures,
            BigDecimal registerExpenses,
            BigDecimal registerContributions,
            BigDecimal projectedFund,
            boolean projectionMatches,
            boolean ok,
            long ledgerSeq) {

        public Totals totals() {
            return new Totals(
                    figures.totalExpenses(),
                    figures.totalPaidPersonally(),
                    figures.totalShares(),
                    figures.fundCollected(),
                    figures.fundSpent(),
                    figures.fundBalance(),
                    figures.totalReceivable(),
                    figures.totalPayable());
        }
    }

    /**
     * Admin check that every way of adding things up agrees: journals among themselves (§4.4), journals vs the
     * expense and contribution registers, and journals vs the cached balances.
     */
    public ReconciliationReport reconciliation(MemberContext ctx) {
        if (!ctx.isAdmin()) {
            throw ApiException.forbidden("Only group admins can see the reconciliation");
        }
        List<PostedJournal> journals = ledger.all(ctx.groupId());
        Reconciliation r =
                Reconciliation.of(journals.stream().map(PostedJournal::journal).toList());
        BigDecimal registerExpenses = Amounts.sum(expenses
                .list(
                        ctx.groupId(),
                        new ExpenseRepository.Filter(List.of(ExpenseStatus.CONFIRMED), null, null, null, null),
                        100_000)
                .stream()
                .map(Expense::amount)
                .toList());
        BigDecimal registerContributions = Amounts.sum(contributions.list(ctx.groupId(), null, 100_000).stream()
                .filter(c -> c.status() == ContributionStatus.CONFIRMED)
                .map(Contribution::amount)
                .toList());
        var projection = ledger.projection(ctx.groupId()).orElse(null);
        Map<String, MemberTotals> totals =
                MemberTotals.of(journals.stream().map(PostedJournal::journal).toList());
        boolean projectionMatches = projection == null
                ? journals.isEmpty()
                : projection.fund().compareTo(r.fundBalance()) == 0
                        && totals.entrySet().stream()
                                .allMatch(e -> e.getValue()
                                                .net()
                                                .compareTo(projection.members().getOrDefault(e.getKey(), Amounts.ZERO))
                                        == 0);
        boolean ok = r.ok()
                && registerExpenses.compareTo(r.totalExpenses()) == 0
                && registerContributions.compareTo(r.fundCollected()) == 0
                && projectionMatches;
        long seq = journals.isEmpty() ? 0 : journals.get(journals.size() - 1).seq();
        return new ReconciliationReport(
                r,
                registerExpenses,
                registerContributions,
                projection == null ? Amounts.ZERO : projection.fund(),
                projectionMatches,
                ok,
                seq);
    }

    public List<PostedJournal> ledger(MemberContext ctx, long afterSeq, int limit) {
        if (!ctx.isAdmin()) {
            throw ApiException.forbidden("Only group admins can see the ledger");
        }
        return ledger.page(ctx.groupId(), afterSeq, Math.min(Math.max(limit, 1), 200));
    }

    public record GroupSummary(GroupService.GroupView view, BigDecimal net, int awaitingMe) {}

    /** For the Expenses tab: my net balance in each of my groups, and how many items wait for my confirmation. */
    public List<GroupSummary> mySummary(ObjectId userId, FinanceQueries queries) {
        List<GroupService.GroupView> views = groups.listMine(userId);
        Map<ObjectId, LedgerRepository.Projection> projections =
                ledger.projections(views.stream().map(v -> v.group().id()).toList());
        List<GroupSummary> out = new ArrayList<>();
        for (GroupService.GroupView v : views) {
            var p = projections.get(v.group().id());
            BigDecimal net = p == null
                    ? Amounts.ZERO
                    : p.members().getOrDefault(v.me().id().toHexString(), Amounts.ZERO);
            out.add(new GroupSummary(v, net, queries.awaitingCount(v)));
        }
        return out;
    }
}
