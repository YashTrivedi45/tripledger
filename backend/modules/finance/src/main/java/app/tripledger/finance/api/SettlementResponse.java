package app.tripledger.finance.api;

import app.tripledger.finance.api.FinanceResponses.MemberRef;
import app.tripledger.finance.application.Roster;
import app.tripledger.finance.application.SettlementPlan;
import app.tripledger.finance.application.SettlementService;
import app.tripledger.group.application.GroupAccessService.MemberContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.bson.types.ObjectId;

/**
 * A settlement plan as the caller may see it (Q11): admins (or everyone, if the group shares all balances) see every
 * step and balance; other members see the steps they pay, receive or carry out as fund holder, their own balance,
 * and the group totals.
 */
public record SettlementResponse(
        String id,
        int planVersion,
        long basedOnLedgerSeq,
        String status,
        String algorithm,
        String currency,
        MemberRef custodian,
        String fundBalance,
        String fundRemaining,
        Totals totals,
        List<StepResponse> steps,
        List<BalanceLine> balances,
        List<ReservedLine> reserved,
        boolean complete,
        boolean seesEverything,
        Instant createdAt,
        Instant publishedAt) {

    public record Totals(String receivable, String payable, String fund) {}

    /**
     * {@code from} null: from the fund. {@code carriedOutBy}: who records the payment (the payer, or the fund holder
     * for fund money). {@code mine}: the caller pays, receives or carries it out.
     */
    public record StepResponse(
            String id,
            String kind,
            MemberRef from,
            MemberRef to,
            String amount,
            MemberRef carriedOutBy,
            boolean mine) {}

    /** {@code ledgerNet}: balance in the ledger; {@code outstanding}: after payments under way. */
    public record BalanceLine(MemberRef member, String ledgerNet, String outstanding) {}

    public record ReservedLine(String paymentId, MemberRef from, MemberRef to, String amount) {}

    static SettlementResponse of(MemberContext ctx, Roster roster, SettlementPlan p) {
        boolean all = SettlementService.seesEverything(ctx);
        ObjectId me = ctx.memberId();
        ObjectId custodian = p.custodianMemberId();
        List<StepResponse> steps = p.steps().stream()
                .filter(s -> all || s.involves(me, custodian))
                .map(s -> new StepResponse(
                        s.id(),
                        s.kind(),
                        MemberRef.of(roster, s.fromMemberId()),
                        MemberRef.of(roster, s.toMemberId()),
                        FinanceResponses.money(s.amount()),
                        MemberRef.of(roster, s.fromFund() ? custodian : s.fromMemberId()),
                        s.involves(me, custodian)))
                .toList();
        List<BalanceLine> balances = roster.all().stream()
                .filter(m -> all || m.id().equals(me))
                .filter(m -> p.ledgerNets().containsKey(m.id().toHexString())
                        || p.outstanding().containsKey(m.id().toHexString())
                        || m.id().equals(me))
                .map(m -> new BalanceLine(
                        MemberRef.of(m),
                        FinanceResponses.money(p.ledgerNets().getOrDefault(m.id().toHexString(), BigDecimal.ZERO)),
                        FinanceResponses.money(p.outstanding().getOrDefault(m.id().toHexString(), BigDecimal.ZERO))))
                .toList();
        List<ReservedLine> reserved = p.reserved().stream()
                .filter(r -> all
                        || me.equals(r.toMemberId())
                        || me.equals(r.fromMemberId())
                        || (r.fromMemberId() == null && me.equals(custodian)))
                .map(r -> new ReservedLine(
                        r.paymentId().toHexString(),
                        MemberRef.of(roster, r.fromMemberId()),
                        MemberRef.of(roster, r.toMemberId()),
                        FinanceResponses.money(r.amount())))
                .toList();
        return new SettlementResponse(
                p.id().toHexString(),
                p.planVersion(),
                p.basedOnLedgerSeq(),
                p.status(),
                p.algorithm(),
                ctx.group().currency(),
                MemberRef.of(roster, custodian),
                FinanceResponses.money(p.fundBalance()),
                FinanceResponses.money(p.fundRemaining()),
                new Totals(
                        FinanceResponses.money(p.totalReceivable()),
                        FinanceResponses.money(p.totalPayable()),
                        FinanceResponses.money(p.fundBalance())),
                steps,
                balances,
                reserved,
                p.steps().isEmpty(),
                all,
                p.createdAt(),
                p.publishedAt());
    }
}
