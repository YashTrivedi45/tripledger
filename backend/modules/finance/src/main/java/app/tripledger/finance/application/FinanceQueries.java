package app.tripledger.finance.application;

import app.tripledger.finance.domain.Amounts;
import app.tripledger.finance.domain.ContributionStatus;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import app.tripledger.group.application.GroupService;
import app.tripledger.group.application.Member;
import app.tripledger.group.application.MemberService;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bson.types.ObjectId;

/** Read models: the fund overview and statement, and what is waiting for whom. */
@ApplicationScoped
public class FinanceQueries {

    private final ExpenseRepository expenses;
    private final ContributionRepository contributions;
    private final LedgerRepository ledger;
    private final MemberService members;

    FinanceQueries(
            ExpenseRepository expenses,
            ContributionRepository contributions,
            LedgerRepository ledger,
            MemberService members) {
        this.expenses = expenses;
        this.contributions = contributions;
        this.ledger = ledger;
        this.members = members;
    }

    public record MemberFund(Member member, BigDecimal contributed, BigDecimal pending, BigDecimal remaining) {}

    public record FundOverview(
            boolean enabled,
            Member custodian,
            BigDecimal targetPerMember,
            BigDecimal expected,
            BigDecimal collected,
            BigDecimal spent,
            BigDecimal balance,
            BigDecimal pending,
            List<MemberFund> perMember) {}

    public FundOverview fund(MemberContext ctx) {
        Roster roster = new Roster(members.roster(ctx));
        Map<ObjectId, BigDecimal> confirmed = new HashMap<>();
        Map<ObjectId, BigDecimal> pending = new HashMap<>();
        for (Contribution c : contributions.list(ctx.groupId(), null, 100_000)) {
            if (c.status() == ContributionStatus.CONFIRMED) {
                confirmed.merge(c.memberId(), c.amount(), BigDecimal::add);
            } else if (c.status() == ContributionStatus.PROPOSED) {
                pending.merge(c.memberId(), c.amount(), BigDecimal::add);
            }
        }
        BigDecimal target = ctx.group().fund().targetPerMember();
        List<MemberFund> per = new ArrayList<>();
        for (Member m : roster.all()) {
            BigDecimal got = confirmed.getOrDefault(m.id(), Amounts.ZERO);
            if (m.isRemoved() && got.signum() == 0) {
                continue;
            }
            BigDecimal remaining =
                    target == null ? Amounts.ZERO : target.subtract(got).max(Amounts.ZERO);
            per.add(new MemberFund(
                    m, Amounts.of(got), Amounts.of(pending.getOrDefault(m.id(), Amounts.ZERO)), Amounts.of(remaining)));
        }
        BigDecimal collected = Amounts.sum(confirmed.values());
        BigDecimal balance = ledger.projection(ctx.groupId())
                .map(LedgerRepository.Projection::fund)
                .orElse(Amounts.ZERO);
        BigDecimal expected = target == null
                ? Amounts.ZERO
                : Amounts.of(target.multiply(BigDecimal.valueOf(roster.active().size())));
        return new FundOverview(
                ctx.group().fund().enabled(),
                roster.find(ctx.group().fund().custodianMemberId()).orElse(null),
                target,
                expected,
                Amounts.of(collected),
                Amounts.of(collected.subtract(balance)),
                Amounts.of(balance),
                Amounts.sum(pending.values()),
                per);
    }

    public List<FundTransaction> fundStatement(MemberContext ctx) {
        return ledger.fundStatement(ctx.groupId());
    }

    public record Pending(List<Expense> expenses, List<Contribution> contributions) {}

    /** Everything waiting for confirmation in the group. */
    public Pending pending(MemberContext ctx) {
        return new Pending(expenses.listProposed(ctx.groupId()), contributions.listProposed(ctx.groupId()));
    }

    /** How many pending items the member in {@code view} could confirm. */
    public int awaitingCount(GroupService.GroupView view) {
        Awaiting a = awaiting(new MemberContext(view.group(), view.me()));
        return a.expenses() + a.contributions();
    }

    /** What waits for this member to confirm: expenses they may confirm, and contributions (fund holder / admin). */
    public record Awaiting(int expenses, int contributions) {}

    public Awaiting awaiting(MemberContext ctx) {
        int e = 0;
        if (expenses.countProposed(ctx.groupId()) > 0) {
            e = (int) expenses.listProposed(ctx.groupId()).stream()
                    .filter(x -> FinancePolicy.canConfirmExpense(ctx, x.fundingSources()))
                    .count();
        }
        int c = FinancePolicy.canConfirmContribution(ctx)
                ? contributions.listProposed(ctx.groupId()).size()
                : 0;
        return new Awaiting(e, c);
    }
}
