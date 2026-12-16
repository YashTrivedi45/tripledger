package app.tripledger.finance.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Who pays whom to bring every balance to zero (docs/ARCHITECTURE.md §4.7, algorithm GREEDY_FUND_FIRST_V1).
 *
 * <ol>
 *   <li>Payments already under way (recorded but not yet confirmed) are treated as done, so nobody is asked to pay
 *       the same money twice.
 *   <li>The fund holder keeps what the group owes them out of the fund's cash (no transfer).
 *   <li>The rest of the fund's cash is paid out first, largest creditor first.
 *   <li>Then the largest debtor pays the largest creditor, repeatedly.
 * </ol>
 *
 * Ties are broken by join order, so the same ledger always gives the same plan. At most (non-zero nodes − 1)
 * transfers. Pure function: no clock, no randomness.
 */
public final class SettlementOptimizer {

    public static final String ALGORITHM = "GREEDY_FUND_FIRST_V1";

    private SettlementOptimizer() {}

    /** A payment under way: {@code fromMemberId} null means a payout from the fund. */
    public record InFlight(String fromMemberId, String toMemberId, BigDecimal amount) {
        public InFlight {
            Objects.requireNonNull(toMemberId, "toMemberId");
            amount = Amounts.positive(amount, "amount");
        }
    }

    /** {@code fromMemberId} null: paid out of the fund (by the fund holder). */
    public record Instruction(int number, String fromMemberId, String toMemberId, BigDecimal amount) {

        public boolean fromFund() {
            return fromMemberId == null;
        }
    }

    public record Retained(String memberId, BigDecimal amount) {}

    /**
     * @param outstanding each member's balance after payments under way (positive: is owed money)
     * @param fundRemaining the fund's cash after payouts under way
     */
    public record Plan(
            Map<String, BigDecimal> outstanding,
            BigDecimal fundRemaining,
            List<Retained> retained,
            List<Instruction> instructions) {

        public boolean isSettled() {
            return retained.isEmpty() && instructions.isEmpty();
        }
    }

    /**
     * @param nets every member's ledger net (positive: is owed money); must sum to {@code fundBalance}
     * @param joinOrder member ids in join order (members missing from it sort last, by id)
     * @param custodianId the fund holder, or null when there is no fund
     */
    public static Plan plan(
            Map<String, BigDecimal> nets,
            BigDecimal fundBalance,
            String custodianId,
            List<String> joinOrder,
            Collection<InFlight> inFlight) {
        Map<String, BigDecimal> bal = new LinkedHashMap<>();
        nets.forEach((id, v) -> bal.put(id, Amounts.of(v)));
        BigDecimal fund = Amounts.of(fundBalance == null ? BigDecimal.ZERO : fundBalance);
        if (Amounts.sum(bal.values()).compareTo(fund) != 0) {
            throw new FinanceRuleException(
                    "unbalanced", "ledger", "Member balances do not add up to the fund balance; reconcile first");
        }

        for (InFlight p : inFlight) {
            if (p.fromMemberId() == null) {
                fund = fund.subtract(p.amount());
            } else {
                bal.merge(p.fromMemberId(), p.amount(), BigDecimal::add);
            }
            bal.merge(p.toMemberId(), p.amount().negate(), BigDecimal::add);
        }
        Map<String, BigDecimal> outstanding = new LinkedHashMap<>(bal);
        BigDecimal fundRemaining = fund;

        Map<String, Integer> rank = new HashMap<>();
        for (int i = 0; i < joinOrder.size(); i++) {
            rank.putIfAbsent(joinOrder.get(i), i);
        }
        Comparator<String> byJoin = Comparator.<String>comparingInt(id -> rank.getOrDefault(id, Integer.MAX_VALUE))
                .thenComparing(Comparator.naturalOrder());

        List<Retained> retained = new ArrayList<>();
        List<Instruction> out = new ArrayList<>();

        // The fund holder keeps their own credit out of the cash they already hold.
        if (custodianId != null && fund.signum() > 0) {
            BigDecimal credit = bal.getOrDefault(custodianId, Amounts.ZERO);
            if (credit.signum() > 0) {
                BigDecimal keep = credit.min(fund);
                retained.add(new Retained(custodianId, keep));
                bal.put(custodianId, credit.subtract(keep));
                fund = fund.subtract(keep);
            }
        }

        // Fund payouts first, largest creditor first.
        while (fund.signum() > 0) {
            String creditor = largest(bal, 1, byJoin);
            if (creditor == null) {
                // Only possible when payments under way overshoot what is owed; nothing more to pay out now.
                break;
            }
            BigDecimal amount = bal.get(creditor).min(fund);
            out.add(new Instruction(out.size() + 1, null, creditor, amount));
            bal.put(creditor, bal.get(creditor).subtract(amount));
            fund = fund.subtract(amount);
        }

        // Member to member: largest debtor pays largest creditor.
        while (true) {
            String debtor = largest(bal, -1, byJoin);
            String creditor = largest(bal, 1, byJoin);
            if (debtor == null || creditor == null) {
                break;
            }
            BigDecimal amount = bal.get(debtor).negate().min(bal.get(creditor));
            out.add(new Instruction(out.size() + 1, debtor, creditor, amount));
            bal.put(debtor, bal.get(debtor).add(amount));
            bal.put(creditor, bal.get(creditor).subtract(amount));
        }
        return new Plan(outstanding, fundRemaining, List.copyOf(retained), List.copyOf(out));
    }

    /** The member with the largest credit (sign 1) or debt (sign −1), ties by join order; null if none. */
    private static String largest(Map<String, BigDecimal> bal, int sign, Comparator<String> byJoin) {
        String best = null;
        BigDecimal bestAmount = null;
        List<String> ids = new ArrayList<>(bal.keySet());
        ids.sort(byJoin);
        for (String id : ids) {
            BigDecimal v = bal.get(id);
            if (v.signum() != sign) {
                continue;
            }
            BigDecimal size = v.abs();
            if (bestAmount == null || size.compareTo(bestAmount) > 0) {
                best = id;
                bestAmount = size;
            }
        }
        return best;
    }
}
