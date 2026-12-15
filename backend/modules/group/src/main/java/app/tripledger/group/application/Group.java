package app.tripledger.group.application;

import app.tripledger.group.domain.GroupStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.bson.types.ObjectId;

/** A trip/event group. */
public record Group(
        ObjectId id,
        String name,
        String description,
        LocalDate startDate,
        LocalDate endDate,
        String currency,
        GroupStatus status,
        ObjectId createdByUserId,
        FundConfig fund,
        Settings settings,
        long ledgerSeq,
        int memberCount,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    /**
     * Common-fund configuration. {@code targetPerMember} is informational (drives "pending contributions"), never a
     * debt. The custodian physically holds the fund's cash (docs/ARCHITECTURE.md §1.1, D1).
     */
    public record FundConfig(
            boolean enabled, BigDecimal targetPerMember, ObjectId custodianMemberId, LocalDate dueDate) {}

    public record Settings(boolean aiEnabled, boolean membersSeeAllBalances) {}

    public boolean isVisible() {
        return status != GroupStatus.DELETED;
    }

    /** Archived groups keep their history but accept no new messages or changes. */
    public boolean isReadOnly() {
        return status == GroupStatus.ARCHIVED;
    }

    /** Settling: the trip is over and balances are being paid off; new expenses need an admin. */
    public boolean isSettling() {
        return status == GroupStatus.SETTLING;
    }

    /** Expenses, contributions and corrections can be recorded (not once settled, archived or deleted). */
    public boolean acceptsFinancialChanges() {
        return status == GroupStatus.ACTIVE || status == GroupStatus.SETTLING;
    }

    public boolean acceptsNewMembers() {
        return status == GroupStatus.ACTIVE || status == GroupStatus.SETTLING;
    }
}
