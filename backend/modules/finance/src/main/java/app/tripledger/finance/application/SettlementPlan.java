package app.tripledger.finance.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.bson.types.ObjectId;

/**
 * One version of a group's settlement plan, computed from the ledger at {@code basedOnLedgerSeq} with the payments
 * that were under way at the time ({@code reserved}). Immutable apart from its status: a later ledger change creates
 * the next version and supersedes this one.
 *
 * @param ledgerNets members' balances in the ledger at that sequence (positive: is owed money)
 * @param outstanding the same after payments under way
 */
public record SettlementPlan(
        ObjectId id,
        ObjectId groupId,
        int planVersion,
        long basedOnLedgerSeq,
        String status,
        Map<String, BigDecimal> ledgerNets,
        Map<String, BigDecimal> outstanding,
        BigDecimal fundBalance,
        BigDecimal fundRemaining,
        ObjectId custodianMemberId,
        List<Step> steps,
        List<Reserved> reserved,
        BigDecimal totalReceivable,
        BigDecimal totalPayable,
        String algorithm,
        Instant createdAt,
        Instant publishedAt,
        ObjectId publishedByMemberId) {

    public static final String PROVISIONAL = "PROVISIONAL";
    public static final String PUBLISHED = "PUBLISHED";
    public static final String SUPERSEDED = "SUPERSEDED";
    /** Nothing left to pay. */
    public static final String COMPLETED = "COMPLETED";

    /** RETAIN: the fund holder keeps this much of the fund's cash; FUND_PAYOUT: paid out of the fund; TRANSFER. */
    public static final String RETAIN = "RETAIN";

    public static final String FUND_PAYOUT = "FUND_PAYOUT";
    public static final String TRANSFER = "TRANSFER";

    /**
     * One thing to do. {@code fromMemberId} null: from the fund (carried out by the fund holder). {@code id} is
     * stable within the plan ("1", "2", …) and is what payments refer to.
     */
    public record Step(String id, String kind, ObjectId fromMemberId, ObjectId toMemberId, BigDecimal amount) {

        public boolean fromFund() {
            return fromMemberId == null;
        }

        /** Whether {@code memberId} pays, receives or (for fund money) carries this out as the fund holder. */
        public boolean involves(ObjectId memberId, ObjectId custodian) {
            return memberId.equals(toMemberId)
                    || memberId.equals(fromMemberId)
                    || (fromMemberId == null && memberId.equals(custodian));
        }
    }

    /** A payment under way when the plan was made, already taken into account. */
    public record Reserved(ObjectId paymentId, ObjectId fromMemberId, ObjectId toMemberId, BigDecimal amount) {}

    public boolean isOpen() {
        return PROVISIONAL.equals(status) || PUBLISHED.equals(status);
    }

    public java.util.Optional<Step> step(String stepId) {
        return steps.stream().filter(s -> s.id().equals(stepId)).findFirst();
    }
}
