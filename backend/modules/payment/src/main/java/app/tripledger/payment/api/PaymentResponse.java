package app.tripledger.payment.api;

import app.tripledger.finance.application.Roster;
import app.tripledger.group.application.Member;
import app.tripledger.payment.application.SettlementPayment;
import app.tripledger.payment.application.SettlementPaymentService;
import java.time.Instant;
import java.util.List;
import org.bson.types.ObjectId;

/** {@code from} null: from the common fund, handed over by {@code carriedOutBy}. */
public record PaymentResponse(
        String id,
        String settlementId,
        int planVersion,
        String stepId,
        String kind,
        MemberRef from,
        MemberRef to,
        MemberRef carriedOutBy,
        String amount,
        String currency,
        String method,
        String note,
        String status,
        String upiTxnRef,
        String utr,
        String evidenceReceiptId,
        Instant expiresAt,
        MemberRef recordedBy,
        MemberRef confirmedBy,
        Instant confirmedAt,
        String disputeReason,
        MemberRef closedBy,
        Instant closedAt,
        String closeReason,
        String journalId,
        List<ChangeResponse> history,
        Instant createdAt,
        boolean canClaim,
        boolean canConfirm,
        boolean canDispute,
        boolean canCancel,
        boolean canPayWithUpi) {

    public record MemberRef(String id, String displayName, boolean removed) {

        static MemberRef of(Roster roster, ObjectId id) {
            if (id == null) {
                return null;
            }
            return roster.find(id).map(MemberRef::of).orElse(new MemberRef(id.toHexString(), "Former member", true));
        }

        private static MemberRef of(Member m) {
            return new MemberRef(m.id().toHexString(), m.displayName(), m.isRemoved());
        }
    }

    /** {@code by} null: the system (e.g. an unused UPI link expired). */
    public record ChangeResponse(String status, Instant at, MemberRef by, String note) {}

    static PaymentResponse of(Roster roster, SettlementPaymentService.View v) {
        SettlementPayment p = v.payment();
        return new PaymentResponse(
                p.id().toHexString(),
                p.settlementId().toHexString(),
                p.planVersion(),
                p.stepId(),
                p.stepKind(),
                MemberRef.of(roster, p.fromMemberId()),
                MemberRef.of(roster, p.toMemberId()),
                MemberRef.of(roster, p.executorMemberId()),
                p.amount().setScale(2).toPlainString(),
                p.currency(),
                p.method().name(),
                p.note(),
                p.status().name(),
                p.upiTxnRef(),
                p.utr(),
                p.evidenceReceiptId() == null ? null : p.evidenceReceiptId().toHexString(),
                p.expiresAt(),
                MemberRef.of(roster, p.recordedByMemberId()),
                MemberRef.of(roster, p.confirmedByMemberId()),
                p.confirmedAt(),
                p.disputeReason(),
                MemberRef.of(roster, p.closedByMemberId()),
                p.closedAt(),
                p.closeReason(),
                p.journalId() == null ? null : p.journalId().toHexString(),
                p.history().stream()
                        .map(c -> new ChangeResponse(
                                c.status().name(), c.at(), MemberRef.of(roster, c.byMemberId()), c.note()))
                        .toList(),
                p.createdAt(),
                v.canClaim(),
                v.canConfirm(),
                v.canDispute(),
                v.canCancel(),
                v.canPayWithUpi());
    }
}
