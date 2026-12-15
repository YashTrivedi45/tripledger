package app.tripledger.finance.application;

import app.tripledger.finance.domain.ContributionStatus;
import app.tripledger.finance.domain.PaymentMethod;
import java.math.BigDecimal;
import java.time.Instant;
import org.bson.types.ObjectId;

/** Money a member gave the custodian for the common fund. */
public record Contribution(
        ObjectId id,
        ObjectId groupId,
        String clientRef,
        ObjectId memberId,
        BigDecimal amount,
        String currency,
        PaymentMethod method,
        /** e.g. a UPI reference (UTR) the member typed; unique per group so one transfer cannot be claimed twice. */
        String reference,
        String note,
        ContributionStatus status,
        ObjectId proposedByMemberId,
        ObjectId confirmedByMemberId,
        Instant confirmedAt,
        ObjectId closedByMemberId,
        Instant closedAt,
        String closeReason,
        ObjectId journalId,
        Instant createdAt,
        Instant updatedAt,
        long version) {}
