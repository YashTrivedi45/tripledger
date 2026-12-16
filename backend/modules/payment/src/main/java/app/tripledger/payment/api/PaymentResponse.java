package app.tripledger.payment.api;

import app.tripledger.finance.application.Roster;
import app.tripledger.group.application.Member;
import app.tripledger.payment.application.SettlementPayment;
import app.tripledger.payment.application.SettlementPaymentService;
import java.time.Instant;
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
        String note,
        String status,
        MemberRef recordedBy,
        MemberRef confirmedBy,
        Instant confirmedAt,
        MemberRef cancelledBy,
        Instant cancelledAt,
        String cancelReason,
        String journalId,
        Instant createdAt,
        boolean canConfirm,
        boolean canCancel) {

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
                p.note(),
                p.status().name(),
                MemberRef.of(roster, p.recordedByMemberId()),
                MemberRef.of(roster, p.confirmedByMemberId()),
                p.confirmedAt(),
                MemberRef.of(roster, p.cancelledByMemberId()),
                p.cancelledAt(),
                p.cancelReason(),
                p.journalId() == null ? null : p.journalId().toHexString(),
                p.createdAt(),
                v.canConfirm(),
                v.canCancel());
    }
}
