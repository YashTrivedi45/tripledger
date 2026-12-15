package app.tripledger.finance.domain;

import java.util.Objects;

/**
 * A ledger account in one group (docs/ARCHITECTURE.md §4.2): a member's position, or the cash the custodian holds for
 * the group.
 */
public record Account(Type type, String memberId) {

    public enum Type {
        /** Credit balance: the group owes the member. Debit balance: the member owes the group. */
        MEMBER,
        /** Cash held by the fund custodian on behalf of the group. Never negative. */
        FUND_CASH
    }

    public static final Account FUND = new Account(Type.FUND_CASH, null);

    public Account {
        Objects.requireNonNull(type, "type");
        if ((type == Type.MEMBER) != (memberId != null)) {
            throw new IllegalArgumentException("Member accounts need a memberId; the fund account has none");
        }
    }

    public static Account member(String memberId) {
        return new Account(Type.MEMBER, Objects.requireNonNull(memberId, "memberId"));
    }

    public boolean isFund() {
        return type == Type.FUND_CASH;
    }
}
