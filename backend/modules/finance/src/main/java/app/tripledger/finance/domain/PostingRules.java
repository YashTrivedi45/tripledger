package app.tripledger.finance.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Turns confirmed financial events into journals (docs/ARCHITECTURE.md §4.3). */
public final class PostingRules {

    private PostingRules() {}

    /**
     * An expense: each funding source is credited what it paid, each participant is debited their share. Works for
     * personal, fund and split-source (part fund, part personal) expenses alike.
     */
    public static Journal expense(List<FundingSource> sources, Map<String, BigDecimal> shares) {
        if (sources == null || sources.isEmpty()) {
            throw new FinanceRuleException("payer-required", "fundingSources", "Say who paid");
        }
        Set<Account> seen = new HashSet<>();
        List<JournalLine> lines = new ArrayList<>();
        for (FundingSource s : sources) {
            if (!seen.add(s.payer())) {
                throw new FinanceRuleException("duplicate-payer", "fundingSources", "Each payer can appear only once");
            }
            lines.add(JournalLine.credit(s.payer(), Amounts.positive(s.amount(), "fundingSources")));
        }
        BigDecimal paid =
                Amounts.sum(sources.stream().map(FundingSource::amount).toList());
        BigDecimal shared = Amounts.sum(shares.values());
        if (paid.compareTo(shared) != 0) {
            throw new FinanceRuleException(
                    "funding-mismatch",
                    "fundingSources",
                    "Payments add up to " + paid.toPlainString() + " but the expense is " + shared.toPlainString());
        }
        shares.forEach((memberId, share) -> {
            if (share.signum() > 0) {
                lines.add(JournalLine.debit(Account.member(memberId), share));
            }
        });
        boolean fromFund = sources.stream().anyMatch(s -> s.payer().isFund());
        return new Journal(fromFund ? JournalType.FUND_EXPENSE : JournalType.PERSONAL_EXPENSE, lines);
    }

    /** Money a member handed to the custodian for the common fund. It is not an expense and has no shares. */
    public static Journal contribution(String memberId, BigDecimal amount) {
        BigDecimal a = Amounts.positive(amount, "amount");
        return new Journal(
                JournalType.CONTRIBUTION,
                List.of(JournalLine.debit(Account.FUND, a), JournalLine.credit(Account.member(memberId), a)));
    }

    /** Member {@code from} paid member {@code to} directly (settlement). */
    public static Journal settlementPayment(String from, String to, BigDecimal amount) {
        if (from.equals(to)) {
            throw new FinanceRuleException("same-member", "toMemberId", "Payer and receiver must differ");
        }
        BigDecimal a = Amounts.positive(amount, "amount");
        return new Journal(
                JournalType.SETTLEMENT_PAYMENT,
                List.of(JournalLine.credit(Account.member(from), a), JournalLine.debit(Account.member(to), a)));
    }

    /** The custodian paid a member out of the fund (settlement payout or refund of leftover cash). */
    public static Journal fundPayout(String to, BigDecimal amount) {
        BigDecimal a = Amounts.positive(amount, "amount");
        return new Journal(
                JournalType.FUND_PAYOUT,
                List.of(JournalLine.credit(Account.FUND, a), JournalLine.debit(Account.member(to), a)));
    }
}
