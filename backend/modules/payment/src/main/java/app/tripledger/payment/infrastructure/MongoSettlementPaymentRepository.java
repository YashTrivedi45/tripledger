package app.tripledger.payment.infrastructure;

import app.tripledger.payment.application.SettlementPayment;
import app.tripledger.payment.application.SettlementPaymentRepository;
import app.tripledger.payment.domain.PaymentMethod;
import app.tripledger.payment.domain.PaymentStatus;
import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoErrors;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;

@ApplicationScoped
class MongoSettlementPaymentRepository implements SettlementPaymentRepository {

    private final MongoCollection<SettlementPaymentDocument> payments;

    MongoSettlementPaymentRepository(Collections collections) {
        this.payments = collections.of(SettlementPaymentDocument.class);
    }

    @Override
    public void insert(SettlementPayment p) {
        guardUtr(() -> {
            MongoTx.insert(payments, toDocument(p));
            return null;
        });
    }

    @Override
    public Optional<SettlementPayment> findById(ObjectId groupId, ObjectId id) {
        return Optional.ofNullable(
                        MongoTx.findOne(payments, Filters.and(Filters.eq("_id", id), Filters.eq("groupId", groupId))))
                .map(MongoSettlementPaymentRepository::toPayment);
    }

    @Override
    public Optional<SettlementPayment> updateIfVersion(SettlementPayment p) {
        SettlementPaymentDocument saved = guardUtr(() -> MongoTx.findOneAndReplace(
                payments,
                Filters.and(
                        Filters.eq("_id", p.id()),
                        Filters.eq("groupId", p.groupId()),
                        Filters.eq("version", p.version() - 1)),
                toDocument(p)));
        return saved == null ? Optional.empty() : Optional.of(p);
    }

    @Override
    public List<SettlementPayment> list(ObjectId groupId, Collection<PaymentStatus> statuses, int limit) {
        Bson filter = statuses.isEmpty()
                ? Filters.eq("groupId", groupId)
                : Filters.and(
                        Filters.eq("groupId", groupId),
                        Filters.in("status", statuses.stream().map(Enum::name).toList()));
        return MongoTx.find(payments, filter)
                .sort(Sorts.descending("_id"))
                .limit(limit)
                .map(MongoSettlementPaymentRepository::toPayment)
                .into(new ArrayList<>());
    }

    @Override
    public List<SettlementPayment> expiredInitiated(Instant now, int limit) {
        return MongoTx.find(
                        payments,
                        Filters.and(Filters.eq("status", PaymentStatus.INITIATED.name()), Filters.lt("expiresAt", now)))
                .sort(Sorts.ascending("expiresAt"))
                .limit(limit)
                .map(MongoSettlementPaymentRepository::toPayment)
                .into(new ArrayList<>());
    }

    @Override
    public List<SettlementPayment> claimedBefore(Instant before, int limit) {
        return MongoTx.find(
                        payments,
                        Filters.and(
                                Filters.eq("status", PaymentStatus.CLAIMED.name()), Filters.lt("updatedAt", before)))
                .sort(Sorts.ascending("updatedAt"))
                .limit(limit)
                .map(MongoSettlementPaymentRepository::toPayment)
                .into(new ArrayList<>());
    }

    private static <T> T guardUtr(Supplier<T> write) {
        try {
            return write.get();
        } catch (RuntimeException e) {
            var dup = MongoErrors.duplicateKey(e);
            if (dup.isPresent() && dup.get().contains("ux_group_utr")) {
                throw new DuplicateUtrException();
            }
            throw e;
        }
    }

    static SettlementPaymentDocument toDocument(SettlementPayment p) {
        SettlementPaymentDocument d = new SettlementPaymentDocument();
        d.id = p.id();
        d.groupId = p.groupId();
        d.settlementId = p.settlementId();
        d.planVersion = p.planVersion();
        d.stepId = p.stepId();
        d.stepKind = p.stepKind();
        d.fromMemberId = p.fromMemberId();
        d.toMemberId = p.toMemberId();
        d.executorMemberId = p.executorMemberId();
        d.amount = p.amount();
        d.currency = p.currency();
        d.method = p.method().name();
        d.note = p.note();
        d.status = p.status().name();
        d.upiTxnRef = p.upiTxnRef();
        d.utr = p.utr();
        d.evidenceReceiptId = p.evidenceReceiptId();
        d.expiresAt = p.expiresAt();
        d.recordedByMemberId = p.recordedByMemberId();
        d.confirmedByMemberId = p.confirmedByMemberId();
        d.confirmedAt = p.confirmedAt();
        d.disputeReason = p.disputeReason();
        d.closedByMemberId = p.closedByMemberId();
        d.closedAt = p.closedAt();
        d.closeReason = p.closeReason();
        d.journalId = p.journalId();
        d.history = p.history().stream()
                .map(c -> {
                    var cd = new SettlementPaymentDocument.ChangeDocument();
                    cd.status = c.status().name();
                    cd.at = c.at();
                    cd.byMemberId = c.byMemberId();
                    cd.note = c.note();
                    return cd;
                })
                .toList();
        d.createdAt = p.createdAt();
        d.updatedAt = p.updatedAt();
        d.version = p.version();
        return d;
    }

    static SettlementPayment toPayment(SettlementPaymentDocument d) {
        return new SettlementPayment(
                d.id,
                d.groupId,
                d.settlementId,
                d.planVersion,
                d.stepId,
                d.stepKind,
                d.fromMemberId,
                d.toMemberId,
                d.executorMemberId,
                d.amount == null ? null : d.amount.setScale(2),
                d.currency,
                d.method == null ? PaymentMethod.OTHER : PaymentMethod.valueOf(d.method),
                d.note,
                PaymentStatus.valueOf(d.status),
                d.upiTxnRef,
                d.utr,
                d.evidenceReceiptId,
                d.expiresAt,
                d.recordedByMemberId,
                d.confirmedByMemberId,
                d.confirmedAt,
                d.disputeReason,
                d.closedByMemberId,
                d.closedAt,
                d.closeReason,
                d.journalId,
                d.history == null
                        ? List.of()
                        : d.history.stream()
                                .map(c -> new SettlementPayment.Change(
                                        PaymentStatus.valueOf(c.status), c.at, c.byMemberId, c.note))
                                .toList(),
                d.createdAt,
                d.updatedAt,
                d.version);
    }
}
