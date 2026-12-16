package app.tripledger.finance.application;

import java.math.BigDecimal;
import java.time.Instant;
import org.bson.types.ObjectId;

/** One line of the fund statement: cash in (+) or out (−) and the balance after it. */
public record FundTransaction(
        ObjectId id,
        ObjectId groupId,
        String type,
        BigDecimal amount,
        BigDecimal balanceAfter,
        ObjectId memberId,
        PostedJournal.SourceRef source,
        ObjectId journalId,
        ObjectId custodianMemberId,
        String description,
        Instant occurredAt) {

    public static final String CONTRIBUTION = "CONTRIBUTION";
    public static final String EXPENSE = "EXPENSE";
    public static final String REVERSAL = "REVERSAL";
    /** Settlement: the fund holder paid a member out of the fund (or kept their own share). */
    public static final String PAYOUT = "PAYOUT";
}
