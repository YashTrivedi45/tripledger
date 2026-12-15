package app.tripledger.finance.domain;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Account balances computed from journals. Member net = credits − debits (positive: the group owes them). Fund =
 * debits − credits (cash held).
 */
public final class Balances {

    private final Map<String, BigDecimal> members = new LinkedHashMap<>();
    private BigDecimal fund = Amounts.ZERO;

    public static Balances of(Collection<Journal> journals) {
        Balances b = new Balances();
        journals.forEach(b::apply);
        return b;
    }

    public Balances apply(Journal journal) {
        for (JournalLine line : journal.lines()) {
            if (line.account().isFund()) {
                fund = fund.add(line.debit()).subtract(line.credit());
            } else {
                members.merge(line.account().memberId(), line.credit().subtract(line.debit()), BigDecimal::add);
            }
        }
        return this;
    }

    public BigDecimal fund() {
        return fund;
    }

    public BigDecimal net(String memberId) {
        return members.getOrDefault(memberId, Amounts.ZERO);
    }

    /** Net per member who ever appeared in a journal. */
    public Map<String, BigDecimal> members() {
        return Collections.unmodifiableMap(members);
    }

    public BigDecimal totalReceivable() {
        return Amounts.sum(members.values().stream().filter(v -> v.signum() > 0).toList());
    }

    public BigDecimal totalPayable() {
        return Amounts.sum(members.values().stream()
                .filter(v -> v.signum() < 0)
                .map(BigDecimal::negate)
                .toList());
    }

    /** The reconciliation invariant (§4.4): Σ member nets == fund cash, to the paisa. */
    public boolean reconciles() {
        return Amounts.sum(members.values()).compareTo(fund) == 0;
    }
}
