package app.tripledger.finance.domain;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What each member paid, contributed, owes as shares and received, derived from journals (reversals subtract).
 * {@code net = paid + contributed + paidToOthers − share − received}, which equals the member's ledger balance.
 */
public record MemberTotals(
        BigDecimal paidPersonally, BigDecimal contributed, BigDecimal share, BigDecimal settled, BigDecimal net) {

    public static Map<String, MemberTotals> of(Collection<Journal> journals) {
        Map<String, BigDecimal[]> acc = new LinkedHashMap<>();
        for (Journal j : journals) {
            BigDecimal sign = BigDecimal.valueOf(j.sign());
            for (JournalLine l : j.lines()) {
                if (l.account().isFund()) {
                    continue;
                }
                BigDecimal[] t = acc.computeIfAbsent(l.account().memberId(), k ->
                        new BigDecimal[] {Amounts.ZERO, Amounts.ZERO, Amounts.ZERO, Amounts.ZERO, Amounts.ZERO});
                BigDecimal dr = j.type() == JournalType.REVERSAL ? l.credit() : l.debit();
                BigDecimal cr = j.type() == JournalType.REVERSAL ? l.debit() : l.credit();
                switch (j.effectiveType()) {
                    case PERSONAL_EXPENSE, FUND_EXPENSE -> {
                        t[0] = t[0].add(sign.multiply(cr));
                        t[2] = t[2].add(sign.multiply(dr));
                    }
                    case CONTRIBUTION -> t[1] = t[1].add(sign.multiply(cr));
                    default -> t[3] = t[3].add(sign.multiply(cr.subtract(dr)));
                }
                t[4] = t[4].add(l.credit()).subtract(l.debit());
            }
        }
        Map<String, MemberTotals> out = new LinkedHashMap<>();
        acc.forEach((k, t) -> out.put(
                k,
                new MemberTotals(
                        Amounts.of(t[0]), Amounts.of(t[1]), Amounts.of(t[2]), Amounts.of(t[3]), Amounts.of(t[4]))));
        return out;
    }

    public static MemberTotals zero() {
        return new MemberTotals(Amounts.ZERO, Amounts.ZERO, Amounts.ZERO, Amounts.ZERO, Amounts.ZERO);
    }
}
