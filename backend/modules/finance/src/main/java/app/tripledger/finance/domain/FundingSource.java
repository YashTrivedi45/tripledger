package app.tripledger.finance.domain;

import java.math.BigDecimal;

/** Who paid (part of) an expense: a member out of pocket, or the common fund. */
public record FundingSource(Account payer, BigDecimal amount) {

    public static FundingSource member(String memberId, BigDecimal amount) {
        return new FundingSource(Account.member(memberId), amount);
    }

    public static FundingSource fund(BigDecimal amount) {
        return new FundingSource(Account.FUND, amount);
    }
}
